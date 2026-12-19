package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.PlatformBitSize
import com.fathy.kotlinswiftsupport.model.BridgedValueClassSpec
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.ParsedSwiftFunctionName
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.SealedHierarchy
import com.fathy.kotlinswiftsupport.model.SealedMemberFunction
import com.fathy.kotlinswiftsupport.model.SealedMemberOwner
import com.fathy.kotlinswiftsupport.model.SealedMemberProperty
import com.fathy.kotlinswiftsupport.model.Visibility
import com.fathy.kotlinswiftsupport.swift.FoundationConfig
import com.fathy.kotlinswiftsupport.swift.KotlinObjCNaming
import com.fathy.kotlinswiftsupport.swift.SwiftValueBridge

/**
 * Scans public non-sealed classes, interfaces, and objects for properties and functions whose
 * signatures reference hidden sealed types/subtypes, Kotlin primitives, Foundation-bridged types,
 * default arguments, `@SwiftName` renames, or Objective-C ARC `do*`-prefixed methods so they can
 * be hidden in `KotlinModules.apinotes` and re-exposed with clean, native Swift APIs.
 */
internal class SealedMemberParser {

    fun parseFiles(
        sources: List<String>,
        hierarchies: List<SealedHierarchy>,
        hiddenKotlinEnumNames: Set<String> = emptySet(),
        bitSize: PlatformBitSize = PlatformBitSize.BITS_64,
        refinePrimitives: Boolean = true,
        primitiveExcludes: Set<String> = emptySet(),
        refineDefaultArgs: Boolean = false,
        defaultArgExcludes: Set<String> = emptySet(),
        foundationConfig: FoundationConfig = FoundationConfig.DEFAULT,
        foundationExcludes: Set<String> = emptySet(),
        stripDoPrefix: Boolean = false,
        cleanNamingExcludes: Set<String> = emptySet(),
        memberPropertyRenames: Map<Pair<String, String>, String> = emptyMap(),
        memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
        valueClassMap: Map<String, BridgedValueClassSpec> = emptyMap(),
    ): List<SealedMemberOwner> {
        if (hierarchies.isEmpty() &&
            hiddenKotlinEnumNames.isEmpty() &&
            !refinePrimitives &&
            !refineDefaultArgs &&
            !foundationConfig.enabled &&
            !stripDoPrefix &&
            memberPropertyRenames.isEmpty() &&
            memberFunctionRenames.isEmpty() &&
            valueClassMap.isEmpty()
        ) {
            return emptyList()
        }

        val sealedTypeNames = hierarchies.flatMap {
            listOf(it.simpleName, it.relativeQualifiedName, it.fqName)
        }.toSet() + hiddenKotlinEnumNames

        val subtypeNames = hierarchies.flatMap { h ->
            h.subtypes.flatMap { sub ->
                listOf(sub.simpleName, sub.relativeQualifiedName, sub.fqName)
            }
        }.toSet()

        val hiddenAllNames = sealedTypeNames + subtypeNames
        val sealedAndSubtypeFqNames = hierarchies.map { it.fqName }.toSet() +
            hierarchies.flatMap { h -> h.subtypes.map { it.fqName } }.toSet()

        val owners = mutableListOf<SealedMemberOwner>()
        for (source in sources) {
            val tokens = KotlinLexer(source).tokenize()
            owners += SingleFileSealedMemberParser(
                tokens = tokens,
                sealedTypeNames = sealedTypeNames,
                hiddenAllNames = hiddenAllNames,
                skipFqNames = sealedAndSubtypeFqNames,
                bitSize = bitSize,
                refinePrimitives = refinePrimitives,
                primitiveExcludes = primitiveExcludes,
                refineDefaultArgs = refineDefaultArgs,
                defaultArgExcludes = defaultArgExcludes,
                foundationConfig = foundationConfig,
                foundationExcludes = foundationExcludes,
                stripDoPrefix = stripDoPrefix,
                cleanNamingExcludes = cleanNamingExcludes,
                memberPropertyRenames = memberPropertyRenames,
                memberFunctionRenames = memberFunctionRenames,
                valueClassMap = valueClassMap,
            ).parseFile()
        }
        return owners.sortedBy { it.fqName }
    }
}

private class SingleFileSealedMemberParser(
    private val tokens: List<Token>,
    private val sealedTypeNames: Set<String>,
    private val hiddenAllNames: Set<String>,
    private val skipFqNames: Set<String>,
    private val bitSize: PlatformBitSize,
    private val refinePrimitives: Boolean,
    private val primitiveExcludes: Set<String>,
    private val refineDefaultArgs: Boolean,
    private val defaultArgExcludes: Set<String>,
    private val foundationConfig: FoundationConfig,
    private val foundationExcludes: Set<String>,
    private val stripDoPrefix: Boolean,
    private val cleanNamingExcludes: Set<String>,
    private val memberPropertyRenames: Map<Pair<String, String>, String>,
    private val memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName>,
    private val valueClassMap: Map<String, BridgedValueClassSpec>,
) {
    private var idx = 0
    private var packageName = ""
    private val owners = mutableListOf<SealedMemberOwner>()

    fun parseFile(): List<SealedMemberOwner> {
        while (!isAtEnd()) {
            skipAnnotations()
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> skipLine()
                else -> parseTopLevelOrMember(enclosingNames = emptyList())
            }
        }
        return owners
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

    private fun skipLine() {
        val line = current().line
        while (!isAtEnd() && current().line == line && current().kind != TokenKind.SEMICOLON) advance()
        if (current().kind == TokenKind.SEMICOLON) advance()
    }

    private fun parseTopLevelOrMember(enclosingNames: List<String>) {
        skipAnnotations()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        val modifiers = readModifiers()
        when {
            checkIdentifier("class") -> parseDecl(isInterface = false, isObject = false, modifiers = modifiers, enclosingNames = enclosingNames, enclosingAreNonGenericClasses = emptyList())
            checkIdentifier("interface") -> parseDecl(isInterface = true, isObject = false, modifiers = modifiers, enclosingNames = enclosingNames, enclosingAreNonGenericClasses = emptyList())
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseDecl(isInterface = false, isObject = true, modifiers = modifiers, enclosingNames = enclosingNames, enclosingAreNonGenericClasses = emptyList())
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
        modifiers: Set<String>,
        enclosingNames: List<String>,
        enclosingAreNonGenericClasses: List<Boolean>,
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
        val isGeneric = typeParameters.isNotEmpty()
        val ownerTypeParamSet = typeParameters.toSet()

        val relativeQualified = (enclosingNames + name).joinToString(".")
        val fqName = if (packageName.isEmpty()) relativeQualified else "$packageName.$relativeQualified"
        val allowPrimitiveRefinement = refinePrimitives &&
            name !in primitiveExcludes &&
            relativeQualified !in primitiveExcludes &&
            fqName !in primitiveExcludes
        val allowDefaultArgs = refineDefaultArgs &&
            name !in defaultArgExcludes &&
            relativeQualified !in defaultArgExcludes &&
            fqName !in defaultArgExcludes
        val allowFoundationRefinement = foundationConfig.enabled &&
            name !in foundationExcludes &&
            relativeQualified !in foundationExcludes &&
            fqName !in foundationExcludes
        val allowStripDoPrefix = stripDoPrefix &&
            name !in cleanNamingExcludes &&
            relativeQualified !in cleanNamingExcludes &&
            fqName !in cleanNamingExcludes

        val properties = mutableListOf<SealedMemberProperty>()
        val functions = mutableListOf<SealedMemberFunction>()

        if (!isInterface && !isObject) {
            parsePrimaryConstructorProps(fqName, properties, ownerTypeParamSet, allowPrimitiveRefinement, allowFoundationRefinement)
        }

        if (current().kind == TokenKind.COLON) {
            advance()
            skipSupertypeList()
        }

        if (checkIdentifier("where")) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                advance()
            }
        }

        val visibility = visibilityOf(modifiers)
        val shouldSkipSelf = visibility != Visibility.PUBLIC ||
            isCompanion ||
            "annotation" in modifiers ||
            "enum" in modifiers ||
            "sealed" in modifiers ||
            "value" in modifiers ||
            "inline" in modifiers ||
            fqName in skipFqNames

        if (current().kind == TokenKind.LBRACE) {
            if (isCompanion || "enum" in modifiers) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance() // {
                val nestedScope = enclosingNames + name
                val nestedFlags = enclosingAreNonGenericClasses + (!isInterface && !isObject && !isGeneric && fqName !in skipFqNames)
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    skipAnnotations()
                    if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                    val memberMods = readModifiers()
                    when {
                        checkIdentifier("class") -> parseDecl(false, false, memberMods, nestedScope, nestedFlags)
                        checkIdentifier("interface") -> parseDecl(true, false, memberMods, nestedScope, nestedFlags)
                        checkIdentifier("object") -> {
                            if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                                advance()
                                skipUntilBodyAndSkipBody()
                            } else {
                                parseDecl(false, true, memberMods, nestedScope, nestedFlags)
                            }
                        }
                        checkIdentifier("val") || checkIdentifier("var") -> {
                            parseBodyProperty(fqName, memberMods, properties, ownerTypeParamSet, allowPrimitiveRefinement, allowFoundationRefinement)
                        }
                        checkIdentifier("fun") -> {
                            parseFunction(fqName, memberMods, functions, ownerTypeParamSet, allowPrimitiveRefinement, allowDefaultArgs, allowFoundationRefinement, allowStripDoPrefix)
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

        if (!shouldSkipSelf && (properties.isNotEmpty() || functions.isNotEmpty())) {
            owners += SealedMemberOwner(
                simpleName = name,
                packageName = packageName,
                enclosingNames = enclosingNames,
                isInterface = isInterface,
                isGeneric = isGeneric,
                typeParameters = typeParameters,
                properties = properties,
                functions = functions,
                enclosingAreNonGenericClasses = enclosingAreNonGenericClasses,
            )
        }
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

    private fun parsePrimaryConstructorProps(
        ownerFqName: String,
        properties: MutableList<SealedMemberProperty>,
        ownerTypeParams: Set<String>,
        allowPrimitiveRefinement: Boolean,
        allowFoundationRefinement: Boolean,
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
            skipAnnotations()
            val mods = mutableSetOf<String>()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                mods += current().text
                advance()
            }
            val propKeyword = if (checkIdentifier("val") || checkIdentifier("var")) {
                current().text.also { advance() }
            } else {
                null
            }
            val isProp = propKeyword != null
            val isMutable = propKeyword == "var"
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val propName = current().text
            advance()
            val typeRef = if (current().kind == TokenKind.COLON) { advance(); parseTypeRef() } else null
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipToNextParamOrEnd()
            }
            val customSwiftName = memberPropertyRenames[ownerFqName to propName]
            if (isProp && typeRef != null && visibilityOf(mods) == Visibility.PUBLIC && !isFlowType(typeRef)) {
                if (!KotlinObjCNaming.containsTypeParam(typeRef, ownerTypeParams) &&
                    (customSwiftName != null || shouldRefinePropertyType(typeRef, allowPrimitiveRefinement, allowFoundationRefinement))
                ) {
                    properties += SealedMemberProperty(
                        name = propName,
                        type = typeRef,
                        isOverride = "override" in mods,
                        isMutable = isMutable,
                        swiftName = customSwiftName,
                    )
                }
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
    }

    private fun parseBodyProperty(
        ownerFqName: String,
        modifiers: Set<String>,
        properties: MutableList<SealedMemberProperty>,
        ownerTypeParams: Set<String>,
        allowPrimitiveRefinement: Boolean,
        allowFoundationRefinement: Boolean,
    ) {
        val isVar = checkIdentifier("var")
        advance() // val / var
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipRestOfProperty()
            return
        }
        val propName = current().text
        advance()
        val typeRef = if (current().kind == TokenKind.COLON) { advance(); parseTypeRef() } else null
        val hasRestrictedSetter = skipRestOfProperty()

        val customSwiftName = memberPropertyRenames[ownerFqName to propName]
        if (typeRef != null && visibilityOf(modifiers) == Visibility.PUBLIC && !isFlowType(typeRef)) {
            if (!KotlinObjCNaming.containsTypeParam(typeRef, ownerTypeParams) &&
                (customSwiftName != null || shouldRefinePropertyType(typeRef, allowPrimitiveRefinement, allowFoundationRefinement))
            ) {
                properties += SealedMemberProperty(
                    name = propName,
                    type = typeRef,
                    isOverride = "override" in modifiers,
                    isMutable = isVar && !hasRestrictedSetter,
                    swiftName = customSwiftName,
                )
            }
        }
    }

    private fun parseFunction(
        ownerFqName: String,
        modifiers: Set<String>,
        functions: MutableList<SealedMemberFunction>,
        ownerTypeParams: Set<String>,
        allowPrimitiveRefinement: Boolean,
        allowDefaultArgs: Boolean,
        allowFoundationRefinement: Boolean,
        allowStripDoPrefix: Boolean,
    ) {
        advance() // fun
        val isSuspend = "suspend" in modifiers
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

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

        val params = parseFunctionParams()
        val returnType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }
        skipRestOfFunction()

        if (!isPublic || isSuspend || isGenericFun || "override" in modifiers) return
        if (returnType != null && (isFlowType(returnType) || isUnsupportedFunctionType(returnType))) return
        if (params.any { isFlowType(it.type) || isUnsupportedFunctionType(it.type) }) return
        if (params.any { KotlinObjCNaming.containsTypeParam(it.type, ownerTypeParams) }) return
        if (returnType != null && KotlinObjCNaming.containsTypeParam(returnType, ownerTypeParams)) return

        val customSwiftName = memberFunctionRenames[ownerFqName to funName]
        val needsDoPrefixStrip = allowStripDoPrefix &&
            funName != "init" &&
            KotlinObjCNaming.isArcReservedMethodName(funName)
        val paramNeedsRefinement = params.any {
            it.type.isTypedFunctionType ||
                referencesAny(it.type, hiddenAllNames) ||
                SwiftValueBridge.needsValueClassRefinement(it.type, valueClassMap) ||
                (allowPrimitiveRefinement && SwiftValueBridge.needsPrimitiveRefinement(it.type, bitSize)) ||
                (allowFoundationRefinement && SwiftValueBridge.needsFoundationRefinement(it.type, foundationConfig)) ||
                (allowDefaultArgs && it.rawDefaultExpr != null)
        }
        val returnNeedsRefinement = returnType != null && (
            returnType.isTypedFunctionType ||
                referencesAny(returnType, sealedTypeNames) ||
                SwiftValueBridge.needsValueClassRefinement(returnType, valueClassMap) ||
                (allowPrimitiveRefinement && SwiftValueBridge.needsPrimitiveRefinement(returnType, bitSize)) ||
                (allowFoundationRefinement && SwiftValueBridge.needsFoundationRefinement(returnType, foundationConfig))
            )
        if (customSwiftName != null || needsDoPrefixStrip || paramNeedsRefinement || returnNeedsRefinement) {
            functions += SealedMemberFunction(
                name = funName,
                params = params,
                returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
                swiftName = customSwiftName,
            )
        }
    }

    private fun shouldRefinePropertyType(
        typeRef: KotlinTypeRef,
        allowPrimitiveRefinement: Boolean,
        allowFoundationRefinement: Boolean,
    ): Boolean =
        referencesAny(typeRef, sealedTypeNames) ||
            SwiftValueBridge.needsValueClassRefinement(typeRef, valueClassMap) ||
            (allowPrimitiveRefinement && SwiftValueBridge.needsPrimitiveRefinement(typeRef, bitSize)) ||
            (allowFoundationRefinement && SwiftValueBridge.needsFoundationRefinement(typeRef, foundationConfig))

    private fun parseFunctionParams(): List<SealedFunctionParam> {
        advance() // (
        val params = mutableListOf<SealedFunctionParam>()
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) advance()
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val pName = current().text
            advance()
            val pType = if (current().kind == TokenKind.COLON) { advance(); parseTypeRef() } else null
            val defaultExpr = if (current().kind == TokenKind.EQUALS) {
                advance()
                captureDefaultExprUntilParamEnd()
            } else {
                null
            }
            if (pType != null) {
                params += SealedFunctionParam(name = pName, type = pType, rawDefaultExpr = defaultExpr)
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params
    }

    private fun captureDefaultExprUntilParamEnd(): String {
        val parts = mutableListOf<Token>()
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
                else -> Unit
            }
            parts += tok
            advance()
        }
        return buildString {
            for ((i, tok) in parts.withIndex()) {
                if (i > 0) {
                    val prev = parts[i - 1]
                    val noSpace = prev.kind == TokenKind.DOT || tok.kind == TokenKind.DOT ||
                        prev.kind == TokenKind.LPAREN || tok.kind == TokenKind.RPAREN ||
                        prev.kind == TokenKind.LBRACKET || tok.kind == TokenKind.RBRACKET ||
                        (tok.kind == TokenKind.LPAREN && prev.kind == TokenKind.IDENTIFIER) ||
                        tok.kind == TokenKind.COMMA || tok.kind == TokenKind.COLON ||
                        (prev.kind == TokenKind.SYMBOL && (prev.text == "-" || prev.text == "+") && tok.kind == TokenKind.LITERAL)
                    if (!noSpace) append(' ')
                }
                append(tok.text)
            }
        }.trim()
    }

    private fun isUnsupportedFunctionType(typeRef: KotlinTypeRef): Boolean =
        (typeRef.isFunctionType && !typeRef.isTypedFunctionType) ||
            typeRef.typeArguments.any { isUnsupportedFunctionType(it) }

    private fun isFlowType(typeRef: KotlinTypeRef): Boolean {
        val simple = typeRef.name.substringAfterLast('.')
        return simple in FLOW_TYPE_NAMES
    }

    private fun referencesAny(typeRef: KotlinTypeRef, targetNames: Set<String>): Boolean {
        if (typeRef.name in targetNames || typeRef.name.substringAfterLast('.') in targetNames) return true
        return typeRef.typeArguments.any { referencesAny(it, targetNames) }
    }

    private fun readModifiers(): Set<String> {
        val mods = mutableSetOf<String>()
        while (!isAtEnd()) {
            skipAnnotations()
            if (current().kind == TokenKind.IDENTIFIER && current().text in ALL_MODIFIERS) {
                if (current().text == "fun" && peek(1).text != "interface") break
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

    private fun skipSupertypeList() {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE || current().kind == TokenKind.RBRACE || checkIdentifier("where")) break
            skipAnnotations()
            parseTypeRef() ?: break
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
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
        skipAnnotations()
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
        } else emptyList()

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
            skipAnnotations()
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

    private fun skipRestOfProperty(): Boolean {
        var hasRestrictedSetter = false
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipExprUntilNextDecl()
                // Check for a trailing getter/setter after initializer (e.g. `var x: Int? = null\n private set`).
                continue
            }
            if (current().kind == TokenKind.LBRACE) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                return hasRestrictedSetter
            }
            if (current().kind == TokenKind.IDENTIFIER &&
                current().text in setOf("private", "internal", "protected") &&
                peek(1).kind == TokenKind.IDENTIFIER && peek(1).text == "set"
            ) {
                hasRestrictedSetter = true
                advance() // visibility
                advance() // set
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) { advance(); skipExprUntilNextDecl() }
                else if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                continue
            }
            if ((checkIdentifier("get") || checkIdentifier("set")) &&
                (peek(1).kind == TokenKind.LPAREN || peek(1).kind == TokenKind.SEMICOLON || peek(1).line > current().line)
            ) {
                advance()
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) { advance(); skipExprUntilNextDecl() }
                else if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                continue
            }
            if (isDeclarationStart()) return hasRestrictedSetter
            advance()
        }
        return hasRestrictedSetter
    }

    private fun skipRestOfFunction() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            when (current().kind) {
                TokenKind.LBRACE -> { skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE); return }
                TokenKind.EQUALS -> { advance(); skipExprUntilNextDecl(); return }
                TokenKind.LPAREN -> { skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN); line = tokens[idx - 1].line }
                else -> {
                    if (current().line > line && isDeclarationStart()) return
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
            if (current().line > line && isDeclarationStart()) return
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

    private fun skipAnnotations() {
        while (!isAtEnd() && current().kind == TokenKind.AT) {
            advance()
            if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) { advance(); advance() }
            if (current().kind == TokenKind.LBRACKET) { skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET); continue }
            if (current().kind == TokenKind.IDENTIFIER) {
                advance()
                while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) { advance(); advance() }
            }
            if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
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
        return tok.kind == TokenKind.IDENTIFIER && tok.text in DECL_START_KEYWORDS
    }

    private fun checkIdentifier(text: String): Boolean =
        current().kind == TokenKind.IDENTIFIER && current().text == text

    private fun current(): Token = tokens[idx]
    private fun peek(offset: Int): Token = tokens.getOrElse(idx + offset) { tokens.last() }
    private fun advance() { if (idx < tokens.size - 1) idx++ }
    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF

    private companion object {
        val FLOW_TYPE_NAMES = setOf("Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow")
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
