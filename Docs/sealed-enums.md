# Sealed Classes & Interfaces → Swift `enum`s (`sealedEnums`)

Kotlin/Native exports `sealed class` and `sealed interface` hierarchies as Objective-C class hierarchies, forcing non-exhaustive `if let` / `as?` downcasting in Swift.

Because Kotlin sealed types serve two different roles — pure value-like tagged unions (ADTs like `LoadingState`, `AppRoute`, `ViewEvent`) and richer OOP/polymorphic hierarchies (stateful objects with methods/private state, multi-level sealed sub-hierarchies, multiple inheritance, GADTs) — `sealedEnums` supports **both** on a per-hierarchy basis via `@SwiftEnumRepresentable`:

1. **Annotated with `@SwiftEnumRepresentable`:** Hides the Kotlin hierarchy via Clang API Notes and replaces it directly with a same-named, destructured Swift `enum` conforming to `Sealed`.
2. **Unannotated:** Keeps the Kotlin classes/protocols visible in Swift and generates a `<Name>Sealed` projection enum wrapping the actual Kotlin subtype instances plus a `sealedEnum()` extension method (SKIE / Swift Export style).

---

## Mode 1: `@SwiftEnumRepresentable` (Direct-Name Swift `enum`)

Use `@SwiftEnumRepresentable` (`com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable`, emitted automatically by the plugin) for value-like ADTs such as states, routes, events, effects, and domain errors.

### Kotlin

```kotlin
import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

@SwiftEnumRepresentable
sealed interface LoadingState<out T> {
    data object Idle : LoadingState<Nothing>
    data object Loading : LoadingState<Nothing>
    data class Loaded<T>(val value: T) : LoadingState<T>
    data class Failure(val message: String) : LoadingState<Nothing>
}

@SwiftEnumRepresentable
sealed interface ScreenEffect // Empty sealed interfaces become uninhabited Swift enums

data class PostsViewState(
    val content: LoadingState<List<Post>>,
)
```

### Swift

```swift
// Exhaustive switch — no downcasting, no default branch, no .sealedEnum() wrapper
switch state.content {
case .idle, .loading:
    PostsSkeleton()
case .loaded(let posts):
    PostsList(posts: posts)
case .failure(let message):
    ErrorBanner(message: message)
}

// Passing Swift enums back into Kotlin APIs works directly
viewModel.setEvent(event: .refresh)
```

### Behavior

- **Hidden Kotlin types:** Marks every Kotlin sealed parent and subtype `SwiftPrivate: true` (`__LoadingState`, `__LoadingStateLoaded`, …) in `KotlinModules.apinotes` and exposes only the generated Swift `enum` under the original Kotlin name.
- **Destructured associated values:** `data object` / property-less subtypes become payload-less cases (`case idle`); subtypes with public primary-constructor properties become destructured associated values (`case loaded(value: T)`). Subtypes in separate files within the same package are discovered automatically.
- **Empty sealed interfaces:** Emitted as uninhabited `Sealed, Hashable` enums.
- **Bidirectional `Sealed` conformance:** Every constructible enum conforms to `protocol Sealed` (`associatedtype SealedType`, `var sealedValue: SealedType`, `static func _fromSealed(_ value: SealedType) -> Self`), including `Void` ↔ `KotlinUnit` bridging.
- **Extension properties:** Top-level read-only extension properties (`val LoadingState<*>.isLoaded: Boolean`) are emitted as Swift extensions of the generated enum (`state.isLoaded`). They need an explicit type and a receiver that isn't nullable or limited to specific type arguments, and their name can't match an enum case. Requires `cleanNaming.bridgeTopLevel` (on by default). Extension *functions* and `var`s are not bridged.
- **Automatic member refinement:** Properties, functions, constructors, `copy(...)`, Flows, and `@Observable` classes referencing `@SwiftEnumRepresentable` types are refined to accept and return the Swift enums directly.

---

## Mode 2: Unannotated Sealed Types (`<Name>Sealed` + `sealedEnum()`)

Leave `@SwiftEnumRepresentable` off when a sealed hierarchy carries methods, private state, object identity, `open` subclasses, multi-level subtyping, multiple inheritance, or GADT constraints.

### Kotlin

```kotlin
// Stateful sealed class with methods & private state
sealed class SocketSession {
    data object Disconnected : SocketSession()
    class Connected(
        val url: String,
        private val transport: WebSocketTransport,
    ) : SocketSession() {
        fun send(frame: ByteArray) { ... }
    }
}

// Multi-level sealed interface hierarchy
sealed interface AppError
sealed interface NetworkError : AppError {
    data object Offline : NetworkError
    data class Http(val code: Long) : NetworkError
}
data object TokenExpired : AppError
```

### Generated Swift & Usage

```swift
// Generated:
// public enum SocketSessionSealed: Hashable {
//     case disconnected(SocketSession.Disconnected)
//     case connected(SocketSession.Connected)
// }
// public extension SocketSession {
//     func sealedEnum() -> SocketSessionSealed { ... }
// }

switch session.sealedEnum() {
case .disconnected:                     // Swift allows ignoring the object payload when unused
    showOffline()
case .connected(let connected):         // Full Kotlin instance — methods & identity preserved
    connected.send(frame: data)
    print(connected.url)
}

// Multi-level subtyping stays intact
switch error.sealedEnum() {
case .networkError(let netErr):         // Still a real `any NetworkError`
    let delay = backoffDelay(error: netErr)
    switch netErr.sealedEnum() {
    case .offline: showOffline()
    case .http(let http): showStatus(http.code)
    }
case .tokenExpired:
    promptLogin()
}
```

### Behavior

- **Kotlin types stay visible:** Neither the sealed parent nor its subtypes are hidden in `KotlinModules.apinotes`, and referencing properties/functions keep their Kotlin types.
- **Kotlin instance payloads:** Every case in `<Name>Sealed` wraps the actual Kotlin subtype instance (including `object` / `data object` payloads), preserving methods, private state, identity, and subtyping.
- **Generic sealed types:**
  - **GADT hierarchies** whose subtypes are concrete (e.g. `sealed interface Query<out R>` with `GetUser : Query<User>`) generate a non-generic `QuerySealed` and zero-argument `query.sealedEnum()`.
  - **Generic subtypes** (e.g. `sealed class ResultBox<T>` with `Ok<T>`) generate `<Name>Sealed<T: AnyObject>` and `sealedEnum(as:)` (using a `_<Name>SealedProjection` marker protocol on generic Objective-C classes for Swift 6 compatibility).
- **Empty unannotated sealed interfaces:** Skipped (no projection enum emitted).

---

## Validation & Multi-Module Setup

- **Build-time validation (both `generateSwift: false` and `true`):**
  - `@SwiftEnumRepresentable` may only be applied to `public` `sealed class` or `sealed interface` declarations.
  - Any nested `sealed` subtype of a `@SwiftEnumRepresentable` parent must also be annotated with `@SwiftEnumRepresentable`.
- **Multi-module annotation emission:** In multi-module projects, set `sealedEnums.emitAnnotation: true` on the lowest shared module that declares sealed types (e.g. `models/module.yaml`) and `sealedEnums.emitAnnotation: false` on downstream modules (`presentation/module.yaml`, `iosApp/module.yaml`) so the annotation class is emitted once.

---

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    sealedEnums:
      enabled: true
      emitAnnotation: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable sealed enum generation and `@SwiftEnumRepresentable` validation. |
| `emitAnnotation` | `true` | Emit `com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable` into this module's generated Kotlin sources. Set `false` on downstream modules in multi-module projects. |
| `exclude` | `[]` | Simple or fully-qualified names of sealed types to skip. |

---

[← Back to README](../README.md)
