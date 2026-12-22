package com.fathy.kotlinswiftsupport.model

enum class SuspendOwnerKind {
    CLASS_OR_OBJECT,
    INTERFACE,
    ENUM,
    SEALED,
    VALUE_CLASS,
    TOP_LEVEL,
    /** Top-level `suspend` extension on a primitive, `String`, Foundation type, or nullable receiver. */
    EXTENSION_RECEIVER,
}

data class SuspendFunctionDecl(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
    val isOverride: Boolean = false,
    val swiftName: ParsedSwiftFunctionName? = null,
    /** Original declaring generic supertype FQ name when inherited and specialized onto a concrete subclass. */
    val declaringOwnerFqName: String? = null,
    /** Exported Obj-C name suffix of [declaringOwnerFqName] (without prefix), for hiding the base Obj-C method. */
    val declaringOwnerObjcSuffix: String? = null,
    val declaringOwnerIsInterface: Boolean = false,
    /** Non-null when this declaration comes from a top-level Kotlin `suspend` extension function in this package. */
    val extensionPackageName: String? = null,
    /**
     * `true` when this function belongs to a traced generic `@Observable` superclass and its signature
     * uses one or more of the owner's type parameters (or is a top-level extension bridged on that generic superclass).
     */
    val usesOwnerTypeParams: Boolean = false,
    /**
     * Extra upper-bound constraints on the owner's type parameters (mapped by owner type parameter name)
     * when a constrained top-level `suspend` extension is lifted onto a traced generic `@Observable` superclass.
     */
    val receiverTypeParamConstraints: Map<String, List<KotlinTypeRef>> = emptyMap(),
)

data class SuspendFunctionOwner(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: SuspendOwnerKind,
    val isGeneric: Boolean = false,
    val typeParameters: List<String> = emptyList(),
    val typeParameterBounds: Map<String, List<KotlinTypeRef>> = emptyMap(),
    val supertypeNames: List<String> = emptyList(),
    val imports: Map<String, String> = emptyMap(),
    val wildcardImports: List<String> = emptyList(),
    /** Non-empty only for [SuspendOwnerKind.TOP_LEVEL]. */
    val fileNameStem: String = "",
    /** For [SuspendOwnerKind.TOP_LEVEL], true when the file has other non-bridged public top-level members. */
    val hasOtherPublicTopLevel: Boolean = false,
    /** For [SuspendOwnerKind.EXTENSION_RECEIVER], the Kotlin receiver type (including nullability). */
    val extensionReceiverType: KotlinTypeRef? = null,
    /** For [SuspendOwnerKind.EXTENSION_RECEIVER] wrapping a nullable scanned type, its original owner kind (`ENUM` / `SEALED`). */
    val extensionReceiverKind: SuspendOwnerKind? = null,
    val functions: List<SuspendFunctionDecl>,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    val isInterface: Boolean
        get() = kind == SuspendOwnerKind.INTERFACE

    val facadeClassName: String
        get() = if (fileNameStem.isEmpty()) "" else "${fileNameStem.replaceFirstChar { it.uppercaseChar() }}Kt"
}

data class SuspendScanResult(
    val owners: List<SuspendFunctionOwner> = emptyList(),
    val knownTypeFqNames: Set<String> = emptySet(),
    val knownTypesBySimpleName: Map<String, List<String>> = emptyMap(),
    val supertypeMap: Map<String, List<String>> = emptyMap(),
)
