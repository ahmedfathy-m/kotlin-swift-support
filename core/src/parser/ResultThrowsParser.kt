package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.EitherTypeSpec
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.ResultPropertyDecl
import com.fathy.kotlinswiftsupport.model.ResultThrowsFunctionDecl
import com.fathy.kotlinswiftsupport.model.ResultThrowsKind
import com.fathy.kotlinswiftsupport.model.ResultThrowsOwner
import com.fathy.kotlinswiftsupport.model.ResultThrowsScanResult
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SuspendOwnerKind
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming

/**
 * Scans public Kotlin declarations for non-`suspend` functions and properties eligible for
 * `kotlin.Result<T>`, `Either<E, T>`, and `@Throws` bridging (`KotlinResultsAndThrows.swift` +
 * `KotlinSwiftResultBridge.kt`).
 *
 * (`suspend` functions returning `Result<T>` or `Either<E, T>` are handled directly by
 * `SuspendFunctionGenerator` using the shared helpers in this class.)
 */
internal class ResultThrowsParser {

    fun parseSources(
        sources: List<ScannedSource>,
        eitherTypeNames: Set<String> = setOf("Either"),
        exclude: Set<String> = emptySet(),
        memberPropertyRenames: Map<Pair<String, String>, String> = emptyMap(),
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        topLevelResultThrowsRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
    ): ResultThrowsScanResult {
        val allOwners = mutableListOf<ResultThrowsOwner>()
        val knownTypeFqNames = linkedSetOf<String>()
        val knownTypesBySimple = linkedMapOf<String, MutableList<String>>()
        val rawSupertypes = mutableListOf<RtSupertypeRecord>()

        for (source in sources) {
            val tokens = KotlinLexer(source.content).tokenize()
            val fileResult = SingleFileResultThrowsScanner(
                tokens = tokens,
                sourcePath = source.path,
                eitherTypeNames = eitherTypeNames,
                exclude = exclude,
                memberPropertyRenames = memberPropertyRenames,
                memberFunctionRenames = memberFunctionRenames,
                topLevelResultThrowsRenames = topLevelResultThrowsRenames,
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
                SuspendFunctionParser.resolveTypeFqName(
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

        return ResultThrowsScanResult(
            owners = allOwners.sortedWith(compareBy<ResultThrowsOwner> { it.kind == SuspendOwnerKind.TOP_LEVEL }.thenBy { it.fqName }),
            knownTypeFqNames = knownTypeFqNames,
            knownTypesBySimpleName = knownTypesBySimple,
            supertypeMap = supertypeMap,
        )
    }

    internal companion object {
        fun isKotlinResultType(typeRef: KotlinTypeRef): Boolean {
            if (typeRef.isNullable || typeRef.isStarProjection) return false
            if (typeRef.typeArguments.size != 1) return false
            if (typeRef.typeArguments[0].isStarProjection) return false
            return typeRef.name == "Result" || typeRef.name == "kotlin.Result"
        }

        fun isConfiguredEitherType(typeRef: KotlinTypeRef, eitherTypeNames: Set<String>): Boolean {
            if (eitherTypeNames.isEmpty() || typeRef.isNullable || typeRef.isStarProjection) return false
            if (typeRef.typeArguments.size != 2) return false
            if (typeRef.typeArguments.any { it.isStarProjection }) return false
            val simple = typeRef.name.substringAfterLast('.')
            return typeRef.name in eitherTypeNames || simple in eitherTypeNames
        }

        /**
         * Builds the lookup map for all configured `Either<L, R>` types, auto-detecting left/right
         * subtype and property names from scanned 2-type-parameter sealed hierarchies (falling back
         * to Arrow's `arrow.core.Either.Left`/`Right` with `.value` for external types).
         */
        fun buildEitherTypeMap(
            hierarchies: List<SealedHierarchy>,
            configuredEitherTypes: Set<String>,
        ): Map<String, EitherTypeSpec> {
            val map = linkedMapOf<String, EitherTypeSpec>()

            // 1. Auto-detect scanned sealed hierarchies matching `configuredEitherTypes`.
            for (h in hierarchies) {
                if (h.typeParameters.size != 2) continue
                val matches = h.fqName in configuredEitherTypes ||
                    h.relativeQualifiedName in configuredEitherTypes ||
                    h.simpleName in configuredEitherTypes
                if (!matches) continue

                val leftParam = h.typeParameters[0].name
                val rightParam = h.typeParameters[1].name
                var leftSubFq: String? = null
                var leftProp: String? = null
                var rightSubFq: String? = null
                var rightProp: String? = null

                for (sub in h.subtypes) {
                    if (sub.properties.size != 1) continue
                    val prop = sub.properties.single()
                    val subParamToParent = sub.typeParameters.mapIndexedNotNull { i, tp ->
                        val superArg = sub.supertypeTypeArguments.indexOfFirst { it.name == tp.name }
                        if (superArg >= 0 && superArg < h.typeParameters.size) {
                            tp.name to h.typeParameters[superArg].name
                        } else {
                            null
                        }
                    }.toMap()
                    val mappedPropType = subParamToParent[prop.type.name] ?: prop.type.name
                    if (mappedPropType == leftParam && leftSubFq == null) {
                        leftSubFq = sub.fqName
                        leftProp = prop.name
                    } else if (mappedPropType == rightParam && rightSubFq == null) {
                        rightSubFq = sub.fqName
                        rightProp = prop.name
                    }
                }

                if (leftSubFq != null && leftProp != null && rightSubFq != null && rightProp != null) {
                    val spec = EitherTypeSpec(
                        fqName = h.fqName,
                        simpleName = h.simpleName,
                        leftSubtypeFqName = leftSubFq,
                        leftPropertyName = leftProp,
                        rightSubtypeFqName = rightSubFq,
                        rightPropertyName = rightProp,
                    )
                    map[h.fqName] = spec
                    map[h.relativeQualifiedName] = spec
                    map.putIfAbsent(h.simpleName, spec)
                }
            }

            // 2. External Arrow `Either` fallback (if not already satisfied by a scanned `Either`).
            for (entry in configuredEitherTypes) {
                val simple = entry.substringAfterLast('.')
                if (entry !in map && simple !in map) {
                    val fq = if ('.' in entry) entry else if (simple == "Either") "arrow.core.Either" else entry
                    val spec = EitherTypeSpec(
                        fqName = fq,
                        simpleName = simple,
                        leftSubtypeFqName = "$fq.Left",
                        leftPropertyName = "value",
                        rightSubtypeFqName = "$fq.Right",
                        rightPropertyName = "value",
                    )
                    map[fq] = spec
                    map[entry] = spec
                    map.putIfAbsent(simple, spec)
                }
            }

            return map
        }
    }
}

private data class RtSupertypeRecord(
    val fqName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val imports: Map<String, String>,
    val wildcardImports: List<String>,
    val rawSupertypes: List<String>,
)

private data class SingleFileResultThrowsResult(
    val owners: List<ResultThrowsOwner>,
    val declaredTypeFqNames: List<String>,
    val supertypeRecords: List<RtSupertypeRecord>,
)

private class SingleFileResultThrowsScanner(
    private val tokens: List<Token>,
    private val sourcePath: String,
    private val eitherTypeNames: Set<String>,
    private val exclude: Set<String>,
    private val memberPropertyRenames: Map<Pair<String, String>, String>,
    private val memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    private val topLevelResultThrowsRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
) {
    private var idx = 0
    private var packageName = ""
    private val imports = linkedMapOf<String, String>()
    private val wildcardImports = mutableListOf<String>()

    private val owners = mutableListOf<ResultThrowsOwner>()
    private val declaredTypeFqNames = mutableListOf<String>()
    private val supertypeRecords = mutableListOf<RtSupertypeRecord>()
    private val topLevelFunctions = mutableListOf<ResultThrowsFunctionDecl>()
    private val topLevelProperties = mutableListOf<ResultPropertyDecl>()
    private var hasOtherPublicTopLevel = false

    private val fileNameStem: String = sourcePath
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .removeSuffix(".kt")
    private val facadeClassName: String =
        if (fileNameStem.isEmpty()) "" else "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"

    fun parseFile(): SingleFileResultThrowsResult {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.AT &&
                peek(1).kind == TokenKind.IDENTIFIER &&
                peek(1).text == "file" &&
                peek(2).kind == TokenKind.COLON
            ) {
                readSingleAnnotation()
                continue
            }
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevel()
            }
        }

        if ((topLevelFunctions.isNotEmpty() || topLevelProperties.isNotEmpty()) && fileNameStem.isNotEmpty()) {
            val fqFacade = if (packageName.isEmpty()) facadeClassName else "$packageName.$facadeClassName"
            if (!isExcluded(fileNameStem, facadeClassName, fqFacade)) {
                owners += ResultThrowsOwner(
                    simpleName = facadeClassName,
                    packageName = packageName,
                    enclosingNames = emptyList(),
                    kind = SuspendOwnerKind.TOP_LEVEL,
                    imports = imports.toMap(),
                    wildcardImports = wildcardImports.toList(),
                    fileNameStem = fileNameStem,
                    hasOtherPublicTopLevel = hasOtherPublicTopLevel,
                    functions = topLevelFunctions.toList(),
                    properties = topLevelProperties.toList(),
                )
            }
        }

        return SingleFileResultThrowsResult(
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
            imports[alias ?: parts.last()] = parts.joinToString(".")
        }
    }

    private fun parseTopLevel() {
        val (throwsTypes, modifiers) = readAnnotationsAndModifiers()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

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
            checkIdentifier("fun") -> parseTopLevelFunction(modifiers, throwsTypes)
            checkIdentifier("val") || checkIdentifier("var") -> parseTopLevelProperty(modifiers)
            checkIdentifier("typealias") -> skipNonTypeDeclaration()
            else -> {
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                else advance()
            }
        }
    }

    private fun parseTopLevelProperty(modifiers: Set<String>) {
        val isVar = checkIdentifier("var")
        advance() // val / var
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            if (isPublic) hasOtherPublicTopLevel = true
            skipNonTypeDeclaration()
            return
        }
        val propName = current().text
        advance()
        val propType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        skipRestOfDeclaration()

        if (!isPublic) return
        val fqProp = if (packageName.isEmpty()) propName else "$packageName.$propName"
        if (!isVar && propType != null && ResultThrowsParser.isKotlinResultType(propType) &&
            !containsUnsupportedType(propType.typeArguments[0]) && !isExcluded(propName, propName, fqProp)
        ) {
            val inner = propType.typeArguments[0].takeUnless { it.name == "Unit" && !it.isNullable }
            topLevelProperties += ResultPropertyDecl(
                name = propName,
                successType = inner,
                isOverride = false,
            )
        } else {
            hasOtherPublicTopLevel = true
        }
    }

    private fun parseTopLevelFunction(
        modifiers: Set<String>,
        throwsTypes: List<String>,
    ) {
        advance() // fun
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isSuspend = "suspend" in modifiers
        val isInline = "inline" in modifiers
        val isExpect = "expect" in modifiers
        val isOperatorOrInfix = "operator" in modifiers || "infix" in modifiers
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            if (isPublic) hasOtherPublicTopLevel = true
            skipRestOfDeclaration()
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            if (isPublic) hasOtherPublicTopLevel = true
            skipRestOfDeclaration()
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
        skipRestOfDeclaration()

        if (!isPublic) return
        if (isSuspend) {
            hasOtherPublicTopLevel = true
            return
        }

        val fqFun = if (packageName.isEmpty()) funName else "$packageName.$funName"
        val excluded = isExcluded(funName, funName, fqFun)
        val decl = classifyFunction(
            funName = funName,
            params = params,
            returnType = returnType,
            throwsTypes = throwsTypes,
            isOverride = false,
            hasVararg = hasVararg,
            isExprBodyWithoutReturnType = isExprBodyWithoutReturnType,
            isUnsupportedModifier = isGenericFun || isInline || isExpect || isOperatorOrInfix || excluded,
            ownerTypeParams = emptySet(),
            customSwiftName = topLevelResultThrowsRenames[fileNameStem to funName],
        )
        if (decl != null) {
            topLevelFunctions += decl
        } else {
            hasOtherPublicTopLevel = true
        }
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

        val properties = mutableListOf<ResultPropertyDecl>()
        if (!isInterface && !isObject) {
            parsePrimaryConstructorResultProps(fqName, ownerTypeParamSet, properties)
        }

        val rawSupertypes = if (current().kind == TokenKind.COLON) {
            advance()
            parseSupertypeNames()
        } else {
            emptyList()
        }
        if (!isCompanion && rawSupertypes.isNotEmpty()) {
            supertypeRecords += RtSupertypeRecord(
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

        val functions = mutableListOf<ResultThrowsFunctionDecl>()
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
                    val (memberThrows, memberMods) = readAnnotationsAndModifiers()
                    if (isAtEnd() || current().kind == TokenKind.RBRACE) break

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
                                throwsTypes = memberThrows,
                                ownerTypeParams = ownerTypeParamSet,
                                functions = functions,
                            )
                        }
                        checkIdentifier("val") || checkIdentifier("var") -> {
                            parseBodyResultProperty(
                                ownerFqName = fqName,
                                modifiers = memberMods,
                                ownerTypeParams = ownerTypeParamSet,
                                properties = properties,
                            )
                        }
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

        if (!shouldSkipSelf && (functions.isNotEmpty() || properties.isNotEmpty())) {
            owners += ResultThrowsOwner(
                simpleName = name,
                packageName = packageName,
                enclosingNames = enclosingNames,
                kind = ownerKind,
                isGeneric = typeParameters.isNotEmpty(),
                typeParameters = typeParameters,
                imports = imports.toMap(),
                wildcardImports = wildcardImports.toList(),
                functions = functions,
                properties = properties,
            )
        }
    }

    private fun parsePrimaryConstructorResultProps(
        ownerFqName: String,
        ownerTypeParams: Set<String>,
        properties: MutableList<ResultPropertyDecl>,
    ) {
        val savedIdx = idx
        skipAnnotations()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) advance()
        if (checkIdentifier("constructor")) advance()
        if (current().kind != TokenKind.LPAREN) {
            idx = savedIdx
            return
        }
        advance() // (
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            val (_, mods) = readAnnotationsAndModifiers()
            val isVal = checkIdentifier("val")
            val isVar = checkIdentifier("var")
            if (isVal || isVar) advance()
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val propName = current().text
            advance()
            var propType: KotlinTypeRef? = null
            if (current().kind == TokenKind.COLON) {
                advance()
                propType = parseTypeRef()
            }
            if (current().kind == TokenKind.EQUALS) {
                advance()
                readDefaultValueExpression()
            }
            if (isVal && visibilityOf(mods) == Visibility.PUBLIC && propType != null &&
                ResultThrowsParser.isKotlinResultType(propType) &&
                !containsUnsupportedType(propType.typeArguments[0]) &&
                !KotlinObjCNaming.containsTypeParam(propType, ownerTypeParams)
            ) {
                val inner = propType.typeArguments[0].takeUnless { it.name == "Unit" && !it.isNullable }
                properties += ResultPropertyDecl(
                    name = propName,
                    successType = inner,
                    isOverride = "override" in mods,
                    swiftName = memberPropertyRenames[ownerFqName to propName],
                )
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
    }

    private fun parseBodyResultProperty(
        ownerFqName: String,
        modifiers: Set<String>,
        ownerTypeParams: Set<String>,
        properties: MutableList<ResultPropertyDecl>,
    ) {
        val isVar = checkIdentifier("var")
        advance() // val / var
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipNonTypeDeclaration()
            return
        }
        val propName = current().text
        advance()
        val propType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        skipRestOfDeclaration()

        if (!isPublic || isVar || propType == null) return
        if (!ResultThrowsParser.isKotlinResultType(propType)) return
        if (containsUnsupportedType(propType.typeArguments[0])) return
        if (KotlinObjCNaming.containsTypeParam(propType, ownerTypeParams)) return

        val inner = propType.typeArguments[0].takeUnless { it.name == "Unit" && !it.isNullable }
        properties += ResultPropertyDecl(
            name = propName,
            successType = inner,
            isOverride = "override" in modifiers,
            swiftName = memberPropertyRenames[ownerFqName to propName],
        )
    }

    private fun parseMemberFunction(
        ownerFqName: String,
        modifiers: Set<String>,
        throwsTypes: List<String>,
        ownerTypeParams: Set<String>,
        functions: MutableList<ResultThrowsFunctionDecl>,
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

        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipRestOfDeclaration()
            return
        }

        val funName = current().text
        advance()
        if (current().kind != TokenKind.LPAREN) {
            skipRestOfDeclaration()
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
        skipRestOfDeclaration()

        if (!isPublic || isSuspend) return

        val decl = classifyFunction(
            funName = funName,
            params = params,
            returnType = returnType,
            throwsTypes = throwsTypes,
            isOverride = isOverride,
            hasVararg = hasVararg,
            isExprBodyWithoutReturnType = isExprBodyWithoutReturnType,
            isUnsupportedModifier = isGenericFun || isInline || isExpect || isOperatorOrInfix,
            ownerTypeParams = ownerTypeParams,
            customSwiftName = memberFunctionRenames[ownerFqName to funName],
        )
        if (decl != null) {
            functions += decl
        }
    }

    private fun classifyFunction(
        funName: String,
        params: List<SealedFunctionParam>,
        returnType: KotlinTypeRef?,
        throwsTypes: List<String>,
        isOverride: Boolean,
        hasVararg: Boolean,
        isExprBodyWithoutReturnType: Boolean,
        isUnsupportedModifier: Boolean,
        ownerTypeParams: Set<String>,
        customSwiftName: ParsedSwiftFunctionName?,
    ): ResultThrowsFunctionDecl? {
        if (isUnsupportedModifier || hasVararg || isExprBodyWithoutReturnType) return null
        if (params.any { containsUnsupportedType(it.type) || KotlinObjCNaming.containsTypeParam(it.type, ownerTypeParams) }) {
            return null
        }
        if (returnType != null && KotlinObjCNaming.containsTypeParam(returnType, ownerTypeParams)) {
            return null
        }

        // 1. `@Throws(...)` takes precedence when declared on a non-suspend function.
        if (throwsTypes.isNotEmpty()) {
            if (returnType != null && (containsUnsupportedType(returnType) || isFlowType(returnType))) return null
            val kind = if (throwsTypes.size == 1) ResultThrowsKind.THROWS_SINGLE else ResultThrowsKind.THROWS_MULTI
            return ResultThrowsFunctionDecl(
                name = funName,
                params = params,
                successType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                throwsTypes = throwsTypes,
                kind = kind,
                isOverride = isOverride,
                swiftName = customSwiftName,
            )
        }

        // 2. `kotlin.Result<T>`
        if (returnType != null && ResultThrowsParser.isKotlinResultType(returnType)) {
            val inner = returnType.typeArguments[0]
            if (containsUnsupportedType(inner) || isFlowType(inner)) return null
            return ResultThrowsFunctionDecl(
                name = funName,
                params = params,
                successType = inner.takeUnless { it.name == "Unit" && !it.isNullable },
                kind = ResultThrowsKind.KOTLIN_RESULT,
                isOverride = isOverride,
                swiftName = customSwiftName,
            )
        }

        // 3. Configured `Either<E, T>`
        if (returnType != null && ResultThrowsParser.isConfiguredEitherType(returnType, eitherTypeNames)) {
            val failure = returnType.typeArguments[0]
            val success = returnType.typeArguments[1]
            if (failure.isNullable || containsUnsupportedType(failure) || containsUnsupportedType(success) || isFlowType(success)) {
                return null
            }
            return ResultThrowsFunctionDecl(
                name = funName,
                params = params,
                successType = success.takeUnless { it.name == "Unit" && !it.isNullable },
                failureType = failure,
                eitherTypeName = returnType.name,
                kind = ResultThrowsKind.EITHER,
                isOverride = isOverride,
                swiftName = customSwiftName,
            )
        }

        return null
    }

    private fun readAnnotationsAndModifiers(): Pair<List<String>, Set<String>> {
        val throwsTypes = mutableListOf<String>()
        val mods = mutableSetOf<String>()
        while (!isAtEnd()) {
            if (current().kind == TokenKind.AT) {
                throwsTypes += readSingleAnnotation()
            } else if (current().kind == TokenKind.IDENTIFIER && current().text in MODIFIERS) {
                mods += current().text
                advance()
            } else {
                break
            }
        }
        return throwsTypes to mods
    }

    private fun readSingleAnnotation(): List<String> {
        advance() // @
        if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            advance()
            advance()
        }
        val nameParts = mutableListOf<String>()
        while (current().kind == TokenKind.IDENTIFIER) {
            nameParts += current().text
            advance()
            if (current().kind == TokenKind.DOT) advance() else break
        }
        val annName = nameParts.joinToString(".")
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)

        val isThrows = annName == "Throws" || annName == "kotlin.Throws" || annName == "kotlin.native.Throws"
        if (current().kind != TokenKind.LPAREN) return emptyList()
        if (!isThrows) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            return emptyList()
        }

        // Parse `@Throws(Ex1::class, com.foo.Ex2::class)`
        advance() // (
        val exClasses = mutableListOf<String>()
        var depth = 1
        while (!isAtEnd() && depth > 0) {
            when (current().kind) {
                TokenKind.LPAREN -> { depth++; advance() }
                TokenKind.RPAREN -> { depth--; advance() }
                TokenKind.IDENTIFIER -> {
                    // Optional named argument (`exceptionClasses = [...]`)
                    if (peek(1).kind == TokenKind.EQUALS) {
                        advance()
                        advance()
                        continue
                    }
                    val parts = mutableListOf<String>()
                    while (current().kind == TokenKind.IDENTIFIER) {
                        parts += current().text
                        advance()
                        if (current().kind == TokenKind.DOT) advance() else break
                    }
                    // The lexer emits `::` as two consecutive COLON tokens.
                    if (current().kind == TokenKind.COLON && peek(1).kind == TokenKind.COLON &&
                        peek(2).kind == TokenKind.IDENTIFIER && peek(2).text == "class"
                    ) {
                        advance() // :
                        advance() // :
                        advance() // class
                        if (parts.isNotEmpty()) {
                            exClasses += parts.joinToString(".")
                        }
                    }
                }
                else -> advance()
            }
        }
        return exClasses
    }

    private fun containsUnsupportedType(typeRef: KotlinTypeRef): Boolean {
        if (typeRef.isStarProjection || typeRef.name == "Function") return true
        return typeRef.typeArguments.any { containsUnsupportedType(it) }
    }

    private fun isFlowType(typeRef: KotlinTypeRef): Boolean =
        typeRef.name.substringAfterLast('.') in FLOW_TYPE_NAMES

    private fun skipEnumEntries() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE && current().kind != TokenKind.SEMICOLON) {
            skipAnnotations()
            if (isAtEnd() || current().kind == TokenKind.RBRACE || current().kind == TokenKind.SEMICOLON) break
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            advance()
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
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
            if (parts.isNotEmpty()) names += parts.joinToString(".")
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
            if (current().kind == TokenKind.COMMA) advance() else break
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

    private fun skipRestOfDeclaration() {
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
                    if (checkIdentifier("get") || checkIdentifier("set")) {
                        // Property getter/setter
                        advance()
                        if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        else if (current().kind == TokenKind.EQUALS) {
                            advance()
                            skipExpressionUntilDeclarationBoundary()
                        }
                        continue
                    }
                    advance()
                }
            }
        }
    }

    private fun skipNonTypeDeclaration() {
        advance()
        skipRestOfDeclaration()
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
            readSingleAnnotation()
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
        val FLOW_TYPE_NAMES = setOf("Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow")

        val MODIFIERS = setOf(
            "public", "private", "internal", "protected",
            "sealed", "data", "value", "inline", "enum", "inner", "open", "abstract", "final",
            "annotation", "external", "companion", "override", "suspend",
            "operator", "infix", "tailrec", "const", "lateinit", "expect", "actual",
        )

        val DECLARATION_START_KEYWORDS = setOf(
            "public", "private", "internal", "protected",
            "sealed", "data", "value", "inline", "enum", "inner", "open", "abstract", "final",
            "annotation", "companion", "override", "suspend", "operator", "infix", "tailrec",
            "const", "lateinit", "expect", "actual",
            "class", "interface", "object", "fun", "val", "var", "init", "constructor", "typealias",
        )
    }
}
