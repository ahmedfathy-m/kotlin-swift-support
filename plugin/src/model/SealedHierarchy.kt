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
) {
    /** True for any Kotlin function/lambda type (`(A) -> B`, `(() -> Unit)?`, receiver/suspend lambdas). */
    val isFunctionType: Boolean
        get() = name == "Function"

    /**
     * True when parameter and return types of a non-suspend, non-receiver function type were parsed
     * into [typeArguments] as `[param0, ..., paramN, returnType]`.
     */
    val isTypedFunctionType: Boolean
        get() = name == "Function" && typeArguments.isNotEmpty()

    /** Parameter types of a typed function type (`typeArguments.dropLast(1)`). */
    val functionParamTypes: List<KotlinTypeRef>
        get() = if (isTypedFunctionType) typeArguments.dropLast(1) else emptyList()

    /** Return type of a typed function type (`typeArguments.last()`). */
    val functionReturnType: KotlinTypeRef?
        get() = if (isTypedFunctionType) typeArguments.last() else null
}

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
    /**
     * `true` when annotated with `@SwiftEnumRepresentable`: the Kotlin sealed hierarchy is hidden
     * via Clang API Notes and replaced with a direct-name destructured Swift `enum`.
     * When `false`, the Kotlin hierarchy stays visible and receives a `<Name>Sealed` projection
     * enum plus a `sealedEnum()` extension method.
     */
    val isSwiftEnumRepresentable: Boolean = false,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"

    val isGeneric: Boolean
        get() = typeParameters.isNotEmpty()
}

data class SealedEnumValidationError(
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
        return "${location}error: @SwiftEnumRepresentable on '$typeName': $reason"
    }
}

class SealedEnumValidationException(
    val errors: List<SealedEnumValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @SwiftEnumRepresentable validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)
