package com.fathy.kotlinswiftsupport.model

enum class ImmutableKind {
    CLASS,
    OBJECT,
    ENUM_CLASS,
    SEALED_CLASS,
    SEALED_INTERFACE,
    INTERFACE,
}

/** A scanned Kotlin type proven deeply immutable (an `@Immutable` root, or a type reachable from one). */
data class ImmutableType(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val enclosingAreNonGenericClasses: List<Boolean>,
    val kind: ImmutableKind,
    val visibility: Visibility,
    val typeParameters: List<String>,
    val isRoot: Boolean,
    /** Fully-qualified name of the sealed parent when this type is a direct sealed subtype. */
    val sealedParentFqName: String? = null,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class ImmutableValidationError(
    val sourcePath: String,
    val line: Int,
    val typeName: String,
    val reason: String,
) {
    fun format(): String {
        val location = when {
            sourcePath.isNotEmpty() && line > 0 -> "$sourcePath:$line: "
            sourcePath.isNotEmpty() -> "$sourcePath: "
            line > 0 -> "line $line: "
            else -> ""
        }
        return "${location}error: @Immutable on '$typeName': $reason"
    }
}

class ImmutableValidationException(
    val errors: List<ImmutableValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @Immutable validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)

data class ImmutableParseResult(
    /** Every type proven immutable (roots first-class; referenced types included), sorted by name. */
    val verifiedTypes: List<ImmutableType>,
    val rootCount: Int,
    val errors: List<ImmutableValidationError>,
)
