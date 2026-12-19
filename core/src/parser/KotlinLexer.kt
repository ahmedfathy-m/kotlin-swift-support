package com.fathy.kotlinswiftsupport.parser

internal enum class TokenKind {
    IDENTIFIER,
    LPAREN,
    RPAREN,
    LBRACE,
    RBRACE,
    LT,
    GT,
    LBRACKET,
    RBRACKET,
    COLON,
    COMMA,
    DOT,
    QUESTION,
    EQUALS,
    AT,
    SEMICOLON,
    STAR,
    ARROW,
    STRING,
    LITERAL,
    SYMBOL,
    KDOC,
    EOF,
}

internal data class Token(
    val kind: TokenKind,
    val text: String,
    val line: Int,
)

internal class KotlinLexer(
    private val source: String,
    private val includeKDoc: Boolean = false,
) {
    private var pos = 0
    private var line = 1

    fun tokenize(): List<Token> {
        val tokens = mutableListOf<Token>()
        while (pos < source.length) {
            skipWhitespaceAndComments(tokens)
            if (pos >= source.length) break

            val startLine = line
            val ch = source[pos]

            when {
                ch == '`' -> tokens += readBacktickIdentifier(startLine)
                ch == '"' -> tokens += readString(startLine)
                ch == '\'' -> tokens += readCharLiteral(startLine)
                ch == '(' -> { pos++; tokens += Token(TokenKind.LPAREN, "(", startLine) }
                ch == ')' -> { pos++; tokens += Token(TokenKind.RPAREN, ")", startLine) }
                ch == '{' -> { pos++; tokens += Token(TokenKind.LBRACE, "{", startLine) }
                ch == '}' -> { pos++; tokens += Token(TokenKind.RBRACE, "}", startLine) }
                ch == '<' -> { pos++; tokens += Token(TokenKind.LT, "<", startLine) }
                ch == '>' -> { pos++; tokens += Token(TokenKind.GT, ">", startLine) }
                ch == '[' -> { pos++; tokens += Token(TokenKind.LBRACKET, "[", startLine) }
                ch == ']' -> { pos++; tokens += Token(TokenKind.RBRACKET, "]", startLine) }
                ch == ':' -> { pos++; tokens += Token(TokenKind.COLON, ":", startLine) }
                ch == ',' -> { pos++; tokens += Token(TokenKind.COMMA, ",", startLine) }
                ch == '.' -> { pos++; tokens += Token(TokenKind.DOT, ".", startLine) }
                ch == '?' -> { pos++; tokens += Token(TokenKind.QUESTION, "?", startLine) }
                ch == '=' -> { pos++; tokens += Token(TokenKind.EQUALS, "=", startLine) }
                ch == '@' -> { pos++; tokens += Token(TokenKind.AT, "@", startLine) }
                ch == ';' -> { pos++; tokens += Token(TokenKind.SEMICOLON, ";", startLine) }
                ch == '*' -> { pos++; tokens += Token(TokenKind.STAR, "*", startLine) }
                ch == '-' && peek(1) == '>' -> {
                    pos += 2
                    tokens += Token(TokenKind.ARROW, "->", startLine)
                }
                ch.isDigit() -> tokens += readNumber(startLine)
                ch == '_' || ch.isLetter() -> tokens += readIdentifier(startLine)
                else -> {
                    pos++
                    tokens += Token(TokenKind.SYMBOL, ch.toString(), startLine)
                }
            }
        }
        tokens += Token(TokenKind.EOF, "", line)
        return tokens
    }

    private fun skipWhitespaceAndComments(tokens: MutableList<Token>) {
        while (pos < source.length) {
            val ch = source[pos]
            when {
                ch == '\n' -> {
                    line++
                    pos++
                }
                ch.isWhitespace() -> pos++
                ch == '/' && peek(1) == '/' -> {
                    pos += 2
                    while (pos < source.length && source[pos] != '\n') pos++
                }
                ch == '/' && peek(1) == '*' -> {
                    val startPos = pos
                    val startLine = line
                    val isKDoc = includeKDoc && peek(2) == '*' && peek(3) != '/'
                    pos += 2
                    var depth = 1
                    while (pos < source.length && depth > 0) {
                        when {
                            source[pos] == '\n' -> { line++; pos++ }
                            source[pos] == '/' && peek(1) == '*' -> { depth++; pos += 2 }
                            source[pos] == '*' && peek(1) == '/' -> { depth--; pos += 2 }
                            else -> pos++
                        }
                    }
                    if (isKDoc) {
                        tokens += Token(TokenKind.KDOC, source.substring(startPos, pos), startLine)
                    }
                }
                else -> return
            }
        }
    }

    private fun readIdentifier(startLine: Int): Token {
        val start = pos
        while (pos < source.length && (source[pos] == '_' || source[pos].isLetterOrDigit())) {
            pos++
        }
        return Token(TokenKind.IDENTIFIER, source.substring(start, pos), startLine)
    }

    private fun readBacktickIdentifier(startLine: Int): Token {
        pos++ // opening `
        val start = pos
        while (pos < source.length && source[pos] != '`' && source[pos] != '\n') {
            pos++
        }
        val text = source.substring(start, pos)
        if (pos < source.length && source[pos] == '`') pos++
        return Token(TokenKind.IDENTIFIER, text, startLine)
    }

    private fun readNumber(startLine: Int): Token {
        val start = pos
        while (pos < source.length && (source[pos].isLetterOrDigit() || source[pos] == '_')) {
            pos++
        }
        return Token(TokenKind.LITERAL, source.substring(start, pos), startLine)
    }

    private fun readCharLiteral(startLine: Int): Token {
        val start = pos
        pos++ // opening '
        while (pos < source.length && source[pos] != '\'') {
            if (source[pos] == '\\') pos++
            if (pos < source.length) {
                if (source[pos] == '\n') line++
                pos++
            }
        }
        if (pos < source.length && source[pos] == '\'') pos++
        return Token(TokenKind.LITERAL, source.substring(start, pos), startLine)
    }

    private fun readString(startLine: Int): Token {
        val start = pos
        if (peek(1) == '"' && peek(2) == '"') {
            pos += 3
            while (pos < source.length) {
                if (source[pos] == '\n') {
                    line++
                    pos++
                } else if (source[pos] == '"' && peek(1) == '"' && peek(2) == '"') {
                    // Consume any trailing quotes beyond three (e.g. """foo"""").
                    pos += 3
                    while (pos < source.length && source[pos] == '"') pos++
                    break
                } else {
                    pos++
                }
            }
        } else {
            pos++ // opening "
            while (pos < source.length && source[pos] != '"') {
                when {
                    source[pos] == '\\' -> {
                        pos++
                        if (pos < source.length) {
                            if (source[pos] == '\n') line++
                            pos++
                        }
                    }
                    source[pos] == '$' && peek(1) == '{' -> skipTemplateExpression()
                    source[pos] == '\n' -> { line++; pos++ }
                    else -> pos++
                }
            }
            if (pos < source.length && source[pos] == '"') pos++
        }
        return Token(TokenKind.STRING, source.substring(start, pos), startLine)
    }

    private fun skipTemplateExpression() {
        pos += 2 // ${
        var depth = 1
        while (pos < source.length && depth > 0) {
            when {
                source[pos] == '\n' -> { line++; pos++ }
                source[pos] == '{' -> { depth++; pos++ }
                source[pos] == '}' -> { depth--; pos++ }
                source[pos] == '"' -> readString(line)
                source[pos] == '\'' -> readCharLiteral(line)
                source[pos] == '/' && peek(1) == '/' -> {
                    pos += 2
                    while (pos < source.length && source[pos] != '\n') pos++
                }
                source[pos] == '/' && peek(1) == '*' -> {
                    pos += 2
                    var cDepth = 1
                    while (pos < source.length && cDepth > 0) {
                        when {
                            source[pos] == '\n' -> { line++; pos++ }
                            source[pos] == '/' && peek(1) == '*' -> { cDepth++; pos += 2 }
                            source[pos] == '*' && peek(1) == '/' -> { cDepth--; pos += 2 }
                            else -> pos++
                        }
                    }
                }
                else -> pos++
            }
        }
    }

    private fun peek(offset: Int): Char? {
        val idx = pos + offset
        return if (idx < source.length) source[idx] else null
    }
}
