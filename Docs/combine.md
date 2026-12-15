# Combine `AnyPublisher` Bridge (`combine`, opt-in)

For UIKit, Combine, and `ObservableObject` codebases built around `AnyPublisher` pipelines and `Set<AnyCancellable>`, `combine` adds `.asPublisher()` to `KotlinFlow`, `KotlinSharedFlow`, and `KotlinStateFlow`.

This feature is **disabled by default** so projects using pure Swift Concurrency (`async`/`await`) incur zero Combine dependency or generated code.

## Kotlin

```kotlin
class CounterStream {
    val state: StateFlow<CounterSnapshot> = ...
    val events: SharedFlow<CounterEvent> = ...
}
```

## Swift

```swift
import Combine
import KotlinModules

final class CounterController: ObservableObject {
    @Published var count: Int = 0
    private var cancellables = Set<AnyCancellable>()

    init(stream: CounterStream) {
        stream.state.asPublisher()                // AnyPublisher<CounterSnapshot, Never>
            .map(\.count)
            .receive(on: DispatchQueue.main)
            .assign(to: &$count)

        stream.events.asPublisher()               // AnyPublisher<CounterEvent, Never>
            .receive(on: DispatchQueue.main)
            .sink { event in
                print("Event:", event)
            }
            .store(in: &cancellables)
    }
}
```

## How It Works

- **Demand-driven subscription (`KotlinCombine.swift`):** Built directly on the rendezvous-channel `KotlinSwiftFlowSubscription` with no intermediate `Task` or extra buffer. Kotlin collection starts only when the subscriber first requests demand, and exactly one Kotlin element is pulled per unit of Combine demand — preserving Kotlin backpressure and `StateFlow` conflation. Each subscription collects independently.
- **Lifecycle & cancellation:**
  - `KotlinStateFlow.asPublisher()` emits the current value first.
  - A completing Kotlin `Flow` sends `.finished`.
  - Cancelling the `AnyCancellable` (or using a terminating Combine operator such as `first()` or `prefix(_:)`) immediately cancels the Kotlin collector.
  - Uncaught Kotlin exceptions trap, matching the `AsyncSequence` wrappers (`Failure` is `Never`).
- **Threading:** Elements are delivered on Kotlin's emitting thread. Add `.receive(on: DispatchQueue.main)` before updating UI state.
- **Requires `flows`:** `flows.enabled` must be `true`.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    combine:
      enabled: true   # disabled by default
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `false` | Opt-in: emit `KotlinCombine.swift` adding `asPublisher()` to `KotlinFlow`, `KotlinSharedFlow`, and `KotlinStateFlow`. |

---

[← Back to README](../README.md)
