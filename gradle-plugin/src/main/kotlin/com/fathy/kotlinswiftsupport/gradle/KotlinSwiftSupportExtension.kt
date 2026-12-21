package com.fathy.kotlinswiftsupport.gradle

import com.fathy.kotlinswiftsupport.Settings
import com.fathy.kotlinswiftsupport.CleanNamingSettings
import com.fathy.kotlinswiftsupport.CombineSettings
import com.fathy.kotlinswiftsupport.DefaultsAndCopySettings
import com.fathy.kotlinswiftsupport.EnumsSettings
import com.fathy.kotlinswiftsupport.FlowsSettings
import com.fathy.kotlinswiftsupport.FoundationSettings
import com.fathy.kotlinswiftsupport.IdentifiableSettings
import com.fathy.kotlinswiftsupport.ImmutableSettings
import com.fathy.kotlinswiftsupport.InterfaceDefaultsSettings
import com.fathy.kotlinswiftsupport.KDocSettings
import com.fathy.kotlinswiftsupport.ObservablesSettings
import com.fathy.kotlinswiftsupport.PrimitivesSettings
import com.fathy.kotlinswiftsupport.ResultsAndThrowsSettings
import com.fathy.kotlinswiftsupport.SealedEnumsSettings
import com.fathy.kotlinswiftsupport.SuspendFunctionsSettings
import com.fathy.kotlinswiftsupport.SwiftStructsSettings
import com.fathy.kotlinswiftsupport.ValueClassesSettings
import org.gradle.api.Action
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested

/**
 * The `kotlinSwiftSupport { ... }` block. Mirrors the Kotlin Toolchain settings, except `outputDir` and
 * `apiNotesPath`: generated files always live in `build/kotlin-swift-support/`.
 */
abstract class KotlinSwiftSupportExtension {
    /**
     * Directories (relative to this project) of other Gradle projects whose Kotlin sources are also bridged,
     * e.g. `"../models"`. Those projects must be `export(...)`ed by the framework. This project's own sources
     * are always scanned.
     */
    @get:Internal
    abstract val sourceModules: ListProperty<String>

    /** Framework (Swift module) name. Defaults to the `baseName` of this project's iOS frameworks. */
    @get:Input
    abstract val kotlinFrameworkName: Property<String>

    /** Objective-C class prefix in the framework header. Defaults to the one Kotlin/Native derives from the framework name. */
    @get:Input
    abstract val objcPrefix: Property<String>

    /** `64` (default) maps Kotlin `Long` to Swift `Int`; `32` maps Kotlin `Int` to Swift `Int`. */
    @get:Input
    abstract val platformBitSize: Property<Int>

    /** `false` only validates annotations: use it in shared projects that do not build the iOS framework. */
    @get:Input
    abstract val generateSwift: Property<Boolean>

    /**
     * Minimum iOS version the Swift overlay is compiled for; must not exceed the app's. Defaults to Xcode's
     * `IPHONEOS_DEPLOYMENT_TARGET` when Gradle runs from an Xcode build phase, `17.0` otherwise.
     */
    @get:Internal
    abstract val iosDeploymentTarget: Property<String>

    /** Configuration for generating Swift enums from Kotlin sealed classes and sealed interfaces. */
    @get:Nested
    abstract val sealedEnums: SealedEnumsOptions

    /** Configuration for generating native Swift enums from Kotlin `enum class`es. */
    @get:Nested
    abstract val enums: EnumsOptions

    /** Configuration for adapting Kotlin Flows to Swift `AsyncSequence`s (`KotlinFlow`, `KotlinStateFlow`, `KotlinSharedFlow`). */
    @get:Nested
    abstract val flows: FlowsOptions

    /** Configuration for refining Kotlin primitives (bit-size integer mapping and nullable/boxed primitive unboxing). */
    @get:Nested
    abstract val primitives: PrimitivesOptions

    /** Configuration for bridging `@Identifiable`-annotated Kotlin types to Swift's `Identifiable` protocol. */
    @get:Nested
    abstract val identifiable: IdentifiableOptions

    /** Validates `@Immutable` Kotlin types and conforms them, plus every type they reference, to Swift `Sendable`. */
    @get:Nested
    abstract val immutable: ImmutableOptions

    /** Configuration for Kotlin default arguments (constructors & functions) and data class `copy(...)`. */
    @get:Nested
    abstract val defaultsAndCopy: DefaultsAndCopyOptions

    /** Configuration for bridging Kotlin date, time, UUID, and binary types to Swift Foundation types. */
    @get:Nested
    abstract val foundation: FoundationOptions

    /** Configuration for `@SwiftName`, `do*` method prefix cleanup, and top-level function/property bridging. */
    @get:Nested
    abstract val cleanNaming: CleanNamingOptions

    /** Configuration for bridging Kotlin `value class`es to type-safe Swift `struct` wrappers. */
    @get:Nested
    abstract val valueClasses: ValueClassesOptions

    /** Configuration for preserving Kotlin KDoc (`/** ... */`) comments as Swift DocC (`///`) comments. */
    @get:Nested
    abstract val kdoc: KDocOptions

    /** Configuration for bridging Kotlin `suspend` functions to cancellable Swift `async` / `async throws` functions. */
    @get:Nested
    abstract val suspendFunctions: SuspendFunctionsOptions

    /** Configuration for bridging `kotlin.Result<T>`, `Either<E, T>`, and `@Throws` functions to Swift `Result` and Swift 6 typed `throws`. */
    @get:Nested
    abstract val resultsAndThrows: ResultsAndThrowsOptions

    /** Configuration for generating `@MainActor @Observable` Swift classes from annotated Kotlin types exposing `StateFlow`s. */
    @get:Nested
    abstract val observables: ObservablesOptions

    /** Opt-in Combine `AnyPublisher` bridge for Kotlin Flows (disabled by default). */
    @get:Nested
    abstract val combine: CombineOptions

    /** Configuration for mirroring annotated Kotlin `data class`es as Swift value-type `struct`s. */
    @get:Nested
    abstract val swiftStructs: SwiftStructsOptions

    /** Opt-in: bridges Kotlin `interface` default methods via Swift mirror protocols (disabled by default). */
    @get:Nested
    abstract val interfaceDefaults: InterfaceDefaultsOptions

    init {
        platformBitSize.convention(64)
        generateSwift.convention(true)
    }

    fun sealedEnums(action: Action<in SealedEnumsOptions>) = action.execute(sealedEnums)

    fun enums(action: Action<in EnumsOptions>) = action.execute(enums)

    fun flows(action: Action<in FlowsOptions>) = action.execute(flows)

    fun primitives(action: Action<in PrimitivesOptions>) = action.execute(primitives)

    fun identifiable(action: Action<in IdentifiableOptions>) = action.execute(identifiable)

    fun immutable(action: Action<in ImmutableOptions>) = action.execute(immutable)

    fun defaultsAndCopy(action: Action<in DefaultsAndCopyOptions>) = action.execute(defaultsAndCopy)

    fun foundation(action: Action<in FoundationOptions>) = action.execute(foundation)

    fun cleanNaming(action: Action<in CleanNamingOptions>) = action.execute(cleanNaming)

    fun valueClasses(action: Action<in ValueClassesOptions>) = action.execute(valueClasses)

    fun kdoc(action: Action<in KDocOptions>) = action.execute(kdoc)

    fun suspendFunctions(action: Action<in SuspendFunctionsOptions>) = action.execute(suspendFunctions)

    fun resultsAndThrows(action: Action<in ResultsAndThrowsOptions>) = action.execute(resultsAndThrows)

    fun observables(action: Action<in ObservablesOptions>) = action.execute(observables)

    fun combine(action: Action<in CombineOptions>) = action.execute(combine)

    fun swiftStructs(action: Action<in SwiftStructsOptions>) = action.execute(swiftStructs)

    fun interfaceDefaults(action: Action<in InterfaceDefaultsOptions>) = action.execute(interfaceDefaults)

    /** Snapshot for `SwiftSupportPipeline`, writing to the given absolute paths. */
    internal fun toCore(outputDir: String, apiNotesPath: String): Settings {
        val options = this
        return object : Settings {
            override val outputDir: String = outputDir
            override val apiNotesPath: String = apiNotesPath
            override val kotlinFrameworkName: String = options.kotlinFrameworkName.get()
            override val objcPrefix: String = options.objcPrefix.get()
            override val platformBitSize: Int = options.platformBitSize.get()
            override val generateSwift: Boolean = options.generateSwift.get()
            override val sealedEnums: SealedEnumsSettings = options.sealedEnums.toCore()
            override val enums: EnumsSettings = options.enums.toCore()
            override val flows: FlowsSettings = options.flows.toCore()
            override val primitives: PrimitivesSettings = options.primitives.toCore()
            override val identifiable: IdentifiableSettings = options.identifiable.toCore()
            override val immutable: ImmutableSettings = options.immutable.toCore()
            override val defaultsAndCopy: DefaultsAndCopySettings = options.defaultsAndCopy.toCore()
            override val foundation: FoundationSettings = options.foundation.toCore()
            override val cleanNaming: CleanNamingSettings = options.cleanNaming.toCore()
            override val valueClasses: ValueClassesSettings = options.valueClasses.toCore()
            override val kdoc: KDocSettings = options.kdoc.toCore()
            override val suspendFunctions: SuspendFunctionsSettings = options.suspendFunctions.toCore()
            override val resultsAndThrows: ResultsAndThrowsSettings = options.resultsAndThrows.toCore()
            override val observables: ObservablesSettings = options.observables.toCore()
            override val combine: CombineSettings = options.combine.toCore()
            override val swiftStructs: SwiftStructsSettings = options.swiftStructs.toCore()
            override val interfaceDefaults: InterfaceDefaultsSettings = options.interfaceDefaults.toCore()
        }
    }
}
