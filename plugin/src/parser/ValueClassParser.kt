package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KotlinTypeRef
import com.fathy.kotlinswiftsupport.model.KotlinValueClassDecl
import com.fathy.kotlinswiftsupport.model.SealedFunctionParam
import com.fathy.kotlinswiftsupport.model.ValueClassFunction
import com.fathy.kotlinswiftsupport.model.ValueClassProperty
import com.fathy.kotlinswiftsupport.model.Visibility

/**
 * Scans Kotlin sources for public, non-generic `value class` (or `inline class`) declarations
 * wrapping a single non-nullable underlying `val` property, along with their public body
 * properties and methods.
 */
internal class ValueClassParser {

    fun parseFiles(sources: List<String>): List<KotlinValueClassDecl> {
        val decls = mutableListOf<KotlinValueClassDecl>()
        for (source in sources) {
            val tokens = KotlinLexer(source).tokenize()
            decls += SingleFileValueClassParser(tokens).parseFile()
        }
        return decls.sortedBy { it.fqName }
    }
}

private class SingleFileValueClassParser(
    private val tokens: List<Token>,
) {
    private var idx = 0
    private var packageName = ""
    private val imports = mutableMapOf<String, String>()
    private val decls = mutableListOf<KotlinValueClassDecl>()

    fun parseFile(): List<KotlinValueClassDecl> {
        while (!isAtEnd()) {
            skipAnnotations()
            when {
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> parseImport()
                else -> parseTopLevelOrMember(enclosingNames = emptyList())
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
                current().kind == TokenKind.STAR -> { parts += "*"; advance() }
                current().kind == TokenKind.IDENTIFIER -> { parts += current().text; advance() }
                else -> advance()
            }
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
        if (parts.isNotEmpty() && parts.last() != "*") {
            imports[alias ?: parts.last()] = parts.joinToString(".")
        }
    }

    private fun parseTopLevelOrMember(enclosingNames: List<String>) {
        skipAnnotations()
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return
        val modifiers = readModifiers()
        when {
            checkIdentifier("class") -> parseClass(modifiers, enclosingNames)
            checkIdentifier("interface") -> parseContainer(modifiers, enclosingNames)
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseContainer(modifiers, enclosingNames)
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

    private fun parseContainer(modifiers: Set<String>, enclosingNames: List<String>) {
        advance() // interface / object
        val isCompanion = "companion" in modifiers
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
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
            if (isCompanion) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else {
                advance()
                val nested = enclosingNames + name
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    parseTopLevelOrMember(nested)
                }
                if (current().kind == TokenKind.RBRACE) advance()
            }
        }
    }

    private fun parseClass(modifiers: Set<String>, enclosingNames: List<String>) {
        advance() // class
        if (current().kind != TokenKind.IDENTIFIER) return
        val name = current().text
        advance()

        val isGeneric = current().kind == TokenKind.LT
        if (isGeneric) skipBalanced(TokenKind.LT, TokenKind.GT)

        val isValueClass = "value" in modifiers || "inline" in modifiers
        val isPublic = visibilityOf(modifiers) == Visibility.PUBLIC

        val ctorParams = mutableListOf<Triple<String, KotlinTypeRef?, Visibility>>()
        var ctorVisibility = Visibility.PUBLIC
        var allCtorParamsAreVal = true
        if (isValueClass) {
            val parsed = parseValuePrimaryConstructor()
            ctorVisibility = parsed.visibility
            allCtorParamsAreVal = parsed.allVal
            ctorParams += parsed.params
        } else {
            skipOptionalPrimaryConstructor()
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

        val bodyProps = mutableListOf<ValueClassProperty>()
        val bodyFuncs = mutableListOf<ValueClassFunction>()

        if (current().kind == TokenKind.LBRACE) {
            if ("enum" in modifiers) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            } else if (isValueClass) {
                advance() // {
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    skipAnnotations()
                    if (isAtEnd() || current().kind == TokenKind.RBRACE) break
                    val memberMods = readModifiers()
                    when {
                        checkIdentifier("val") || checkIdentifier("var") -> {
                            parseBodyProperty(memberMods, bodyProps)
                        }
                        checkIdentifier("fun") -> {
                            parseBodyFunction(memberMods, bodyFuncs)
                        }
                        checkIdentifier("class") || checkIdentifier("interface") || checkIdentifier("object") -> {
                            skipUntilBodyAndSkipBody()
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
            } else {
                advance() // {
                val nested = enclosingNames + name
                while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                    parseTopLevelOrMember(nested)
                }
                if (current().kind == TokenKind.RBRACE) advance()
            }
        }

        if (isValueClass && isPublic && !isGeneric && ctorVisibility == Visibility.PUBLIC && allCtorParamsAreVal && ctorParams.size == 1) {
            val (propName, underlyingType, propVis) = ctorParams.single()
            if (propVis == Visibility.PUBLIC && underlyingType != null && isSupportedUnderlyingType(underlyingType)) {
                decls += KotlinValueClassDecl(
                    simpleName = name,
                    packageName = packageName,
                    enclosingNames = enclosingNames,
                    propertyName = propName,
                    underlyingType = underlyingType,
                    bodyProperties = bodyProps,
                    functions = bodyFuncs,
                    imports = imports.toMap(),
                )
            }
        }
    }

    private data class ValueCtorResult(
        val visibility: Visibility,
        val allVal: Boolean,
        val params: List<Triple<String, KotlinTypeRef?, Visibility>>,
    )

    private fun parseValuePrimaryConstructor(): ValueCtorResult {
        val savedIdx = idx
        skipAnnotations()
        val ctorMods = mutableSetOf<String>()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) {
            ctorMods += current().text
            advance()
        }
        if (checkIdentifier("constructor")) advance()
        if (current().kind != TokenKind.LPAREN) {
            idx = savedIdx
            return ValueCtorResult(Visibility.PUBLIC, false, emptyList())
        }

        var allVal = true
        val params = mutableListOf<Triple<String, KotlinTypeRef?, Visibility>>()
        advance() // (
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            skipAnnotations()
            val mods = mutableSetOf<String>()
            while (current().kind == TokenKind.IDENTIFIER && current().text in PARAM_MODIFIERS) {
                mods += current().text
                advance()
            }
            if (checkIdentifier("val")) {
                advance()
            } else {
                allVal = false
                if (checkIdentifier("var")) advance()
            }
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
            params += Triple(pName, pType, visibilityOf(mods))
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
        return ValueCtorResult(visibilityOf(ctorMods), allVal, params)
    }

    private fun skipOptionalPrimaryConstructor() {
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

    private fun parseBodyProperty(
        modifiers: Set<String>,
        props: MutableList<ValueClassProperty>,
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
        skipRestOfProperty()

        if (!isVar &&
            typeRef != null &&
            visibilityOf(modifiers) == Visibility.PUBLIC &&
            "override" !in modifiers &&
            !isUnsupportedMemberType(typeRef)
        ) {
            props += ValueClassProperty(name = propName, type = typeRef)
        }
    }

    private fun parseBodyFunction(
        modifiers: Set<String>,
        funcs: MutableList<ValueClassFunction>,
    ) {
        advance() // fun
        val isGeneric = current().kind == TokenKind.LT
        if (isGeneric) skipBalanced(TokenKind.LT, TokenKind.GT)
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

        if (visibilityOf(modifiers) != Visibility.PUBLIC ||
            "suspend" in modifiers ||
            "override" in modifiers ||
            "operator" in modifiers ||
            "infix" in modifiers ||
            "inline" in modifiers ||
            isGeneric
        ) {
            return
        }
        if (returnType != null && isUnsupportedMemberType(returnType)) return
        if (params.any { isUnsupportedMemberType(it.type) }) return

        funcs += ValueClassFunction(
            name = funName,
            params = params,
            returnType = returnType?.takeUnless { it.name == "Unit" && !it.isNullable },
        )
    }

    private fun isSupportedUnderlyingType(typeRef: KotlinTypeRef): Boolean {
        if (typeRef.isNullable || typeRef.isStarProjection || typeRef.typeArguments.isNotEmpty()) return false
        val simple = typeRef.name.substringAfterLast('.')
        return simple !in UNSUPPORTED_UNDERLYING_TYPES
    }

    private fun isUnsupportedMemberType(typeRef: KotlinTypeRef): Boolean {
        if (typeRef.isStarProjection) return true
        val simple = typeRef.name.substringAfterLast('.')
        if (simple in UNSUPPORTED_MEMBER_TYPES) return true
        return typeRef.typeArguments.any { isUnsupportedMemberType(it) }
    }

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
            if ((checkIdentifier("get") || checkIdentifier("set")) &&
                (peek(1).kind == TokenKind.LPAREN || peek(1).kind == TokenKind.SEMICOLON || peek(1).line > current().line)
            ) {
                advance()
                if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                if (current().kind == TokenKind.EQUALS) { advance(); skipExprUntilNextDecl() }
                else if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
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
        val UNSUPPORTED_UNDERLYING_TYPES = setOf(
            "Any", "Unit", "Nothing", "Function",
            "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow",
            "Array", "ByteArray", "ShortArray", "IntArray", "LongArray",
            "FloatArray", "DoubleArray", "BooleanArray", "CharArray",
            "UByteArray", "UShortArray", "UIntArray", "ULongArray",
            "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap",
        )
        val UNSUPPORTED_MEMBER_TYPES = setOf(
            "Flow", "StateFlow", "SharedFlow", "MutableStateFlow", "MutableSharedFlow", "Function",
        )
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
