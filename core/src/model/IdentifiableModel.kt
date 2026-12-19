package com.fathy.kotlinswiftsupport.model

enum class IdentifiableKind {
    CLASS,
    OBJECT,
    ENUM_CLASS,
    SEALED_CLASS,
    SEALED_INTERFACE,
}

data class IdentifiableType(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: IdentifiableKind,
    /**
     * Resolved Kotlin type of the eligible `id` property, or `null` only in validation-only mode
     * when the class inherits from an external supertype outside the scanned sources (verified by
     * `kotlinc` via the generated check file).
     */
    val idPropertyType: KotlinTypeRef?,
    val enclosingAreNonGenericClasses: List<Boolean> = emptyList(),
    val typeParameters: List<String> = emptyList(),
    val sourcePath: String = "",
    val line: Int = 0,
) {
    val isGeneric: Boolean
        get() = typeParameters.isNotEmpty()

    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class IdentifiableValidationError(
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
        return "${location}error: @Identifiable on '$typeName': $reason"
    }
}

class IdentifiableValidationException(
    val errors: List<IdentifiableValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @Identifiable validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)

data class IdentifiableParseResult(
    val validTypes: List<IdentifiableType>,
    val errors: List<IdentifiableValidationError>,
)
