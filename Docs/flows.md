# Kotlin Flows → Swift `AsyncSequence` (`flows`)

Kotlin/Native exports `Flow<T>`, `SharedFlow<T>`, and `StateFlow<T>` as generic Objective-C interfaces with raw `collect(collector:completionHandler:)` methods that don't integrate with Swift structured concurrency or cooperative cancellation.

`flows` hides the raw Objective-C Flow properties/methods behind Clang API Notes and replaces them with demand-driven Swift `AsyncSequence` types: `KotlinFlow<Element>`, `KotlinSharedFlow<Element>`, and `KotlinStateFlow<Element>`.

## Kotlin

```kotlin
class TickerRepository {
    val currentPrice: StateFlow<Double> = ...
    val alerts: SharedFlow<PriceAlert> = ...
    fun priceHistory(symbol: String): Flow<Double> = ...
}
```

## Swift

```swift
// Iterate with standard Swift async/await
for await price in repository.currentPrice {
    print("Price:", price)
}

// Synchronous current value on KotlinStateFlow
let latest = repository.currentPrice.value

// Wait until a predicate holds on a KotlinStateFlow
await repository.currentPrice.await { $0 > 100.0 }

// SwiftUI View convenience modifier (cancels automatically when view disappears)
SomeView()
    .collect(repository.alerts) { alert in
        handle(alert)
    }

// Task convenience helper (runs action on @MainActor)
let task = Task.collect(repository.alerts) { alert in
    handle(alert)
}
```

## How It Works

- **Demand-driven Kotlin bridge (`KotlinSwiftFlowBridge.kt`):** Emitted into generated Kotlin sources and compiled into `KotlinModules`. Uses `Channel.RENDEZVOUS` so Kotlin only produces the next element when Swift pulls it — preserving Kotlin backpressure, `StateFlow` conflation, clean finite-flow completion, and two-way cooperative cancellation.
- **Hidden raw Objective-C members:** Flow properties and methods are marked `SwiftPrivate: true` in `KotlinModules.apinotes` so raw `Kotlinx_coroutines_core*Flow` types are never exposed on Swift APIs.
- **Typed Swift replacements:**
  - Concrete classes and subclasses expose exact-name properties (e.g., `viewState: KotlinStateFlow<PostsViewState>`, `effect: KotlinFlow<ScreenEffect>`).
  - Generic Objective-C base classes expose type-inferred refinement methods (`viewState()`, `effect()`).
- **Full element refinement:** Element types inside Flows are automatically refined for sealed enums, native Kotlin enums, bit-size integers, Foundation types, `value class` wrappers, `@SwiftStruct`s, and collections.
- **Built-in Swift helpers:**
  - `Task.collect(_ flow:action:)` — launches a `Task` collecting the flow and invoking `action` on `@MainActor`.
  - SwiftUI `View.collect(_ flow:action:)` — wraps `.task { for await … }`, invoking `action` on `@MainActor`.
  - `KotlinStateFlow.await(until:)` — suspends until the predicate returns `true`, inheriting caller actor isolation.
- **Combine interop:** If you need Combine `AnyPublisher`s in addition to `AsyncSequence`, see [Combine `AnyPublisher` Bridge](combine.md).

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    flows:
      enabled: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable Flow → `AsyncSequence` bridging. Required by `observables` and `combine`. |
| `exclude` | `[]` | Simple or fully-qualified names of classes/interfaces to skip. |

---

[← Back to README](../README.md)
