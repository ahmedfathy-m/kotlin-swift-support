package com.fathy.kotlinswiftsupport.model

enum class SuspendEitherStyle {
    RESULT,
    TYPED_THROWS;

    companion object {
        fun parse(raw: String): SuspendEitherStyle = when (raw.trim().lowercase()) {
            "result" -> RESULT
            "typedthrows", "typed_throws", "typed-throws" -> TYPED_THROWS
            else -> error("Unsupported suspendEitherStyle: '$raw'. Expected 'result' or 'typedThrows'.")
        }
    }
}

/**
 * Describes how a 2-type-argument left-failure / right-success type (such as `arrow.core.Either`
 * or a custom sealed `Either<L, R>` / `Outcome<E, T>`) is destructured on the Kotlin side.
 */
data class EitherTypeSpec(
    val fqName: String,
    val simpleName: String,
    val leftSubtypeFqName: String,
    val leftPropertyName: String,
    val rightSubtypeFqName: String,
    val rightPropertyName: String,
)

enum class ResultThrowsKind {
    /** Non-suspend function returning `kotlin.Result<T>`. */
    KOTLIN_RESULT,
    /** Non-suspend function returning a configured 2-arg `Either<E, T>`. */
    EITHER,
    /** Non-suspend function annotated with `@Throws(SingleException::class)`. */
    THROWS_SINGLE,
    /** Non-suspend function annotated with `@Throws(Ex1::class, Ex2::class, ...)`. */
    THROWS_MULTI,
}

data class ResultThrowsFunctionDecl(
    val name: String,
    val params: List<SealedFunctionParam>,
    /**
     * For [ResultThrowsKind.KOTLIN_RESULT]: the unwrapped `T` (`null` if `Unit`).
     * For [ResultThrowsKind.EITHER]: the right/success `T` (`null` if `Unit`).
     * For [ResultThrowsKind.THROWS_SINGLE] / [ResultThrowsKind.THROWS_MULTI]: the function return type (`null` if `Unit`).
     */
    val successType: KotlinTypeRef?,
    /** Non-null only for [ResultThrowsKind.EITHER]: the left/failure `E`. */
    val failureType: KotlinTypeRef? = null,
    /** Non-null only for [ResultThrowsKind.EITHER]: the matched `Either` type name as written in Kotlin. */
    val eitherTypeName: String? = null,
    /** Exception class names from `@Throws(...)` (simple or qualified as written in source). */
    val throwsTypes: List<String> = emptyList(),
    val kind: ResultThrowsKind,
    val isOverride: Boolean = false,
    val swiftName: ParsedSwiftFunctionName? = null,
)

data class ResultPropertyDecl(
    val name: String,
    /** Unwrapped `T` of `kotlin.Result<T>` (`null` if `Unit`). */
    val successType: KotlinTypeRef?,
    val isOverride: Boolean = false,
    val swiftName: String? = null,
)

data class ResultThrowsOwner(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val kind: SuspendOwnerKind,
    val isGeneric: Boolean = false,
    val typeParameters: List<String> = emptyList(),
    val imports: Map<String, String> = emptyMap(),
    val wildcardImports: List<String> = emptyList(),
    val fileNameStem: String = "",
    val hasOtherPublicTopLevel: Boolean = false,
    val functions: List<ResultThrowsFunctionDecl> = emptyList(),
    val properties: List<ResultPropertyDecl> = emptyList(),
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

data class ResultThrowsScanResult(
    val owners: List<ResultThrowsOwner> = emptyList(),
    val knownTypeFqNames: Set<String> = emptySet(),
    val knownTypesBySimpleName: Map<String, List<String>> = emptyMap(),
    val supertypeMap: Map<String, List<String>> = emptyMap(),
)
