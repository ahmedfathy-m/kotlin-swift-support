# Cancellable `suspend` Functions → Swift `async throws` (`suspendFunctions`)

Kotlin/Native exports `suspend` functions to Objective-C as `completionHandler` callbacks, which Swift imports as `async throws` — **without cooperative cancellation**. Cancelling a Swift `Task` or navigating away from a SwiftUI `.task` leaves the Kotlin coroutine running in the background until it finishes on its own.

`suspendFunctions` replaces those raw `completionHandler` exports with cancellable Swift `async throws` wrappers backed by a Kotlin `Job` handle.

## Kotlin

```kotlin
class TicketRepository {
    suspend fun fetchTickets(
        eventId: EventID,
        includeExpired: Boolean = false,
    ): List<Ticket> {
        // Runs in a cancellable coroutine; `finally` runs immediately if Swift cancels
        return api.getTickets(eventId, includeExpired)
    }
}
```

## Swift

```swift
// SwiftUI .task — leaving the screen cancels the Kotlin coroutine immediately!
.task {
    do {
        let tickets = try await repository.fetchTickets(eventId: eventID)
        render(tickets)
    } catch is CancellationError {
        // Cleanly cancelled
    } catch {
        showError(error)
    }
}

// Manual Task cancellation also cancels Kotlin immediately
let task = Task {
    try await repository.fetchTickets(eventId: eventID, includeExpired: true)
}
task.cancel()
```

## How It Works

- **On-demand Kotlin cancellation bridge (`KotlinSwiftSuspendBridge.kt`):** Emitted into generated Kotlin sources ONLY when at least one `suspend` function is bridged (and deleted when unused). Launches each call inside `CoroutineScope(SupervisorJob() + Dispatchers.Default)` and returns a `KotlinSwiftSuspendHandle` wrapping the `Job`, using both `try`/`catch` and `job.invokeOnCompletion` to guarantee single-shot settlement even if cancelled before dispatch.
- **Cooperative `withTaskCancellationHandler` wrappers (`KotlinSuspendFunctions.swift`):** Hides Kotlin/Native's raw `...WithCompletionHandler:` / `...completionHandler:` selectors in `KotlinModules.apinotes` and exposes exact-name `async throws` methods on classes, interfaces, objects, hidden Kotlin enums, hidden sealed enums, bridged `value class` structs, top-level functions, and top-level `suspend` extensions (including Kotlin enums, sealed enums, primitives/`String`, Foundation types, and nullable receivers via `extension Optional where Wrapped == ...`).
- **Cancellation & error mapping:**
  - Cancelling the Swift `Task` calls `handle.cancel()`, running Kotlin's `CancellationException` / `finally` cleanup and resuming Swift with `CancellationError()`.
  - Other Kotlin `Throwable`s are delivered as Swift `Error` (and catchable as their Kotlin exception class when `resultsAndThrows` is enabled).
- **Full interop integration:** Refines parameter and return types (primitives, Optionals, collections, enums, sealed enums, Foundation types, `value class` wrappers, `@SwiftStruct`s, and `Flow` returns), preserves Kotlin default arguments, strips ARC `do*` prefixes, respects `@SwiftName`, deduplicates `override suspend fun` wrappers, and preserves KDoc comments.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    suspendFunctions:
      enabled: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable cancellable `suspend` function wrappers. |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of types or top-level files/functions to skip. |

---

[← Back to README](../README.md)
