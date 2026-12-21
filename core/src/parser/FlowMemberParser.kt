package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.FlowFunctionParam
import com.fathy.kotlinswiftsupport.model.FlowKind
import com.fathy.kotlinswiftsupport.model.FlowMember
import com.fathy.kotlinswiftsupport.model.FlowMemberKind
import com.fathy.kotlinswiftsupport.model.FlowOwner
import com.fathy.kotlinswiftsupport.model.KotlinTypeParameter
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.Visibility

private data class RawFlowClassDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val isInterface: Boolean,
    val isSealed: Boolean,
    val isCompanion: Boolean,
    val visibility: Visibility,
    val typeParameters: List<KotlinTypeParameter>,
    val supertypes: List<KotlinTypeRef>,
    val declaredFlowMembers: List<FlowMember>,
    val imports: Map<String, String>,
    val wildcardImports: Set<String> = emptySet(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

class FlowMemberParser {

    fun parseFiles(sources: List<String>): List<FlowOwner> {
        val allDecls = mutableListOf<RawFlowClassDecl>()
        for (source in sources) {
            val tokens = KotlinLexer(source).tokenize()
            allDecls += SingleFileFlowParser(tokens).parseFile()
        }

        val publicDecls = allDecls.filter { it.visibility == Visibility.PUBLIC && !it.isCompanion }
        val byFqName = publicDecls.associateBy { it.fqName }

        // Resolve inherited Flow members from superclasses/superinterfaces so concrete subclasses
        // (e.g. PostsListViewModel : BaseViewModel<PostsListViewState, ...>) get strongly-typed
        // `var viewState: KotlinStateFlow<PostsListViewState>` directly!
        val memo = mutableMapOf<String, List<FlowMember>>()

        fun allMembersOf(decl: RawFlowClassDecl, visiting: MutableSet<String>): List<FlowMember> {
            memo[decl.fqName]?.let { return it }
            if (!visiting.add(decl.fqName)) return emptyList()

            val declaredNames = decl.declaredFlowMembers.map { it.name }.toSet()
            val inherited = mutableListOf<FlowMember>()

            for (superRef in decl.supertypes) {
                val superDecl = resolveSupertype(decl, superRef, byFqName) ?: continue
                val superMembers = allMembersOf(superDecl, visiting)
                if (superMembers.isEmpty()) continue

                val substitutions = buildTypeSubstitutions(superDecl.typeParameters, superRef.typeArguments)
                for (member in superMembers) {
                    if (member.name in declaredNames) continue
                    inherited += member.copy(
                        elementType = substituteType(member.elementType, substitutions),
                        params = member.params.map { it.copy(type = substituteType(it.type, substitutions)) },
                        declaringOwnerFqName = member.declaringOwnerFqName ?: superDecl.fqName,
                    )
                }
            }

            val combined = decl.declaredFlowMembers + inherited
            memo[decl.fqName] = combined
            return combined
        }

        return publicDecls
            .sortedBy { it.fqName }
            .mapNotNull { decl ->
                val all = allMembersOf(decl, mutableSetOf())
                if (all.isEmpty()) return@mapNotNull null
                val declaredSet = decl.declaredFlowMembers.map { it.name }.toSet()
                val inherited = all.filter { it.name !in declaredSet }
                FlowOwner(
                    simpleName = decl.simpleName,
                    packageName = decl.packageName,
                    enclosingNames = decl.enclosingNames,
                    isInterface = decl.isInterface,
                    typeParameters = decl.typeParameters,
                    declaredMembers = decl.declaredFlowMembers,
                    inheritedMembers = inherited,
                )
            }
    }

    private fun resolveSupertype(
        decl: RawFlowClassDecl,
        superRef: KotlinTypeRef,
        byFqName: Map<String, RawFlowClassDecl>,
    ): RawFlowClassDecl? {
        val rawName = superRef.name
        byFqName[rawName]?.let { return it }

        val pkgPrefix = if (decl.packageName.isEmpty()) "" else "${decl.packageName}."
        for (depth in decl.enclosingNames.size downTo 0) {
            val scope = decl.enclosingNames.take(depth).joinToString(".")
            val candidate = if (scope.isEmpty()) "$pkgPrefix$rawName" else "$pkgPrefix$scope.$rawName"
            byFqName[candidate]?.let { return it }
        }

        val first = rawName.substringBefore('.')
        val rest = rawName.substringAfter('.', "")
        decl.imports[first]?.let { imported ->
            val candidate = if (rest.isEmpty()) imported else "$imported.$rest"
            byFqName[candidate]?.let { return it }
        }
        val wildcardMatches = decl.wildcardImports.mapNotNull { pkg -> byFqName["$pkg.$rawName"] }
        if (wildcardMatches.size == 1) return wildcardMatches.single()
        return null
    }

    private fun buildTypeSubstitutions(
        superParams: List<KotlinTypeParameter>,
        superArgs: List<KotlinTypeRef>,
    ): Map<String, KotlinTypeRef> {
        val map = mutableMapOf<String, KotlinTypeRef>()
        superParams.forEachIndexed { index, param ->
            val arg = superArgs.getOrNull(index) ?: return@forEachIndexed
            map[param.name] = arg
        }
        return map
    }

    private fun substituteType(
        typeRef: KotlinTypeRef,
        substitutions: Map<String, KotlinTypeRef>,
    ): KotlinTypeRef {
        if (substitutions.isEmpty()) return typeRef
        substitutions[typeRef.name]?.let { replacement ->
            return replacement.copy(isNullable = replacement.isNullable || typeRef.isNullable)
        }
        return typeRef.copy(typeArguments = typeRef.typeArguments.map { substituteType(it, substitutions) })
    }
}

private class SingleFileFlowParser(private val tokens: List<Token>) {
    private var idx = 0
    private var packageName = ""
    private val imports = mutableMapOf<String, String>()
    private val wildcardImports = mutableSetOf<String>()
    private val declarations = mutableListOf<RawFlowClassDecl>()

    fun parseFile(): List<RawFlowClassDecl> {
        while (!isAtEnd()) {
            skipAnnotations()
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevelOrMember(enclosingNames = emptyList())
            }
        }
        return declarations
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
            if (checkIdentifier("as")) {
                advance()
                if (!isAtEnd() && current().line == line && current().kind == TokenKind.IDENTIFIER) {
                    alias = current().text
                    advance()
                }
                break
            }
            if (current().kind == TokenKind.IDENTIFIER || current().kind == TokenKind.STAR) parts += current().text
            advance()
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        if (parts.isNotEmpty()) {
            if (parts.last() == "*") {
                wildcardImports += parts.dropLast(1).joinToString(".")
            } else {
                val fq = parts.joinToString(".")
                imports[alias ?: parts.last()] = fq
            }
        }
    }

    private fun parseTopLevelOrMember(enclosingNames: List<String>) {
        skipAnnotations()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        val modifiers = readModifiers()
        when {
            checkIdentifier("class") -> parseClassOrInterface(isInterface = false, modifiers = modifiers, enclosingNames = enclosingNames)
            checkIdentifier("interface") -> parseClassOrInterface(isInterface = true, modifiers = modifiers, enclosingNames = enclosingNames)
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseClassOrInterface(isInterface = false, modifiers = modifiers, enclosingNames = enclosingNames)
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

    private fun parseClassOrInterface(
        isInterface: Boolean,
        modifiers: Set<String>,
        enclosingNames: List<String>,
    ) {
        val keyword = current().text
        advance() // class / interface / object

        val isCompanion = "companion" in modifiers
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }

        val typeParameters = if (current().kind == TokenKind.LT) parseTypeParameterList() else emptyList()

        // Track constructor parameter types (e.g. `initialState: State`) so inferred `MutableStateFlow(initialState)` works!
        val ctorParamTypes = mutableMapOf<String, KotlinTypeRef>()
        val flowMembers = mutableListOf<FlowMember>()
        if (keyword == "class") {
            parsePrimaryConstructorForFlows(ctorParamTypes, flowMembers)
        }

        val supertypes = if (current().kind == TokenKind.COLON) {
            advance()
            parseSupertypeList()
        } else {
            emptyList()
        }

        if (checkIdentifier("where")) {
            advance()
            while (!isAtEnd() && current().kind != TokenKind.LBRACE && current().kind != TokenKind.RBRACE) {
                if (isDeclarationStart()) break
                advance()
            }
        }

        val visibility = visibilityOf(modifiers)

        if (current().kind == TokenKind.LBRACE) {
            if (isCompanion || "enum" in modifiers) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance() // {
                val backingTypes = mutableMapOf<String, KotlinTypeRef>()
                backingTypes.putAll(ctorParamTypes)
                val nestedScope = enclosingNames + name

                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    skipAnnotations()
                    if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                    val memberMods = readModifiers()
                    when {
                        checkIdentifier("class") -> parseClassOrInterface(false, memberMods, nestedScope)
                        checkIdentifier("interface") -> parseClassOrInterface(true, memberMods, nestedScope)
                        checkIdentifier("object") -> {
                            if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                                advance()
                                skipUntilBodyAndSkipBody()
                            } else {
                                parseClassOrInterface(false, memberMods, nestedScope)
                            }
                        }
                        checkIdentifier("val") || checkIdentifier("var") -> {
                            parsePropertyMember(memberMods, backingTypes, flowMembers)
                        }
                        checkIdentifier("fun") -> {
                            parseFunctionMember(memberMods, flowMembers)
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

        declarations += RawFlowClassDecl(
            simpleName = name,
            packageName = packageName,
            enclosingNames = enclosingNames,
            isInterface = isInterface,
            isSealed = "sealed" in modifiers,
            isCompanion = isCompanion,
            visibility = visibility,
            typeParameters = typeParameters,
            supertypes = supertypes,
            declaredFlowMembers = flowMembers,
            imports = imports.toMap(),
            wildcardImports = wildcardImports.toSet(),
        )
    }

    private fun parsePrimaryConstructorForFlows(
        ctorParamTypes: MutableMap<String, KotlinTypeRef>,
        flowMembers: MutableList<FlowMember>,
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
            val isProp = if (checkIdentifier("val") || checkIdentifier("var")) { advance(); true } else false
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val paramName = current().text
            advance()
            val typeRef = if (current().kind == TokenKind.COLON) { advance(); parseTypeRef() } else null
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipToNextParamOrEnd()
            }
            if (typeRef != null) {
                ctorParamTypes[paramName] = typeRef
                if (isProp && visibilityOf(mods) == Visibility.PUBLIC) {
                    asFlowType(typeRef)?.let { (flowKind, elemType) ->
                        flowMembers += FlowMember(
                            name = paramName,
                            kind = FlowMemberKind.PROPERTY,
                            flowKind = flowKind,
                            elementType = elemType,
                        )
                    }
                }
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
    }

    private fun parsePropertyMember(
        modifiers: Set<String>,
        backingTypes: MutableMap<String, KotlinTypeRef>,
        flowMembers: MutableList<FlowMember>,
    ) {
        advance() // val / var
        // Skip optional type params on extension property
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)

        // Extension property (`val Receiver.prop`) is skipped as a member.
        if (current().kind != TokenKind.IDENTIFIER) {
            skipRestOfProperty()
            return
        }
        if (peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
            skipRestOfProperty()
            return
        }

        val propName = current().text
        advance()

        val explicitType = if (current().kind == TokenKind.COLON) {
            advance()
            parseTypeRef()
        } else {
            null
        }

        val initTokens = if (current().kind == TokenKind.EQUALS) {
            advance()
            collectExpressionUntilNextDecl()
        } else {
            skipPropertyAccessorsIfPresent()
            emptyList()
        }

        val resolvedType = explicitType ?: inferPropertyType(initTokens, backingTypes)
        val isMutableStateFlow = if (explicitType != null) {
            explicitType.name.substringAfterLast('.') == "MutableStateFlow"
        } else {
            initTokens.firstOrNull()?.let { it.kind == TokenKind.IDENTIFIER && it.text == "MutableStateFlow" } == true
        }
        if (resolvedType != null) {
            backingTypes[propName] = resolvedType
            if (visibilityOf(modifiers) == Visibility.PUBLIC && "override" !in modifiers) {
                asFlowType(resolvedType)?.let { (flowKind, elemType) ->
                    flowMembers += FlowMember(
                        name = propName,
                        kind = FlowMemberKind.PROPERTY,
                        flowKind = flowKind,
                        elementType = elemType,
                        isMutableStateFlow = isMutableStateFlow && flowKind == FlowKind.STATE_FLOW,
                    )
                }
            }
        }
    }

    private fun parseFunctionMember(
        modifiers: Set<String>,
        flowMembers: MutableList<FlowMember>,
    ) {
        advance() // fun

        // Skip generic functions & suspend functions & non-public functions for now.
        val isSuspend = "suspend" in modifiers
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

        if (current().kind != TokenKind.IDENTIFIER) {
            skipRestOfFunction()
            return
        }
        // Skip extension functions (`fun Receiver.foo()`).
        if (peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT) {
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

        if (isPublic && !isSuspend && !isGenericFun && "override" !in modifiers && returnType != null) {
            asFlowType(returnType)?.let { (flowKind, elemType) ->
                flowMembers += FlowMember(
                    name = funName,
                    kind = FlowMemberKind.FUNCTION,
                    flowKind = flowKind,
                    elementType = elemType,
                    params = params,
                )
            }
        }
    }

    private fun parseFunctionParams(): List<FlowFunctionParam> {
        advance() // (
        val params = mutableListOf<FlowFunctionParam>()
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
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipToNextParamOrEnd()
            }
            if (pType != null) {
                params += FlowFunctionParam(name = pName, type = pType)
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params
    }

    /**
     * Infers Flow/Channel types from common Kotlin coroutines idioms:
     * - `MutableStateFlow<T>(...)` / `MutableStateFlow(arg)` -> `StateFlow<T>`
     * - `MutableSharedFlow<T>(...)` -> `SharedFlow<T>`
     * - `Channel<T>(...)` -> `Channel<T>`
     * - `backing.asStateFlow()` -> `StateFlow<T>`
     * - `backing.asSharedFlow()` -> `SharedFlow<T>`
     * - `backing.receiveAsFlow()` / `backing.consumeAsFlow()` -> `Flow<T>`
     */
    private fun inferPropertyType(
        exprTokens: List<Token>,
        backingTypes: Map<String, KotlinTypeRef>,
    ): KotlinTypeRef? {
        if (exprTokens.isEmpty()) return null

        // Pattern 1: `<backing>.asStateFlow()` / `.asSharedFlow()` / `.receiveAsFlow()` / `.consumeAsFlow()`
        if (exprTokens.size >= 3 &&
            exprTokens[0].kind == TokenKind.IDENTIFIER &&
            exprTokens[1].kind == TokenKind.DOT &&
            exprTokens[2].kind == TokenKind.IDENTIFIER
        ) {
            val receiver = exprTokens[0].text
            val method = exprTokens[2].text
            val receiverType = backingTypes[receiver]
            val elemType = receiverType?.typeArguments?.firstOrNull()
            if (elemType != null) {
                return when (method) {
                    "asStateFlow" -> KotlinTypeRef("StateFlow", listOf(elemType))
                    "asSharedFlow" -> KotlinTypeRef("SharedFlow", listOf(elemType))
                    "receiveAsFlow", "consumeAsFlow" -> KotlinTypeRef("Flow", listOf(elemType))
                    else -> null
                }
            }
        }

        // Pattern 2: `MutableStateFlow<T>(...)` / `MutableSharedFlow<T>(...)` / `Channel<T>(...)`
        val head = exprTokens[0]
        if (head.kind == TokenKind.IDENTIFIER &&
            head.text in setOf("MutableStateFlow", "MutableSharedFlow", "Channel")
        ) {
            // Explicit type argument `<T>`
            if (exprTokens.size > 2 && exprTokens[1].kind == TokenKind.LT) {
                val subParser = SingleFileFlowParser(exprTokens.subList(2, exprTokens.size) + Token(TokenKind.EOF, "", 0))
                val arg = subParser.parseTypeRef()
                if (arg != null) {
                    val container = when (head.text) {
                        "MutableStateFlow" -> "StateFlow"
                        "MutableSharedFlow" -> "SharedFlow"
                        else -> "Channel"
                    }
                    return KotlinTypeRef(container, listOf(arg))
                }
            }
            // Inferred from a single literal argument `MutableStateFlow("")` / `(false)` / `(0L)`.
            if (head.text == "MutableStateFlow" &&
                exprTokens.size >= 4 &&
                exprTokens[1].kind == TokenKind.LPAREN &&
                exprTokens[3].kind == TokenKind.RPAREN
            ) {
                literalType(exprTokens[2])?.let { return KotlinTypeRef("StateFlow", listOf(it)) }
            }
            // Inferred from single identifier argument `MutableStateFlow(initialState)`
            if (head.text == "MutableStateFlow" &&
                exprTokens.size >= 4 &&
                exprTokens[1].kind == TokenKind.LPAREN &&
                exprTokens[2].kind == TokenKind.IDENTIFIER
            ) {
                val argName = exprTokens[2].text
                val argType = backingTypes[argName]
                if (argType != null) {
                    return KotlinTypeRef("StateFlow", listOf(argType))
                }
            }
        }

        return null
    }

    private fun literalType(token: Token): KotlinTypeRef? = when {
        token.kind == TokenKind.STRING -> KotlinTypeRef("String")
        token.kind == TokenKind.IDENTIFIER && (token.text == "true" || token.text == "false") -> KotlinTypeRef("Boolean")
        token.kind == TokenKind.LITERAL && token.text.firstOrNull()?.isDigit() == true -> {
            val t = token.text.lowercase()
            when {
                t.endsWith("l") -> KotlinTypeRef("Long")
                t.endsWith("f") && !t.startsWith("0x") -> KotlinTypeRef("Float")
                '.' in t || 'e' in t && !t.startsWith("0x") -> KotlinTypeRef("Double")
                else -> KotlinTypeRef("Int")
            }
        }
        else -> null
    }

    private fun asFlowType(typeRef: KotlinTypeRef): Pair<FlowKind, KotlinTypeRef>? {
        if (typeRef.isNullable) return null
        val simple = typeRef.name.substringAfterLast('.')
        val elem = typeRef.typeArguments.firstOrNull() ?: return null
        val kind = when (simple) {
            "StateFlow", "MutableStateFlow" -> FlowKind.STATE_FLOW
            "SharedFlow", "MutableSharedFlow" -> FlowKind.SHARED_FLOW
            "Flow" -> FlowKind.FLOW
            else -> return null
        }
        return kind to elem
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
            if (current().kind != TokenKind.IDENTIFIER) { advance(); continue }
            val pName = current().text
            advance()
            val bound = if (current().kind == TokenKind.COLON) { advance(); parseTypeRef() } else null
            params += KotlinTypeParameter(pName, variance, bound)
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.GT) advance()
        return params
    }

    private fun parseSupertypeList(): List<KotlinTypeRef> {
        val result = mutableListOf<KotlinTypeRef>()
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE || current().kind == TokenKind.RBRACE || checkIdentifier("where")) break
            skipAnnotations()
            val ref = parseTypeRef() ?: break
            result += ref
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
        return result
    }

    private fun parseTypeRef(): KotlinTypeRef? {
        skipAnnotations()
        if (current().kind == TokenKind.STAR) {
            advance()
            return KotlinTypeRef("*", isStarProjection = true)
        }
        if (current().kind == TokenKind.IDENTIFIER && (current().text == "out" || current().text == "in")) advance()
        if (checkIdentifier("suspend")) advance()
        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.ARROW) { advance(); parseTypeRef() }
            val nullable = if (current().kind == TokenKind.QUESTION) { advance(); true } else false
            return KotlinTypeRef("Function", isNullable = nullable)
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

    private fun collectExpressionUntilNextDecl(): List<Token> {
        val collected = mutableListOf<Token>()
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.SEMICOLON) {
                advance()
                break
            }
            if (current().line > line && isDeclarationStart()) {
                break
            }
            when (current().kind) {
                TokenKind.LBRACE -> {
                    val start = idx
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                    collected += tokens.subList(start, idx)
                    line = tokens[idx - 1].line
                }
                TokenKind.LPAREN -> {
                    val start = idx
                    skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                    collected += tokens.subList(start, idx)
                    line = tokens[idx - 1].line
                }
                TokenKind.LBRACKET -> {
                    val start = idx
                    skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
                    collected += tokens.subList(start, idx)
                    line = tokens[idx - 1].line
                }
                else -> {
                    collected += current()
                    line = current().line
                    advance()
                }
            }
        }
        return collected
    }

    private fun skipPropertyAccessorsIfPresent() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if ((checkIdentifier("get") || checkIdentifier("set")) && peek(1).kind == TokenKind.LPAREN) {
                advance()
                skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) {
                    advance()
                    collectExpressionUntilNextDecl()
                } else if (current().kind == TokenKind.LBRACE) {
                    skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                }
            } else {
                break
            }
        }
    }

    private fun skipRestOfProperty() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.EQUALS) {
                advance()
                collectExpressionUntilNextDecl()
                return
            }
            if (current().kind == TokenKind.LBRACE) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                return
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
                TokenKind.EQUALS -> { advance(); collectExpressionUntilNextDecl(); return }
                TokenKind.LPAREN -> { skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN); line = tokens[idx - 1].line }
                else -> {
                    if (current().line > line && isDeclarationStart()) return
                    line = current().line
                    advance()
                }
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
