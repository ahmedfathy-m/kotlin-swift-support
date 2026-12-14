# kotlin-swift-support

A Kotlin Toolchain (`jvm/amper-plugin`) plugin that bridges Kotlin Multiplatform Objective-C exports (`KotlinModules.framework`) into idiomatic, Swift 6–ready Swift APIs compiled directly into a read-only framework overlay.

## Implemented Features

- **Sealed classes & interfaces → Swift `enum`s (`sealedEnums`):** Direct-name Swift enums (hiding `__*` Kotlin types via Clang API Notes), destructured associated values, bidirectional `Sealed` protocol conformance, `Void` ↔ `KotlinUnit` bridging, uninhabited enums for empty sealed interfaces, and refined properties/methods.
- **Kotlin `enum class` → Native Swift `enum` (`enums`):** `CaseIterable`, `Hashable`, `Sendable`, `KotlinBridgedEnum` enums with `lowerCamelCase` cases and forwarded properties/methods.
- **Kotlin Flows → Swift `AsyncSequence` (`flows`):** Demand-driven `KotlinFlow`, `KotlinSharedFlow`, and `KotlinStateFlow` wrappers backed by `Channel.RENDEZVOUS`, plus `Task.collect`, SwiftUI `View.collect`, and `KotlinStateFlow.await(until:)`.
- **Platform bit-size integers & primitive unboxing (`platformBitSize` + `primitives`):** Configurable 64-bit / 32-bit mapping (`Long` → `Int` on 64-bit) and elimination of `KotlinInt`/`KotlinLong`/`KotlinDouble` wrappers across Optionals, collections, sealed cases, and Flows.
- **`@Identifiable` bridging (`identifiable`):** Compile-time validation across all Kotlin modules + Swift `Identifiable` conformances with explicit `public typealias ID`.
- **Default arguments & idiomatic `copy(...)` (`defaultsAndCopy`):** `convenience init(...)` with Kotlin default values, `data class` `copy(...)` (with `T?? = .none` for nullable fields), and function default arguments.
- **Date, Time, UUID & Binary bridging (`foundation`):** `Instant` → `Date`, `Duration` → `TimeInterval`, `Uuid` → `UUID`, `ByteArray` → `Data`, and `kotlinx.datetime` `LocalDate`/`LocalTime`/`LocalDateTime` → `DateComponents` & `TimeZone` → `TimeZone` via an on-demand Kotlin bridge.
- **`@Immutable` → Swift `Sendable` (`immutable`):** Build-time deep-immutability verification across referenced models, enums, sealed hierarchies, and collections, emitting `@unchecked Sendable` conformances for Swift 6 strict concurrency.
- **Clean naming & top-level bridging (`cleanNaming` + `@SwiftName`):** Module-level Swift functions/properties (hiding `*Kt` facades), Objective-C ARC `do*` prefix stripping, and compile-time-validated `@SwiftName("...")` with custom argument labels.
- **Kotlin `value class` → Type-safe Swift `struct`s (`valueClasses`):** `RawRepresentable, Hashable, Sendable, CustomStringConvertible` wrapper structs with forwarded body properties/methods and full collection/nullable/generic bridging.
- **KDoc → Swift DocC (`///`) preservation (`kdoc`):** Translates Kotlin KDoc comments and tags (`@param`, `@property`, `@return`, `@throws`, `@see`, `@deprecated`, `@since`, `[Symbol]` links) into Swift DocC comments compiled into `KotlinModules.swiftdoc`.
- **Cancellable `suspend` functions (`suspendFunctions`):** Bridges Kotlin `suspend` functions to cancellable Swift `async throws` wrappers (`KotlinSuspendFunctions.swift` + on-demand `KotlinSwiftSuspendBridge.kt`) using `withTaskCancellationHandler`, immediately cancelling the underlying Kotlin coroutine when a Swift `Task` / `.task` is cancelled while applying full type refinement, defaults, `@SwiftName`, and DocC docs.
- **`kotlin.Result<T>`, `Either<E, T>` & typed `throws` (`resultsAndThrows`):** `Result<T>` → Swift `Result<T, any Error>`, `Either<E, T>` → Swift 6 typed `throws(E)` with exhaustive `catch`, `@Throws(Single::class)` → typed `throws(Single)`, and `suspend` variants returning `Result<T, E>`, with `KotlinThrowable` and domain error enums conforming to Swift `Error`.
- **`@Observable` classes → `@MainActor @Observable` Swift classes (`observables`):** Same-named Swift classes for annotated ViewModels/stores: every `StateFlow` becomes a SwiftUI-tracked property, `MutableStateFlow`s bind two-way (`$viewModel.query`), other members are forwarded, and `AutoCloseable.close()` runs on `deinit`.
- **Combine `AnyPublisher` bridge (`combine`, opt-in):** `flow.asPublisher()` → demand-driven `AnyPublisher<Element, Never>` for UIKit / Combine / `ObservableObject` codebases, with Kotlin cancellation on `AnyCancellable` teardown. Disabled by default.
- **`@SwiftStruct` data classes → Swift `struct`s (`swiftStructs`):** Same-named `Hashable`, `Sendable` (and opt-in `Codable` via `@SwiftStruct(codable = true)`, `Identifiable`) value-type mirrors for TCA state, `@SceneStorage`, WidgetKit, and App Intents, converted automatically at every bridged API.

See [plugin/README.md](plugin/README.md) for full configuration reference and [ROADMAP.md](ROADMAP.md) for upcoming features.

## Repository Layout

```
plugin/     jvm/amper-plugin source, unit tests, and framework overlay script
shared/     KMP showcase library exercising every plugin feature + JVM tests
iosApp/     SwiftUI (Swift 6 strict concurrency) showcase app with interactive demos
```

## Build & Test

```sh
# 1. Run plugin unit tests
./kotlin test -m plugin

# 2. Run shared showcase library unit tests
./kotlin test -m shared -p jvm

# 3. Build the iOS SwiftUI showcase app (compiles KotlinModules + read-only Swift overlay + Swift 6 app)
xcodebuild -project iosApp/module.xcodeproj \
  -scheme Showcase \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build/xcode \
  build
```
