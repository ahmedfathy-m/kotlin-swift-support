package com.fathy.kotlinswiftsupport.model

/** A stored field of a `@SwiftStruct` mirror (one per primary-constructor property). */
data class SwiftStructField(
    val name: String,
    val type: KotlinTypeRef,
    /** Raw Kotlin default expression, translated to a Swift memberwise-`init` default when possible. */
    val rawDefaultExpr: String? = null,
)

/**
 * A Kotlin `data class` annotated with `@SwiftStruct` (configurable): mirrored by a same-named Swift
 * `struct` (`Hashable`, `Sendable`, and `Codable` / `Identifiable` when requested), with the Kotlin class
 * renamed `__Name` and converted at every bridged API boundary.
 */
data class SwiftStructDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val sourcePath: String,
    val line: Int,
    val fields: List<SwiftStructField>,
    /** Also annotated `@Identifiable`: the struct conforms to `Identifiable` through its `id` field. */
    val isIdentifiable: Boolean = false,
    /** `@SwiftStruct(codable = true)`: the struct (and the enums / value classes its fields use) conform to `Codable`. */
    val isCodable: Boolean = false,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class SwiftStructValidationError(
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
        return "${location}error: @SwiftStruct on '$typeName': $reason"
    }
}

class SwiftStructValidationException(
    val errors: List<SwiftStructValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @SwiftStruct validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)

data class SwiftStructScanResult(
    val types: List<SwiftStructDecl> = emptyList(),
    val errors: List<SwiftStructValidationError> = emptyList(),
) {
    companion object {
        val EMPTY = SwiftStructScanResult()
    }
}

/**
 * The Kotlin-name → Swift-name map of hidden Kotlin types bridged through `_fromKotlin` / `kotlinValue`
 * (Kotlin enums and `@SwiftStruct` data classes). Generators treat both alike for type mapping and
 * conversion; enum-only logic (e.g. translating `Type.ENTRY` defaults to `.entry`) asks [isStructKey].
 */
class BridgedKotlinTypeMap(
    entries: Map<String, String>,
    private val structKeys: Set<String>,
    private val observableDowncastHiddenTypes: Map<String, String> = emptyMap(),
    private val interfaceMirrorKeys: Set<String> = emptySet(),
) : Map<String, String> by entries {
    fun isStructKey(name: String): Boolean = name in structKeys

    fun isInterfaceMirrorKey(name: String): Boolean = name in interfaceMirrorKeys

    /**
     * When a concrete `@Observable` subclass inherits `kotlinValue` from a concrete `@Observable`
     * superclass (so `kotlinValue` has the superclass's hidden Obj-C type), returns the subclass's
     * hidden Obj-C type (`__Child`) for downcasting when passing back to Kotlin.
     */
    fun observableDowncastHiddenType(name: String): String? = observableDowncastHiddenTypes[name]
}

/** True when [name] refers to a `@SwiftStruct`, `@Observable`, or mirrored interface in a [BridgedKotlinTypeMap]. */
fun Map<String, String>.isSwiftStructKey(name: String): Boolean =
    (this as? BridgedKotlinTypeMap)?.isStructKey(name) == true

/** True when [name] refers to a mirrored Kotlin interface (`interfaceDefaults`) bridged via `_NameBridge`. */
fun Map<String, String>.isInterfaceMirrorKey(name: String): Boolean =
    (this as? BridgedKotlinTypeMap)?.isInterfaceMirrorKey(name) == true

fun Map<String, String>.observableDowncastHiddenType(name: String): String? =
    (this as? BridgedKotlinTypeMap)?.observableDowncastHiddenType(name)
