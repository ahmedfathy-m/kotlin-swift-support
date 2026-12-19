package com.fathy.kotlinswiftsupport.model

data class KotlinClassInitParam(
    val name: String,
    val type: KotlinTypeRef,
    val isProperty: Boolean,
    val visibility: Visibility,
    val rawDefaultExpr: String? = null,
)

data class KotlinClassInitCopyDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val enclosingAreNonGenericClasses: List<Boolean>,
    val isDataClass: Boolean,
    val isAbstract: Boolean,
    val isGeneric: Boolean,
    val hasPublicPrimaryConstructor: Boolean,
    val params: List<KotlinClassInitParam>,
    /** Public `val` properties declared in the class's `companion object` (name -> explicit type if declared). */
    val companionProperties: Map<String, KotlinTypeRef?> = emptyMap(),
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}
