package com.fathy.kotlinswiftsupport.model

enum class FlowKind(val swiftTypeName: String, val objcProtocolName: String) {
    FLOW("KotlinFlow", "Kotlinx_coroutines_coreFlow"),
    SHARED_FLOW("KotlinSharedFlow", "Kotlinx_coroutines_coreSharedFlow"),
    STATE_FLOW("KotlinStateFlow", "Kotlinx_coroutines_coreStateFlow"),
}

enum class FlowMemberKind {
    PROPERTY,
    FUNCTION,
}

data class FlowFunctionParam(
    val name: String,
    val type: KotlinTypeRef,
)

data class FlowMember(
    val name: String,
    val kind: FlowMemberKind,
    val flowKind: FlowKind,
    val elementType: KotlinTypeRef,
    val params: List<FlowFunctionParam> = emptyList(),
    val declaringOwnerFqName: String? = null,
    /** Property declared as (or initialized with) a `MutableStateFlow`: writable from Swift. */
    val isMutableStateFlow: Boolean = false,
)

data class FlowOwner(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val isInterface: Boolean,
    val typeParameters: List<KotlinTypeParameter>,
    /** Flow members declared directly on this type (written to `.apinotes`). */
    val declaredMembers: List<FlowMember>,
    /** Flow members inherited from a superclass with concrete/substituted element types. */
    val inheritedMembers: List<FlowMember>,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    val isGeneric: Boolean
        get() = typeParameters.isNotEmpty()

    val allMembers: List<FlowMember>
        get() = declaredMembers + inheritedMembers
}
