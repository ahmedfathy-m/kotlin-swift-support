package com.fathy.kotlinswiftsupport.model

data class KotlinEnumEntry(
    val name: String,
    val ordinal: Int,
)

data class KotlinEnumProperty(
    val name: String,
    val type: KotlinTypeRef,
    val isMutable: Boolean = false,
)

data class KotlinEnumFunctionParam(
    val name: String,
    val type: KotlinTypeRef,
    val rawDefaultExpr: String? = null,
)

data class KotlinEnumFunction(
    val name: String,
    val params: List<KotlinEnumFunctionParam>,
    /** `null` when the function returns `Unit` (implicit or explicit). */
    val returnType: KotlinTypeRef?,
)

data class KotlinEnumDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val entries: List<KotlinEnumEntry>,
    val properties: List<KotlinEnumProperty> = emptyList(),
    val functions: List<KotlinEnumFunction> = emptyList(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}
