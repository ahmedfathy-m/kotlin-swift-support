# Kotlin `value class` → Type-Safe Swift Wrapper `struct`s (`valueClasses`)

Kotlin `value class` (and `inline class`) wrappers prevent mixing up IDs, currencies, and codes in Kotlin, but Kotlin/Native erases them to raw primitives or `Any?` in Objective-C — completely losing type safety in Swift.

`valueClasses` restores compile-time type safety by generating lightweight Swift `struct` wrappers (`RawRepresentable`, `Hashable`, `Sendable`, `CustomStringConvertible`) and refining every API that uses them.

## Kotlin

```kotlin
import kotlin.jvm.JvmInline

@JvmInline
value class EventID(val value: Long)

@JvmInline
value class SeatCode(val code: String) {
    val section: String get() = code.substringBefore("-")
    fun formatted(prefix: String = "Seat"): String = "$prefix $code"
}

@Identifiable
data class TicketReservation(
    val id: EventID,
    val seat: SeatCode,
    val companionSeat: SeatCode? = null,
    val allSeats: List<SeatCode> = emptyList(),
)
```

## Swift

```swift
// Compile-time type safety — cannot accidentally pass a SeatCode where EventID is expected
let eventID = EventID(101)               // or EventID(rawValue: 101)
let seat = SeatCode("A-12")
let section: String = seat.section       // "A" (forwarded body property)
let text = seat.formatted()              // "Seat A-12" (forwarded body method with default)

let reservation = TicketReservation(
    id: eventID,
    seat: seat,
    companionSeat: SeatCode("A-13"),
    allSeats: [seat]
)

// Works seamlessly with @Identifiable, Flows, collections, and sealed enums
let typedId: EventID = reservation.id
```

## How It Works

- **Generated wrapper `struct`s (`KotlinValueClasses.swift`):** Public, non-generic Kotlin `value class`es wrapping a single non-nullable `val` become:
  ```swift
  public struct EventID: RawRepresentable, Hashable, Sendable, CustomStringConvertible {
      public let rawValue: Int
      public init(rawValue: Int)
      public init(_ rawValue: Int)
      public var value: Int { rawValue }
      public var description: String { ... }
  }
  ```
- **Forwarded body members:** Public body `val` properties and methods (including `@SwiftName` renames and default arguments) are forwarded onto the Swift `struct`.
- **Direct wrapping + on-demand boxing bridge:** Non-null direct properties/parameters wrap and unwrap inline with zero extra bridge overhead. Nullable properties (`SeatCode?`), collections (`List<SeatCode>`, `Set<EventID>`, `Map<SeatCode, MoneyEGP>`), and generic contexts (`LoadingState<SeatCode>`, `KotlinFlow<EventID>`) bridge through an on-demand `KotlinSwiftValueClassBridge.kt` emitted only when at least one `value class` is bridged.
- **Full interop integration:** Works across properties, functions, `convenience init(...)` (including default expressions like `EventID(101L)`), `data class` `copy(...)`, sealed enum cases, enum members, top-level functions/properties, `suspend` functions, Flows, `@Identifiable` (`public typealias ID = EventID`), `@Immutable`, `@SwiftStruct` (including `Codable` encoding as raw value), and `@SwiftName`.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    valueClasses:
      enabled: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable `value class` → Swift `struct` generation. |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of `value class`es to skip. |

---

[← Back to README](../README.md)
