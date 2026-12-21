package com.fathy.kotlinswiftsupport

/**
 * Target Apple platform pointer bit size, controlling how Kotlin `Int`/`Long` (and `UInt`/`ULong`)
 * map to Swift's pointer-sized `Int`/`UInt` vs fixed-width `Int32`/`Int64` (`UInt32`/`UInt64`).
 */
enum class PlatformBitSize(val bits: Int) {
    BITS_32(32),
    BITS_64(64);

    companion object {
        fun fromBits(bits: Int): PlatformBitSize = when (bits) {
            32 -> BITS_32
            64 -> BITS_64
            else -> error("Unsupported platformBitSize: $bits. Expected 32 or 64.")
        }
    }
}

interface Settings {
    /**
     * Module directories (relative to the consumer module root) whose `src` trees are scanned
     * for public Kotlin declarations. Defaults to the consumer module itself when empty.
     */
    val sourceModules: List<String> get() = emptyList()

    /**
     * Output directory (relative to the consumer module root) for generated Swift files compiled
     * into the Kotlin framework (kept outside `src/` so the iOS project treats them as read-only).
     */
    val outputDir: String get() = "../build/kotlin-swift-support/swift"

    /** Swift module name imported/extended by generated Swift files. */
    val kotlinFrameworkName: String get() = "KotlinModules"

    /**
     * Output path (relative to the consumer module root) for the generated Clang `.apinotes` file.
     * Kept outside `src/` so Xcode's synchronized `src` group does not bundle it as an app resource.
     */
    val apiNotesPath: String get() = "../build/kotlin-swift-support/KotlinModules.apinotes"

    /**
     * Objective-C prefix emitted by Kotlin/Native in the framework header (e.g. `IosApp` for `iosApp`).
     * Defaults to the capitalized consumer module directory name when left empty.
     */
    val objcPrefix: String get() = ""

    /**
     * Target platform bit size (`64` for 64-bit iOS/macOS, `32` for 32-bit Apple targets).
     *
     * Controls integer mapping between Kotlin and Swift:
     * - `64` (default): Kotlin `Int` -> Swift `Int32`, Kotlin `Long` -> Swift `Int`
     *   (and `UInt` -> `UInt32`, `ULong` -> `UInt`).
     * - `32`: Kotlin `Int` -> Swift `Int`, Kotlin `Long` -> Swift `Int64`
     *   (and `UInt` -> `UInt`, `ULong` -> `UInt64`).
     */
    val platformBitSize: Int get() = 64

    /**
     * When true (default, used by `iosApp`), runs full Swift interop generation (Swift overlay,
     * Clang API Notes, Kotlin Flow bridge, and `@Identifiable` validation/conformance).
     *
     * When false (validation-only mode, used by KMP/Android modules), skips Swift file and API
     * Notes generation and only runs compile-time `@Identifiable` validation and Kotlin checks.
     */
    val generateSwift: Boolean get() = true

    /** Configuration for generating Swift enums from Kotlin sealed classes and sealed interfaces. */
    val sealedEnums: SealedEnumsSettings

    /** Configuration for generating native Swift enums from Kotlin `enum class`es. */
    val enums: EnumsSettings

    /** Configuration for adapting Kotlin Flows to Swift `AsyncSequence`s (`KotlinFlow`, `KotlinStateFlow`, `KotlinSharedFlow`). */
    val flows: FlowsSettings

    /** Configuration for refining Kotlin primitives (bit-size integer mapping and nullable/boxed primitive unboxing). */
    val primitives: PrimitivesSettings

    /** Configuration for bridging `@Identifiable`-annotated Kotlin types to Swift's `Identifiable` protocol. */
    val identifiable: IdentifiableSettings

    /**
     * Configuration for validating `@Immutable`-annotated Kotlin types (deeply immutable) and conforming
     * them, plus every type they reference, to Swift `Sendable`.
     */
    val immutable: ImmutableSettings

    /** Configuration for Kotlin default arguments (constructors & functions) and data class `copy(...)`. */
    val defaultsAndCopy: DefaultsAndCopySettings

    /** Configuration for bridging Kotlin date, time, UUID, and binary types to Swift Foundation types. */
    val foundation: FoundationSettings

    /** Configuration for `@SwiftName`, `do*` method prefix cleanup, and top-level function/property bridging. */
    val cleanNaming: CleanNamingSettings

    /** Configuration for bridging Kotlin `value class`es to type-safe Swift `struct` wrappers. */
    val valueClasses: ValueClassesSettings

    /** Configuration for preserving Kotlin KDoc (`/** ... */`) comments as Swift DocC (`///`) comments. */
    val kdoc: KDocSettings

    /** Configuration for bridging Kotlin `suspend` functions to cancellable Swift `async` / `async throws` functions. */
    val suspendFunctions: SuspendFunctionsSettings

    /** Configuration for bridging `kotlin.Result<T>`, `Either<E, T>`, and `@Throws` functions to Swift `Result` and Swift 6 typed `throws`. */
    val resultsAndThrows: ResultsAndThrowsSettings

    /** Configuration for generating `@MainActor @Observable` Swift classes from annotated Kotlin types exposing `StateFlow`s. */
    val observables: ObservablesSettings

    /** Opt-in Combine `AnyPublisher` bridge for Kotlin Flows (disabled by default). */
    val combine: CombineSettings

    /** Configuration for mirroring annotated Kotlin `data class`es as Swift value-type `struct`s. */
    val swiftStructs: SwiftStructsSettings

    /** Opt-in: bridges Kotlin `interface` default methods via Swift mirror protocols (disabled by default). */
    val interfaceDefaults: InterfaceDefaultsSettings
}

interface SealedEnumsSettings {
    val enabled: Boolean get() = true

    /**
     * Emits the `com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable` marker annotation
     * into this module's generated Kotlin sources. Defaults to `true` for single-module setups; in
     * multi-module projects set `false` on downstream modules that already receive the annotation
     * from a shared/models module to avoid duplicate classes.
     */
    val emitAnnotation: Boolean get() = true

    /** Simple names or fully-qualified names of sealed types to exclude from generation. */
    val exclude: List<String> get() = emptyList()
}

interface EnumsSettings {
    val enabled: Boolean get() = true

    /**
     * When true, hides the original Kotlin `enum class`es via Clang API Notes
     * (`SwiftPrivate: true`, `__`-prefixed) and exposes native Swift `enum`s directly under
     * the original Kotlin names (refining properties, functions, sealed cases, and Flows
     * that reference them).
     */
    val hideKotlinTypes: Boolean get() = true

    /**
     * Suffix appended to generated Swift enum names.
     * Defaults to `""` when [hideKotlinTypes] is true (using original names like `TicketStatus`),
     * or `"Enum"` when [hideKotlinTypes] is false.
     */
    val enumSuffix: String get() = ""

    /** Simple names or fully-qualified names of enum classes to exclude from generation. */
    val exclude: List<String> get() = emptyList()
}

interface FlowsSettings {
    val enabled: Boolean get() = true

    /** Simple names or fully-qualified names of classes/interfaces to exclude from Flow replacement. */
    val exclude: List<String> get() = emptyList()
}

interface PrimitivesSettings {
    val enabled: Boolean get() = true

    /** Simple names or fully-qualified names of classes/interfaces to exclude from primitive member refinement. */
    val exclude: List<String> get() = emptyList()
}

interface IdentifiableSettings {
    val enabled: Boolean get() = true

    /**
     * Simple name or fully-qualified name of the Kotlin annotation marking types for Swift
     * `Identifiable` conformance.
     */
    val annotationName: String get() = "Identifiable"

    /** Simple names or fully-qualified names of types to exclude from Identifiable bridging. */
    val exclude: List<String> get() = emptyList()
}

interface ImmutableSettings {
    val enabled: Boolean get() = true

    /**
     * Simple name or fully-qualified name of the Kotlin annotation marking types as deeply immutable
     * (default: Compose's `androidx.compose.runtime.Immutable`, matched by simple name).
     */
    val annotationName: String get() = "Immutable"

    /**
     * Simple or fully-qualified names of types outside the scanned sources to trust as immutable
     * (their type arguments are still checked), e.g. a value type from a third-party library.
     */
    val assumeImmutable: List<String> get() = emptyList()

    /** Simple names or fully-qualified names of annotated types to skip entirely (no validation, no `Sendable`). */
    val exclude: List<String> get() = emptyList()
}

interface DefaultsAndCopySettings {
    /**
     * Generates Swift convenience `init(...)` overloads and function wrappers preserving Kotlin
     * default parameter values (along with refined Swift types).
     */
    val defaultArguments: Boolean get() = true

    /**
     * Hides Objective-C `doCopy(...)` on public Kotlin `data class`es and generates idiomatic
     * Swift `copy(...)` methods with optional parameters.
     */
    val dataClassCopy: Boolean get() = true

    /** Simple names or fully-qualified names of classes/interfaces to exclude. */
    val exclude: List<String> get() = emptyList()
}

interface FoundationSettings {
    /**
     * Bridges Kotlin date/time/UUID/binary types (`Instant`, `Duration`, `Uuid`, `ByteArray`, and
     * `kotlinx.datetime` `LocalDate`/`LocalTime`/`LocalDateTime`/`TimeZone`) to native Swift
     * `Foundation` types (`Date`, `TimeInterval`, `UUID`, `Data`, `DateComponents`, `TimeZone`).
     */
    val enabled: Boolean get() = true

    /**
     * Bridges `kotlin.ByteArray` to Swift `Foundation.Data` when [enabled] is true.
     * Set to `false` to keep `KotlinByteArray`.
     */
    val bridgeByteArray: Boolean get() = true

    /** Simple names or fully-qualified names of classes/interfaces to exclude from Foundation type refinement. */
    val exclude: List<String> get() = emptyList()
}

interface CleanNamingSettings {
    val enabled: Boolean get() = true

    /**
     * Bridges public top-level functions and explicitly typed top-level properties to Swift
     * module-level declarations in `KotlinTopLevel.swift` and hides fully-bridged `*Kt` facades.
     */
    val bridgeTopLevel: Boolean get() = true

    /**
     * Strips Kotlin/Native's Objective-C ARC `do` prefix on methods (`doInit*`, `doCopy*`,
     * `doNew*`, `doAlloc*`, `doMutableCopy*`) and exposes the original Kotlin name in Swift.
     */
    val stripDoPrefix: Boolean get() = true

    /** Simple name or fully-qualified name of the Kotlin annotation providing custom Swift names. */
    val annotationName: String get() = "SwiftName"

    /** Simple names, relative qualified names, or fully-qualified names of types or top-level files/members to exclude. */
    val exclude: List<String> get() = emptyList()
}

interface ValueClassesSettings {
    /**
     * Generates type-safe Swift `RawRepresentable, Hashable, Sendable` wrapper `struct`s for
     * public Kotlin `value class`es (`KotlinValueClasses.swift` + on-demand `KotlinSwiftValueClassBridge.kt`)
     * and refines all properties, functions, constructors, `copy(...)`, sealed cases, enum members,
     * collections, Flows, and `@Identifiable` conformances referencing them.
     */
    val enabled: Boolean get() = true

    /** Simple names, relative qualified names, or fully-qualified names of `value class`es to exclude. */
    val exclude: List<String> get() = emptyList()
}

interface KDocSettings {
    /**
     * Captures KDoc (`/** ... */`) comments from scanned Kotlin sources and emits formatted Swift
     * DocC (`///`) comments on generated enums, cases, value class structs, refined properties and
     * functions, convenience `init(...)` / `copy(...)`, Flows, and top-level declarations.
     */
    val enabled: Boolean get() = true
}

interface SuspendFunctionsSettings {
    /**
     * Generates a Kotlin `Job`-handle bridge (`KotlinSwiftSuspendBridge.kt`) and Swift
     * `withTaskCancellationHandler` wrappers (`KotlinSuspendFunctions.swift`) for public Kotlin
     * `suspend` functions so cancelling a Swift `Task` immediately cancels the Kotlin coroutine.
     */
    val enabled: Boolean get() = true

    /** Simple names, relative qualified names, or fully-qualified names of types or top-level files/functions to exclude. */
    val exclude: List<String> get() = emptyList()
}

interface ResultsAndThrowsSettings {
    /**
     * Bridges `kotlin.Result<T>` to Swift `Result<T, any Error>`, bridges configured `Either<E, T>`
     * types to Swift 6 typed `throws(E)` (sync) / `Result<T, E>` or `KotlinSuspendError<E>` (suspend),
     * conforms `KotlinThrowable` and `Either` error enums to Swift `Error`, and upgrades sync
     * single-exception `@Throws` functions to Swift 6 typed `throws(E)`.
     */
    val enabled: Boolean get() = true

    /**
     * Simple names or fully-qualified names of 2-type-argument left-failure / right-success types
     * (e.g. `Either`, `arrow.core.Either`, `Outcome`) to bridge as typed error results.
     */
    val eitherTypes: List<String> get() = listOf("Either")

    /**
     * How `suspend` functions returning a bridged `Either<E, T>` are exposed to Swift:
     * - `"result"` (default): `async throws -> Result<T, E>` (cancellation throws `CancellationError`,
     *   domain failures are exhaustive `.failure(E)`).
     * - `"typedThrows"`: `async throws(KotlinSuspendError<E>) -> T` (exhaustive typed catch with
     *   `.failure(E)`, `.cancelled`, and `.unexpected(any Error)`).
     */
    val suspendEitherStyle: String get() = "result"

    /** Simple names, relative qualified names, or fully-qualified names of types or top-level files/functions to exclude. */
    val exclude: List<String> get() = emptyList()
}

interface ObservablesSettings {
    /**
     * Generates a `@MainActor @Observable` Swift class for every Kotlin class annotated with
     * `com.fathy.kotlinswiftsupport.annotations.Observable` (typically a ViewModel) or inheriting from one of
     * [baseClasses]: each public
     * `StateFlow` becomes a tracked property (public `MutableStateFlow`s become two-way), other
     * public members are forwarded, and `AutoCloseable.close()` runs on `deinit`. The Swift class
     * keeps the Kotlin class's name; the Kotlin class itself is exposed as `__Name` (via
     * `kotlinObject`). Requires `flows`.
     */
    val enabled: Boolean get() = true

    /**
     * Emits the `com.fathy.kotlinswiftsupport.annotations.Observable` marker annotation into this
     * module's generated Kotlin sources. Defaults to `true` for single-module setups; in
     * multi-module projects set `false` on downstream modules that already receive the annotation
     * from a shared/models module to avoid duplicate classes.
     */
    val emitAnnotation: Boolean get() = true

    /**
     * Swift observation backend for generated observable classes:
     * - `"swiftObservation"` (default): Apple's Observation framework (`import Observation`,
     *   `@Observable`, iOS 17+ / macOS 14+).
     * - `"combine"`: Combine's `ObservableObject` (`import Combine`, `@Published`, iOS 13+ / macOS 10.15+).
     */
    val type: String get() = "swiftObservation"

    /**
     * When `true`, every scanned Kotlin superclass of an `@Observable` class (stopping before
     * interfaces and 3rd-party/external library classes such as `androidx.lifecycle.ViewModel`)
     * is also treated as `@Observable` and generated with a matching Swift subclassing hierarchy.
     * Defaults to `false`.
     */
    val traceInheritance: Boolean get() = false

    /**
     * Simple or fully-qualified names of base classes (or interfaces) whose subclasses are bridged without
     * needing the `@Observable` annotation, e.g. `androidx.lifecycle.ViewModel`. Adds to the annotated classes.
     *
     * Inheritance is followed through scanned sources only: also list base classes from libraries or unscanned
     * modules that sit in between. Subclasses that cannot be bridged (abstract, generic, sealed, non-public, ...)
     * are skipped instead of failing the build.
     */
    val baseClasses: List<String> get() = emptyList()

    /** Simple names, relative qualified names, or fully-qualified names of types to skip. */
    val exclude: List<String> get() = emptyList()
}

interface CombineSettings {
    /**
     * Opt-in: emits `KotlinCombine.swift` with `asPublisher()` on `KotlinFlow`, `KotlinSharedFlow`, and
     * `KotlinStateFlow`, bridging Kotlin Flows to demand-driven Combine `AnyPublisher<Element, Never>`s
     * for UIKit / Combine codebases. Disabled by default; requires `flows`.
     */
    val enabled: Boolean get() = false
}

interface SwiftStructsSettings {
    /**
     * Mirrors every Kotlin `data class` annotated with [annotationName] as a same-named Swift `struct`
     * (`Hashable`, `Sendable`; `Codable` per type with `@SwiftStruct(codable = true)`, and `Identifiable`
     * when also `@Identifiable`).
     * The Kotlin class is renamed `__Name`; every bridged API converts to / from the struct.
     */
    val enabled: Boolean get() = true

    /** Simple or fully-qualified name of the marker annotation. */
    val annotationName: String get() = "SwiftStruct"

    /** Simple names, relative qualified names, or fully-qualified names of annotated types to skip. */
    val exclude: List<String> get() = emptyList()
}

interface InterfaceDefaultsSettings {
    /**
     * Opt-in: mirrors public non-generic, non-sealed Kotlin `interface`s that declare at least one
     * default method or default property accessor as a same-named pure-Swift `protocol Name: AnyObject`,
     * hiding the Objective-C protocol as `__Name`. Abstract members stay required in Swift while Kotlin
     * defaults are implemented in a Swift `extension` backed by a generated Kotlin `super<Name>` helper.
     *
     * Disabled by default.
     */
    val enabled: Boolean get() = false

    /** Simple names, relative qualified names, or fully-qualified names of interfaces to skip. */
    val exclude: List<String> get() = emptyList()
}
