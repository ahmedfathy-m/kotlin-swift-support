package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.SuspendFunctionDecl
import com.fathy.kotlinswiftsupport.model.SuspendFunctionOwner
import com.fathy.kotlinswiftsupport.model.SuspendOwnerKind
import com.fathy.kotlinswiftsupport.model.SuspendScanResult
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming

/**
 * Scans public Kotlin classes, objects, interfaces, enums, sealed hierarchies, value classes, and
 * top-level files for `suspend` functions eligible for cancellable Swift `async throws` bridging.
 */
internal class SuspendFunctionParser {

    fun parseSources(
        sources: List<ScannedSource>,
        exclude: Set<String> = emptySet(),
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        topLevelSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
    ): SuspendScanResult {
        val allOwners = mutableListOf<SuspendFunctionOwner>()
        val knownTypeFqNames = linkedSetOf<String>()
        val knownTypesBySimple = linkedMapOf<String, MutableList<String>>()
        val rawSupertypes = mutableListOf<RawSupertypeRecord>()

        for (source in sources) {
            val tokens = KotlinLexer(source.content).tokenize()
            val fileResult = SingleFileSuspendScanner(
                tokens = tokens,
                sourcePath = source.path,
                exclude = exclude,
                memberFunctionRenames = memberFunctionRenames,
                topLevelSuspendFunctionRenames = topLevelSuspendFunctionRenames,
            ).parseFile()
            allOwners += fileResult.owners
            for (fq in fileResult.declaredTypeFqNames) {
                if (knownTypeFqNames.add(fq)) {
                    val simple = fq.substringAfterLast('.')
                    knownTypesBySimple.getOrPut(simple) { mutableListOf() } += fq
                }
            }
            rawSupertypes += fileResult.supertypeRecords
        }

        val supertypeMap = linkedMapOf<String, List<String>>()
        for (record in rawSupertypes) {
            if (record.rawSupertypes.isEmpty()) continue
            val resolved = record.rawSupertypes.map { raw ->
                resolveTypeFqName(
                    raw = raw,
                    packageName = record.packageName,
                    enclosingNames = record.enclosingNames,
                    imports = record.imports,
                    wildcardImports = record.wildcardImports,
                    knownTypeFqNames = knownTypeFqNames,
                    knownTypesBySimple = knownTypesBySimple,
                )
            }
            supertypeMap[record.fqName] = resolved
        }

        return SuspendScanResult(
            owners = allOwners.sortedWith(compareBy<SuspendFunctionOwner> { it.kind == SuspendOwnerKind.TOP_LEVEL }.thenBy { it.fqName }),
            knownTypeFqNames = knownTypeFqNames,
            knownTypesBySimpleName = knownTypesBySimple,
            supertypeMap = supertypeMap,
        )
    }

    internal companion object {
        fun resolveTypeFqName(
            raw: String,
            packageName: String,
            enclosingNames: List<String>,
            imports: Map<String, String>,
            wildcardImports: List<String>,
            knownTypeFqNames: Set<String>,
            knownTypesBySimple: Map<String, List<String>>,
        ): String {
            if ('.' in raw && raw.first().isLowerCase()) return raw

            val firstSeg = raw.substringBefore('.')
            imports[firstSeg]?.let { imported ->
                return if ('.' in raw) "$imported.${raw.substringAfter('.')}" else imported
            }

            // Check enclosing scopes from innermost to outermost.
            for (depth in enclosingNames.size downTo 1) {
                val prefix = enclosingNames.take(depth).joinToString(".")
                val candidate = if (packageName.isEmpty()) "$prefix.$raw" else "$packageName.$prefix.$raw"
                if (candidate in knownTypeFqNames) return candidate
            }

            // Same package.
            if (packageName.isNotEmpty()) {
                val samePkg = "$packageName.$raw"
                if (samePkg in knownTypeFqNames) return samePkg
            } else if (raw in knownTypeFqNames) {
                return raw
            }

            // Wildcard imports (`import com.foo.*`).
            for (pkg in wildcardImports) {
                val candidate = "$pkg.$raw"
                if (candidate in knownTypeFqNames) return candidate
            }

            // Unambiguous simple name match.
            val simple = raw.substringAfterLast('.')
            val matches = knownTypesBySimple[simple].orEmpty()
            matches.singleOrNull()?.let { return it }
            matches.firstOrNull { it.startsWith("$packageName.") }?.let { return it }

            return if (packageName.isNotEmpty()) "$packageName.$raw" else raw
        }
    }
}

private data class RawSupertypeRecord(
    val fqName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val imports: Map<String, String>,
    val wildcardImports: List<String>,
    val rawSupertypes: List<String>,
)

private data class SingleFileSuspendResult(
    val owners: List<SuspendFunctionOwner>,
    val declaredTypeFqNames: List<String>,
    val supertypeRecords: List<RawSupertypeRecord>,
)

private class SingleFileSuspendScanner(
    private val tokens: List<Token>,
    private val sourcePath: String,
    private val exclude: Set<String>,
    private val memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    private val topLevelSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
) {
    private var idx = 0
    private var packageName = ""
    private val imports = linkedMapOf<String, String>()
    private val wildcardImports = mutableListOf<String>()

    private val owners = mutableListOf<SuspendFunctionOwner>()
    private val declaredTypeFqNames = mutableListOf<String>()
    private val supertypeRecords = mutableListOf<RawSupertypeRecord>()
    private val topLevelFunctions = mutableListOf<SuspendFunctionDecl>()
    private var hasOtherPublicTopLevel = false

    private val fileNameStem: String = sourcePath
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .removeSuffix(".kt")
    private val facadeClassName: String =
        if (fileNameStem.isEmpty()) "" else "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"

    fun parseFile(): SingleFileSuspendResult {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.AT &&
                peek(1).kind == TokenKind.IDENTIFIER &&
                peek(1).text == "file" &&
                peek(2).kind == TokenKind.COLON
            ) {
                skipSingleAnnotation()
                continue
            }
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevel()
            }
        }

        if (topLevelFunctions.isNotEmpty() && fileNameStem.isNotEmpty()) {
            val fqFacade = if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName"
            if (!isExcluded(fileNameStem, facadeClassName, fqFacade)) {
                owners += SuspendFunctionOwner(
                    simpleName = facadeClassName,
                    packageName = packageName,
                    enclosingNames = emptyList(),
                    kind = SuspendOwnerKind.TOP_LEVEL,
                    imports = imports.toMap(),
                    wildcardImports = wildcardImports.toList(),
                    fileNameStem = fileNameStem,
                    hasOtherPublicTopLevel = hasOtherPublicTopLevel,
                    functions = topLevelFunctions.toList(),
                )
            }
        }

        return SingleFileSuspendResult(
            owners = owners,
            declaredTypeFqNames = declaredTypeFqNames,
            supertypeRecords = supertypeRecords,
        )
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
        advance()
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
        if (parts.isEmpty()) return
        if (parts.last() == "*") {
            val pkg = parts.dropLast(1).joinToString(".")
            if (pkg.isNotEmpty()) wildcardImports += pkg
        } else {
            val fq = parts.joinToString(".")
            imports[alias ?: parts.last()] = fq
        }
    }

    private fun parseTopLevel() {
        skipAnnotations()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        val modifiers = readModifiers()
        when {
            checkIdentifier("class") -> parseTypeDecl(isInterface = false, isObject = false, modifiers = modifiers, enclosingNames = emptyList())
            checkIdentifier("interface") -> parseTypeDecl(isInterface = true, isObject = false, modifiers = modifiers, enclosingNames = emptyList())
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseTypeDecl(isInterface = false, isObject = true, modifiers = modifiers, enclosingNames = emptyList())
                }
            }
            checkIdentifier("fun") -> parseTopLevelFunction(modifiers)
            checkIdentifier("val") || checkIdentifier("var") -> {
                if (visibilityOf(modifiers) == Visibility.PUBLIC) {
                    hasOtherPublicTopLevel = true
                }
                skipNonTypeDeclaration()
            }
            checkIdentifier("typealias") -> skipNonTypeDeclaration()
            else -> {
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                else advance()
            }
        }
    }

    private fun parseTopLevelFunction(modifiers: Set<String>) {
        advance() // fun
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isSuspend = "suspend" in modifiers
        val isInline = "inline" in modifiers
        val isExpect = "expect" in modifiers
        val isOperatorOrInfix = "operator" in modifiers || "infix" in modifiers
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

        // Extension function (`fun Foo.bar(...)`)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            if (isPublic) hasOtherPublicTopLevel = true
            skipRestOfFunction()
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            if (isPublic) hasOtherPublicTopLevel = true
            skipRestOfFunction()
            return
        }

        val (params, hasVararg) = parseFunctionParams()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val isExprBodyWithoutReturnType = returnType == null && current().kind == TokenKind.EQUALS
        skipRestOfFunction()

        if (!isPublic) return
        if (!isSuspend) {
            hasOtherPublicTopLevel = true
            return
        }

        val fqFun = if (packageName.isEmpty()) funName else "$packageName.$funName"
        val excluded = isExcluded(funName, funName, fqFun)
        val hasUnsupportedTypes = hasVararg ||
            isExprBodyWithoutReturnType ||
            (returnType != null && containsUnsupportedType(returnType)) ||
            params.any { containsUnsupportedType(it.type) }

        if (isGenericFun || isInline || isExpect || isOperatorOrInfix || hasUnsupportedTypes || excluded) {
            hasOtherPublicTopLevel = true
            return
        }

        val customSwiftName = topLevelSuspendFunctionRenames[fileNameStem to funName]
        topLevelFunctions += SuspendFunctionDecl(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
            isOverride = false,
            swiftName = customSwiftName,
        )
    }

    private fun parseTypeDecl(
        isInterface: Boolean,
        isObject: Boolean,
        modifiers: Set<String>,
        enclosingNames: List<String>,
    ) {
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
            parseTypeParameterNames()
        } else {
            emptyList()
        }
        val ownerTypeParamSet = typeParameters.toSet()

        val relativeQualified = (enclosingNames + name).joinToString(".")
        val fqName = if (packageName.isEmpty()) relativeQualified else "$packageName.$relativeQualified"
        if (!isCompanion) {
            declaredTypeFqNames += fqName
        }

        if (!isInterface && !isObject) {
            skipPrimaryConstructor()
        }

        val rawSupertypes = if (current().kind == TokenKind.COLON) {
            advance()
            parseSupertypeNames()
        } else {
            emptyList()
        }
        if (!isCompanion && rawSupertypes.isNotEmpty()) {
            supertypeRecords += RawSupertypeRecord(
                fqName = fqName,
                packageName = packageName,
                enclosingNames = enclosingNames,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
                rawSupertypes = rawSupertypes,
            )
        }

        if (checkIdentifier("where")) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                advance()
            }
        }

        val visibility = visibilityOf(modifiers)
        val isEnum = "enum" in modifiers
        val isSealed = "sealed" in modifiers
        val isValue = "value" in modifiers || "inline" in modifiers
        val isAnnotation = "annotation" in modifiers
        val ownerExcluded = isExcluded(name, relativeQualified, fqName)
        val shouldSkipSelf = visibility != Visibility.PUBLIC || isCompanion || isAnnotation || ownerExcluded

        val ownerKind = when {
            isValue -> SuspendOwnerKind.VALUE_CLASS
            isEnum -> SuspendOwnerKind.ENUM
            isSealed -> SuspendOwnerKind.SEALED
            isInterface -> SuspendOwnerKind.INTERFACE
            else -> SuspendOwnerKind.CLASS_OR_OBJECT
        }

        val functions = mutableListOf<SuspendFunctionDecl>()
        if (current().kind == TokenKind.LBRACE) {
            if (isCompanion || isAnnotation || visibility != Visibility.PUBLIC) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance() // {
                if (isEnum) {
                    skipEnumEntries()
                }
                val nestedScope = enclosingNames + name
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    skipAnnotations()
                    if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                    val memberMods = readModifiers()
                    when {
                        checkIdentifier("class") -> parseTypeDecl(false, false, memberMods, nestedScope)
                        checkIdentifier("interface") -> parseTypeDecl(true, false, memberMods, nestedScope)
                        checkIdentifier("object") -> {
                            if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                                advance()
                                skipUntilBodyAndSkipBody()
                            } else {
                                parseTypeDecl(false, true, memberMods, nestedScope)
                            }
                        }
                        checkIdentifier("fun") -> {
                            parseMemberFunction(
                                ownerFqName = fqName,
                                modifiers = memberMods,
                                ownerTypeParams = ownerTypeParamSet,
                                functions = functions,
                            )
                        }
                        checkIdentifier("val") || checkIdentifier("var") ||
                            checkIdentifier("init") || checkIdentifier("constructor") || checkIdentifier("typealias") -> {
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
        }

        if (!shouldSkipSelf && functions.isNotEmpty()) {
            owners += SuspendFunctionOwner(
                simpleName = name,
                packageName = packageName,
                enclosingNames = enclosingNames,
                kind = ownerKind,
                isGeneric = typeParameters.isNotEmpty(),
                typeParameters = typeParameters,
                supertypeNames = rawSupertypes,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
                functions = functions,
            )
        }
    }

    private fun parseMemberFunction(
        ownerFqName: String,
        modifiers: Set<String>,
        ownerTypeParams: Set<String>,
        functions: MutableList<SuspendFunctionDecl>,
    ) {
        advance() // fun
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isSuspend = "suspend" in modifiers
        val isOverride = "override" in modifiers
        val isInline = "inline" in modifiers
        val isExpect = "expect" in modifiers
        val isOperatorOrInfix = "operator" in modifiers || "infix" in modifiers
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

        // Extension function (`fun Foo.bar(...)`)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipRestOfFunction()
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            skipRestOfFunction()
            return
        }

        val (params, hasVararg) = parseFunctionParams()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        val isExprBodyWithoutReturnType = returnType == null && current().kind == TokenKind.EQUALS
        skipRestOfFunction()

        if (!isPublic || !isSuspend || isGenericFun || isInline || isExpect || isOperatorOrInfix) return
        if (hasVararg || isExprBodyWithoutReturnType) return
        if (returnType != null && containsUnsupportedType(returnType)) return
        if (params.any { containsUnsupportedType(it.type) }) return
        if (params.any { KotlinObjCNaming.containsTypeParam(it.type, ownerTypeParams) }) return
        if (returnType != null && KotlinObjCNaming.containsTypeParam(returnType, ownerTypeParams)) return

        val customSwiftName = memberFunctionRenames[ownerFqName to funName]
        functions += SuspendFunctionDecl(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
            isOverride = isOverride,
            swiftName = customSwiftName,
        )
    }

    private fun containsUnsupportedType(typeRef: KotlinTypeRef): Boolean {
        if (typeRef.isStarProjection || typeRef.name == "Function") return true
        return typeRef.typeArguments.any { containsUnsupportedType(it) }
    }

    private fun skipEnumEntries() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE && current().kind != TokenKind.SEMICOLON) {
            skipAnnotations()
            if (isAtEnd() || current().kind == TokenKind.RBRACE || current().kind == TokenKind.SEMICOLON) break
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            advance() // entry name
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
    }

    private fun skipPrimaryConstructor() {
        val savedIdx = idx
        skipAnnotations()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) advance()
        if (checkIdentifier("constructor")) advance()
        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
        } else {
            idx = savedIdx
        }
    }

    private fun parseSupertypeNames(): List<String> {
        val names = mutableListOf<String>()
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE || current().kind == TokenKind.RBRACE || checkIdentifier("where")) break
            if (isDeclarationStart()) break
            skipAnnotations()
            val parts = mutableListOf<String>()
            while (current().kind == TokenKind.IDENTIFIER) {
                parts += current().text
                advance()
                if (current().kind == TokenKind.DOT) advance() else break
            }
            if (parts.isNotEmpty()) {
                names += parts.joinToString(".")
            }
            if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (checkIdentifier("by")) {
                advance()
                while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.LBRACE && !checkIdentifier("where")) {
                    when (current().kind) {
                        TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                        TokenKind.LT -> skipBalanced(TokenKind.LT, TokenKind.GT)
                        TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                        else -> advance()
                    }
                }
            }
            if (current().kind == TokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
        return names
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

    private fun parseFunctionParams(): Pair<List<SealedFunctionParam>, Boolean> {
        advance() // (
        val params = mutableListOf<SealedFunctionParam>()
        var hasVararg = false
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                if (current().text == "vararg") hasVararg = true
                advance()
            }
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val paramName = current().text
            advance()
            if (current().kind == TokenKind.COLON) {
                advance()
                val paramType = parseTypeRef()
                var defaultExpr: String? = null
                if (current().kind == TokenKind.EQUALS) {
                    advance()
                    defaultExpr = readDefaultValueExpression()
                }
                params += SealedFunctionParam(name = paramName, type = paramType, rawDefaultExpr = defaultExpr)
            }
            if (current().kind == TokenKind.COMMA) {
                advance()
            } else {
                while (!isAtEnd() && current().kind != TokenKind.COMMA && current().kind != TokenKind.RPAREN) {
                    when (current().kind) {
                        TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                        TokenKind.LBRACE -> skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        TokenKind.LBRACKET -> skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                        else -> advance()
                    }
                }
                if (current().kind == TokenKind.COMMA) advance()
            }
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params to hasVararg
    }

    private fun readDefaultValueExpression(): String {
        val parts = mutableListOf<String>()
        var paren = 0
        var bracket = 0
        var brace = 0
        while (!isAtEnd()) {
            val tok = current()
            if (paren == 0 && bracket == 0 && brace == 0 &&
                (tok.kind == TokenKind.COMMA || tok.kind == TokenKind.RPAREN)
            ) {
                break
            }
            when (tok.kind) {
                TokenKind.LPAREN -> paren++
                TokenKind.RPAREN -> paren--
                TokenKind.LBRACKET -> bracket++
                TokenKind.RBRACKET -> bracket--
                TokenKind.LBRACE -> brace++
                TokenKind.RBRACE -> brace--
                else -> {}
            }
            parts += tok.text
            advance()
        }
        return joinTokensForExpression(parts)
    }

    private fun joinTokensForExpression(tokens: List<String>): String = buildString {
        for ((i, tok) in tokens.withIndex()) {
            if (i > 0) {
                val prev = tokens[i - 1]
                val noSpaceBefore = tok in setOf(".", "(", ")", "[", "]", ",", "::", "?")
                val noSpaceAfter = prev in setOf(".", "(", "[", "::", "-", "!")
                if (!noSpaceBefore && !noSpaceAfter) append(' ')
            }
            append(tok)
        }
    }.trim()

    private fun parseTypeRef(): KotlinTypeRef {
        skipAnnotations()
        if (current().kind == TokenKind.STAR) {
            advance()
            return KotlinTypeRef(name = "*", isStarProjection = true)
        }
        if (checkIdentifier("in") || checkIdentifier("out")) advance()
        if (checkIdentifier("suspend")) advance()

        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            var isNullable = false
            if (current().kind == TokenKind.ARROW) {
                advance()
                parseTypeRef()
            } else if (current().kind == TokenKind.QUESTION) {
                isNullable = true
                advance()
            }
            return KotlinTypeRef(name = "Function", isNullable = isNullable)
        }

        val nameParts = mutableListOf<String>()
        while (current().kind == TokenKind.IDENTIFIER) {
            nameParts += current().text
            advance()
            if (current().kind == TokenKind.DOT) advance() else break
        }
        val baseName = nameParts.joinToString(".").ifEmpty { "Any" }

        val typeArgs = mutableListOf<KotlinTypeRef>()
        if (current().kind == TokenKind.LT) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.GT) {
                typeArgs += parseTypeRef()
                if (current().kind == TokenKind.COMMA) advance() else break
            }
            if (current().kind == TokenKind.GT) advance()
        }

        var isNullable = false
        while (current().kind == TokenKind.QUESTION) {
            isNullable = true
            advance()
        }

        // Receiver function type (`Foo.() -> Unit`)
        if (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.LPAREN) {
            advance()
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) {
                advance()
                parseTypeRef()
            }
            return KotlinTypeRef(name = "Function", isNullable = isNullable)
        }

        return KotlinTypeRef(name = baseName, typeArguments = typeArgs, isNullable = isNullable)
    }

    private fun skipRestOfFunction() {
        while (!isAtEnd()) {
            when (current().kind) {
                TokenKind.LBRACE -> {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                    return
                }
                TokenKind.EQUALS -> {
                    advance()
                    skipExpressionUntilDeclarationBoundary()
                    return
                }
                TokenKind.RBRACE -> return
                TokenKind.SEMICOLON -> {
                    advance()
                    return
                }
                else -> {
                    if (isDeclarationStart()) return
                    advance()
                }
            }
        }
    }

    private fun skipNonTypeDeclaration() {
        advance()
        while (!isAtEnd()) {
            when (current().kind) {
                TokenKind.LBRACE -> {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                    return
                }
                TokenKind.EQUALS -> {
                    advance()
                    skipExpressionUntilDeclarationBoundary()
                    return
                }
                TokenKind.LPAREN -> skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                TokenKind.RBRACE -> return
                TokenKind.SEMICOLON -> {
                    advance()
                    return
                }
                else -> {
                    if (isDeclarationStart()) return
                    advance()
                }
            }
        }
    }

    private fun skipExpressionUntilDeclarationBoundary() {
        var paren = 0
        var bracket = 0
        var brace = 0
        var lastLine = current().line
        while (!isAtEnd()) {
            val tok = current()
            if (paren == 0 && bracket == 0 && brace == 0) {
                if (tok.kind == TokenKind.RBRACE) return
                if (tok.kind == TokenKind.SEMICOLON) {
                    advance()
                    return
                }
                if (tok.line > lastLine && isDeclarationStart()) return
            }
            lastLine = tok.line
            when (tok.kind) {
                TokenKind.LPAREN -> paren++
                TokenKind.RPAREN -> if (paren > 0) paren--
                TokenKind.LBRACKET -> bracket++
                TokenKind.RBRACKET -> if (bracket > 0) bracket--
                TokenKind.LBRACE -> brace++
                TokenKind.RBRACE -> if (brace > 0) brace--
                else -> {}
            }
            advance()
        }
    }

    private fun skipUntilBodyAndSkipBody() {
        while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            else advance()
        }
        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
    }

    private fun skipAnnotations() {
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            skipSingleAnnotation()
        }
    }

    private fun skipSingleAnnotation() {
        advance() // @
        if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            advance()
            advance()
        }
        while (current().kind == TokenKind.IDENTIFIER) {
            advance()
            if (current().kind == TokenKind.DOT) advance() else break
        }
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
    }

    private fun readModifiers(): Set<String> {
        val mods = mutableSetOf<String>()
        while (!isAtEnd()) {
            skipAnnotations()
            if (current().kind == TokenKind.IDENTIFIER && current().text in MODIFIERS) {
                mods += current().text
                advance()
            } else {
                break
            }
        }
        return mods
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
        if (tok.kind != TokenKind.IDENTIFIER) return false
        return tok.text in DECLARATION_START_KEYWORDS
    }

    private fun skipBalanced(open: TokenKind, close: TokenKind) {
        if (current().kind != open) return
        var depth = 0
        while (!isAtEnd()) {
            when (current().kind) {
                open -> depth++
                close -> {
                    depth--
                    advance()
                    if (depth == 0) return
                    continue
                }
                else -> {}
            }
            advance()
        }
    }

    private fun isExcluded(simpleName: String, relativeQualified: String, fqName: String): Boolean =
        simpleName in exclude || relativeQualified in exclude || fqName in exclude

    private fun checkIdentifier(name: String): Boolean =
        current().kind == TokenKind.IDENTIFIER && current().text == name

    private fun current(): Token = tokens[idx]
    private fun peek(offset: Int): Token = tokens.getOrElse(idx + offset) { tokens.last() }
    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF
    private fun advance() {
        if (!isAtEnd()) idx++
    }

    private companion object {
        val VISIBILITY_MODIFIERS = setOf("public", "private", "internal", "protected")

        val PARAM_MODIFIERS = setOf("vararg", "noinline", "crossinline")

        val MODIFIERS = setOf(
            "public", "private", "internal", "protected",
            "sealed", "data", "value", "inline", "enum", "inner", "open", "abstract", "final",
            "annotation", "external", "companion", "override", "suspend",
            "operator", "infix", "tailrec", "const", "lateinit", "expect", "actual", "fun",
        ) - setOf("fun")

        val DECLARATION_START_KEYWORDS = setOf(
            "public", "private", "internal", "protected",
            "sealed", "data", "value", "inline", "enum", "inner", "open", "abstract", "final",
            "annotation", "companion", "override", "suspend", "operator", "infix", "tailrec",
            "const", "lateinit", "expect", "actual",
            "class", "interface", "object", "fun", "val", "var", "init", "constructor", "typealias",
        )
    }
}
