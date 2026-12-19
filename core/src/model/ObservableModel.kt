package com.fathy.kotlinswiftsupport.model

/** Swift observation backend generated for `@Observable`-annotated Kotlin classes. */
enum class ObservableType {
    /** Apple's Observation framework (`import Observation`, `@Observable`). */
    SWIFT_OBSERVATION,

    /** Combine's `ObservableObject` (`import Combine`, `@Published`). */
    COMBINE;

    companion object {
        fun parse(raw: String): ObservableType = when (raw.trim().lowercase()) {
            "swiftobservation", "swift_observation", "swift-observation" -> SWIFT_OBSERVATION
            "combine" -> COMBINE
            else -> error("Unsupported observables.type: '$raw'. Expected 'swiftObservation' or 'combine'.")
        }
    }
}

/** A plain (non-Flow) public property forwarded by the generated `@Observable` Swift class. */
data class ObservableProperty(
    val name: String,
    val type: KotlinTypeRef,
    /** Public `var` with a public setter. */
    val isSettable: Boolean,
    /** Original declaring supertype FQ name when inherited, or `null` when declared directly. */
    val declaringOwnerFqName: String? = null,
    /**
     * `true` when the underlying Kotlin class does not have a refined Swift wrapper for this property
     * (e.g. inherited from a generic supertype where the property type used a type parameter), so the
     * `@Observable` wrapper must bridge raw Obj-C <-> Swift values directly.
     */
    val needsRawObjCBridging: Boolean = false,
    /** `true` when the raw Obj-C property is a generic type parameter (`id`), requiring boxed primitives. */
    val isErasedGeneric: Boolean = false,
)

/** A public member function forwarded by the generated `@Observable` Swift class. */
data class ObservableFunction(
    val name: String,
    val params: List<SealedFunctionParam>,
    /** `null` when the function returns `Unit`. */
    val returnType: KotlinTypeRef?,
    val isSuspend: Boolean,
    /** Original declaring supertype FQ name when inherited, or `null` when declared directly. */
    val declaringOwnerFqName: String? = null,
    /**
     * `true` when the underlying Kotlin class only exposes the raw Obj-C method (e.g. `override`
     * functions or functions inherited from a generic supertype whose signature used a type parameter),
     * so the `@Observable` wrapper must bridge arguments and return values directly.
     */
    val needsRawObjCBridging: Boolean = false,
    /** Parameter indices whose raw Obj-C type is a generic type parameter (`id`), requiring boxed primitives. */
    val erasedGenericParamIndices: Set<Int> = emptySet(),
    /** `true` when the raw Obj-C return type is a generic type parameter (`id`). */
    val returnIsErasedGeneric: Boolean = false,
)

/**
 * A Kotlin class annotated with `@Observable` or inheriting from a configured base class: generates a same-named
 * `@MainActor @Observable` Swift class tracking its `StateFlow`s.
 */
data class ObservableTypeDecl(
    val simpleName: String,
    val packageName: String,
    val enclosingNames: List<String>,
    val sourcePath: String,
    val line: Int,
    /** Implements `AutoCloseable` (directly or through a scanned supertype): `close()` runs on `deinit`. */
    val isAutoCloseable: Boolean,
    /**
     * Parameters of the public constructor forwarded as a Swift `convenience init`, or `null` when the
     * class has no usable public constructor (only `init(_ kotlinObject:)` is generated then).
     */
    val constructorParams: List<SealedFunctionParam>?,
    val properties: List<ObservableProperty>,
    val functions: List<ObservableFunction>,
    /** `true` when the Kotlin class declares a public `companion object` (also hidden in API Notes). */
    val hasPublicCompanion: Boolean = false,
    /** Public non-Flow properties declared on the Kotlin `companion object`, forwarded as `static`. */
    val companionProperties: List<ObservableProperty> = emptyList(),
    /** Public non-suspend, non-Flow functions declared on the Kotlin `companion object`, forwarded as `static`. */
    val companionFunctions: List<ObservableFunction> = emptyList(),
    /** `true` when the Kotlin class is `abstract`. */
    val isAbstract: Boolean = false,
    /** `true` when the Kotlin class is `open` or `abstract`. */
    val isOpenOrAbstract: Boolean = false,
    /** `true` when at least one other generated `@Observable` class inherits from this class. */
    val hasObservableSubclasses: Boolean = false,
    /** Generic type parameter names declared on this class (only non-empty on traced generic superclasses). */
    val typeParameters: List<String> = emptyList(),
    /** Upper bounds per generic type parameter (e.g. `State -> [ViewState]`). */
    val typeParameterBounds: Map<String, List<KotlinTypeRef>> = emptyMap(),
    /** FQ name of the scanned Kotlin superclass also bridged as `@Observable`, or `null` for root classes. */
    val observableSuperclassFqName: String? = null,
    /** Type arguments supplied to [observableSuperclassFqName] (empty for non-generic superclasses). */
    val observableSuperclassTypeArguments: List<KotlinTypeRef> = emptyList(),
    /** `true` when [observableSuperclassFqName] (or an ancestor) already closes `AutoCloseable` in `deinit`. */
    val superclassIsAutoCloseable: Boolean = false,
    /** `true` when this class was included as a superclass via `traceInheritance` (neither annotated nor matched by `baseClasses`). */
    val isTracedSuperclass: Boolean = false,
) {
    val relativeQualifiedName: String
        get() = (enclosingNames + simpleName).joinToString(".")

    val fqName: String
        get() = if (packageName.isEmpty()) relativeQualifiedName else "$packageName.$relativeQualifiedName"
}

data class ObservableValidationError(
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
        return "${location}error: @Observable on '$typeName': $reason"
    }
}

class ObservableValidationException(
    val errors: List<ObservableValidationError>,
) : IllegalStateException(
    buildString {
        appendLine("kotlin-swift-support: @Observable validation failed:")
        for (error in errors) {
            appendLine("  ${error.format()}")
        }
    }.trimEnd(),
)

data class ObservableScanResult(
    val types: List<ObservableTypeDecl> = emptyList(),
    val errors: List<ObservableValidationError> = emptyList(),
) {
    companion object {
        val EMPTY = ObservableScanResult()
    }
}
