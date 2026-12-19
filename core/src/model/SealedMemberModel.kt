package com.fathy.kotlinswiftsupport.model

data class SealedMemberProperty(
    val name: String,
    val type: KotlinTypeRef,
    val isOverride: Boolean = false,
    val isMutable: Boolean = false,
    val swiftName: String? = null,
)

data class SealedFunctionParam(
    val name: String,
    val type: KotlinTypeRef,
    val rawDefaultExpr: String? = null,
)

data class SealedMemberFunction(
    val name: String,
    val params: List<SealedFunctionParam>,
    val returnType: KotlinTypeRef?, // null means Unit (void)
    val swiftName: ParsedSwiftFunctionName? = null,
)

data class SealedMemberOwner(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val isInterface: Boolean,
    val isGeneric: Boolean,
    val typeParameters: List<String> = emptyList(),
    val properties: List<SealedMemberProperty>,
    val functions: List<SealedMemberFunction>,
    val enclosingAreNonGenericClasses: List<Boolean> = emptyList(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}
