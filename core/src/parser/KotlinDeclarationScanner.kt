package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.Visibility

internal data class ScannedSource(
    val path: String,
    val content: String,
)

internal data class ScannedProperty(
    val name: String,
    val type: KotlinTypeRef?,
    val visibility: Visibility,
    val isOverride: Boolean,
    val isNullLiteral: Boolean = false,
    /** Declared with `var` (including `lateinit var`). */
    val isMutable: Boolean = false,
    val isLateinit: Boolean = false,
    /** Delegate expression head for `val x by lazy { ... }` (`"lazy"`), or null when not delegated. */
    val delegate: String? = null,
    /** `var` whose setter is `private` / `internal` / `protected` (read-only outside the type). */
    val hasRestrictedSetter: Boolean = false,
    /** Property declares a getter body (`get() = ...` or `get() { ... }`), e.g. an interface default property. */
    val hasDefaultGetter: Boolean = false,
    /** Property declares a setter body (`set(value) = ...` or `set(value) { ... }`), e.g. an interface default `var`. */
    val hasDefaultSetter: Boolean = false,
)

/** A member function header (body skipped). */
internal data class ScannedFunction(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the return type is omitted (`Unit` or an expression body). */
    val returnType: KotlinTypeRef?,
    val modifiers: Set<String>,
    val annotations: List<String>,
    val isGeneric: Boolean,
    val hasVararg: Boolean,
    /** Expression body (`= ...`) without an explicit return type: the type is inferred, not known. */
    val hasInferredReturnType: Boolean,
    val line: Int,
    /** Function declares a body (`{ ... }` or `= ...`), i.e. a default implementation on an interface. */
    val hasBody: Boolean = false,
) {
    val visibility: Visibility
        get() = when {
            "private" in modifiers -> Visibility.PRIVATE
            "internal" in modifiers -> Visibility.INTERNAL
            "protected" in modifiers -> Visibility.PROTECTED
            else -> Visibility.PUBLIC
        }
}

internal data class ScannedTypeDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val enclosingAreNonGenericClasses: List<Boolean>,
    val isInterface: Boolean,
    val isObject: Boolean,
    val modifiers: Set<String>,
    val annotations: List<String>,
    val typeParameters: List<String>,
    /** Upper bounds per declared type parameter (from inline `<T : Bound>` and `where T : Bound`). */
    val typeParameterBounds: Map<String, List<KotlinTypeRef>> = emptyMap(),
    val supertypeNames: List<String>,
    /** Parsed supertypes including generic type arguments (e.g. `BaseViewModel<State, Event, Effect>`). */
    val supertypes: List<KotlinTypeRef> = emptyList(),
    /** Supertypes written as constructor calls (`: Base()`), i.e. classes rather than interfaces. */
    val supertypesWithConstructorCall: Set<String> = emptySet(),
    val properties: List<ScannedProperty>,
    val hasNonPropertyIdParam: Boolean,
    val imports: Map<String, String>,
    val wildcardImports: Set<String> = emptySet(),
    val sourcePath: String,
    val line: Int,
    /** Member function headers declared in the body. */
    val functions: List<ScannedFunction> = emptyList(),
    /** Primary constructor parameters (with raw default expressions), or `null` without a primary constructor. */
    val primaryConstructorParams: List<SealedFunctionParam>? = null,
    val primaryConstructorVisibility: Visibility = Visibility.PUBLIC,
    val primaryConstructorHasVararg: Boolean = false,
    val hasSecondaryConstructors: Boolean = false,
    /** Raw argument tokens of each annotation written with parentheses (name as written → tokens joined by spaces). */
    val annotationArguments: Map<String, String> = emptyMap(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    val visibility: Visibility
        get() = when {
            "private" in modifiers -> Visibility.PRIVATE
            "internal" in modifiers -> Visibility.INTERNAL
            "protected" in modifiers -> Visibility.PROTECTED
            else -> Visibility.PUBLIC
        }

    val isSealed: Boolean get() = "sealed" in modifiers
    val isEnum: Boolean get() = "enum" in modifiers
    val isAnnotation: Boolean get() = "annotation" in modifiers
    val isCompanion: Boolean get() = "companion" in modifiers
    val isValueOrInline: Boolean get() = "value" in modifiers || "inline" in modifiers
    val isData: Boolean get() = "data" in modifiers
    val isOpenOrAbstract: Boolean get() = "open" in modifiers || "abstract" in modifiers
    val isNonGenericClass: Boolean
        get() = !isInterface && !isObject && !isEnum && !isAnnotation && typeParameters.isEmpty()
}

/**
 * Whether this declaration carries [annotationName] (a simple name matches any package, including an
 * aliased import; a fully-qualified name must match the import or the declaration's own package).
 */
internal fun ScannedTypeDecl.hasAnnotation(annotationName: String): Boolean {
    val isFqnConfig = '.' in annotationName
    val expectedSimple = annotationName.substringAfterLast('.')
    return annotations.any { raw ->
        if (raw == annotationName) return@any true
        val simple = raw.substringAfterLast('.')
        if (!isFqnConfig) {
            if (simple == expectedSimple) return@any true
            val resolved = imports[raw]
            resolved != null && resolved.substringAfterLast('.') == expectedSimple
        } else {
            val resolved = imports[raw]
            val targetPkg = annotationName.substringBeforeLast('.')
            resolved == annotationName ||
                (packageName.isNotEmpty() && "$packageName.$raw" == annotationName) ||
                (resolved == null && raw == expectedSimple && targetPkg in wildcardImports)
        }
    }
}

/**
 * Raw arguments of [annotationName] on this declaration (see [hasAnnotation] for name matching), e.g.
 * `codable = true` for `@SwiftStruct(codable = true)`; `null` when absent or written without parentheses.
 */
internal fun ScannedTypeDecl.annotationArgumentsOf(annotationName: String): String? =
    annotationArguments.entries.firstOrNull { (raw, _) -> copy(annotations = listOf(raw)).hasAnnotation(annotationName) }?.value

/**
 * Resolves a type name as written inside [owner]'s file (simple, nested, imported or fully-qualified)
 * to a scanned declaration.
 */
internal fun resolveScannedType(
    owner: ScannedTypeDecl,
    rawName: String,
    byFqName: Map<String, ScannedTypeDecl>,
    bySimpleName: Map<String, List<ScannedTypeDecl>>,
): ScannedTypeDecl? {
    byFqName[rawName]?.let { return it }
    owner.imports[rawName]?.let { importedFq -> byFqName[importedFq]?.let { return it } }
    val firstSegment = rawName.substringBefore('.')
    if (firstSegment != rawName) {
        owner.imports[firstSegment]?.let { importedPrefix ->
            val combined = "$importedPrefix.${rawName.substringAfter('.')}"
            byFqName[combined]?.let { return it }
        }
    }
    if (owner.packageName.isNotEmpty()) {
        byFqName["${owner.packageName}.$rawName"]?.let { return it }
    }
    val wildcardMatches = owner.wildcardImports.mapNotNull { pkg -> byFqName["$pkg.$rawName"] }
    if (wildcardMatches.size == 1) return wildcardMatches.single()
    val simple = rawName.substringAfterLast('.')
    val candidates = bySimpleName[simple].orEmpty()
    return candidates.singleOrNull()
        ?: candidates.firstOrNull { it.packageName == owner.packageName }
}

/**
 * Lightweight per-file declaration scanner shared by the `@Identifiable` and `@Immutable` validators:
 * records every class/interface/object with its annotations, modifiers, supertypes and properties.
 */
internal class KotlinDeclarationScanner(
    private val tokens: List<Token>,
    private val sourcePath: String,
) {
    private var idx = 0
    private var packageName = ""
    private val imports = mutableMapOf<String, String>()
    private val wildcardImports = mutableSetOf<String>()
    private val decls = mutableListOf<ScannedTypeDecl>()
    private var restrictedSetterSeen = false
    private var defaultGetterSeen = false
    private var defaultSetterSeen = false

    fun parseFile(): List<ScannedTypeDecl> {
        while (!isAtEnd()) {
            when {
                current().kind == TokenKind.AT && peek(1).kind == TokenKind.IDENTIFIER && peek(1).text == "file" && peek(2).kind == TokenKind.COLON -> {
                    readAnnotationName() // skip @file:...
                }
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevelOrMember(
                    enclosingNames = emptyList(),
                    enclosingAreNonGenericClasses = emptyList(),
                )
            }
        }
        return decls
    }

    private fun parsePackage() {
        val line = current().line
        advance()
        val parts = mutableListOf<String>()
        while (!isAtEnd() && current().line == line && current().kind != TokenKind.SEMICOLON) {
            if (current().kind == TokenKind.IDENTIFIER) parts += current().text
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
            when {
                checkIdentifier("as") -> {
                    advance()
                    if (current().kind == TokenKind.IDENTIFIER) {
                        alias = current().text
                        advance()
                    }
                }
                current().kind == TokenKind.STAR -> {
                    parts += "*"
                    advance()
                }
                current().kind == TokenKind.IDENTIFIER -> {
                    parts += current().text
                    advance()
                }
                else -> advance()
            }
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        if (parts.isNotEmpty() && parts.last() != "*") {
            val fq = parts.joinToString(".")
            val key = alias ?: parts.last()
            imports[key] = fq
        } else if (parts.size >= 2 && parts.last() == "*") {
            wildcardImports += parts.dropLast(1).joinToString(".")
        }
    }

    private fun parseTopLevelOrMember(
        enclosingNames: List<String>,
        enclosingAreNonGenericClasses: List<Boolean>,
    ) {
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return
        val (annotations, modifiers, startLine) = readAnnotationsAndModifiers()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        when {
            checkIdentifier("class") -> parseDecl(
                isInterface = false,
                isObject = false,
                annotations = annotations,
                modifiers = modifiers,
                startLine = startLine,
                enclosingNames = enclosingNames,
                enclosingAreNonGenericClasses = enclosingAreNonGenericClasses,
            )
            checkIdentifier("interface") -> parseDecl(
                isInterface = true,
                isObject = false,
                annotations = annotations,
                modifiers = modifiers,
                startLine = startLine,
                enclosingNames = enclosingNames,
                enclosingAreNonGenericClasses = enclosingAreNonGenericClasses,
            )
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseDecl(
                        isInterface = false,
                        isObject = true,
                        annotations = annotations,
                        modifiers = modifiers,
                        startLine = startLine,
                        enclosingNames = enclosingNames,
                        enclosingAreNonGenericClasses = enclosingAreNonGenericClasses,
                    )
                }
            }
            checkIdentifier("fun") || checkIdentifier("val") || checkIdentifier("var") ||
                checkIdentifier("init") || checkIdentifier("constructor") || checkIdentifier("typealias") -> {
                skipNonTypeDeclaration()
            }
            else -> {
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                else advance()
            }
        }
    }

    private fun parseDecl(
        isInterface: Boolean,
        isObject: Boolean,
        annotations: List<String>,
        modifiers: Set<String>,
        startLine: Int,
        enclosingNames: List<String>,
        enclosingAreNonGenericClasses: List<Boolean>,
    ) {
        val declLine = if (startLine > 0) startLine else current().line
        val annotationArguments = lastAnnotationArguments
        advance() // class / interface / object
        val isCompanion = "companion" in modifiers
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }

        val typeParamBounds = if (current().kind == TokenKind.LT) parseTypeParametersWithBounds() else linkedMapOf()
        val typeParameters = typeParamBounds.keys.toList()
        val properties = mutableListOf<ScannedProperty>()
        val functions = mutableListOf<ScannedFunction>()
        var hasNonPropertyIdParam = false
        var ctor: PrimaryConstructor? = null
        var hasSecondaryConstructors = false

        if (!isInterface && !isObject) {
            val result = parsePrimaryConstructorProps(properties)
            hasNonPropertyIdParam = result.first
            ctor = result.second
        }

        val supertypeNames = mutableListOf<String>()
        val supertypeRefs = mutableListOf<KotlinTypeRef>()
        val supertypesWithConstructorCall = mutableSetOf<String>()
        if (current().kind == TokenKind.COLON) {
            advance()
            parseSupertypeList(supertypeNames, supertypeRefs, supertypesWithConstructorCall)
        }

        if (checkIdentifier("where")) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
                    val paramName = current().text
                    advance()
                    advance() // :
                    parseTypeRef()?.let { bound ->
                        typeParamBounds.getOrPut(paramName) { mutableListOf() } += bound
                    }
                    if (current().kind == TokenKind.COMMA) advance()
                } else {
                    advance()
                }
            }
        }

        val selfIsNonGenericClass = !isInterface && !isObject && "enum" !in modifiers &&
            "annotation" !in modifiers && typeParameters.isEmpty()

        if (current().kind == TokenKind.LBRACE) {
            advance() // {
            if ("enum" in modifiers) {
                skipEnumEntriesUntilSemicolon()
            }
            val nestedNames = enclosingNames + name
            val nestedNonGenericFlags = enclosingAreNonGenericClasses + selfIsNonGenericClass
            while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                val (memberAnns, memberMods, memberLine) = readAnnotationsAndModifiers()
                if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                when {
                    checkIdentifier("class") -> parseDecl(
                        isInterface = false,
                        isObject = false,
                        annotations = memberAnns,
                        modifiers = memberMods,
                        startLine = memberLine,
                        enclosingNames = nestedNames,
                        enclosingAreNonGenericClasses = nestedNonGenericFlags,
                    )
                    checkIdentifier("interface") -> parseDecl(
                        isInterface = true,
                        isObject = false,
                        annotations = memberAnns,
                        modifiers = memberMods,
                        startLine = memberLine,
                        enclosingNames = nestedNames,
                        enclosingAreNonGenericClasses = nestedNonGenericFlags,
                    )
                    checkIdentifier("object") -> {
                        if ("companion" !in memberMods && (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE)) {
                            advance()
                            skipUntilBodyAndSkipBody()
                        } else {
                            parseDecl(
                                isInterface = false,
                                isObject = true,
                                annotations = memberAnns,
                                modifiers = memberMods,
                                startLine = memberLine,
                                enclosingNames = nestedNames,
                                enclosingAreNonGenericClasses = nestedNonGenericFlags,
                            )
                        }
                    }
                    checkIdentifier("val") || checkIdentifier("var") -> {
                        parseBodyProperty(memberMods, properties)
                    }
                    checkIdentifier("fun") -> {
                        val funStart = idx
                        advance() // fun
                        readFunctionHeader(memberAnns, memberMods, memberLine)?.let { functions += it }
                        // Skip exactly as before, from just after `fun`.
                        idx = funStart
                        skipNonTypeDeclaration()
                    }
                    checkIdentifier("constructor") -> {
                        hasSecondaryConstructors = true
                        skipNonTypeDeclaration()
                    }
                    checkIdentifier("init") || checkIdentifier("typealias") -> {
                        skipNonTypeDeclaration()
                    }
                    else -> {
                        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        else advance()
                    }
                }
            }
            if (current().kind == TokenKind.RBRACE) advance()
        }

        decls += ScannedTypeDecl(
            simpleName = name,
            packageName = packageName,
            enclosingNames = enclosingNames,
            enclosingAreNonGenericClasses = enclosingAreNonGenericClasses,
            isInterface = isInterface,
            isObject = isObject,
            modifiers = modifiers,
            annotations = annotations,
            typeParameters = typeParameters,
            typeParameterBounds = typeParamBounds.mapValues { it.value.toList() },
            supertypeNames = supertypeNames,
            supertypes = supertypeRefs,
            supertypesWithConstructorCall = supertypesWithConstructorCall,
            properties = properties,
            hasNonPropertyIdParam = hasNonPropertyIdParam,
            imports = imports.toMap(),
            wildcardImports = wildcardImports.toSet(),
            sourcePath = sourcePath,
            line = declLine,
            functions = functions,
            primaryConstructorParams = ctor?.params,
            primaryConstructorVisibility = ctor?.visibility ?: Visibility.PUBLIC,
            primaryConstructorHasVararg = ctor?.hasVararg ?: false,
            annotationArguments = annotationArguments,
            hasSecondaryConstructors = hasSecondaryConstructors,
        )
    }

    private data class PrimaryConstructor(
        val params: List<SealedFunctionParam>,
        val visibility: Visibility,
        val hasVararg: Boolean,
    )

    /** Reads `name(params): ReturnType` after `fun`; returns `null` for extension / unparseable functions. */
    private fun readFunctionHeader(annotations: List<String>, modifiers: Set<String>, line: Int): ScannedFunction? {
        val isGeneric = current().kind == TokenKind.LT
        if (isGeneric) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) return null
        val name = current().text
        val fnLine = if (line > 0) line else current().line
        advance()
        if (current().kind != TokenKind.LPAREN) return null
        val (params, hasVararg) = readParamList()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val hasBody = current().kind == TokenKind.LBRACE || current().kind == TokenKind.EQUALS
        return ScannedFunction(
            name = name,
            params = params,
            returnType = returnType,
            modifiers = modifiers,
            annotations = annotations,
            isGeneric = isGeneric,
            hasVararg = hasVararg,
            hasInferredReturnType = returnType == null && current().kind == TokenKind.EQUALS,
            line = fnLine,
            hasBody = hasBody,
        )
    }

    /** Reads `(name: Type = default, ...)` starting at `(`; untyped parameters are dropped. */
    private fun readParamList(): Pair<List<SealedFunctionParam>, Boolean> {
        advance() // (
        val params = mutableListOf<SealedFunctionParam>()
        var hasVararg = false
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotationsOnly()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                if (current().text == "vararg") hasVararg = true
                advance()
            }
            if (checkIdentifier("val") || checkIdentifier("var")) advance()
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val paramName = current().text
            advance()
            val type = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }
            val defaultExpr = if (current().kind == TokenKind.EQUALS) {
                advance()
                readDefaultValueExpression()
            } else {
                null
            }
            if (type != null) params += SealedFunctionParam(name = paramName, type = type, rawDefaultExpr = defaultExpr)
            if (current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) skipToNextParamOrEnd()
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params to hasVararg
    }

    private fun readDefaultValueExpression(): String {
        val parts = mutableListOf<String>()
        var depth = 0
        while (!isAtEnd()) {
            val tok = current()
            if (depth == 0 && (tok.kind == TokenKind.COMMA || tok.kind == TokenKind.RPAREN)) break
            when (tok.kind) {
                TokenKind.LPAREN, TokenKind.LBRACKET, TokenKind.LBRACE -> depth++
                TokenKind.RPAREN, TokenKind.RBRACKET, TokenKind.RBRACE -> depth--
                else -> {}
            }
            parts += tok.text
            advance()
        }
        return buildString {
            for ((i, tok) in parts.withIndex()) {
                if (i > 0) {
                    val prev = parts[i - 1]
                    val noSpaceBefore = tok in setOf(".", "(", ")", "[", "]", ",", ":", "?")
                    val noSpaceAfter = prev in setOf(".", "(", "[", ":", "-", "!")
                    if (!noSpaceBefore && !noSpaceAfter) append(' ')
                }
                append(tok)
            }
        }.trim()
    }

    private fun skipEnumEntriesUntilSemicolon() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            when (current().kind) {
                TokenKind.SEMICOLON -> { advance(); return }
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                else -> advance()
            }
        }
    }

    private fun parsePrimaryConstructorProps(properties: MutableList<ScannedProperty>): Pair<Boolean, PrimaryConstructor?> {
        val savedIdx = idx
        skipAnnotationsOnly()
        val ctorMods = mutableSetOf<String>()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) {
            ctorMods += current().text
            advance()
        }
        if (checkIdentifier("constructor")) advance()
        if (current().kind != TokenKind.LPAREN) {
            idx = savedIdx
            return false to null
        }

        var hasNonPropertyIdParam = false
        val ctorParams = mutableListOf<SealedFunctionParam>()
        var hasVararg = false
        advance() // (
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotationsOnly()
            val mods = mutableSetOf<String>()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                if (current().text == "vararg") hasVararg = true
                mods += current().text
                advance()
            }
            val isMutableProp = checkIdentifier("var")
            val isProp = if (checkIdentifier("val") || checkIdentifier("var")) {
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
            val defaultExpr = if (current().kind == TokenKind.EQUALS) {
                advance()
                readDefaultValueExpression()
            } else {
                null
            }
            if (current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) skipToNextParamOrEnd()
            if (typeRef != null) ctorParams += SealedFunctionParam(name = propName, type = typeRef, rawDefaultExpr = defaultExpr)
            if (isProp) {
                properties += ScannedProperty(
                    name = propName,
                    type = typeRef,
                    visibility = visibilityOf(mods),
                    isOverride = "override" in mods,
                    isMutable = isMutableProp,
                )
            } else if (propName == "id") {
                hasNonPropertyIdParam = true
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return hasNonPropertyIdParam to PrimaryConstructor(ctorParams, visibilityOf(ctorMods), hasVararg)
    }

    private fun parseBodyProperty(
        modifiers: Set<String>,
        properties: MutableList<ScannedProperty>,
    ) {
        val isMutable = checkIdentifier("var")
        advance() // val / var
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        // Skip extension properties (`val Foo.id: Long`).
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipRestOfProperty()
            return
        }
        val propName = current().text
        advance()
        var typeRef = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val delegate = if (checkIdentifier("by")) {
            peek(1).takeIf { it.kind == TokenKind.IDENTIFIER }?.text ?: "?"
        } else {
            null
        }
        var isNullLiteral = false
        if (typeRef == null && current().kind == TokenKind.EQUALS) {
            val inferred = inferSimpleLiteralTypeAfterEquals()
            if (inferred == InferredLiteral.NULL) {
                isNullLiteral = true
            } else if (inferred is InferredLiteral.Type) {
                typeRef = inferred.typeRef
            }
        }
        restrictedSetterSeen = false
        defaultGetterSeen = false
        defaultSetterSeen = false
        skipRestOfProperty()

        properties += ScannedProperty(
            name = propName,
            type = typeRef,
            visibility = visibilityOf(modifiers),
            isOverride = "override" in modifiers,
            isNullLiteral = isNullLiteral,
            isMutable = isMutable,
            isLateinit = "lateinit" in modifiers,
            delegate = delegate,
            hasRestrictedSetter = restrictedSetterSeen,
            hasDefaultGetter = defaultGetterSeen,
            hasDefaultSetter = defaultSetterSeen,
        )
    }

    private sealed interface InferredLiteral {
        data object Unknown : InferredLiteral
        data object NULL : InferredLiteral
        data class Type(val typeRef: KotlinTypeRef) : InferredLiteral
    }

    private fun inferSimpleLiteralTypeAfterEquals(): InferredLiteral {
        // Look ahead past `=` without consuming tokens (skipRestOfProperty will advance past them).
        var offset = 1
        var hasUnarySign = false
        if (peek(offset).kind == TokenKind.SYMBOL && (peek(offset).text == "-" || peek(offset).text == "+")) {
            hasUnarySign = true
            offset++
        }
        val tok = peek(offset)
        val after = peek(offset + 1)
        // Only infer if the expression is a single standalone literal (not `1 + foo` or `"a".length`).
        val endsExpr = after.kind == TokenKind.EOF ||
            after.kind == TokenKind.RBRACE ||
            after.kind == TokenKind.SEMICOLON ||
            after.line > tok.line
        if (!endsExpr) return InferredLiteral.Unknown

        return when (tok.kind) {
            TokenKind.STRING -> if (!hasUnarySign) InferredLiteral.Type(KotlinTypeRef("String")) else InferredLiteral.Unknown
            TokenKind.IDENTIFIER -> when {
                !hasUnarySign && (tok.text == "true" || tok.text == "false") -> InferredLiteral.Type(KotlinTypeRef("Boolean"))
                !hasUnarySign && tok.text == "null" -> InferredLiteral.NULL
                else -> InferredLiteral.Unknown
            }
            TokenKind.LITERAL -> inferNumericOrCharLiteral(tok.text, hasUnarySign)
            else -> InferredLiteral.Unknown
        }
    }

    private fun inferNumericOrCharLiteral(raw: String, hasUnarySign: Boolean): InferredLiteral {
        if (raw.startsWith("'") && raw.endsWith("'") && !hasUnarySign) {
            return InferredLiteral.Type(KotlinTypeRef("Char"))
        }
        val lower = raw.lowercase()
        return when {
            lower.endsWith("ul") || lower.endsWith("lu") -> InferredLiteral.Type(KotlinTypeRef("ULong"))
            lower.endsWith("u") -> InferredLiteral.Type(KotlinTypeRef("UInt"))
            lower.endsWith("l") -> InferredLiteral.Type(KotlinTypeRef("Long"))
            lower.endsWith("f") -> InferredLiteral.Type(KotlinTypeRef("Float"))
            '.' in lower || 'e' in lower -> InferredLiteral.Type(KotlinTypeRef("Double"))
            else -> InferredLiteral.Type(KotlinTypeRef("Int"))
        }
    }

    private data class HeaderResult(
        val annotations: List<String>,
        val modifiers: Set<String>,
        val startLine: Int,
    )

    /** Annotation arguments of the most recent [readAnnotationsAndModifiers] header. */
    private var lastAnnotationArguments: Map<String, String> = emptyMap()
    private var currentAnnotationArguments: String? = null

    private fun readAnnotationsAndModifiers(): HeaderResult {
        val annotationArguments = mutableMapOf<String, String>()
        val annotations = mutableListOf<String>()
        val modifiers = mutableSetOf<String>()
        var startLine = -1
        while (!isAtEnd()) {
            if (current().kind == TokenKind.AT) {
                val annLine = current().line
                currentAnnotationArguments = null
                val name = readAnnotationName()
                if (name != null) {
                    if (startLine == -1) startLine = annLine
                    annotations += name
                    currentAnnotationArguments?.let { annotationArguments[name] = it }
                }
            } else if (current().kind == TokenKind.IDENTIFIER && current().text in ALL_MODIFIERS) {
                if (current().text == "fun" && peek(1).text != "interface") break
                if (startLine == -1) startLine = current().line
                modifiers += current().text
                advance()
            } else {
                break
            }
        }
        lastAnnotationArguments = annotationArguments
        return HeaderResult(annotations, modifiers, startLine)
    }

    private fun readAnnotationName(): String? {
        if (current().kind != TokenKind.AT) return null
        advance() // @
        var useSiteTarget: String? = null
        if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            useSiteTarget = current().text
            advance() // target
            advance() // :
        }
        if (current().kind == TokenKind.LBRACKET) {
            skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
            return null
        }
        val parts = mutableListOf<String>()
        if (current().kind == TokenKind.IDENTIFIER) {
            parts += current().text
            advance()
            while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
                advance()
                parts += current().text
                advance()
            }
        }
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind == TokenKind.LPAREN) {
            val start = idx
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            currentAnnotationArguments = tokens.subList(start + 1, (idx - 1).coerceAtLeast(start + 1))
                .joinToString(" ") { it.text }
        }
        if (useSiteTarget == "file") return null
        return parts.joinToString(".").ifEmpty { null }
    }

    private fun skipAnnotationsOnly() {
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            readAnnotationName()
        }
    }

    private fun parseTypeParametersWithBounds(): LinkedHashMap<String, MutableList<KotlinTypeRef>> {
        advance() // <
        val bounds = linkedMapOf<String, MutableList<KotlinTypeRef>>()
        while (!isAtEnd() && current().kind != TokenKind.GT) {
            skipAnnotationsOnly()
            while (current().kind == TokenKind.IDENTIFIER && current().text in setOf("in", "out", "reified")) {
                advance()
            }
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val paramName = current().text
            advance()
            val paramBounds = bounds.getOrPut(paramName) { mutableListOf() }
            if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()?.let { paramBounds += it }
            }
            if (current().kind == TokenKind.COMMA) advance() else break
        }
        if (current().kind == TokenKind.GT) advance()
        return bounds
    }

    private fun parseTypeParameterNames(): List<String> {
        advance() // <
        val names = mutableListOf<String>()
        var depth = 1
        var expectName = true
        while (!isAtEnd() && depth > 0) {
            when (current().kind) {
                TokenKind.LT -> { depth++; advance() }
                TokenKind.GT -> { depth--; advance() }
                TokenKind.COMMA -> {
                    if (depth == 1) expectName = true
                    advance()
                }
                TokenKind.COLON -> {
                    if (depth == 1) expectName = false
                    advance()
                }
                TokenKind.IDENTIFIER -> {
                    if (depth == 1 && expectName && current().text !in setOf("in", "out", "reified")) {
                        names += current().text
                        expectName = false
                    }
                    advance()
                }
                else -> advance()
            }
        }
        return names
    }

    private fun parseSupertypeList(
        out: MutableList<String>,
        outRefs: MutableList<KotlinTypeRef>,
        constructorCalls: MutableSet<String>,
    ) {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE || current().kind == TokenKind.RBRACE || checkIdentifier("where")) break
            skipAnnotationsOnly()
            val ref = parseTypeRef() ?: break
            out += ref.name
            outRefs += ref
            if (current().kind == TokenKind.LPAREN) {
                constructorCalls += ref.name
                skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            }
            if (checkIdentifier("by")) {
                advance()
                while (!isAtEnd() && current().kind != TokenKind.COMMA &&
                    current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE && !checkIdentifier("where")
                ) {
                    if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                    else advance()
                }
            }
            if (current().kind == TokenKind.COMMA) advance() else break
        }
    }

    private fun parseTypeRef(): KotlinTypeRef? {
        skipAnnotationsOnly()
        if (current().kind == TokenKind.STAR) {
            advance()
            return KotlinTypeRef("*", isStarProjection = true)
        }
        if (current().kind == TokenKind.IDENTIFIER && (current().text == "out" || current().text == "in")) advance()
        val isSuspendFn = if (checkIdentifier("suspend")) { advance(); true } else false
        if (current().kind == TokenKind.LPAREN) {
            return parseFunctionOrParenthesizedTypeRef(isSuspendFn)
        }
        if (current().kind != TokenKind.IDENTIFIER) return null

        val parts = mutableListOf(current().text)
        advance()
        while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
            advance()
            parts += current().text
            advance()
        }
        val args = if (current().kind == TokenKind.LT) {
            advance()
            val list = mutableListOf<KotlinTypeRef>()
            while (!isAtEnd() && current().kind != TokenKind.GT) {
                val arg = parseTypeRef()
                if (arg != null) list += arg else advance()
                if (current().kind == TokenKind.COMMA) advance()
            }
            if (current().kind == TokenKind.GT) advance()
            list
        } else {
            emptyList()
        }

        val nullable = if (current().kind == TokenKind.QUESTION) { advance(); true } else false
        if (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.LPAREN) {
            advance()
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) { advance(); parseTypeRef() }
            return KotlinTypeRef("Function", isNullable = nullable)
        }
        return KotlinTypeRef(parts.joinToString("."), args, nullable)
    }

    private fun parseFunctionOrParenthesizedTypeRef(isSuspendFn: Boolean): KotlinTypeRef {
        advance() // (
        val paramTypes = mutableListOf<KotlinTypeRef>()
        var allParsed = true
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotationsOnly()
            // Optional parameter name in function type: `(state: State) -> Boolean`.
            if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
                advance()
                advance()
            }
            val paramType = parseTypeRef()
            if (paramType != null) {
                paramTypes += paramType
            } else {
                allParsed = false
                skipToNextParamOrEnd()
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()

        if (current().kind == TokenKind.ARROW) {
            advance() // ->
            val returnType = parseTypeRef()
            if (!isSuspendFn && allParsed && returnType != null) {
                return KotlinTypeRef("Function", typeArguments = paramTypes + returnType, isNullable = false)
            }
            return KotlinTypeRef("Function", isNullable = false)
        }

        val nullable = if (current().kind == TokenKind.QUESTION) { advance(); true } else false
        if (paramTypes.size == 1 && paramTypes[0].isTypedFunctionType && !isSuspendFn) {
            return paramTypes[0].copy(isNullable = paramTypes[0].isNullable || nullable)
        }
        if (paramTypes.size == 1 && !paramTypes[0].isFunctionType) {
            return paramTypes[0].copy(isNullable = paramTypes[0].isNullable || nullable)
        }
        return KotlinTypeRef("Function", isNullable = nullable)
    }

    private fun skipRestOfProperty() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipExprUntilNextDecl()
                continue
            }
            if (current().kind == TokenKind.LBRACE) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                return
            }
            if (current().kind == TokenKind.IDENTIFIER &&
                current().text in setOf("private", "internal", "protected") &&
                peek(1).kind == TokenKind.IDENTIFIER && peek(1).text == "set"
            ) {
                restrictedSetterSeen = true
                advance()
                advance()
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) { advance(); skipExprUntilNextDecl() }
                else if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                continue
            }
            if ((checkIdentifier("get") || checkIdentifier("set")) &&
                (peek(1).kind == TokenKind.LPAREN || peek(1).kind == TokenKind.SEMICOLON || peek(1).line > current().line)
            ) {
                val isGetter = checkIdentifier("get")
                advance()
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.COLON) {
                    advance()
                    parseTypeRef()
                }
                if (current().kind == TokenKind.EQUALS) {
                    if (isGetter) defaultGetterSeen = true else defaultSetterSeen = true
                    advance()
                    skipExprUntilNextDecl()
                } else if (current().kind == TokenKind.LBRACE) {
                    if (isGetter) defaultGetterSeen = true else defaultSetterSeen = true
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                }
                continue
            }
            if (isDeclarationStart()) return
            advance()
        }
    }

    private fun skipRestOfFunction() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            when (current().kind) {
                TokenKind.LBRACE -> { skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE); return }
                TokenKind.EQUALS -> { advance(); skipExprUntilNextDecl(); return }
                TokenKind.LPAREN -> { skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN); line = tokens[idx - 1].line }
                else -> {
                    if (current().line > line && (
                    isDeclarationStart() ||
                        ((checkIdentifier("get") || checkIdentifier("set")) && peek(1).kind == TokenKind.LPAREN)
                    )
            ) {
                return
            }
                    line = current().line
                    advance()
                }
            }
        }
    }

    private fun skipExprUntilNextDecl() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.SEMICOLON) { advance(); return }
            if (current().line > line && (
                    isDeclarationStart() ||
                        ((checkIdentifier("get") || checkIdentifier("set")) && peek(1).kind == TokenKind.LPAREN)
                    )
            ) {
                return
            }
            when (current().kind) {
                TokenKind.LBRACE -> { skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE); line = tokens[idx - 1].line }
                TokenKind.LPAREN -> { skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN); line = tokens[idx - 1].line }
                TokenKind.LBRACKET -> { skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET); line = tokens[idx - 1].line }
                else -> { line = current().line; advance() }
            }
        }
    }

    private fun skipNonTypeDeclaration() {
        val kw = current().text
        advance()
        when (kw) {
            "init" -> if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            "constructor" -> {
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.COLON) {
                    advance()
                    if (current().kind == TokenKind.IDENTIFIER) advance()
                    if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                }
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            }
            "fun" -> skipRestOfFunction()
            else -> skipRestOfProperty()
        }
    }

    private fun skipUntilBodyAndSkipBody() {
        while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            else advance()
        }
        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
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

    private fun visibilityOf(modifiers: Set<String>): Visibility = when {
        "private" in modifiers -> Visibility.PRIVATE
        "internal" in modifiers -> Visibility.INTERNAL
        "protected" in modifiers -> Visibility.PROTECTED
        else -> Visibility.PUBLIC
    }

    private fun isDeclarationStart(): Boolean {
        val tok = current()
        if (tok.kind == TokenKind.AT) return true
        return tok.kind == TokenKind.IDENTIFIER && tok.text in DECL_START_KEYWORDS
    }

    private fun checkIdentifier(text: String): Boolean =
        current().kind == TokenKind.IDENTIFIER && current().text == text

    private fun current(): Token = tokens[idx]
    private fun peek(offset: Int): Token = tokens.getOrElse(idx + offset) { tokens.last() }
    private fun advance() { if (idx < tokens.size - 1) idx++ }
    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF

    private companion object {
        val VISIBILITY_MODIFIERS = setOf("public", "internal", "private", "protected")
        val ALL_MODIFIERS = setOf(
            "public", "internal", "private", "protected",
            "sealed", "data", "enum", "value", "inline", "inner",
            "open", "abstract", "final", "expect", "actual",
            "annotation", "fun", "external", "companion", "override",
            "suspend", "operator", "infix", "tailrec", "const", "lateinit",
        )
        val PARAM_MODIFIERS = setOf(
            "public", "internal", "private", "protected",
            "override", "vararg", "crossinline", "noinline",
            "open", "final", "abstract", "actual",
        )
        val DECL_START_KEYWORDS = ALL_MODIFIERS + setOf(
            "class", "interface", "object", "val", "var",
            "init", "constructor", "typealias", "package", "import",
        )
    }
}
