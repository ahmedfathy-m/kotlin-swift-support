package com.fathy.kotlinswiftsupport.model

enum class Visibility {
    PUBLIC,
    INTERNAL,
    PRIVATE,
    PROTECTED,
}

enum class SealedKind {
    CLASS,
    INTERFACE,
}

enum class SubtypeKind {
    OBJECT,
    DATA_OBJECT,
    CLASS,
    DATA_CLASS,
    SEALED_CLASS,
    SEALED_INTERFACE,
}

data class KotlinTypeParameter(
    val name: String,
    val variance: String? = null, // "out", "in", or null
    val upperBound: KotlinTypeRef? = null,
)

data class KotlinTypeRef(
    val name: String, // simple or dot-qualified name without nullability or type args
    val typeArguments: List<KotlinTypeRef> = emptyList(),
    val isNullable: Boolean = false,
    val isStarProjection: Boolean = false,
)

data class KotlinProperty(
    val name: String,
    val type: KotlinTypeRef,
    val visibility: Visibility = Visibility.PUBLIC,
    val isOverride: Boolean = false,
)

data class KotlinConstructorParam(
    val name: String,
    val type: KotlinTypeRef,
    val isProperty: Boolean,
    val visibility: Visibility = Visibility.PUBLIC,
    val isOverride: Boolean = false,
    /** Simple Swift-compatible default literal (e.g. `"nil"`, `"0"`, `"false"`, `"\"\""`) if present. */
    val swiftDefaultLiteral: String? = null,
)

data class SealedSubtype(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: SubtypeKind,
    val visibility: Visibility,
    val constructorVisibility: Visibility = Visibility.PUBLIC,
    val typeParameters: List<KotlinTypeParameter>,
    val properties: List<KotlinProperty>,
    val constructorParams: List<KotlinConstructorParam> = emptyList(),
    val supertypeTypeArguments: List<KotlinTypeRef>,
) {
    /** Full Kotlin name within its package (e.g. `LoadingState.Loaded` or `PostDetailRoute`). */
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    /** Fully-qualified Kotlin name (e.g. `com.ems.tazkarti.presentation.base.LoadingState.Loaded`). */
    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class SealedHierarchy(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: SealedKind,
    val visibility: Visibility,
    val typeParameters: List<KotlinTypeParameter>,
    val subtypes: List<SealedSubtype>,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    val isGeneric: Boolean
        get() = typeParameters.isNotEmpty()
}
