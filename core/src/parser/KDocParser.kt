package com.fathy.kotlinswiftsupport.parser

import com.fathy.kotlinswiftsupport.model.KDocComment
import com.fathy.kotlinswiftsupport.model.KDocIndex
import com.fathy.kotlinswiftsupport.swift.DocCFormatter

/**
 * Single-pass Kotlin KDoc scanner producing a [KDocIndex] for types, enum entries, primary
 * constructor properties, body properties, member functions, and top-level declarations.
 */
internal class KDocParser {

    fun parseSources(sources: List<ScannedSource>): KDocIndex {
        val types = linkedMapOf<String, KDocComment>()
        val members = linkedMapOf<Pair<String, String>, KDocComment>()
        val functionsByArity = linkedMapOf<Triple<String, String, Int>, KDocComment>()
        val topLevel = linkedMapOf<Pair<String, String>, KDocComment>()
        val topLevelFunctionsByArity = linkedMapOf<Triple<String, String, Int>, KDocComment>()

        for (source in sources) {
            val tokens = KotlinLexer(source.content, includeKDoc = true).tokenize()
            val fileNameStem = source.path
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .removeSuffix(".kt")
            SingleFileKDocScanner(
                tokens = tokens,
                fileNameStem = fileNameStem,
                types = types,
                members = members,
                functionsByArity = functionsByArity,
                topLevel = topLevel,
                topLevelFunctionsByArity = topLevelFunctionsByArity,
            ).parseFile()
        }

        return KDocIndex(
            types = types,
            members = members,
            functionsByArity = functionsByArity,
            topLevel = topLevel,
            topLevelFunctionsByArity = topLevelFunctionsByArity,
        )
    }
}

private class SingleFileKDocScanner(
    private val tokens: List<Token>,
    private val fileNameStem: String,
    private val types: MutableMap<String, KDocComment>,
    private val members: MutableMap<Pair<String, String>, KDocComment>,
    private val functionsByArity: MutableMap<Triple<String, String, Int>, KDocComment>,
    private val topLevel: MutableMap<Pair<String, String>, KDocComment>,
    private val topLevelFunctionsByArity: MutableMap<Triple<String, String, Int>, KDocComment>,
) {
    private var idx = 0
    private var packageName = ""

    fun parseFile() {
        while (!isAtEnd()) {
            val kdoc = consumeLeadingKDoc()
            if (isAtEnd()) break

            when {
                current().kind == TokenKind.AT &&
                    peek(1).kind == TokenKind.IDENTIFIER &&
                    peek(1).text == "file" &&
                    peek(2).kind == TokenKind.COLON -> {
                    skipSingleAnnotation()
                }
                checkIdentifier("package") -> parsePackage()
                checkIdentifier("import") -> skipLine()
                else -> parseTopLevel(kdoc)
            }
        }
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

    private fun parseTopLevel(leadingKDoc: String?) {
        val (kdoc, modifiers) = readKDocAnnotationsAndModifiers(leadingKDoc)
        if (isAtEnd() || current().kind == TokenKind.RBRACE) return

        when {
            checkIdentifier("class") -> parseTypeDecl(isEnum = "enum" in modifiers, isCompanion = false, kdoc = kdoc, enclosingNames = emptyList())
            checkIdentifier("interface") -> parseTypeDecl(isEnum = false, isCompanion = false, kdoc = kdoc, enclosingNames = emptyList())
            checkIdentifier("object") -> {
                if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                    advance()
                    skipUntilBodyAndSkipBody()
                } else {
                    parseTypeDecl(isEnum = false, isCompanion = false, kdoc = kdoc, enclosingNames = emptyList())
                }
            }
            checkIdentifier("fun") -> parseFunction(ownerFqName = null, kdoc = kdoc)
            checkIdentifier("val") || checkIdentifier("var") -> parseProperty(ownerFqName = null, kdoc = kdoc)
            checkIdentifier("typealias") -> skipRestOfProperty()
            else -> {
                if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                else advance()
            }
        }
    }

    private fun parseTypeDecl(
        isEnum: Boolean,
        isCompanion: Boolean,
        kdoc: String?,
        enclosingNames: List<String>,
    ) {
        advance() // class / interface / object
        val name = if (current().kind == TokenKind.IDENTIFIER) {
            current().text.also { advance() }
        } else if (isCompanion) {
            "Companion"
        } else {
            return
        }

        if (current().kind == TokenKind.LT) {
            skipBalanced(TokenKind.LT, TokenKind.GT)
        }

        val relativeQualified = (enclosingNames + name).joinToString(".")
        val fqName = if (packageName.isEmpty()) relativeQualified else "$packageName.$relativeQualified"

        if (!isCompanion && kdoc != null) {
            DocCFormatter.parseKDoc(kdoc)?.let { types[fqName] = it }
        }

        if (!isCompanion) {
            parsePrimaryConstructorKDocs(fqName)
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
            if (isCompanion) {
                skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                return
            }
            advance() // {
            if (isEnum) {
                parseEnumEntries(fqName)
            }
            val nestedScope = enclosingNames + name
            while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
                val (memberKDoc, memberMods) = readKDocAnnotationsAndModifiers(null)
                if (isAtEnd() || current().kind == TokenKind.RBRACE) break

                when {
                    checkIdentifier("class") -> parseTypeDecl(
                        isEnum = "enum" in memberMods,
                        isCompanion = false,
                        kdoc = memberKDoc,
                        enclosingNames = nestedScope,
                    )
                    checkIdentifier("interface") -> parseTypeDecl(
                        isEnum = false,
                        isCompanion = false,
                        kdoc = memberKDoc,
                        enclosingNames = nestedScope,
                    )
                    checkIdentifier("object") -> {
                        if (peek(1).kind == TokenKind.COLON || peek(1).kind == TokenKind.LBRACE) {
                            advance()
                            skipUntilBodyAndSkipBody()
                        } else {
                            parseTypeDecl(
                                isEnum = false,
                                isCompanion = "companion" in memberMods,
                                kdoc = memberKDoc,
                                enclosingNames = nestedScope,
                            )
                        }
                    }
                    checkIdentifier("val") || checkIdentifier("var") -> parseProperty(ownerFqName = fqName, kdoc = memberKDoc)
                    checkIdentifier("fun") -> parseFunction(ownerFqName = fqName, kdoc = memberKDoc)
                    checkIdentifier("init") || checkIdentifier("constructor") || checkIdentifier("typealias") -> skipNonTypeDeclaration()
                    else -> {
                        if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
                        else advance()
                    }
                }
            }
            if (current().kind == TokenKind.RBRACE) advance()
        }
    }

    private fun parsePrimaryConstructorKDocs(ownerFqName: String) {
        val savedIdx = idx
        skipKDocsAndAnnotations()
        while (current().kind == TokenKind.IDENTIFIER && current().text in VISIBILITY_MODIFIERS) advance()
        if (checkIdentifier("constructor")) advance()
        if (current().kind != TokenKind.LPAREN) {
            idx = savedIdx
            return
        }

        advance() // (
        while (!isAtEnd() && current().kind != TokenKind.RPAREN) {
            val (paramKDoc, _) = readKDocAnnotationsAndModifiers(null, paramMode = true)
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
            skipToNextParamOrEnd()
            if (isProp && paramKDoc != null) {
                DocCFormatter.parseKDoc(paramKDoc)?.let { members[ownerFqName to propName] = it }
            }
            if (current().kind == TokenKind.COMMA) advance()
        }
        if (current().kind == TokenKind.RPAREN) advance()
    }

    private fun parseEnumEntries(enumFqName: String) {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE && current().kind != TokenKind.SEMICOLON) {
            val entryKDoc = consumeKDocAndAnnotations()
            if (isAtEnd() || current().kind == TokenKind.RBRACE || current().kind == TokenKind.SEMICOLON) break
            if (current().kind != TokenKind.IDENTIFIER) {
                advance()
                continue
            }
            val entryName = current().text
            advance()
            if (entryKDoc != null) {
                DocCFormatter.parseKDoc(entryKDoc)?.let { members[enumFqName to entryName] = it }
            }
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (current().kind == TokenKind.LBRACE) skipBalanced(TokenKind.LBRACE, TokenKind.RBRACE)
            if (current().kind == TokenKind.COMMA) {
                advance()
            } else if (current().kind == TokenKind.SEMICOLON) {
                advance()
                return
            } else {
                break
            }
        }
        if (current().kind == TokenKind.SEMICOLON) advance()
    }

    private fun parseProperty(ownerFqName: String?, kdoc: String?) {
        advance() // val / var
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        // Top-level extension properties (`val Foo<*>.bar`) are keyed `Foo.bar`; member extensions are skipped.
        val isExtension = current().kind != TokenKind.IDENTIFIER || peek(1).kind == TokenKind.DOT || peek(1).kind == TokenKind.LT
        if (isExtension && ownerFqName != null) {
            skipRestOfProperty()
            return
        }
        val nameParts = mutableListOf<String>()
        while (current().kind == TokenKind.IDENTIFIER) {
            nameParts += current().text
            advance()
            if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
            if (current().kind != TokenKind.DOT) break
            advance()
        }
        val propName = nameParts.joinToString(".")
        skipRestOfProperty()

        if (kdoc != null) {
            DocCFormatter.parseKDoc(kdoc)?.let { parsed ->
                if (ownerFqName != null) {
                    members[ownerFqName to propName] = parsed
                } else if (fileNameStem.isNotEmpty()) {
                    topLevel[fileNameStem to propName] = parsed
                }
            }
        }
    }

    private fun parseFunction(ownerFqName: String?, kdoc: String?) {
        advance() // fun
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        // Skip extension functions (`fun Foo.bar(...)`)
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
        val paramCount = countFunctionParams()
        skipRestOfFunction()

        if (kdoc != null) {
            DocCFormatter.parseKDoc(kdoc)?.let { parsed ->
                if (ownerFqName != null) {
                    functionsByArity[Triple(ownerFqName, funName, paramCount)] = parsed
                    members.putIfAbsent(ownerFqName to funName, parsed)
                } else if (fileNameStem.isNotEmpty()) {
                    topLevelFunctionsByArity[Triple(fileNameStem, funName, paramCount)] = parsed
                    topLevel.putIfAbsent(fileNameStem to funName, parsed)
                }
            }
        }
    }

    private fun countFunctionParams(): Int {
        advance() // (
        var count = 0
        var hasContent = false
        var paren = 0
        var bracket = 0
        var angle = 0
        var brace = 0
        while (!isAtEnd()) {
            val tok = current()
            if (tok.kind == TokenKind.RPAREN && paren == 0 && bracket == 0 && angle == 0 && brace == 0) {
                advance()
                return if (hasContent) count + 1 else 0
            }
            when (tok.kind) {
                TokenKind.LPAREN -> { paren++; hasContent = true }
                TokenKind.RPAREN -> paren--
                TokenKind.LBRACKET -> { bracket++; hasContent = true }
                TokenKind.RBRACKET -> bracket--
                TokenKind.LT -> { angle++; hasContent = true }
                TokenKind.GT -> if (angle > 0) angle--
                TokenKind.LBRACE -> { brace++; hasContent = true }
                TokenKind.RBRACE -> brace--
                TokenKind.COMMA -> if (paren == 0 && bracket == 0 && angle == 0 && brace == 0) {
                    count++
                    hasContent = false
                }
                TokenKind.KDOC -> Unit
                else -> hasContent = true
            }
            advance()
        }
        return if (hasContent) count + 1 else 0
    }

    private fun consumeLeadingKDoc(): String? {
        var last: String? = null
        while (!isAtEnd() && current().kind == TokenKind.KDOC) {
            last = current().text
            advance()
        }
        return last
    }

    private fun consumeKDocAndAnnotations(): String? {
        var last: String? = null
        while (!isAtEnd()) {
            when (current().kind) {
                TokenKind.KDOC -> {
                    last = current().text
                    advance()
                }
                TokenKind.AT -> skipSingleAnnotation()
                else -> return last
            }
        }
        return last
    }

    private fun skipKDocsAndAnnotations() {
        while (!isAtEnd()) {
            when (current().kind) {
                TokenKind.KDOC -> advance()
                TokenKind.AT -> skipSingleAnnotation()
                else -> return
            }
        }
    }

    private fun readKDocAnnotationsAndModifiers(
        initialKDoc: String?,
        paramMode: Boolean = false,
    ): Pair<String?, Set<String>> {
        var kdoc = initialKDoc
        val mods = mutableSetOf<String>()
        val allowed = if (paramMode) PARAM_MODIFIERS else ALL_MODIFIERS
        while (!isAtEnd()) {
            when {
                current().kind == TokenKind.KDOC -> {
                    kdoc = current().text
                    advance()
                }
                current().kind == TokenKind.AT -> skipSingleAnnotation()
                current().kind == TokenKind.IDENTIFIER && current().text in allowed -> {
                    if (!paramMode && current().text == "fun" && peek(1).text != "interface") break
                    mods += current().text
                    advance()
                }
                else -> break
            }
        }
        return kdoc to mods
    }

    private fun skipSingleAnnotation() {
        if (current().kind != TokenKind.AT) return
        advance()
        if (current().kind == TokenKind.IDENTIFIER && peek(1).kind == TokenKind.COLON) {
            advance()
            advance()
        }
        if (current().kind == TokenKind.LBRACKET) {
            skipBalanced(TokenKind.LBRACKET, TokenKind.RBRACKET)
            return
        }
        if (current().kind == TokenKind.IDENTIFIER) {
            advance()
            while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
                advance()
                advance()
            }
        }
        if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
        if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
    }

    private fun skipSupertypeList() {
        while (!isAtEnd()) {
            if (current().kind == TokenKind.LBRACE ||
                current().kind == TokenKind.RBRACE ||
                current().kind == TokenKind.KDOC ||
                checkIdentifier("where")
            ) {
                break
            }
            while (current().kind == TokenKind.AT) skipSingleAnnotation()
            if (current().kind != TokenKind.IDENTIFIER) break
            // Supertype name (`Foo`, `pkg.Foo`, `Outer.Inner`)
            advance()
            while (current().kind == TokenKind.DOT && peek(1).kind == TokenKind.IDENTIFIER) {
                advance()
                advance()
            }
            if (current().kind == TokenKind.LT) skipBalanced(TokenKind.LT, TokenKind.GT)
            if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
            if (checkIdentifier("by")) {
                advance()
                while (!isAtEnd() &&
                    current().kind != TokenKind.COMMA &&
                    current().kind != TokenKind.LBRACE &&
                    current().kind != TokenKind.RBRACE &&
                    current().kind != TokenKind.KDOC &&
                    !checkIdentifier("where") &&
                    !isDeclarationStart()
                ) {
                    if (current().kind == TokenKind.LPAREN) skipBalanced(TokenKind.LPAREN, TokenKind.RPAREN)
                    else advance()
                }
            }
            if (current().kind == TokenKind.COMMA) {
                advance()
            } else {
                break
            }
        }
    }

    private fun skipRestOfProperty() {
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.KDOC) return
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
            if (isDeclarationStart()) return
            advance()
        }
    }

    private fun skipRestOfFunction() {
        var line = if (!isAtEnd()) current().line else -1
        while (!isAtEnd() && current().kind != TokenKind.RBRACE) {
            if (current().kind == TokenKind.KDOC) return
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
            if (current().kind == TokenKind.KDOC) return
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
        if (tok.kind == TokenKind.KDOC || tok.kind == TokenKind.AT) return true
        if (tok.kind != TokenKind.IDENTIFIER) return false
        return tok.text in DECL_START_KEYWORDS
    }

    private fun current(): Token = tokens[idx]
    private fun peek(offset: Int): Token = tokens.getOrElse(idx + offset) { tokens.last() }
    private fun isAtEnd(): Boolean = current().kind == TokenKind.EOF
    private fun advance(): Token = tokens[idx++]
    private fun checkIdentifier(text: String): Boolean = current().kind == TokenKind.IDENTIFIER && current().text == text

    companion object {
        private val VISIBILITY_MODIFIERS = setOf("public", "private", "internal", "protected")
        private val PARAM_MODIFIERS = setOf("public", "private", "internal", "protected", "override", "open", "final", "vararg", "noinline", "crossinline")
        private val ALL_MODIFIERS = setOf(
            "public", "private", "internal", "protected",
            "open", "final", "abstract", "sealed", "data", "inner", "enum", "annotation", "value", "inline",
            "companion", "override", "lateinit", "const", "suspend", "tailrec", "operator", "infix", "external",
            "expect", "actual", "fun",
        )
        private val DECL_START_KEYWORDS = ALL_MODIFIERS + setOf("class", "interface", "object", "fun", "val", "var", "init", "constructor", "typealias")
    }
}
