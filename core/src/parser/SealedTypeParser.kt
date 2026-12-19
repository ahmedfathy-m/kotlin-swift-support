package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinConstructorParam
import com.fathy.kotlinswiftsupport.model.KotlinProperty
import com.fathy.kotlinswiftsupport.model.KotlinTypeParameter
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SealedEnumValidationError
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SealedKind
import com.fathy.kotlinswiftsupport.model.SealedSubtype
import com.fathy.kotlinswiftsupport.model.SubtypeKind
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.SealedEnumGenerator

internal enum class ParsedDeclKind {
    CLASS,
    INTERFACE,
    OBJECT,
}

internal data class ParsedTypeDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val declKind: ParsedDeclKind,
    val isSealed: Boolean,
    val isData: Boolean,
    val isEnum: Boolean,
    val isAnnotation: Boolean,
    val isInner: Boolean,
    val isCompanion: Boolean,
    val visibility: Visibility,
    val constructorVisibility: Visibility,
    val typeParameters: List<KotlinTypeParameter>,
    val constructorParams: List<KotlinConstructorParam>,
    val supertypes: List<KotlinTypeRef>,
    val imports: Map<String, String>, // alias or simple name -> fqName
    val annotations: List<String> = emptyList(),
    val sourcePath: String = "",
    val line: Int = 0,
    val sourceOrder: Int,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    fun hasSwiftEnumRepresentable(): Boolean = annotations.any { raw ->
        val simple = raw.substringAfterLast('.')
        if (raw == SealedEnumGenerator.ANNOTATION_FQ_NAME || simple == SealedEnumGenerator.ANNOTATION_NAME) {
            return@any true
        }
        val first = raw.substringBefore('.')
        val rest = raw.substringAfter('.', "")
        val imported = imports[first]
        if (imported != null) {
            val resolved = if (rest.isEmpty()) imported else "$imported.$rest"
            resolved == SealedEnumGenerator.ANNOTATION_FQ_NAME ||
                resolved.substringAfterLast('.') == SealedEnumGenerator.ANNOTATION_NAME
        } else {
            false
        }
    }
}

data class ParsedCodebase(
    val hierarchies: List<SealedHierarchy>,
    /** Simple and relative names of all discovered Kotlin interfaces (exported as Obj-C protocols). */
    val interfaceNames: Set<String>,
    /** Validation errors for invalid `@SwiftEnumRepresentable` usages. */
    val errors: List<SealedEnumValidationError> = emptyList(),
)

class SealedTypeParser {

    fun parseFiles(
        sources: List<String>,
        includeEmpty: Boolean = false,
    ): ParsedCodebase = parseSources(
        sources = sources.map { ScannedSource(path = "", content = it) },
        includeEmpty = includeEmpty,
    )

    internal fun parseSources(
        sources: List<ScannedSource>,
        includeEmpty: Boolean = false,
    ): ParsedCodebase {
        val allDecls = mutableListOf<ParsedTypeDecl>()
        var orderCounter = 0

        for (source in sources) {
            val tokens = KotlinLexer(source.content).tokenize()
            val fileParser = SingleFileParser(tokens, source.path) { orderCounter++ }
            allDecls += fileParser.parseFile()
        }

        val interfaceNames = allDecls
            .filter { it.declKind == ParsedDeclKind.INTERFACE }
            .flatMap { decl ->
                listOf(
                    decl.simpleName,
                    decl.relativeQualifiedName,
                    decl.fqName,
                    (decl.enclosingNames + decl.simpleName).joinToString(""),
                )
            }
            .toSet()

        val errors = mutableListOf<SealedEnumValidationError>()
        for (decl in allDecls) {
            if (!decl.hasSwiftEnumRepresentable()) continue
            val reason = when {
                decl.isCompanion -> "companion objects cannot be annotated with @${SealedEnumGenerator.ANNOTATION_NAME}"
                decl.isAnnotation -> "annotation classes cannot be annotated with @${SealedEnumGenerator.ANNOTATION_NAME}"
                decl.isEnum -> "enum classes cannot be annotated with @${SealedEnumGenerator.ANNOTATION_NAME}"
                decl.declKind == ParsedDeclKind.OBJECT -> "objects cannot be annotated with @${SealedEnumGenerator.ANNOTATION_NAME}"
                !decl.isSealed -> "only sealed classes and sealed interfaces can be annotated with @${SealedEnumGenerator.ANNOTATION_NAME}"
                decl.visibility != Visibility.PUBLIC ->
                    "type must be public to be annotated with @${SealedEnumGenerator.ANNOTATION_NAME} (found: ${decl.visibility.name.lowercase()})"
                else -> null
            }
            if (reason != null) {
                errors += SealedEnumValidationError(
                    sourcePath = decl.sourcePath,
                    line = decl.line,
                    typeName = decl.relativeQualifiedName,
                    reason = reason,
                )
            }
        }

        val declByFqName = allDecls.associateBy { it.fqName }
        val sealedDecls = allDecls.filter {
            it.isSealed &&
                it.visibility == Visibility.PUBLIC &&
                !it.isCompanion &&
                (it.declKind == ParsedDeclKind.CLASS || it.declKind == ParsedDeclKind.INTERFACE)
        }
        val sealedByFqName = sealedDecls.associateBy { it.fqName }

        // Group direct subtypes under each sealed parent.
        val subtypesByParent = mutableMapOf<String, MutableList<Pair<ParsedTypeDecl, List<KotlinTypeRef>>>>()

        for (decl in allDecls) {
            if (decl.isCompanion || decl.isAnnotation || decl.isEnum) continue
            if (decl.visibility != Visibility.PUBLIC) continue

            for (superRef in decl.supertypes) {
                val resolvedParent = resolveSupertype(decl, superRef, sealedByFqName, declByFqName)
                if (resolvedParent != null) {
                    subtypesByParent
                        .getOrPut(resolvedParent.fqName) { mutableListOf() }
                        .add(decl to superRef.typeArguments)
                }
            }
        }

        val hierarchies = sealedDecls
            .sortedBy { it.fqName }
            .mapNotNull { sealedDecl ->
                val isRepresentable = sealedDecl.hasSwiftEnumRepresentable()
                val rawSubtypes = subtypesByParent[sealedDecl.fqName].orEmpty()
                if (!isRepresentable && !includeEmpty && rawSubtypes.isEmpty()) return@mapNotNull null

                if (isRepresentable) {
                    for ((sub, _) in rawSubtypes) {
                        if (sub.isSealed && !sub.hasSwiftEnumRepresentable()) {
                            errors += SealedEnumValidationError(
                                sourcePath = sub.sourcePath,
                                line = sub.line,
                                typeName = sub.relativeQualifiedName,
                                reason = "nested sealed subtype of @${SealedEnumGenerator.ANNOTATION_NAME} " +
                                    "'${sealedDecl.relativeQualifiedName}' must also be annotated with @${SealedEnumGenerator.ANNOTATION_NAME}",
                            )
                        }
                    }
                }

                val subtypes = rawSubtypes
                    .sortedWith(compareBy({ it.first.enclosingNames != sealedDecl.enclosingNames + sealedDecl.simpleName }, { it.first.sourceOrder }))
                    .map { (sub, superArgs) ->
                        val publicProperties = sub.constructorParams
                            .filter { it.isProperty && it.visibility == Visibility.PUBLIC }
                            .map {
                                KotlinProperty(
                                    name = it.name,
                                    type = it.type,
                                    visibility = it.visibility,
                                    isOverride = it.isOverride,
                                )
                            }
                        SealedSubtype(
                            simpleName = sub.simpleName,
                            packageName = sub.packageName,
                            enclosingNames = sub.enclosingNames,
                            kind = sub.toSubtypeKind(),
                            visibility = sub.visibility,
                            constructorVisibility = sub.constructorVisibility,
                            typeParameters = sub.typeParameters,
                            properties = publicProperties,
                            constructorParams = sub.constructorParams,
                            supertypeTypeArguments = superArgs,
                        )
                    }

                SealedHierarchy(
                    simpleName = sealedDecl.simpleName,
                    packageName = sealedDecl.packageName,
                    enclosingNames = sealedDecl.enclosingNames,
                    kind = if (sealedDecl.declKind == ParsedDeclKind.INTERFACE) SealedKind.INTERFACE else SealedKind.CLASS,
                    visibility = sealedDecl.visibility,
                    typeParameters = sealedDecl.typeParameters,
                    subtypes = subtypes,
                    isSwiftEnumRepresentable = isRepresentable,
                )
            }

        return ParsedCodebase(
            hierarchies = hierarchies,
            interfaceNames = interfaceNames,
            errors = errors,
        )
    }

    private fun resolveSupertype(
        subtype: ParsedTypeDecl,
        superRef: KotlinTypeRef,
        sealedByFqName: Map<String, ParsedTypeDecl>,
        declByFqName: Map<String, ParsedTypeDecl>,
    ): ParsedTypeDecl? {
        val rawName = superRef.name

        // 1. Fully-qualified match directly.
        sealedByFqName[rawName]?.let { return it }

        // 2. Walk enclosing scopes from innermost to outermost.
        val pkgPrefix = if (subtype.packageName.isEmpty()) "" else "${subtype.packageName}."
        for (depth in subtype.enclosingNames.size downTo 0) {
            val scopePrefix = subtype.enclosingNames.take(depth).joinToString(".")
            val candidate = if (scopePrefix.isEmpty()) {
                "$pkgPrefix$rawName"
            } else {
                "$pkgPrefix$scopePrefix.$rawName"
            }
            sealedByFqName[candidate]?.let { return it }
            // Also check if an enclosing scope itself IS the supertype (e.g. nested inside LoadingState).
            if (depth > 0 && subtype.enclosingNames[depth - 1] == rawName) {
                val enclosingFq = "$pkgPrefix$scopePrefix"
                sealedByFqName[enclosingFq]?.let { return it }
            }
        }

        // 3. Explicit import match (simple name or alias, plus qualified suffix like Outer.Inner).
        val firstSegment = rawName.substringBefore('.')
        val rest = rawName.substringAfter('.', "")
        val imported = subtype.imports[firstSegment]
        if (imported != null) {
            val candidate = if (rest.isEmpty()) imported else "$imported.$rest"
            sealedByFqName[candidate]?.let { return it }
        }

        // 4. Same-package top-level lookup fallback (already covered by depth == 0, kept for clarity).
        val samePkg = "$pkgPrefix$rawName"
        if (declByFqName[samePkg]?.isSealed == true) {
            return sealedByFqName[samePkg]
        }

        return null
    }

    private fun ParsedTypeDecl.toSubtypeKind(): SubtypeKind = when {
        isSealed && declKind == ParsedDeclKind.INTERFACE -> SubtypeKind.SEALED_INTERFACE
        isSealed && declKind == ParsedDeclKind.CLASS -> SubtypeKind.SEALED_CLASS
        isData && declKind == ParsedDeclKind.OBJECT -> SubtypeKind.DATA_OBJECT
        declKind == ParsedDeclKind.OBJECT -> SubtypeKind.OBJECT
        isData && declKind == ParsedDeclKind.CLASS -> SubtypeKind.DATA_CLASS
        else -> SubtypeKind.CLASS
    }
}

private class SingleFileParser(
    private val tokens: List<Token>,
    private val sourcePath: String,
    private val nextOrder: () -> Int,
) {
    private var idx = 0
    private var packageName = ""
    private val imports = mutableMapOf<String, String>()
    private val declarations = mutableListOf<ParsedTypeDecl>()

    fun parseFile(): List<ParsedTypeDecl> {
        while (!isAtEnd()) {
            val leadingAnnotations = readAnnotations()
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseMemberOrDeclaration(
                    enclosingNames = emptyList(),
                    leadingAnnotations = leadingAnnotations,
                )
            }
        }
        return declarations
    }

    private fun parsePackage() {
        val line = current().line
        advance() // package
        val parts = mutableListOf<String>()
        while (!isAtEnd() && current().line == line && current().kind != TokenKind.SEMICOLON) {
            if (current().kind == TokenKind.IDENTIFIER) {
                parts += current().text
            }
            advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        packageName = parts.joinToString(".")
    }

    private fun parseImport() {
        val line = current().line
        advance() // import
        val parts = mutableListOf<String>()
        var alias: String? = null
        while (!isAtEnd() && current().line == line && current().kind != TokenKind.SEMICOLON) {
            if (checkIdentifier("as")) {
                advance()
                if (!isAtEnd() && current().line == line && current().kind == TokenKind.IDENTIFIER) {
                    alias = current().text
                    advance()
                }
                break
            }
            if (current().kind == TokenKind.IDENTIFIER || current().kind == TokenKind.STAR) {
                parts += current().text
            }
            advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        if (parts.isNotEmpty() && parts.last() != "*") {
            val fq = parts.joinToString(".")
            val key = alias ?: parts.last()
            imports[key] = fq
        }
    }

    private fun parseMemberOrDeclaration(
        enclosingNames: List<String>,
        leadingAnnotations: List<String> = emptyList(),
    ) {
        val annotations = leadingAnnotations.toMutableList()
        annotations += readAnnotations()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        val modifiers = mutableSetOf<String>()
        while (!isAtEnd()) {
            annotations += readAnnotations()
            if (current().kind == TokenKind.IDENTIFIER && current().text in TYPE_MODIFIERS) {
                // `fun interface` is a modifier + keyword, whereas `fun foo()` is a function declaration.
                if (current().text == "fun" && peek(1).text != "interface") {
                    break
                }
                modifiers += current().text
                advance()
            } else {
                break
            }
        }

        when {
            checkIdentifier("class") -> parseTypeDecl(ParsedDeclKind.CLASS, modifiers, enclosingNames, annotations)
            checkIdentifier("interface") -> parseTypeDecl(ParsedDeclKind.INTERFACE, modifiers, enclosingNames, annotations)
            checkIdentifier("object") -> {
                // Anonymous object expression (`object : Foo { ... }`) has no identifier before `:` or `{`.
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance() // object
                    skipUntilBodyAndSkipBody()
                } else {
                    parseTypeDecl(ParsedDeclKind.OBJECT, modifiers, enclosingNames, annotations)
                }
            }
            checkIdentifier("fun") || checkIdentifier("val") || checkIdentifier("var") ||
                checkIdentifier("init") || checkIdentifier("constructor") || checkIdentifier("typealias") -> {
                skipNonTypeDeclaration()
            }
            else -> {
                // Unrecognized token (e.g., enum entries, semicolons, expression statements).
                if (current().kind == TokenKind.LBRACE) {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                } else {
                    advance()
                }
            }
        }
    }

    private fun parseTypeDecl(
        kind: ParsedDeclKind,
        modifiers: Set<String>,
        enclosingNames: List<String>,
        annotations: List<String>,
    ) {
        val declLine = current().line
        advance() // class / interface / object

        val isCompanion = "companion" in modifiers
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }

        val typeParameters = if (current().kind == TokenKind.LT) {
            parseTypeParameterList()
        } else {
            emptyList()
        }

        // Optional primary constructor (possibly with annotations/visibility + `constructor` keyword).
        val (ctorVisibility, ctorParams) = if (kind != ParsedDeclKind.OBJECT && kind != ParsedDeclKind.INTERFACE) {
            parseOptionalPrimaryConstructor()
        } else {
            Visibility.PUBLIC to emptyList()
        }

        // Optional supertypes `: Super1<T>(args), Super2`
        val supertypes = if (current().kind == TokenKind.COLON) {
            advance() // :
            parseSupertypeList()
        } else {
            emptyList()
        }

        // Optional `where` clause
        if (checkIdentifier("where")) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                advance()
            }
        }

        val visibility = when {
            "private" in modifiers -> Visibility.PRIVATE
            "internal" in modifiers -> Visibility.INTERNAL
            "protected" in modifiers -> Visibility.PROTECTED
            else -> Visibility.PUBLIC
        }

        val decl = ParsedTypeDecl(
            simpleName = name,
            packageName = packageName,
            enclosingNames = enclosingNames,
            declKind = kind,
            isSealed = "sealed" in modifiers,
            isData = "data" in modifiers,
            isEnum = "enum" in modifiers,
            isAnnotation = "annotation" in modifiers,
            isInner = "inner" in modifiers,
            isCompanion = isCompanion,
            visibility = visibility,
            constructorVisibility = ctorVisibility,
            typeParameters = typeParameters,
            constructorParams = ctorParams,
            supertypes = supertypes,
            imports = imports.toMap(),
            annotations = annotations,
            sourcePath = sourcePath,
            line = declLine,
            sourceOrder = nextOrder(),
        )
        declarations += decl

        // Optional body `{ ... }`
        if (current().kind == TokenKind.LBRACE) {
            if (isCompanion || "enum" in modifiers) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance() // {
                val nestedScope = enclosingNames + name
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    parseMemberOrDeclaration(nestedScope)
                }
                if (current().kind == TokenKind.RBRACE) advance()
            }
        }
    }

    private fun parseTypeParameterList(): List<KotlinTypeParameter> {
        advance() // <
        val params = mutableListOf<KotlinTypeParameter>()
        while (!isAtEnd() && current().kind != TokenKind.GT) {
            skipAnnotations()
            var variance: String? = null
            while (current().kind == TokenKind.IDENTIFIER && current().text in setOf("out", "in", "reified")) {
                if (current().text == "out" || current().text == "in") variance = current().text
                advance()
            }
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val paramName = current().text
            advance()
            val bound = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }
            params += KotlinTypeParameter(name = paramName, variance = variance, upperBound = bound)
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.GT) advance()
        return params
    }

    private fun parseOptionalPrimaryConstructor(): Pair<Visibility, List<KotlinConstructorParam>> {
        val savedIdx = idx
        skipAnnotations()
        val ctorModifiers = mutableSetOf<String>()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) {
            ctorModifiers += current().text
            advance()
        }
        if (checkIdentifier("constructor")) {
            advance()
        }
        if (current().kind != TokenKind.LPAREN) {
            idx = savedIdx
            return Visibility.PUBLIC to emptyList()
        }

        val ctorVisibility = when {
            "private" in ctorModifiers -> Visibility.PRIVATE
            "internal" in ctorModifiers -> Visibility.INTERNAL
            "protected" in ctorModifiers -> Visibility.PROTECTED
            else -> Visibility.PUBLIC
        }

        advance() // (
        val params = mutableListOf<KotlinConstructorParam>()
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            val paramModifiers = mutableSetOf<String>()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                paramModifiers += current().text
                advance()
            }

            val isProperty = if (checkIdentifier("val") || checkIdentifier("var")) {
                advance()
                true
            } else {
                false
            }

            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val propName = current().text
            advance()

            val typeRef = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }

            // Parse optional default value `= ...`
            val swiftDefaultLiteral = if (current().kind == TokenKind.EQUALS) {
                advance()
                readDefaultExpressionAsSwiftLiteral()
            } else {
                null
            }

            if (typeRef != null) {
                val vis = when {
                    "private" in paramModifiers -> Visibility.PRIVATE
                    "internal" in paramModifiers -> Visibility.INTERNAL
                    "protected" in paramModifiers -> Visibility.PROTECTED
                    else -> Visibility.PUBLIC
                }
                params += KotlinConstructorParam(
                    name = propName,
                    type = typeRef,
                    isProperty = isProperty,
                    visibility = vis,
                    isOverride = "override" in paramModifiers,
                    swiftDefaultLiteral = swiftDefaultLiteral,
                )
            }

            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return ctorVisibility to params
    }

    private fun parseSupertypeList(): List<KotlinTypeRef> {
        val result = mutableListOf<KotlinTypeRef>()
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE ||
                current().kind == TokenKind.RBRACE ||
                checkIdentifier("where")
            ) {
                break
            }
            skipAnnotations()
            val ref = parseTypeRef() ?: break
            result += ref

            // Optional constructor call args `Super(arg1, arg2)`
            if (current().kind == TokenKind.LPAREN) {
                skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            }

            // Optional delegation `by expr`
            if (checkIdentifier("by")) {
                advance()
                skipDelegationExpression()
            }

            if (current().kind == TokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
        return result
    }

    private fun parseTypeRef(): KotlinTypeRef? {
        skipAnnotations()

        // Star projection `*`
        if (current().kind == TokenKind.STAR) {
            advance()
            return KotlinTypeRef(name = "*", isStarProjection = true)
        }

        // Optional use-site variance `out` / `in`
        if (current().kind == TokenKind.IDENTIFIER && (current().text == "out" || current().text == "in")) {
            advance()
        }

        // Optional `suspend` modifier for function types
        if (checkIdentifier("suspend")) {
            advance()
        }

        // Parenthesized / function type `(A, B) -> C`
        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) {
                advance()
                parseTypeRef()
            }
            val nullable = if (current().kind == TokenKind.QUESTION) { advance(); true } else false
            return KotlinTypeRef(name = "Function", isNullable = nullable)
        }

        if (current().kind != TokenKind.IDENTIFIER) return null

        val nameParts = mutableListOf<String>()
        nameParts += current().text
        advance()
        while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
            advance() // .
            nameParts += current().text
            advance()
        }

        val typeArgs = if (current().kind == TokenKind.LT) {
            advance() // <
            val args = mutableListOf<KotlinTypeRef>()
            while (!isAtEnd() && current().kind != TokenKind.GT) {
                val arg = parseTypeRef()
                if (arg != null) args += arg else advance()
                if (current().kind == TokenKind.COMMA) advance()
            }
            if (current().kind == TokenKind.GT) advance()
            args
        } else {
            emptyList()
        }

        // Nullable `?`
        val isNullable = if (current().kind == TokenKind.QUESTION) {
            advance()
            true
        } else {
            false
        }

        // Handle receiver function type like `State.() -> State`
        if (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.LPAREN) {
            advance()
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) {
                advance()
                parseTypeRef()
            }
            return KotlinTypeRef(name = "Function", isNullable = isNullable)
        }

        return KotlinTypeRef(
            name = nameParts.joinToString("."),
            typeArguments = typeArgs,
            isNullable = isNullable,
        )
    }

    private fun skipAnnotations() {
        readAnnotations()
    }

    private fun readAnnotations(): List<String> {
        val names = mutableListOf<String>()
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            advance() // @
            // Optional use-site target `get:`, `field:`, `param:`, `file:`
            var isFileTarget = false
            if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
                isFileTarget = current().text == "file"
                advance()
                advance()
            }
            if (current().kind == TokenKind.LBRACKET) {
                skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                continue
            }
            if (current().kind == TokenKind.IDENTIFIER) {
                val parts = mutableListOf(current().text)
                advance()
                while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
                    advance()
                    parts += current().text
                    advance()
                }
                if (!isFileTarget) {
                    names += parts.joinToString(".")
                }
            }
            if (current().kind == TokenKind.LT) {
                skipBalanced(TokenKind.LT, TokenKind.GT)
            }
            if (current().kind == TokenKind.LPAREN) {
                skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            }
        }
        return names
    }

    private fun skipNonTypeDeclaration() {
        val keyword = current().text
        advance()

        when (keyword) {
            "init" -> {
                if (current().kind == TokenKind.LBRACE) {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                }
            }
            "constructor" -> {
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.COLON) {
                    advance()
                    if (current().kind == TokenKind.IDENTIFIER) advance() // this / super
                    if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                }
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            }
            "fun" -> {
                // Skip type params, receiver, name, params, return type, then body (`{ ... }` or `= expr`).
                var seenParams = false
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    when (current().kind) {
                        TokenKind.LPAREN -> {
                            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                            seenParams = true
                        }
                        TokenKind.LBRACE -> {
                            skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                            return
                        }
                        TokenKind.EQUALS -> {
                            advance()
                            skipExpressionUntilNextDecl()
                            return
                        }
                        else -> {
                            if (seenParams && isDeclarationStart()) return
                            advance()
                        }
                    }
                }
            }
            "val", "var", "typealias" -> {
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    if (current().kind == TokenKind.EQUALS) {
                        advance()
                        skipExpressionUntilNextDecl()
                        return
                    }
                    if (current().kind == TokenKind.LBRACE) {
                        skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        return
                    }
                    // Handle custom getter/setter `get() = ...` / `get() { ... }`
                    if ((checkIdentifier("get") || checkIdentifier("set")) && peek(1).kind == TokenKind.LPAREN) {
                        advance()
                        skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                        if (current().kind == TokenKind.EQUALS) {
                            advance()
                            skipExpressionUntilNextDecl()
                        } else if (current().kind == TokenKind.LBRACE) {
                            skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        }
                        continue
                    }
                    if (isDeclarationStart()) return
                    advance()
                }
            }
        }
    }

    private fun skipExpressionUntilNextDecl() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.SEMICOLON) {
                advance()
                return
            }
            if (current().line > line && isDeclarationStart()) {
                return
            }
            when (current().kind) {
                TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                else -> {
                    line = current().line
                    advance()
                }
            }
        }
    }

    private fun skipUntilBodyAndSkipBody() {
        while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.LPAREN) {
                skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            } else {
                advance()
            }
        }
        if (current().kind == TokenKind.LBRACE) {
            skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
        }
    }

    private fun readDefaultExpressionAsSwiftLiteral(): String? {
        val exprTokens = mutableListOf<Token>()
        while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) {
            when (current().kind) {
                TokenKind.LPAREN -> {
                    exprTokens += current()
                    skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                }
                TokenKind.LBRACE -> {
                    exprTokens += current()
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                }
                TokenKind.LBRACKET -> {
                    exprTokens += current()
                    skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                }
                else -> {
                    exprTokens += current()
                    advance()
                }
            }
        }
        if (exprTokens.size == 1) {
            val tok = exprTokens.single()
            return when {
                tok.kind == TokenKind.IDENTIFIER && tok.text == "null" -> "nil"
                tok.kind == TokenKind.IDENTIFIER && (tok.text == "true" || tok.text == "false") -> tok.text
                tok.kind == TokenKind.LITERAL && tok.text.all { it.isDigit() || it == '_' } -> tok.text
                tok.kind == TokenKind.STRING && !tok.text.startsWith("\"\"\"") && !tok.text.contains('$') -> tok.text
                else -> null
            }
        }
        return null
    }

    private fun skipDelegationExpression() {
        while (!isAtEnd() &&
            current().kind != TokenKind.COMMA &&
            current().kind != TokenKind.LBRACE &&
            current().kind != TokenKind.RBRACE &&
            !checkIdentifier("where")
        ) {
            when (current().kind) {
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                else -> advance()
            }
        }
    }

    private fun skipToNextParamOrEnd() {
        while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) {
            when (current().kind) {
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                else -> advance()
            }
        }
    }

    private fun skipBalanced(open: TokenKind, close: TokenKind) {
        if (current().kind != open) return
        advance()
        var depth = 1
        while (!isAtEnd() && depth > 0) {
            when (current().kind) {
                open -> { depth++; advance() }
                close -> { depth--; advance() }
                else -> advance()
            }
        }
    }

    private fun isDeclarationStart(): Boolean {
        val tok = current()
        if (tok.kind == TokenKind.AT) return true
        if (tok.kind != TokenKind.IDENTIFIER) return false
        return tok.text in DECL_START_KEYWORDS
    }

    private fun checkIdentifier(text: String): Boolean =
        current().kind == TokenKind.IDENTIFIER && current().text == text

    private fun current(): Token = tokens[idx]

    private fun peek(offset: Int): Token {
        val target = idx + offset
        return if (target < tokens.size) tokens[target] else tokens.last()
    }

    private fun advance() {
        if (idx < tokens.size - 1) idx++
    }

    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF

    private companion object {
        val VISIBILITY_MODIFIERS = setOf("public", "internal", "private", "protected")

        val TYPE_MODIFIERS = setOf(
            "public", "internal", "private", "protected",
            "sealed", "data", "enum", "value", "inline", "inner",
            "open", "abstract", "final", "expect", "actual",
            "annotation", "fun", "external", "companion", "override",
        )

        val PARAM_MODIFIERS = setOf(
            "public", "internal", "private", "protected",
            "override", "vararg", "crossinline", "noinline",
            "open", "final", "abstract", "actual",
        )

        val DECL_START_KEYWORDS = setOf(
            "class", "interface", "object", "fun", "val", "var",
            "init", "constructor", "typealias", "package", "import",
            "public", "internal", "private", "protected",
            "sealed", "data", "enum", "value", "inline", "inner",
            "open", "abstract", "final", "expect", "actual",
            "annotation", "external", "companion", "override", "suspend",
        )
    }
}
