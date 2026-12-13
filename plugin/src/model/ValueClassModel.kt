package com.fathy.kotlinswiftsupport.model

data class ValueClassProperty(
    val name: String,
    val type: KotlinTypeRef,
    val isMutable: Boolean = false,
)

data class ValueClassFunction(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
)

/**
 * A scanned public Kotlin `value class` (or legacy `inline class`) eligible for Swift wrapper
 * `struct` generation (`RawRepresentable, Hashable, Sendable, CustomStringConvertible`).
 */
data class KotlinValueClassDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val propertyName: String,
    val underlyingType: KotlinTypeRef,
    val bodyProperties: List<ValueClassProperty> = emptyList(),
    val functions: List<ValueClassFunction> = emptyList(),
    val imports: Map<String, String> = emptyMap(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

/**
 * Resolved lookup spec for a bridged Kotlin `value class`, used across all generators
 * (`KotlinObjCNaming`, `SwiftValueBridge`, `SwiftDefaultValueTranslator`, `SwiftSupportRuntimeGenerator`).
 */
data class BridgedValueClassSpec(
    val decl: KotlinValueClassDecl,
    val swiftName: String,
    /** Unique Kotlin-safe identifier prefix used in `KotlinSwiftValueClassBridge` (e.g. `EventID`). */
    val bridgeId: String,
) {
    val propertyName: String get() = decl.propertyName
    val underlyingType: KotlinTypeRef get() = decl.underlyingType
    val fqName: String get() = decl.fqName
}
