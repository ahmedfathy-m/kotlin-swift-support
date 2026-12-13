package com.fathy.kotlinswiftsupport.swift

import com.fathy.kotlinswiftsupport.model.KDocComment
import com.fathy.kotlinswiftsupport.model.KDocThrowEntry

/**
 * Parses raw Kotlin KDoc (`/** ... */`) blocks into structured [KDocComment]s and formats them
 * into idiomatic Swift DocC (`///`) documentation comments.
 */
internal object DocCFormatter {

    /**
     * Parses a raw `/** ... */` KDoc string into a structured [KDocComment], returning `null` if
     * the comment has no meaningful content.
     */
    fun parseKDoc(raw: String): KDocComment? {
        val inner = raw.trim()
            .removePrefix("/**")
            .removeSuffix("*/")
        val cleanedLines = inner.lines().map { line ->
            val trimmedStart = line.trimStart()
            when {
                trimmedStart.startsWith("* ") -> trimmedStart.drop(2).trimEnd()
                trimmedStart.startsWith("*") -> trimmedStart.drop(1).trimEnd()
                else -> trimmedStart.trimEnd()
            }
        }.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }

        if (cleanedLines.isEmpty()) return null

        val bodyLines = mutableListOf<String>()
        val params = linkedMapOf<String, String>()
        val properties = linkedMapOf<String, String>()
        var returnDoc: String? = null
        val throwsDocs = mutableListOf<KDocThrowEntry>()
        val seeAlso = mutableListOf<String>()
        val notes = mutableListOf<String>()

        var inFence = false
        var activeTag: String? = null
        var activeTagKey: String? = null
        val activeBuffer = StringBuilder()

        fun flushActiveTag() {
            val tag = activeTag ?: return
            val text = activeBuffer.toString().trim()
            activeBuffer.clear()
            activeTag = null
            val key = activeTagKey
            activeTagKey = null

            when (tag) {
                "param" -> if (!key.isNullOrBlank() && text.isNotEmpty()) params[key] = text
                "property" -> if (!key.isNullOrBlank() && text.isNotEmpty()) properties[key] = text
                "return", "returns" -> if (text.isNotEmpty()) returnDoc = text
                "throws", "exception" -> if (!key.isNullOrBlank() || text.isNotEmpty()) {
                    throwsDocs += KDocThrowEntry(exceptionType = key, description = text)
                }
                "see" -> {
                    val ref = listOfNotNull(key, text.takeIf { it.isNotEmpty() }).joinToString(" ").trim()
                    if (ref.isNotEmpty()) seeAlso += ref
                }
                "deprecated" -> if (text.isNotEmpty()) notes += "Deprecated: $text"
                "since" -> if (text.isNotEmpty()) notes += "Since $text"
                else -> Unit
            }
        }

        for (line in cleanedLines) {
            if (line.trimStart().startsWith("```")) {
                inFence = !inFence
                if (activeTag == null) {
                    bodyLines += line
                } else {
                    if (activeBuffer.isNotEmpty()) activeBuffer.append('\n')
                    activeBuffer.append(line)
                }
                continue
            }

            if (!inFence) {
                val tagMatch = KDOC_TAG_REGEX.matchEntire(line.trimStart())
                if (tagMatch != null) {
                    flushActiveTag()
                    val tag = tagMatch.groupValues[1].lowercase()
                    val rest = tagMatch.groupValues[2].trim()
                    activeTag = tag
                    when (tag) {
                        "param", "property", "throws", "exception" -> {
                            val parts = splitLeadingIdentifier(rest)
                            activeTagKey = parts.first
                            activeBuffer.append(parts.second)
                        }
                        "see" -> {
                            val cleanedRef = rest.removeSurrounding("[", "]")
                            activeTagKey = cleanedRef
                        }
                        else -> activeBuffer.append(rest)
                    }
                    continue
                }
            }

            if (activeTag == null) {
                bodyLines += line
            } else {
                if (line.isNotBlank()) {
                    if (activeBuffer.isNotEmpty()) activeBuffer.append(' ')
                    activeBuffer.append(line.trim())
                }
            }
        }
        flushActiveTag()

        val trimmedBody = bodyLines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        val comment = KDocComment(
            bodyLines = trimmedBody,
            params = params,
            properties = properties,
            returnDoc = returnDoc,
            throwsDocs = throwsDocs,
            seeAlso = seeAlso,
            notes = notes,
        )
        return comment.takeUnless { it.isEmpty }
    }

    /**
     * Appends formatted Swift DocC (`///`) lines for [doc] at [indent] to this [StringBuilder].
     */
    fun StringBuilder.appendDocComment(
        doc: KDocComment?,
        indent: String = "",
        includeParams: Boolean = true,
        includeReturns: Boolean = true,
        paramRenameMap: Map<String, String> = emptyMap(),
    ) {
        if (doc == null || doc.isEmpty) return

        val outputLines = mutableListOf<String>()

        // 1. Summary and body prose (converting KDoc `[Symbol]` links outside code spans/fences).
        var inFence = false
        for (line in doc.bodyLines) {
            if (line.trimStart().startsWith("```")) {
                inFence = !inFence
                outputLines += line
            } else if (inFence) {
                outputLines += line
            } else {
                outputLines += convertInlineKDocLinks(line)
            }
        }

        // 2. DocC callouts (- Parameters:, - Returns:, - Throws:, - Note:, - SeeAlso:)
        val calloutLines = mutableListOf<String>()

        if (includeParams && doc.params.isNotEmpty()) {
            val entries = doc.params.entries.map { (name, desc) ->
                val swiftName = paramRenameMap[name] ?: name
                swiftName to convertInlineKDocLinks(desc)
            }
            if (entries.size == 1) {
                val (name, desc) = entries.first()
                calloutLines += "- Parameter $name: $desc"
            } else {
                calloutLines += "- Parameters:"
                for ((name, desc) in entries) {
                    calloutLines += "  - $name: $desc"
                }
            }
        }

        if (includeReturns && doc.returnDoc != null) {
            calloutLines += "- Returns: ${convertInlineKDocLinks(doc.returnDoc)}"
        }

        for (t in doc.throwsDocs) {
            val desc = convertInlineKDocLinks(t.description)
            val line = when {
                !t.exceptionType.isNullOrBlank() && desc.isNotEmpty() -> "- Throws: `${t.exceptionType}` — $desc"
                !t.exceptionType.isNullOrBlank() -> "- Throws: `${t.exceptionType}`"
                else -> "- Throws: $desc"
            }
            calloutLines += line
        }

        for (note in doc.notes) {
            calloutLines += "- Note: ${convertInlineKDocLinks(note)}"
        }

        for (see in doc.seeAlso) {
            val cleaned = see.removeSurrounding("[", "]")
            calloutLines += "- SeeAlso: `$cleaned`"
        }

        if (calloutLines.isNotEmpty()) {
            if (outputLines.isNotEmpty() && outputLines.last().isNotBlank()) {
                outputLines += ""
            }
            outputLines += calloutLines
        }

        val finalLines = outputLines.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }
        for (line in finalLines) {
            if (line.isBlank()) {
                appendLine("$indent///")
            } else {
                appendLine("$indent/// $line")
            }
        }
    }

    /**
     * Converts KDoc symbol links (`[Symbol]` and `[label][Symbol]`) into backtick-quoted Swift DocC
     * inline code references, leaving standard Markdown links (`[text](url)`), checkboxes (`[x]`),
     * and existing inline code spans (`` `...` ``) intact.
     */
    internal fun convertInlineKDocLinks(line: String): String {
        if ('[' !in line) return line
        val out = StringBuilder(line.length)
        var i = 0
        var inBackticks = false
        while (i < line.length) {
            val ch = line[i]
            if (ch == '`') {
                inBackticks = !inBackticks
                out.append(ch)
                i++
                continue
            }
            if (!inBackticks && ch == '[') {
                val close = line.indexOf(']', i + 1)
                if (close > i + 1) {
                    val inside = line.substring(i + 1, close)
                    val nextChar = line.getOrNull(close + 1)
                    // Standard Markdown link `[text](url)` -> keep verbatim.
                    if (nextChar == '(') {
                        out.append(ch)
                        i++
                        continue
                    }
                    // KDoc reference link `[label][Symbol]` -> `label (`Symbol`)`.
                    if (nextChar == '[') {
                        val close2 = line.indexOf(']', close + 2)
                        if (close2 > close + 2) {
                            val target = line.substring(close + 2, close2)
                            if (KDOC_SYMBOL_REGEX.matches(target)) {
                                out.append("$inside (`$target`)")
                                i = close2 + 1
                                continue
                            }
                        }
                    }
                    // Plain KDoc symbol link `[Symbol]` -> `` `Symbol` `` (skip checkboxes like `[x]`).
                    if (KDOC_SYMBOL_REGEX.matches(inside) && inside != "x" && inside != "X") {
                        out.append("`$inside`")
                        i = close + 1
                        continue
                    }
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun splitLeadingIdentifier(input: String): Pair<String?, String> {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null to ""
        val cleaned = if (trimmed.startsWith('[')) {
            val close = trimmed.indexOf(']')
            if (close > 1) {
                return trimmed.substring(1, close) to trimmed.substring(close + 1).trim()
            }
            trimmed
        } else {
            trimmed
        }
        val ws = cleaned.indexOfFirst { it.isWhitespace() }
        return if (ws < 0) {
            cleaned to ""
        } else {
            cleaned.substring(0, ws) to cleaned.substring(ws + 1).trim()
        }
    }

    private val KDOC_TAG_REGEX = Regex("^@([A-Za-z]+)\\b(.*)$")
    private val KDOC_SYMBOL_REGEX = Regex("^[A-Za-z_][A-Za-z0-9_.]*(?:\\(\\))?$")
}
