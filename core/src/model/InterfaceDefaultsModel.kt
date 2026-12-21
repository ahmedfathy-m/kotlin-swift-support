package com.fathy.kotlinswiftsupport.model

/** A public property of a bridged Kotlin interface (required or with a Kotlin default accessor). */
data class InterfaceDefaultProperty(
    val name: String,
    val type: KotlinTypeRef,
    val isMutable: Boolean,
    val hasDefaultGetter: Boolean,
    val hasDefaultSetter: Boolean,
    /** FQ name of the declaring interface when inherited from a superinterface. */
    val declaringOwnerFqName: String? = null,
    /** `true` when already declared on a mirrored Swift super-protocol (do not redeclare on sub-protocol). */
    val inheritedFromMirroredSuper: Boolean = false,
    /** `true` when this interface (or a non-mirrored superinterface) provides/overrides the default implementation. */
    val emitDefaultOnSelf: Boolean = false,
) {
    /** Whether a Swift protocol extension can satisfy this property's requirement. */
    val hasCompleteDefault: Boolean
        get() = if (isMutable) hasDefaultGetter && hasDefaultSetter else hasDefaultGetter
}

/** A public method of a bridged Kotlin interface (required or with a Kotlin default body). */
data class InterfaceDefaultFunction(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
    val hasDefaultBody: Boolean,
    /** FQ name of the declaring interface when inherited from a superinterface. */
    val declaringOwnerFqName: String? = null,
    /** `true` when already declared on a mirrored Swift super-protocol (do not redeclare on sub-protocol). */
    val inheritedFromMirroredSuper: Boolean = false,
    /** `true` when this interface (or a non-mirrored superinterface) provides/overrides the default implementation. */
    val emitDefaultOnSelf: Boolean = false,
)

/**
 * A public non-generic, non-sealed Kotlin `interface` with at least one default member, mirrored in Swift
 * as a pure-Swift `protocol Name: AnyObject` with default implementations backed by a generated Kotlin
 * `super<Name>` bridge helper.
 */
data class InterfaceDefaultsDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val sourcePath: String,
    val line: Int,
    /** FQ names of direct superinterfaces that are also mirrored Swift protocols. */
    val mirroredSuperinterfaceFqNames: List<String>,
    /** All public properties (declared + inherited), in deterministic order. */
    val properties: List<InterfaceDefaultProperty>,
    /** All public methods (declared + inherited), in deterministic order. */
    val functions: List<InterfaceDefaultFunction>,
    val imports: Map<String, String> = emptyMap(),
    val wildcardImports: Set<String> = emptySet(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class InterfaceDefaultsScanResult(
    val interfaces: List<InterfaceDefaultsDecl> = emptyList(),
    val knownTypeFqNames: Set<String> = emptySet(),
    val knownTypesBySimpleName: Map<String, List<String>> = emptyMap(),
) {
    companion object {
        val EMPTY = InterfaceDefaultsScanResult()
    }
}
