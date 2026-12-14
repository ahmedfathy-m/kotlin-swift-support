package com.fathy.kotlinswiftsupport.model

/** A plain (non-Flow) public property forwarded by the generated `@Observable` Swift class. */
data class ObservableProperty(
    val name: String,
    val type: KotlinTypeRef,
    /** Public `var` with a public setter. */
    val isSettable: Boolean,
)

/** A public member function forwarded by the generated `@Observable` Swift class. */
data class ObservableFunction(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit`. */
    val returnType: KotlinTypeRef?,
    val isSuspend: Boolean,
)

/**
 * A Kotlin class annotated with `@Observable` (configurable): generates a same-named
 * `@MainActor @Observable` Swift class tracking its `StateFlow`s.
 */
data class ObservableTypeDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val sourcePath: String,
    val line: Int,
    /** Implements `AutoCloseable` (directly or through a scanned supertype): `close()` runs on `deinit`. */
    val isAutoCloseable: Boolean,
    /**
     * Parameters of the public constructor forwarded as a Swift `convenience init`, or `null` when the
     * class has no usable public constructor (only `init(_ kotlinObject:)` is generated then).
     */
    val constructorParams: List<SealedFunctionParam>?,
    val properties: List<ObservableProperty>,
    val functions: List<ObservableFunction>,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class ObservableValidationError(
    val sourcePath: String,
    val line: Int,
    val typeName: String,
    val reason: String,
) {
    fun format(): String {
        val location = when {
            sourcePath.isNotEmpty() && line > 0 -> "$sourcePath:$line: "
            sourcePath.isNotEmpty() -> "$sourcePath: "
            else -> ""
        }
        return "${location}error: @Observable on '$typeName': $reason"
    }
}

class ObservableValidationException(
    val errors: List<ObservableValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @Observable validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)

data class ObservableScanResult(
    val types: List<ObservableTypeDecl> = emptyList(),
    val errors: List<ObservableValidationError> = emptyList(),
) {
    companion object {
        val EMPTY = ObservableScanResult()
    }
}
