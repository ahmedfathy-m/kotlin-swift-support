package com.fathy.kotlinswiftsupport.model

internal data class KDocThrowEntry(
    val exceptionType: String?,
    val description: String,
)

/**
 * Parsed representation of a Kotlin KDoc (`/** ... */`) comment, ready for formatting as Swift
 * DocC (`///`) comments.
 */
internal data class KDocComment(
    val bodyLines: List<String>,
    val params: Map<String, String> = emptyMap(),
    val properties: Map<String, String> = emptyMap(),
    val returnDoc: String? = null,
    val throwsDocs: List<KDocThrowEntry> = emptyList(),
    val seeAlso: List<String> = emptyList(),
    val notes: List<String> = emptyList(),
) {
    val isEmpty: Boolean
        get() = bodyLines.isEmpty() &&
            params.isEmpty() &&
            properties.isEmpty() &&
            returnDoc == null &&
            throwsDocs.isEmpty() &&
            seeAlso.isEmpty() &&
            notes.isEmpty()

    companion object {
        fun fromSingleText(text: String): KDocComment =
            KDocComment(bodyLines = text.lines().map { it.trimEnd() }.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() })
    }
}

/**
 * Lookup table of parsed KDoc comments across all scanned Kotlin source files.
 */
internal class KDocIndex(
    private val types: Map<String, KDocComment>,
    private val members: Map<Pair<String, String>, KDocComment>,
    private val functionsByArity: Map<Triple<String, String, Int>, KDocComment>,
    private val topLevel: Map<Pair<String, String>, KDocComment>,
    private val topLevelFunctionsByArity: Map<Triple<String, String, Int>, KDocComment>,
) {
    fun typeDoc(fqName: String): KDocComment? = types[fqName]

    fun enumEntryDoc(enumFqName: String, entryName: String): KDocComment? =
        members[enumFqName to entryName]

    fun propertyDoc(ownerFqName: String, propName: String): KDocComment? {
        members[ownerFqName to propName]?.let { return it }
        val ownerDoc = types[ownerFqName] ?: return null
        val desc = ownerDoc.properties[propName] ?: ownerDoc.params[propName] ?: return null
        return KDocComment.fromSingleText(desc)
    }

    fun functionDoc(ownerFqName: String, funName: String, paramCount: Int): KDocComment? =
        functionsByArity[Triple(ownerFqName, funName, paramCount)]
            ?: members[ownerFqName to funName]

    fun topLevelPropertyDoc(fileNameStem: String, propName: String): KDocComment? =
        topLevel[fileNameStem to propName]

    fun topLevelFunctionDoc(fileNameStem: String, funName: String, paramCount: Int): KDocComment? =
        topLevelFunctionsByArity[Triple(fileNameStem, funName, paramCount)]
            ?: topLevel[fileNameStem to funName]

    /**
     * Builds a constructor DocC comment for `convenience init(...)` on [ownerFqName], combining the
     * class KDoc summary/body with `@param` / `@property` / inline primary-constructor property KDocs.
     */
    fun constructorDoc(ownerFqName: String, paramNames: List<String>): KDocComment? {
        val ownerDoc = types[ownerFqName]
        val mergedParams = linkedMapOf<String, String>()
        for (param in paramNames) {
            val fromInline = members[ownerFqName to param]?.bodyLines
                ?.takeIf { it.isNotEmpty() }
                ?.joinToString(" ") { it.trim() }
            val fromTag = ownerDoc?.params?.get(param) ?: ownerDoc?.properties?.get(param)
            val desc = fromInline ?: fromTag
            if (!desc.isNullOrBlank()) {
                mergedParams[param] = desc
            }
        }
        if (ownerDoc == null && mergedParams.isEmpty()) return null
        val combined = KDocComment(
            bodyLines = ownerDoc?.bodyLines.orEmpty(),
            params = mergedParams,
            seeAlso = ownerDoc?.seeAlso.orEmpty(),
            notes = ownerDoc?.notes.orEmpty(),
        )
        return combined.takeUnless { it.isEmpty }
    }

    /**
     * Builds a DocC comment for a generated `data class` `copy(...)` method when the class or any
     * of its properties has KDoc documentation.
     */
    fun copyDoc(ownerFqName: String, ownerSwiftName: String, paramNames: List<String>): KDocComment? {
        val mergedParams = linkedMapOf<String, String>()
        for (param in paramNames) {
            val doc = propertyDoc(ownerFqName, param) ?: continue
            val desc = doc.bodyLines.joinToString(" ") { it.trim() }.trim()
            if (desc.isNotEmpty()) {
                mergedParams[param] = desc
            }
        }
        if (mergedParams.isEmpty() && types[ownerFqName] == null) return null
        return KDocComment(
            bodyLines = listOf("Returns a copy of this `$ownerSwiftName` with the specified fields replaced."),
            params = mergedParams,
        )
    }

    companion object {
        val EMPTY = KDocIndex(
            types = emptyMap(),
            members = emptyMap(),
            functionsByArity = emptyMap(),
            topLevel = emptyMap(),
            topLevelFunctionsByArity = emptyMap(),
        )
    }
}
