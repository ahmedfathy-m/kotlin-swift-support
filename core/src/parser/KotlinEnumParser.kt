package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinEnumDecl
import com.fathy.kotlinswiftsupport.model.KotlinEnumEntry
import com.fathy.kotlinswiftsupport.model.KotlinEnumFunction
import com.fathy.kotlinswiftsupport.model.KotlinEnumFunctionParam
import com.fathy.kotlinswiftsupport.model.KotlinEnumProperty
import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.Visibility

/**
 * Scans Kotlin sources for public `enum class` declarations, extracting their entries (with
 * ordinal order), public primary-constructor and body properties, and public non-`suspend`
 * methods so `KotlinEnumGenerator` can bridge them to native Swift `enum`s.
 */
internal class KotlinEnumParser {

    fun parseFiles(sources: List<String>): List<KotlinEnumDecl> {
        val enums = mutableListOf<KotlinEnumDecl>()
        for (source in sources) {
            val tokens = KotlinLexer(source).tokenize()
            enums += SingleFileKotlinEnumParser(tokens).parseFile()
        }
        return enums.sortedBy { it.fqName }
    }
}

private class SingleFileKotlinEnumParser(
    private val tokens: List<Token>,
) {
    private var idx = 0
    private var packageName = ""
    private val enums = mutableListOf<KotlinEnumDecl>()

    fun parseFile(): List<KotlinEnumDecl> {
        while (!isAtEnd()) {
            skipAnnotations()
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> skipLine()
                else -> parseTopLevelOrMember(enclosingNames = emptyList())
            }
        }
        return enums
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
            checkIdentifier("class") -> parseClassOrEnum(modifiers, enclosingNames)
            checkIdentifier("interface") -> parseContainerDecl(modifiers, enclosingNames)
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseContainerDecl(modifiers, enclosingNames)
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

    private fun parseClassOrEnum(
        modifiers: Set<String>,
        enclosingNames: List<String>,
    ) {
        if ("enum" !in modifiers) {
            parseContainerDecl(modifiers, enclosingNames)
            return
        }

        advance() // class
        if (current().kind != TokenKind.IDENTIFIER) return
        val name = current().text
        advance()

        val visibility = visibilityOf(modifiers)
        val properties = mutableListOf<KotlinEnumProperty>()
        val functions = mutableListOf<KotlinEnumFunction>()
        val entries = mutableListOf<KotlinEnumEntry>()

        // Primary constructor properties
        parsePrimaryConstructorProps(properties)

        // Supertypes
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

        if (current().kind == TokenKind.LBRACE) {
            advance() // {
            parseEnumEntries(entries)

            // Parse enum body members after `;` (if any).
            val nestedScope = enclosingNames + name
            while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                skipAnnotations()
                if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                val memberMods = readModifiers()
                when {
                    checkIdentifier("class") -> parseClassOrEnum(memberMods, nestedScope)
                    checkIdentifier("interface") -> parseContainerDecl(memberMods, nestedScope)
                    checkIdentifier("object") -> {
                        if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                            advance()
                            skipUntilBodyAndSkipBody()
                        } else if ("companion" in memberMods) {
                            advance()
                            if (current().kind == TokenKind.IDENTIFIER) advance()
                            skipUntilBodyAndSkipBody()
                        } else {
                            parseContainerDecl(memberMods, nestedScope)
                        }
                    }
                    checkIdentifier("val") || checkIdentifier("var") -> {
                        parseBodyProperty(memberMods, properties)
                    }
                    checkIdentifier("fun") -> {
                        parseBodyFunction(memberMods, functions)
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

        if (visibility == Visibility.PUBLIC) {
            enums += KotlinEnumDecl(
                simpleName = name,
                packageName = packageName,
                enclosingNames = enclosingNames,
                entries = entries,
                properties = properties,
                functions = functions,
            )
        }
    }

    private fun parseContainerDecl(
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

        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC && !isCompanion && "annotation" !in modifiers

        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        // Skip primary constructor if present.
        val savedIdx = idx
        skipAnnotations()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) advance()
        if (checkIdentifier("constructor")) advance()
        if (current().kind == TokenKind.LPAREN) {
            skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
        } else {
            idx = savedIdx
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

        if (current().kind == TokenKind.LBRACE) {
            if (!isPublic) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance() // {
                val nestedScope = enclosingNames + name
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    parseTopLevelOrMember(nestedScope)
                }
                if (current().kind == TokenKind.RBRACE) advance()
            }
        }
    }

    private fun parseEnumEntries(entries: MutableList<KotlinEnumEntry>) {
        var ordinal = 0
        while (!isAtEnd() && current().kind != TokenKind.RBRACE && current().kind != TokenKind.SEMICOLON) {
            skipAnnotations()
            if (isAtEnd() || current().kind == TokenKind.RBRACE || current().kind == TokenKind.SEMICOLON) break
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val entryName = current().text
            advance()
            entries += KotlinEnumEntry(name = entryName, ordinal = ordinal++)

            // Optional constructor arguments `(...)`
            if (current().kind == TokenKind.LPAREN) {
                skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            }
            // Optional anonymous entry body `{ ... }`
            if (current().kind == TokenKind.LBRACE) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            }
            if (current().kind == TokenKind.COMMA) {
                advance()
            }
        }
        if (current().kind == TokenKind.SEMICOLON) {
            advance()
        }
    }

    private fun parsePrimaryConstructorProps(properties: MutableList<KotlinEnumProperty>) {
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
            val typeRef = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipToNextParamOrEnd()
            }
            if (isProp && typeRef != null && visibilityOf(mods) == Visibility.PUBLIC &&
                !isFlowType(typeRef) && propName !in RESERVED_ENUM_PROPERTIES
            ) {
                properties += KotlinEnumProperty(
                    name = propName,
                    type = typeRef,
                    isMutable = isMutable,
                )
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
    }

    private fun parseBodyProperty(
        modifiers: Set<String>,
        properties: MutableList<KotlinEnumProperty>,
    ) {
        val isVar = checkIdentifier("var")
        advance() // val / var
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        // Skip extension properties.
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
        if (typeRef == null && current().kind == TokenKind.EQUALS) {
            typeRef = inferSimpleLiteralTypeAfterEquals()
        }
        val hasRestrictedSetter = skipRestOfProperty()

        if (typeRef != null && visibilityOf(modifiers) == Visibility.PUBLIC &&
            !isFlowType(typeRef) && propName !in RESERVED_ENUM_PROPERTIES
        ) {
            properties += KotlinEnumProperty(
                name = propName,
                type = typeRef,
                isMutable = isVar && !hasRestrictedSetter,
            )
        }
    }

    private fun parseBodyFunction(
        modifiers: Set<String>,
        functions: MutableList<KotlinEnumFunction>,
    ) {
        advance() // fun
        val isSuspend = "suspend" in modifiers
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC
        val isGenericFun = current().kind == TokenKind.LT
        if (isGenericFun) skipBalanced(TokenKind.LT, TokenKind.GT)

        // Skip extension functions.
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

        if (!isPublic || isSuspend || isGenericFun) return
        if (funName in SKIPPED_ENUM_FUNCTIONS) return
        if (returnType != null && isFlowType(returnType)) return
        if (params.any { isFlowType(it.type) }) return

        functions += KotlinEnumFunction(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
        )
    }

    private fun parseFunctionParams(): List<KotlinEnumFunctionParam> {
        advance() // (
        val params = mutableListOf<KotlinEnumFunctionParam>()
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) advance()
            if (current().kind != TokenKind.IDENTIFIER) {
                skipToNextParamOrEnd()
                continue
            }
            val pName = current().text
            advance()
            val pType = if (current().kind == TokenKind.COLON) {
                advance()
                parseTypeRef()
            } else {
                null
            }
            val defaultExpr = if (current().kind == TokenKind.EQUALS) {
                advance()
                captureDefaultExprUntilParamEnd()
            } else {
                null
            }
            if (pType != null) {
                params += KotlinEnumFunctionParam(name = pName, type = pType, rawDefaultExpr = defaultExpr)
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return params
    }

    private fun inferSimpleLiteralTypeAfterEquals(): KotlinTypeRef? {
        var offset = 1
        var hasUnarySign = false
        if (peek(offset).kind == TokenKind.SYMBOL && (peek(offset).text == "-" || peek(offset).text == "+")) {
            hasUnarySign = true
            offset++
        }
        val tok = peek(offset)
        val after = peek(offset + 1)
        val endsExpr = after.kind == TokenKind.EOF ||
            after.kind == TokenKind.RBRACE ||
            after.kind == TokenKind.SEMICOLON ||
            after.line > tok.line
        if (!endsExpr) return null

        return when (tok.kind) {
            TokenKind.STRING -> if (!hasUnarySign) KotlinTypeRef("String") else null
            TokenKind.IDENTIFIER -> if (!hasUnarySign && (tok.text == "true" || tok.text == "false")) KotlinTypeRef("Boolean") else null
            TokenKind.LITERAL -> {
                val raw = tok.text
                if (raw.startsWith("'") && raw.endsWith("'") && !hasUnarySign) return KotlinTypeRef("Char")
                val lower = raw.lowercase()
                when {
                    lower.endsWith("ul") || lower.endsWith("lu") -> KotlinTypeRef("ULong")
                    lower.endsWith("u") -> KotlinTypeRef("UInt")
                    lower.endsWith("l") -> KotlinTypeRef("Long")
                    lower.endsWith("f") -> KotlinTypeRef("Float")
                    '.' in lower || 'e' in lower -> KotlinTypeRef("Double")
                    else -> KotlinTypeRef("Int")
                }
            }
            else -> null
        }
    }

    private fun isFlowType(typeRef: KotlinTypeRef): Boolean =
        typeRef.name.substringAfterLast('.') in FLOW_TYPE_NAMES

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

    private fun skipRestOfProperty(): Boolean {
        var hasRestrictedSetter = false
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.EQUALS) {
                advance()
                skipExprUntilNextDecl()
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
        val RESERVED_ENUM_PROPERTIES = setOf("name", "ordinal")
        val SKIPPED_ENUM_FUNCTIONS = setOf("toString", "equals", "hashCode", "compareTo", "values", "valueOf")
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
