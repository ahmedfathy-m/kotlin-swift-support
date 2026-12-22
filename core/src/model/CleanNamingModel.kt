package com.fathy.kotlinswiftsupport.model

/**
 * Parsed `@SwiftName` value on a function.
 *
 * - Shorthand `@SwiftName("startDI")` -> `baseName = "startDI"`, `parameterLabels = null` (keep Kotlin labels).
 * - Full signature `@SwiftName("formatPrice(_:currency:)")` -> `baseName = "formatPrice"`, `parameterLabels = ["_", "currency"]`.
 * - Zero-arg signature `@SwiftName("reset()")` -> `baseName = "reset"`, `parameterLabels = []`.
 */
data class ParsedSwiftFunctionName(
    val baseName: String,
    val parameterLabels: List<String>?,
)

data class SwiftTypeRename(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val swiftName: String,
    val isInterface: Boolean,
    val isSealed: Boolean,
    val isEnum: Boolean,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class TopLevelPropertyDecl(
    val name: String,
    val type: KotlinTypeRef,
    val isMutable: Boolean,
    val swiftName: String? = null,
)

data class TopLevelFunctionDecl(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
    val swiftName: ParsedSwiftFunctionName? = null,
)

/** A read-only top-level extension property (`val LoadingState<*>.isLoaded: Boolean`, `val String?.orEmpty: String`). */
data class ExtensionPropertyDecl(
    /** Receiver type as written, without type arguments or `?` (`LoadingState`, `String`). */
    val receiverName: String,
    /** Fully-qualified receiver name when the file imports it explicitly. */
    val importedReceiverFqName: String?,
    val receiverIsNullable: Boolean = false,
    val name: String,
    val type: KotlinTypeRef,
    val swiftName: String? = null,
)

/** A top-level non-suspend extension function (`fun String.slugify(): String`, `fun Status?.label(fallback: String): String`). */
data class ExtensionFunctionDecl(
    /** Receiver type as written, without type arguments or `?`. */
    val receiverName: String,
    /** Fully-qualified receiver name when the file imports it explicitly. */
    val importedReceiverFqName: String?,
    val receiverIsNullable: Boolean = false,
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
    val swiftName: ParsedSwiftFunctionName? = null,
)

data class TopLevelFileDecl(
    val sourcePath: String,
    val fileNameStem: String,
    val packageName: String,
    val functions: List<TopLevelFunctionDecl>,
    val properties: List<TopLevelPropertyDecl>,
    val hasUnbridgedPublicMembers: Boolean,
    /** Candidates only: the generator bridges those targeting Swift enums, primitives, or Foundation types. */
    val extensionProperties: List<ExtensionPropertyDecl> = emptyList(),
    /** Candidates only: the generator bridges those targeting Swift enums, primitives, or Foundation types. */
    val extensionFunctions: List<ExtensionFunctionDecl> = emptyList(),
    val imports: Map<String, String> = emptyMap(),
    val wildcardImports: Set<String> = emptySet(),
) {
    val facadeClassName: String
        get() = "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"
}

data class SwiftNameValidationError(
    val sourcePath: String,
    val line: Int,
    val targetName: String,
    val reason: String,
) {
    fun format(): String {
        val location = when {
            sourcePath.isNotEmpty() && line > 0 -> "$sourcePath:$line: "
            sourcePath.isNotEmpty() -> "$sourcePath: "
            line > 0 -> "line $line: "
            else -> ""
        }
        return "${location}error: @SwiftName on '$targetName': $reason"
    }
}

class SwiftNameValidationException(
    val errors: List<SwiftNameValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @SwiftName validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)

data class CleanNamingScanResult(
    val typeRenames: List<SwiftTypeRename> = emptyList(),
    val memberPropertyRenames: Map<Pair<String, String>, String> = emptyMap(),
    val memberFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
    val topLevelSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
    val extensionSuspendFunctionRenames: Map<Pair<String, String>, ParsedSwiftFunctionName> = emptyMap(),
    val topLevelFiles: List<TopLevelFileDecl> = emptyList(),
    val knownTypeFqNames: Set<String> = emptySet(),
    val swiftNameCount: Int = 0,
    val errors: List<SwiftNameValidationError> = emptyList(),
) {
    fun customTypeNameByFqName(): Map<String, String> =
        typeRenames.associate { it.fqName to it.swiftName }

    /**
     * Builds the lookup map for non-hidden classes, objects, and interfaces renamed via `@SwiftName`
     * (keys include FQN, relative qualified name, flat exported name, and unambiguous simple name).
     */
    fun buildNonHiddenTypeRenameMap(
        hiddenFqNames: Set<String>,
    ): Map<String, String> {
        val active = typeRenames.filter { it.fqName !in hiddenFqNames }
        if (active.isEmpty()) return emptyMap()
        val simpleCounts = active.groupingBy { it.simpleName }.eachCount()
        val map = mutableMapOf<String, String>()
        for (rename in active) {
            val flat = (rename.enclosingNames + rename.simpleName).joinToString("")
            map[rename.fqName] = rename.swiftName
            map[rename.relativeQualifiedName] = rename.swiftName
            map[flat] = rename.swiftName
            if (simpleCounts[rename.simpleName] == 1) {
                map[rename.simpleName] = rename.swiftName
            }
        }
        return map
    }

    companion object {
        val EMPTY = CleanNamingScanResult()
    }
}
