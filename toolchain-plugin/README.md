# kotlin-swift-support

Kotlin Toolchain plugin (`jvm/amper-plugin`) that generates Swift interop helpers for Kotlin Multiplatform modules exported via Objective-C (`KotlinModules`).

Using Gradle? See [gradle-plugin/README.md](../gradle-plugin/README.md) for setup; the operations below apply to both.

## Operations

### Sealed classes & interfaces -> Swift enums (`sealedEnums`)
Scans public Kotlin `sealed class` and `sealed interface` hierarchies (including subtypes declared in separate files within the same package) and generates a consolidated `SealedEnums.swift` + Clang API Notes (`KotlinModules.apinotes`):

- **Direct-name Swift enums (`@SwiftEnumRepresentable`):** Marks annotated Kotlin sealed parents and subtypes `SwiftPrivate: true` (`__LoadingState`, `__LoadingStateIdle`, `__AppRoute`, `__PostDetailRoute`, ...) in `KotlinModules.apinotes`, exposing only the generated Swift enums under the exact original Kotlin names (`LoadingState<T>`, `AppRoute`, `AppError`, `PostsListViewEvent`, `LaunchViewEffect`, ...). Empty `@SwiftEnumRepresentable` sealed interfaces (such as empty `ViewEffect`s) are emitted as uninhabited `Sealed, Hashable` enums.
  - **Refined properties & functions:** Properties and non-`suspend` functions on public classes/interfaces/objects whose signatures reference `@SwiftEnumRepresentable` sealed types are marked `SwiftPrivate: true` and replaced with exact-name Swift wrappers returning/accepting the Swift enums directly.
  - **`protocol Sealed` conformance:** Every constructible enum conforms to `Sealed` (`associatedtype SealedType`, `var sealedValue: SealedType { get }`, `static func _fromSealed(_ value: SealedType) -> Self`) for seamless two-way bridging (including `Void` <-> `KotlinUnit` and inside `KotlinFlow<Effect>`).
  - **Destructured associated values:** `data object` / property-less subtypes become payload-less cases (`case idle`); subtypes with public `val`/`var` primary-constructor properties become destructured associated values (`case loaded(value: T)`).
- **Projection mode (unannotated sealed types):** Keeps unannotated Kotlin sealed types visible (not hidden in API Notes) and generates a `<Name>Sealed` projection enum whose cases wrap the actual Kotlin subtype instances (including `object` / `data object` payloads) plus a `sealedEnum()` extension method (using a `_<Name>SealedProjection` marker protocol for generic Objective-C classes and zero-arg `sealedEnum()` for non-generic and GADT hierarchies).
- **Annotation emission & validation:** Emits `com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable` when `sealedEnums.emitAnnotation: true` (set `false` on downstream modules in multi-module projects). Validates in both `generateSwift` modes that `@SwiftEnumRepresentable` is only applied to public sealed classes/interfaces and that nested sealed subtypes of an annotated parent are also annotated.

### Kotlin `enum class` -> Native Swift `enum` (`enums`)
Scans public Kotlin `enum class` declarations and generates native Swift `enum`s in `KotlinEnums.swift` + Clang API Notes (`KotlinModules.apinotes`):

- **Hidden Kotlin enum classes (`hideKotlinTypes: true`, default):** Marks every Kotlin `enum class` `SwiftPrivate: true` (`__*`) in `KotlinModules.apinotes` and exposes a native Swift `enum` under the exact original Kotlin name (`CaseIterable`, `Hashable`, `Sendable`, `KotlinBridgedEnum`), with `lowerCamelCase` entry names, `name`, `ordinal`, and forwarded public properties/methods (with full primitive, sealed, and enum refinement).
- **Full interop refinement:** Properties, functions, sealed enum cases, collections (`List`, `Set`, `Map`), `@Identifiable` conformances, and Flows referencing hidden Kotlin enums are automatically refined to accept/return the native Swift enum directly.
- **Legacy side-by-side mode (`hideKotlinTypes: false`):** Keeps Kotlin enum classes visible and emits `*Enum` types with an `.enum` extension.

### Kotlin Flows -> Swift `AsyncSequence` (`flows`)
Adapts Kotlin `Flow<T>`, `SharedFlow<T>`, and `StateFlow<T>` into SKIE-style Swift `AsyncSequence` types (`KotlinFlow<Element>`, `KotlinSharedFlow<Element>`, `KotlinStateFlow<Element>`) and hides raw Objective-C Flow properties/methods behind Clang API Notes (`KotlinModules.apinotes`):

- **Kotlin demand-driven bridge (`KotlinSwiftFlowBridge.kt`):** Generated into `generated.sources` and compiled into `KotlinModules`, using a `Channel.RENDEZVOUS` channel for backpressure, `StateFlow` conflation, clean finite-flow completion, and two-way cooperative cancellation.
- **Framework refinement (`KotlinModules.apinotes`):** Marks declared Flow properties and methods `SwiftPrivate: true` (`__viewState`, `__effect`, ...) so raw `Kotlinx_coroutines_core*Flow` types are not exposed on Swift APIs. Applied automatically in Xcode via the `Apply Kotlin Swift Support` build phase right after `Build Kotlin`.
- **Typed Swift replacements (`KotlinFlows.swift`):** Concrete classes and subclasses (e.g., `PostsListViewModel`, `LaunchViewModel`) expose exact-name properties (`viewState: KotlinStateFlow<PostsListViewState>`, `effect: KotlinFlow<LaunchViewEffect>`); generic Objective-C classes (e.g., `BaseViewModel`) expose type-inferred refinement methods (`viewState()`, `effect()`). Also includes convenience helpers (`Task.collect(_:action:)`, SwiftUI `View.collect(_:action:)`, and `KotlinStateFlow.await(until:)`).

### Primitives & Nullable Unboxing (`primitives` + `platformBitSize`)
Maps Kotlin integers according to the configured target `platformBitSize` (`64` default, or `32`) and eliminates Objective-C boxed primitive wrappers (`KotlinInt`, `KotlinLong`, `KotlinDouble`, `KotlinFloat`, `KotlinBoolean`, `KotlinByte`, `KotlinShort`, `KotlinUByte`, `KotlinUShort`, `KotlinUInt`, `KotlinULong`) from Swift APIs:

- **64-bit (`platformBitSize: 64`, default):** Kotlin `Int` -> Swift `Int32`, Kotlin `Long` -> Swift `Int` (`UInt` -> `UInt32`, `ULong` -> `UInt`).
- **32-bit (`platformBitSize: 32`):** Kotlin `Int` -> Swift `Int`, Kotlin `Long` -> Swift `Int64` (`UInt` -> `UInt`, `ULong` -> `UInt64`).
- **Nullable & collection unboxing:** Nullable primitives (`Int?`, `Long?`, `Double?`, `Float?`, `Boolean?`, …) and primitive collections (`List<Int>`, `List<Long>`, `Set<Long>`, `Map<Int, Double>`, …) on public classes, interfaces, objects, sealed enum cases, and Flows are refined via `KotlinModules.apinotes` + Swift extensions to native Swift Optionals and collections (`Int32?`, `Int?`, `Double?`, `[Int32]`, `[Int]`, …). Mutable `var` properties receive both getters and setters.

### Identifiable Bridging (`identifiable`)
Bridges Kotlin types annotated with `@Identifiable` (`com.ems.tazkarti.models.swift.Identifiable`) to Swift's `Identifiable` protocol inside `KotlinModules.framework` (`IdentifiableConformances.swift`), enabling SwiftUI `List` and `ForEach` without `id: \.id`:

- **Compile-time validation across all modules:** Enabled in validation-only mode (`generateSwift: false`) via `templates/kotlin.module-template.yaml` and in full generation mode (`generateSwift: true`) in `iosApp/module.yaml`. Any `@Identifiable` type fails compilation unless it is a public class, object, enum class, or hidden sealed type with a public, non-nullable `id` property whose Swift type conforms to `Hashable` (direct or inherited). Also emits a per-module `KotlinSwiftIdentifiableChecks_<module>.kt` check file so `kotlinc` verifies `instance.id` accessibility and non-nullability.
- **Explicit `ID` typealias:** Emits `extension <Type>: Identifiable { public typealias ID = <SwiftType> }` (preventing silent fallback to Swift's `AnyObject` `ObjectIdentifier` default), plus a synthesized `public var id` switch for hidden sealed enums.

### Default Arguments & Idiomatic `copy(...)` (`defaultsAndCopy`)
Preserves Kotlin default parameter values in Swift and replaces Kotlin/Native's `doCopy(...)` on `data class`es (`KotlinDefaultsAndCopy.swift` + `KotlinModules.apinotes`):

- **Convenience `init(...)` with defaults & refined types:** Hides Objective-C `initWith...` (`SwiftPrivate: true`, `init(__first:...)`) and emits `public convenience init(...)` with translated Swift default values (literals, `nil`, `[]`, `[:]`, hidden Kotlin/sealed enum cases, companion properties, zero-arg constructors) and refined Swift types (`Int`, native Swift enums, Optionals).
- **Idiomatic `copy(...)` on `data class`es:** Hides Objective-C `doCopy...` and emits `public func copy(...) -> Self` with optional parameters (`T? = nil` for non-null properties; `T?? = .none` for nullable properties so callers can omit to keep unchanged, pass a value to update, or pass `.some(nil)` to explicitly clear to `nil`).
- **Function default arguments:** Preserves default parameter values on public class/object/interface methods and `enum class` methods.

### `@Immutable` -> Swift `Sendable` (`immutable`)
Kotlin classes reach Swift as Objective-C classes, which Swift 6 treats as non-`Sendable`: sending a ViewState into a `Task.detached`, or across an actor boundary, is a data-race error. The plugin proves the Kotlin side immutable and then says so to Swift:

- **Roots:** types annotated `@Immutable` (Compose's `androidx.compose.runtime.Immutable`, matched by simple name; configurable via `annotationName`).
- **Deep validation, at build time, in every module:** no `var` / `lateinit var` (any visibility, including inherited ones), no delegates other than `lazy`, explicit property types, final classes (open/abstract ones could gain mutable subclasses). Every property type must itself be immutable:
  - accepted: primitives, `String`, `Unit`, ranges, `Regex`, `Instant`, `Duration`, `Uuid`, kotlinx-datetime values; read-only `List` / `Set` / `Map` / `Collection`, `Pair` / `Triple` and kotlinx immutable collections whose type arguments are immutable; scanned classes, objects, enums and sealed hierarchies (every subtype) that pass the same rules, recursively; types listed in `assumeImmutable`;
  - rejected (with the reason and the path to it): arrays (`ByteArray` included), `Mutable*` / `ArrayList` / `HashMap`..., function types, `Any`, Flows, channels, `Job`, `Iterable` / `Sequence` / `Iterator`, atomics, `StringBuilder`, non-sealed interfaces.
  - Generic type parameters are checked at each use site (`LoadingState<Instant>` checks `Instant`).
- **Errors fail the build**, e.g. `FoundationSampleViewState.kt:10: error: @Immutable on 'FoundationSampleViewState': property 'pass': 'MatchPass' (MatchPass.kt:20) → property 'qrPayload': 'ByteArray' is a mutable array`. Validation-only modules skip types outside their `sourceModules` (the iOS module re-checks with everything); give a module the modules its states reference (as `presentation` does with `models`) to catch those on Android too. A type the iOS module can't find is an error unless listed in `assumeImmutable`.
- **Output (`SendableConformances.swift`)**, for the roots and every type proven immutable through them:
  - exported classes/objects: `extension Post: @unchecked Sendable {}`;
  - generated sealed enums: `extension LoadingState: @unchecked Sendable where T: Sendable {}` (conditional on the type arguments);
  - skipped: bridged Kotlin enums (already `Sendable`), sealed subtypes (enum cases), interfaces, non-public types, and generic classes (Objective-C generics can't conform conditionally).
- ViewModels, events and anything not reachable from an `@Immutable` type stay non-`Sendable`.

### Date, Time, UUID, and Binary Type Bridging (`foundation`)
Bridges Kotlin date/time/UUID/binary types to native Swift `Foundation` types across properties, functions, constructors, `copy(...)`, sealed enum cases, `enum class` members, collections (`List`/`Set`/`Map`), Flows (`KotlinFlow`/`KotlinStateFlow`/`KotlinSharedFlow`), and `@Identifiable`:

- **Zero-dependency Kotlin stdlib types:** `kotlin.time.Instant` -> `Date`, `kotlin.time.Duration` -> `TimeInterval`, `kotlin.uuid.Uuid` -> `UUID`, `kotlin.ByteArray` -> `Data` (toggleable via `bridgeByteArray`).
- **Optional `kotlinx.datetime` types:** `kotlinx.datetime.Instant` -> `Date`, `LocalDate` / `LocalTime` / `LocalDateTime` -> `DateComponents`, `TimeZone` -> `TimeZone`.
- **On-demand Kotlin bridge (`KotlinSwiftFoundationBridge.kt`):** Emits conversion helpers into `generated.sources` ONLY for the Foundation types actually referenced in scanned sources (and deletes the file when none are used), so projects without `kotlinx-datetime` or without Foundation types incur zero extra dependencies or generated code.
- **Literal defaults:** `90.minutes` -> `5400.0`, `Instant.fromEpochSeconds(n)` -> `Date(timeIntervalSince1970: n)`, `TimeZone.UTC` / `TimeZone.of("Africa/Cairo")` -> `TimeZone(identifier: ...)!`, and positional integer `LocalDate(2027, 1, 15)` / `LocalTime(23, 30)` / `LocalDateTime(...)` -> `DateComponents(year:month:day:...)`. Any other default expression makes the Swift parameter required instead of being mistranslated.
- **`DateComponents` -> Kotlin limitation:** Swift's `DateComponents` is a loose bag of optional fields; kotlinx-datetime types are strict. The bridge reads the fields as plain numbers:
  - `LocalDate` and `LocalDateTime` REQUIRE `year`, `month` and `day`. An unset field arrives as `NSDateComponentUndefined`, which the kotlinx-datetime constructor rejects.
  - Unset `hour` / `minute` / `second` / `nanosecond` become `0` (`LocalTime`, `LocalDateTime`).
  - Out-of-range values (`month: 13`, `day: 30` in February, `hour: 24`) are rejected the same way.
  - A rejected value throws an `IllegalArgumentException` inside the bridge. The bridge isn't `@Throws`, so on iOS this **terminates the app**; it is not a catchable Swift error.
  - Every other field (`calendar`, `timeZone`, `era`, `weekday`, ...) is ignored: the numbers are taken as ISO calendar values with no conversion. Build them with `Calendar(identifier: .gregorian)` (`calendar.dateComponents([.year, .month, .day], from: date)`), or start from a `DateComponents` that came from Kotlin and change fields on it.
  - `TimeZone` -> Kotlin uses `TimeZone.of(identifier)`; an identifier kotlinx-datetime's tz database doesn't know also terminates the app (`Foundation`-only zones are rare).
- **Value-class & generic safety:** Properly handles `kotlin.time.Duration` (a Kotlin `value class`) in both unboxed direct signatures (`Int64`) and boxed nullable/collection/Flow contexts (`Any?`), plus runtime generic cast branches in `KotlinSwiftSupport.swift` for `LoadingState<Date>`, `KotlinFlow<UUID>`, etc.

### Clean Naming & Top-Level Bridging (`cleanNaming` + `@SwiftName`)
Eliminates Objective-C `*Kt` file-facade wrappers, strips Objective-C ARC `do*` method prefixes, and supports `@SwiftName("...")` (`com.ems.tazkarti.models.swift.SwiftName`) for custom Swift names and argument labels:

- **Top-level bridging (`bridgeTopLevel: true`, default):** Emits real module-level Swift functions and explicitly typed top-level properties into `KotlinTopLevel.swift` (with full primitive, enum, sealed, Foundation, and default-argument refinement). Hides fully-bridged `*Kt` facade classes in `KotlinModules.apinotes` (`__InitKoinKt`), or hides only the bridged `Class` methods when a file also has unbridged members (such as untyped `val`s or `suspend` functions).
- **`do*` prefix cleanup (`stripDoPrefix: true`, default):** Automatically strips Kotlin/Native's Objective-C ARC `do` prefix on `init*`, `copy*`, `mutableCopy*`, `new*`, and `alloc*` methods (without touching non-ARC prefixes like `initialize`, `copyright`, or `newsletter`).
- **`@SwiftName("...")`:** Customizes Swift names on classes, objects, interfaces, enums, sealed types, value classes (`@SwiftName("TicketPricer")`), properties (`@SwiftName("isVIP")`), and functions — either shorthand (`@SwiftName("startDI")`) or full labeled signatures including `_` (`@SwiftName("formatPrice(_:currency:)")`, `@SwiftName("reset()")`). Validated at compile time in both Android/KMP (`generateSwift: false`) and iOS builds.

### Kotlin `value class` -> Type-Safe Swift Wrapper `struct`s (`valueClasses`)
Restores compile-time type safety for public, non-generic Kotlin `value class` (and `inline class`) wrappers whose single non-nullable `val` property would otherwise be erased by Kotlin/Native Objective-C export (`KotlinValueClasses.swift` + on-demand `KotlinSwiftValueClassBridge.kt`):

- **Type-safe Swift wrapper `struct`s:** Emits `public struct EventID: RawRepresentable, Hashable, Sendable, CustomStringConvertible` with `rawValue`, `init(rawValue:)`, `init(_:)`, an alias for the Kotlin underlying property name (`var value: Int { rawValue }`), `description`, and forwarded public body `val` properties & methods (including `@SwiftName` renames and default arguments).
- **Zero-overhead direct bridging + on-demand boxing bridge:** Non-null direct properties/parameters wrap and unwrap inline (`EventID(rawValue: Int(__id))`, `Int64(id.rawValue)`). Nullable properties (`MoneyEGP?`), collections (`List<SeatCode>`, `Set<EventID>`, `Map<SeatCode, MoneyEGP>`), and generic contexts (`LoadingState<SeatCode>`, `KotlinFlow<EventID>`) bridge through `KotlinSwiftValueClassBridge` (emitted into `generated.sources` only when at least one value class is bridged, and deleted when unused).
- **Full interop integration:** Refines properties, functions, `convenience init(...)` (including default expressions like `EventID(101L)`), `data class` `copy(...)`, sealed enum cases, `enum class` members, top-level functions/properties, Flows, runtime cast helpers (`_kotlinSwiftCast`/`_kotlinSwiftOptionalCast`/`_kotlinSwiftToKotlin`), `@Identifiable` (`public typealias ID = EventID`), and `@Immutable` (skips duplicate `@unchecked Sendable` since generated value class structs already conform to `Sendable`).

### KDoc -> Swift DocC (`///`) Preservation (`kdoc`)
Captures KDoc (`/** ... */`) comments from scanned Kotlin sources and emits formatted Swift DocC (`///`) documentation comments across all generated Swift declarations so Xcode Quick Help and autocomplete preserve Kotlin docs (`KotlinModules.swiftdoc` is bundled automatically by `apply-to-framework.sh`):

- **Covered declarations:** Sealed enums and cases, bridged Kotlin `enum class`es and entries, `value class` structs and underlying/body members, refined properties and functions (including `@property` / `@param` tag fallback from enclosing classes), `convenience init(...)` and `data class` `copy(...)`, Flows (including inherited Flow properties from base classes like `BaseViewModel`), cancellable `suspend` functions, and top-level functions/properties.
- **DocC translation:** Converts KDoc inline links (`[Symbol]` -> `` `Symbol` ``, `[label][Symbol]` -> ``label (`Symbol`)``) while keeping Markdown links (`[text](url)`), inline backticks, and fenced code blocks untouched; translates `@param`, `@return`/`@returns`, `@throws`/`@exception`, `@see`, `@deprecated`, and `@since` into Swift DocC callouts (`- Parameter:` / `- Parameters:`, `- Returns:`, `- Throws:`, `- SeeAlso:`, `- Note:`).

### Cancellable `suspend` Functions -> Swift `async throws` (`suspendFunctions`)
Replaces Kotlin/Native's non-cancellable Objective-C `completionHandler` export for public Kotlin `suspend` functions with cooperative, cancellable Swift `async throws` wrappers (`KotlinSuspendFunctions.swift` + on-demand `KotlinSwiftSuspendBridge.kt` + `KotlinModules.apinotes`):

- **On-demand Kotlin cancellation bridge (`KotlinSwiftSuspendBridge.kt`):** Emitted into `generated.sources` ONLY when at least one `suspend` function is bridged (and deleted when unused). Launches each `suspend` call inside a `CoroutineScope(SupervisorJob() + Dispatchers.Default)` and returns a `KotlinSwiftSuspendHandle` wrapping the `Job`, using both `try`/`catch` and `job.invokeOnCompletion` to guarantee single-shot settlement even when cancelled before dispatch.
- **Cooperative Swift `withTaskCancellationHandler` wrappers (`KotlinSuspendFunctions.swift`):** Hides Kotlin/Native's raw `...WithCompletionHandler:` / `...completionHandler:` selectors in `KotlinModules.apinotes` and exposes exact-name `async throws` methods on classes, interfaces, objects, hidden Kotlin enums, hidden sealed enums, bridged `value class` structs, and top-level functions. Cancelling a Swift `Task` or SwiftUI `.task` immediately invokes `handle.cancel()`, running Kotlin's `CancellationException` / `finally` cleanup before resuming Swift with `CancellationError()`. Other Kotlin `Throwable`s are delivered as Swift `Error` via `throwable.asError()`.
- **Full interop integration:** Refines parameter and return types (primitives & bit-size integers, Optionals, collections, native Swift enums, sealed enums, Foundation types, `value class` wrappers, and `Flow`/`StateFlow`/`SharedFlow` returns), preserves Kotlin default parameter values, strips ARC `do*` prefixes, supports `@SwiftName("...")`, deduplicates `override suspend fun` wrappers on subclasses whose base already emits them, and preserves KDoc comments as Swift DocC.

### `kotlin.Result<T>`, `Either<E, T>` & Typed `throws` (`resultsAndThrows`)
Kotlin/Native exports `kotlin.Result<T>` (a `value class`) as `Any?`, `@Throws` as untyped `NSError` throws, and `Either<E, T>` as an opaque generic. This feature replaces them with idiomatic Swift (`KotlinResultsAndThrows.swift` + on-demand `KotlinSwiftResultBridge.kt` + `KotlinModules.apinotes`):

| Kotlin | Swift |
| --- | --- |
| `fun parse(raw: String): Result<Int>` / `val last: Result<T>` | `func parse(raw: String) -> Result<Int32, any Error>` / `var last: Result<T, any Error>` |
| `fun applyCoupon(code: String): Either<CheckoutError, Long>` | `func applyCoupon(code: String) throws(CheckoutError) -> Int` |
| `@Throws(PaymentDeclinedException::class) fun authorize(...)` | `func authorize(...) throws(PaymentDeclinedException) -> ...` |
| `@Throws(A::class, B::class) fun refund(...)` | `func refund(...) throws` |
| `suspend fun submit(): Either<CheckoutError, Receipt>` | `func submit() async throws -> Result<Receipt, CheckoutError>` (`suspendEitherStyle: result`) or `async throws(KotlinSuspendError<CheckoutError>) -> Receipt` (`typedThrows`) |
| `suspend fun rate(): Result<Double>` | `func rate() async throws -> Result<Double, any Error>` |

- **`Error` conformances:** `KotlinThrowable` conforms to `Error` / `LocalizedError` (`errorDescription` = Kotlin `message`), so Kotlin exceptions are caught as their own Swift classes (no `NSError` round-trip, including in `suspend` wrappers). `Either` failure types (e.g. sealed domain-error enums) get `Error` + `@unchecked Sendable` conformances (skipping types already `Sendable` via `@Immutable` and Kotlin exception subclasses, which inherit `Error`).
- **`Either` detection:** Each `eitherTypes` entry matching a scanned 2-type-parameter sealed hierarchy is destructured via its auto-detected left/right subtypes; external names fall back to Arrow's `arrow.core.Either.Left` / `.Right` (`.value`). `Either`s whose failure type can't conform to `Error` (e.g. `Either<String, T>`) keep their standard export.
- **No double wrapping:** Bridged declarations are excluded from refined members, Kotlin `enum` / `value class` forwarding, and top-level bridging, and their raw Objective-C selectors (including `...AndReturnError:` / `...error:` variants) are hidden in API Notes. Full type refinement, default arguments, `@SwiftName`, ARC `do*` cleanup, and DocC docs apply.

### `@Observable` Classes -> `@MainActor @Observable` Swift Classes (`observables`)
Classic MVVM ViewModels that expose several `StateFlow`s (`articles`, `isLoading`, `errorMessage`, ...) instead of one `ViewState` normally need a hand-written Swift `@Observable` wrapper each. Annotate the Kotlin class with `@Observable` (`com.fathy.kotlinswiftsupport.annotations.Observable`, emitted directly by the plugin) and `KotlinObservables.swift` provides it:

```kotlin
@Observable
class ArticleListViewModel(val pageSize: Int = 3) : AutoCloseable {
    val articles: StateFlow<List<ArticleSummary>>
    val isLoading: StateFlow<Boolean>
    val query = MutableStateFlow("")
    val events: SharedFlow<ArticleListEvent>
    fun refresh()
    suspend fun bookmark(id: EventID): Boolean
    override fun close()
}
```

```swift
@MainActor @Observable
public final class ArticleListViewModel {
    public private(set) var articles: [ArticleSummary]
    public private(set) var isLoading: Bool
    public var query: String                       // two-way: writes MutableStateFlow.value
    public var events: KotlinSharedFlow<ArticleListEvent> { get }
    public let kotlinObject: __ArticleListViewModel
    public init(_ kotlinObject: __ArticleListViewModel)
    public convenience init(pageSize: Int32 = 3)
    public func refresh()
    public func bookmark(id: EventID, isolation: isolated (any Actor)? = #isolation) async throws -> Bool
}

// SwiftUI
@State private var viewModel = ArticleListViewModel()
TextField("Search", text: $viewModel.query)
```

- **Annotation-free:** `baseClasses` also bridges every subclass of the listed classes (e.g. `androidx.lifecycle.ViewModel`), alongside annotated classes. See [Docs/observables.md](../Docs/observables.md#without-annotations-baseclasses).
- **Same name, always:** The Swift class takes the Kotlin class's name (or its `@SwiftName`); the Kotlin class is hidden as `__Name` via API Notes and stays reachable through `kotlinObject` for passing back into Kotlin APIs.
- **Tracked state:** Every public `StateFlow` (declared or inherited from a scanned base class) becomes a `public private(set) var`, seeded synchronously from `StateFlow.value` (no initial-render flash) and updated by `@MainActor` collector tasks that hold the object weakly. Public `MutableStateFlow`s become two-way `public var`s whose setter calls Kotlin `setValue(_:)` (echoes of equal values are skipped).
- **Forwarding:** `SharedFlow` / `Flow` properties and Flow-returning functions pass through untracked (collect them with `.collect(viewModel.events)`). Plain properties (get/set), functions, `suspend` functions (cancellable `async throws`), and `Result` / `Either` / `@Throws` functions forward to the refined API of the other features, with defaults, ARC `do*` cleanup, `@SwiftName`, and DocC.
- **Lifecycle:** `deinit` cancels the collectors and calls `close()` when the class implements `AutoCloseable` (`close()` is not forwarded). A public primary constructor becomes a `convenience init`.
- **Validation (both `generateSwift` modes):** The annotated type must be a public, non-generic, non-abstract class (not an interface, object, enum, sealed, or value class). Requires `flows.enabled`.

### `@SwiftStruct` Data Classes -> Swift Value-Type `struct`s (`swiftStructs`)
Kotlin/Native exports every class as an Objective-C reference type (`NSObject`), so models can't be used where Swift needs values: TCA state, `@SceneStorage`, WidgetKit timelines, App Intents, `Codable` persistence. Annotate a `data class` with `@SwiftStruct` (name configurable via `annotationName`; declare `annotation class SwiftStruct(val codable: Boolean = false)` in your shared module) and `KotlinSwiftStructs.swift` mirrors it:

```kotlin
@SwiftStruct(codable = true)
@Identifiable
data class ArticleDraft(
    val id: EventID,                       // value class
    val title: String,
    val priority: Priority = Priority.MEDIUM,
    val tags: List<String> = emptyList(),
    val author: DraftAuthor,               // another @SwiftStruct
    val updatedAt: Instant,
)

class DraftEditor {
    val drafts: StateFlow<List<ArticleDraft>>
    fun save(draft: ArticleDraft): ArticleDraft
}
```

```swift
public struct ArticleDraft: KotlinBridgedStruct, Hashable, Sendable, Codable, Identifiable {
    public var id: EventID
    public var title: String
    public var priority: Priority
    public var tags: [String]
    public var author: DraftAuthor
    public var updatedAt: Date
    public init(id: EventID, title: String, priority: Priority = .medium, tags: [String] = [], author: DraftAuthor, updatedAt: Date)
    public init(_ kotlinValue: __ArticleDraft)   // Kotlin -> Swift copy
    public var kotlinValue: __ArticleDraft       // Swift -> new Kotlin instance
}

// Every bridged API speaks the struct:
editor.drafts                       // KotlinStateFlow<[ArticleDraft]>
let stored = editor.save(draft: d)  // ArticleDraft in, ArticleDraft out
```

- **Same name, always:** The struct takes the Kotlin class's name (or its `@SwiftName`); the Kotlin class is hidden as `__Name` via API Notes and gets no refined members, `init`, or `copy` of its own (the struct replaces them).
- **Fields:** One `public var` per primary-constructor property, with a memberwise `init` preserving translatable Kotlin defaults. Allowed field types are Swift value types that are `Hashable`, `Sendable`, and `Codable`: primitives, `String`, Foundation-bridged types, bridged Kotlin enums and `value class`es, other `@SwiftStruct` types, and `List` / `Set` / `Map` / nullables of these. Anything else (plain classes, interfaces, sealed types, `Char`, direct self-recursion outside a collection) fails the build with the offending field.
- **Conversion:** Values are copied at the boundary (`StateFlow`, properties, function parameters and returns, `suspend` functions, sealed associated values, nested structs, collections). Mutating a struct never changes Kotlin state until you pass it back.
- **Conformances:** `Hashable` (and `Equatable`) and `Sendable` always; `Identifiable` when the class is also `@Identifiable` and has an `id` property.
- **`Codable` is opt-in per type:** `@SwiftStruct` / `@SwiftStruct(codable = false)` → no `Codable`; `@SwiftStruct(codable = true)` (or `@SwiftStruct(true)`) → `Codable`. The argument must be a `true` / `false` literal (the plugin reads source and can't resolve constants). Structs nested in a `Codable` struct must be `codable = true` too, and the bridged Kotlin enums (encoded by entry `name`, matching kotlinx.serialization) and value classes (encoded as their raw value) its fields use get `Codable` conformances.
- **Validation:** The annotated type must be a public, non-generic `data class` with a public primary constructor whose parameters are all public properties (checked in both `generateSwift` modes); field types are checked when generating Swift.

### Kotlin Flows -> Combine `AnyPublisher` (`combine`, opt-in)
For UIKit, Combine, and `ObservableObject` codebases built on `AnyPublisher` / `Set<AnyCancellable>` pipelines. **Disabled by default**; enable it in the plugin declaration (requires `flows`):

```yaml
plugins:
  kotlin-swift-support:
    combine:
      enabled: true
```

`KotlinCombine.swift` then adds `asPublisher()` to `KotlinFlow`, `KotlinSharedFlow`, and `KotlinStateFlow`:

```swift
stream.state.asPublisher()                 // AnyPublisher<CounterSnapshot, Never>
    .map(\.count)
    .receive(on: DispatchQueue.main)
    .assign(to: &$count)

stream.events.asPublisher()
    .receive(on: DispatchQueue.main)
    .sink { event in ... }
    .store(in: &cancellables)
```

- **Demand-driven:** Built directly on the rendezvous-channel `KotlinSwiftFlowSubscription` (no intermediate `Task` or buffer): Kotlin collection starts when the subscriber first requests demand and exactly one Kotlin element is pulled per unit of demand, preserving Kotlin backpressure and `StateFlow` conflation. Each subscription collects independently.
- **Lifecycle:** `StateFlow` publishers emit the current value first; a completing Kotlin `Flow` sends `.finished`; cancelling the `AnyCancellable` (or a terminating operator such as `prefix(_:)` / `first()`) cancels the Kotlin collector. Uncaught Kotlin exceptions trap, matching the `AsyncSequence` adapters (`Failure` is `Never`).
- **Threading:** Elements are delivered on Kotlin's emitting thread; add `.receive(on: DispatchQueue.main)` before touching UI.

## Configuration

Add the repository as a git submodule (see the [root README](../README.md#installation) for cloning and updating):

```sh
git submodule add https://github.com/ahmedfathy-m/kotlin-swift-support.git plugins/kotlin-swift-support
```

Register the submodule's `core/` and `toolchain-plugin/` folders in `project.yaml`:

```yaml
modules:
  - plugins/kotlin-swift-support/core
  - plugins/kotlin-swift-support/toolchain-plugin

plugins:
  - ./plugins/kotlin-swift-support/toolchain-plugin
```

Enable in `iosApp/module.yaml`:

```yaml
plugins:
  kotlin-swift-support:
    enabled: true
    platformBitSize: 64   # 64 (default) or 32
    sourceModules:
      - ../presentation
      - ../models
      - .
    outputDir: ../build/kotlin-swift-support/swift
    kotlinFrameworkName: KotlinModules
    apiNotesPath: ../build/kotlin-swift-support/KotlinModules.apinotes
    sealedEnums:
      enabled: true
      emitAnnotation: true
      exclude: []
    enums:
      enabled: true
      hideKotlinTypes: true
      exclude: []
    flows:
      enabled: true
    primitives:
      enabled: true
      exclude: []
    identifiable:
      enabled: true
      annotationName: Identifiable
      exclude: []
    defaultsAndCopy:
      defaultArguments: true
      dataClassCopy: true
      exclude: []
    foundation:
      enabled: true
      bridgeByteArray: true
      exclude: []
    immutable:
      enabled: true
      annotationName: Immutable
      assumeImmutable: []   # external types to trust (type arguments still checked)
      exclude: []
    cleanNaming:
      enabled: true
      bridgeTopLevel: true
      stripDoPrefix: true
      annotationName: SwiftName
      exclude: []
    valueClasses:
      enabled: true
      exclude: []
    kdoc:
      enabled: true
    suspendFunctions:
      enabled: true
      exclude: []
    resultsAndThrows:
      enabled: true
      eitherTypes: [Either]          # simple or fully-qualified names (e.g. arrow.core.Either)
      suspendEitherStyle: result     # result | typedThrows
      exclude: []
    observables:
      enabled: true
      emitAnnotation: true           # emits com.fathy.kotlinswiftsupport.annotations.Observable (set false on downstream modules in multi-module setups)
      baseClasses: []                # also bridge unannotated subclasses, e.g. [androidx.lifecycle.ViewModel]
      exclude: []
    combine:
      enabled: false                 # opt-in: asPublisher() on Kotlin Flows
    swiftStructs:
      enabled: true
      annotationName: SwiftStruct    # simple or fully-qualified; Codable is per type: @SwiftStruct(codable = true)
      exclude: []
    interfaceDefaults:
      enabled: false                 # opt-in: Kotlin interface default methods -> Swift mirror protocols
      exclude: []
```

## Framework Injection (Read-Only Swift Overlay)
Generated Swift sources live under `build/kotlin-swift-support/swift` (outside `iosApp/src/`, so they never appear as editable files in Xcode). During Xcode builds, the `Apply Kotlin Swift Support` phase invokes `plugins/kotlin-swift-support/core/scripts/apply-to-framework.sh`, which:
1. Installs `KotlinModules.apinotes` into `KotlinModules.framework/Headers/`.
2. Compiles the generated Swift files into `KotlinModules.framework/Modules/KotlinModules.swiftmodule/` (`-module-name KotlinModules -import-underlying-module`) with SHA-256 caching.
3. Injects `KotlinSwiftSupport.o` into the static archive `KotlinModules.framework/KotlinModules`.

All generated types (`Sealed`, direct-name sealed enums, `KotlinFlow`, `KotlinSharedFlow`, `KotlinStateFlow`, and refined properties/methods) are imported directly through `import KotlinModules` as a read-only framework binary.

## Usage

Generation runs automatically during `./kotlin build` and Xcode's `Build Kotlin` phase (`./kotlin tool xcode-integration`). You can also invoke it directly:

```sh
./kotlin do generateSwiftSupport
./kotlin test -m core
./kotlin test -m toolchain-plugin
```

## Property names that collide with `NSObject`

Verified against the Kotlin 2.5.0 Objective-C header and Swift importer:

| Kotlin property | How Swift reads it (generated code follows this) |
|---|---|
| `description`, `class` | renamed: `description_`, `class_` |
| `zone`, `retainCount`, `isProxy` | imported as methods: `zone()` |
| `hash`, `superclass`, `debugDescription`, ... | unchanged |
| `self`, `retain`, `release`, `autorelease`, `init`, `copy`, `mutableCopy`, `dealloc` | unreachable (NSObject's member wins; `dealloc` breaks the module): generation fails with a message asking to rename the property |

