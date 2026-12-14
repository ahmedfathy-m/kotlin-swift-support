# `kotlin-swift-support` Roadmap

## Implemented

- **Sealed classes & interfaces → Swift `enum`s (`sealedEnums`):** Direct-name Swift enums (hiding Kotlin `__*` types via Clang API Notes), destructured associated values, bidirectional `Sealed` conformance, `Void` ↔ `KotlinUnit` bridging, and refined properties/functions.
- **Kotlin `enum class` → Native Swift `enum` (`enums`):** Direct-name native Swift enums (`KotlinBridgedEnum`, `CaseIterable`, `Hashable`, `Sendable`) hiding Kotlin `__*` enum classes via Clang API Notes, forwarding public properties/methods, and refining properties, functions, sealed cases, Flows, and `@Identifiable` conformances.
- **Kotlin Flows → Swift `AsyncSequence` (`flows`):** Demand-driven `KotlinFlow`, `KotlinSharedFlow`, and `KotlinStateFlow` wrappers with `Task.collect`, SwiftUI `View.collect`, and `KotlinStateFlow.await(until:)`.
- **Platform bit-size integers & nullable/collection unboxing (`platformBitSize` + `primitives`):** Configurable 64-bit / 32-bit integer mapping (`Long` → `Int` on 64-bit) and elimination of `KotlinInt`, `KotlinLong`, `KotlinDouble`, etc. from Swift APIs.
- **`@Identifiable` bridging (`identifiable`):** Compile-time validation across all Kotlin modules (`generateSwift: false`) plus Swift `Identifiable` conformances with explicit `public typealias ID`.
- **Default arguments & idiomatic `copy(...)` (`defaultsAndCopy`):** Convenience `init(...)` overloads preserving Kotlin defaults & refined Swift types, idiomatic `data class` `copy(...)` (with `T?? = .none` for nullable fields), and function default arguments on classes and enums.
- **Date, Time, UUID, and Binary Type Bridging (`foundation`):** Bridges `kotlin.time.Instant` / `kotlinx.datetime.Instant` → `Date`, `kotlin.time.Duration` → `TimeInterval`, `kotlin.uuid.Uuid` → `UUID`, `kotlin.ByteArray` → `Data`, and `kotlinx.datetime` `LocalDate`/`LocalTime`/`LocalDateTime` → `DateComponents` and `TimeZone` → `TimeZone`, via an on-demand `KotlinSwiftFoundationBridge.kt` emitted only for referenced types.
- **`@Immutable` → Swift `Sendable` (`immutable`):** Build-time deep-immutability validation of `@Immutable` types and everything they reference (in every module), then `@unchecked Sendable` conformances for them (conditional `where T: Sendable` for generated sealed enums) in `SendableConformances.swift`.
- **Clean naming & top-level bridging (`cleanNaming` + `@SwiftName`):** Bridges public top-level functions and explicitly typed properties to module-level Swift declarations (`KotlinTopLevel.swift`, hiding `*Kt` facades), strips Objective-C ARC `do*` prefixes (`doInit*`/`doCopy*`/`doNew*`/`doAlloc*`/`doMutableCopy*`), and validates/applies `@SwiftName("...")` across types, properties, and functions.
- **Kotlin `value class` → Type-safe Swift wrapper `struct`s (`valueClasses`):** Emits `RawRepresentable, Hashable, Sendable, CustomStringConvertible` Swift `struct`s (`KotlinValueClasses.swift`) + on-demand `KotlinSwiftValueClassBridge.kt` for boxing/unboxing and body member forwarding, integrated across properties, functions, `init`/`copy(...)`, collections, sealed cases, Flows, `@Identifiable`, `@Immutable`, and `@SwiftName`.
- **KDoc → Swift DocC (`///`) preservation (`kdoc`):** Captures Kotlin `/** ... */` KDoc comments (types, enum entries, properties, functions, `@property`/`@param` tags, top-level declarations, inherited Flows) and emits formatted Swift DocC (`///`) comments with DocC callouts (`- Parameters:`, `- Returns:`, `- Throws:`, `- SeeAlso:`, `- Note:`), compiled into `KotlinModules.swiftdoc` for Xcode Quick Help.
- **Cancellable `suspend` functions (`suspendFunctions`):** Bridges public Kotlin `suspend` functions (classes, interfaces, objects, enums, sealed types, value classes, and top-level functions) to cancellable Swift `async throws` APIs via an on-demand Kotlin `Job`-handle bridge (`KotlinSwiftSuspendBridge.kt`) and Swift `withTaskCancellationHandler` wrappers (`KotlinSuspendFunctions.swift`), propagating Swift `Task` cancellation immediately to Kotlin coroutines, mapping `CancellationException` → `CancellationError` and other `Throwable`s → Swift `Error`, and applying full type refinement, default arguments, `@SwiftName`, ARC `do*` cleanup, and DocC docs.
- **`kotlin.Result<T>`, `Either<E, T>` & typed `throws` (`resultsAndThrows`):** Bridges non-`suspend` functions/properties returning `kotlin.Result<T>` to Swift `Result<T, any Error>`, configured `Either<E, T>` types (custom sealed hierarchies auto-detected, Arrow fallback) to Swift 6 typed `throws(E)`, and `@Throws(Single::class)` functions to typed `throws(Single)` via an on-demand Kotlin bridge (`KotlinSwiftResultBridge.kt`) and `KotlinResultsAndThrows.swift`; `suspend` functions return `Result<T, E>` (or `throws(KotlinSuspendError<E>)`), `KotlinThrowable` and `Either` failure types conform to Swift `Error`, and bridged declarations are excluded from every other generator.
- **`@Observable` classes → same-named `@MainActor @Observable` Swift classes (`observables`):** Classic multi-`StateFlow` ViewModels (or any annotated class) get a generated Swift class with the Kotlin name (the Kotlin class becomes `__Name`, reachable via `kotlinObject`), tracking every public `StateFlow` (including inherited ones) as a SwiftUI-observable property seeded synchronously from `.value`, binding `MutableStateFlow`s two-way, passing `SharedFlow`/`Flow`s through, forwarding plain properties, functions, `suspend` functions, and `Result`/`Either`/`@Throws` functions, and calling `AutoCloseable.close()` on `deinit` (`KotlinObservables.swift`).
- **Combine `AnyPublisher` bridge (`combine`, opt-in):** `asPublisher()` on `KotlinFlow`, `KotlinSharedFlow`, and `KotlinStateFlow` returning `AnyPublisher<Element, Never>` (`KotlinCombine.swift`), backed directly by the demand-driven Kotlin subscription: collection starts on first demand, exactly one Kotlin element is requested per unit of Combine demand, Flow completion maps to `.finished`, and cancelling the `AnyCancellable` (or operators like `prefix(_:)`) cancels the Kotlin collector. Disabled by default; enable with `combine.enabled: true`.
- **Read-only Swift overlay:** Compiled directly into `KotlinModules.framework` (`Modules/KotlinModules.swiftmodule/` + `KotlinSwiftSupport.o`), never exposed as editable Swift files inside `iosApp/src/`.

---

## Upcoming Features

### TCA / WidgetKit / Live Activities / Value-Type SwiftUI

#### 2.5 Kotlin `data class` → Swift `struct` Value-Type Projection (`@SwiftStruct` + `Codable`)
- **Problem:** Objective-C classes (`NSObject`) are reference types and do not conform to `Codable` (required by `@SceneStorage`, WidgetKit timelines, App Intents, and TCA state).
- **Proposed design:** Support a `@SwiftStruct` annotation that generates pure Swift `struct` mirrors (`Equatable`, `Hashable`, `Sendable`, `Identifiable`, optional `Codable`) with bidirectional Kotlin ↔ Swift conversion.

### Shared Multi-Module SDKs & Large Teams

#### 2.6 Package-to-Namespace Grouping
- **Problem:** Objective-C flattens every Kotlin package into a single global namespace, causing collision suffixes (`Post`, `Post_`, `Post__`) across modules.
- **Proposed design:** Group Kotlin packages into Swift caseless `enum` namespaces (e.g. `Ticketing.Order`, `Auth.Session`) via Clang API Notes and Swift `typealias`es.

#### 2.7 Kotlin Interface Default Method Bridging
- **Problem:** When Swift classes conform to a Kotlin `interface` (e.g., SDK delegates/callbacks), Kotlin's default method implementations are lost in Objective-C protocols.
- **Proposed design:** Forward Kotlin `DefaultImpls` into Swift protocol extensions to restore default implementations for Swift conformers.
