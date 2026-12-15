# `kotlin.Result<T>`, `Either<E, T>` & Swift 6 Typed `throws` (`resultsAndThrows`)

Kotlin/Native exports `kotlin.Result<T>` (a `value class`) as `Any?`, `@Throws` functions as untyped `NSError` throws, and functional `Either<E, T>` types as opaque generics.

`resultsAndThrows` upgrades all three into idiomatic Swift `Result` and Swift 6 typed `throws(E)` APIs, with `KotlinThrowable` and domain error enums conforming directly to Swift `Error`.

## Mapping Overview

| Kotlin | Swift |
| --- | --- |
| `fun parse(raw: String): Result<Int>` / `val last: Result<T>` | `func parse(raw: String) -> Result<Int32, any Error>` / `var last: Result<T, any Error>` |
| `fun applyCoupon(code: String): Either<CheckoutError, Long>` | `func applyCoupon(code: String) throws(CheckoutError) -> Int` |
| `@Throws(PaymentDeclinedException::class) fun authorize(...)` | `func authorize(...) throws(PaymentDeclinedException) -> ...` |
| `@Throws(A::class, B::class) fun refund(...)` | `func refund(...) throws` |
| `suspend fun submit(): Either<CheckoutError, Receipt>` | `async throws -> Result<Receipt, CheckoutError>` (`result`, default) or `async throws(KotlinSuspendError<CheckoutError>) -> Receipt` (`typedThrows`) |
| `suspend fun rate(): Result<Double>` | `func rate() async throws -> Result<Double, any Error>` |

## Kotlin

```kotlin
sealed interface CheckoutError {
    data object ExpiredCoupon : CheckoutError
    data class MinimumNotMet(val required: Long) : CheckoutError
}

sealed interface Either<out E, out T> {
    data class Left<out E>(val value: E) : Either<E, Nothing>
    data class Right<out T>(val value: T) : Either<Nothing, T>
}

class PaymentDeclinedException(val reason: String) : Exception(reason)

class CheckoutService {
    fun applyCoupon(code: String): Either<CheckoutError, Long> = ...
    fun parseQuantity(raw: String): Result<Long> = ...

    @Throws(PaymentDeclinedException::class)
    fun authorize(amount: Long): String = ...

    suspend fun submitOrder(code: String): Either<CheckoutError, Receipt> = ...
}
```

## Swift

```swift
// Exhaustive Swift 6 typed throws for Either<CheckoutError, Long>
do {
    let discount: Int = try service.applyCoupon(code: "SAVE20")
} catch let error {
    switch error {                    // Compiler knows error is CheckoutError!
    case .expiredCoupon:
        showMessage("Coupon expired")
    case .minimumNotMet(let required):
        showMessage("Spend at least \(required)")
    }
}

// Single-exception @Throws → typed throws(PaymentDeclinedException)
do {
    let token = try service.authorize(amount: 500)
} catch let declined {                // PaymentDeclinedException directly, no NSError cast!
    print(declined.reason)
}

// kotlin.Result<T> → Swift Result<T, any Error>
switch service.parseQuantity(raw: "3") {
case .success(let qty): print(qty)
case .failure(let err): print(err)
}

// suspend Either<E, T> (default suspendEitherStyle: "result")
let result = try await service.submitOrder(code: "SAVE20")   // throws CancellationError if cancelled
switch result {
case .success(let receipt): show(receipt)
case .failure(.expiredCoupon): showMessage("Expired")
case .failure(.minimumNotMet(let min)): showMessage("Min: \(min)")
}
```

## How It Works

- **`Error` conformances:**
  - `KotlinThrowable` conforms to `Error` and `LocalizedError` (`errorDescription` returns Kotlin's `message`), so Kotlin exceptions are caught as their own Swift classes with no `NSError` round-trip.
  - `Either` failure types (such as sealed domain-error enums) receive `Error` and `@unchecked Sendable` conformances automatically (skipping types already `Sendable` via `@Immutable` and Kotlin exception subclasses).
- **`Either` detection:** Any entry in `eitherTypes` matching a scanned 2-type-parameter sealed hierarchy is destructured via its auto-detected left/right subtypes; external names fall back to Arrow's `arrow.core.Either.Left` / `.Right` (`.value`). `Either`s whose failure type cannot conform to `Error` (e.g., `Either<String, T>`) fall back to standard export.
- **No double wrapping:** Bridged declarations are excluded from generic member refinement, enum/value-class forwarding, and top-level bridging, and raw Objective-C selectors (including `...AndReturnError:` / `...error:`) are hidden in `KotlinModules.apinotes`.
- **Full interop integration:** Applies type refinement, default arguments, `@SwiftName`, ARC `do*` cleanup, and KDoc → DocC comments.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    resultsAndThrows:
      enabled: true
      eitherTypes: [Either]          # simple or fully-qualified names (e.g. arrow.core.Either)
      suspendEitherStyle: result     # result | typedThrows
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable `Result`, `Either`, and `@Throws` bridging. |
| `eitherTypes` | `["Either"]` | Simple or fully-qualified names of 2-type-argument left-failure / right-success types to bridge. |
| `suspendEitherStyle` | `"result"` | `"result"` → `async throws -> Result<T, E>` (cancellation throws `CancellationError`); `"typedThrows"` → `async throws(KotlinSuspendError<E>) -> T` (exhaustive `.failure(E)`, `.cancelled`, `.unexpected(any Error)`). |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of types or top-level files/functions to skip. |

---

[← Back to README](../README.md)
