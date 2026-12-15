# Kotlin `enum class` → Native Swift `enum` (`enums`)

Kotlin/Native exports Kotlin `enum class`es as Objective-C classes with static properties (`TicketStatus.confirmed`), which means Swift cannot use dot-shorthand exhaustively without `default:` branches or conform to `CaseIterable`.

`enums` replaces Kotlin `enum class`es with native Swift `enum`s conforming to `CaseIterable`, `Hashable`, `Sendable`, and `KotlinBridgedEnum`.

## Kotlin

```kotlin
enum class TicketStatus(val label: String, val isActive: Boolean) {
    PENDING("Pending", true),
    CONFIRMED("Confirmed", true),
    CANCELLED("Cancelled", false);

    fun canRefund(): Boolean = this == CONFIRMED
}

data class Ticket(
    val id: Long,
    val status: TicketStatus,
)
```

## Swift

```swift
// Exhaustive switch with lowerCamelCase cases
switch ticket.status {
case .pending:
    Badge("Pending", color: .orange)
case .confirmed:
    Badge("Confirmed", color: .green)
case .cancelled:
    Badge("Cancelled", color: .gray)
}

// Forwarded properties, methods, name/ordinal, and CaseIterable
let label = ticket.status.label          // "Confirmed"
let refundable = ticket.status.canRefund()
let allStatuses = TicketStatus.allCases  // [.pending, .confirmed, .cancelled]
let kotlinName = ticket.status.name      // "CONFIRMED"
let ordinal = ticket.status.ordinal      // 1 (Int on 64-bit)
```

## How It Works

- **Direct names (`hideKotlinTypes: true`, default):** Marks the Kotlin `enum class` `SwiftPrivate: true` (`__TicketStatus`) in `KotlinModules.apinotes` and exposes a native Swift `enum` under the exact Kotlin name.
- **Conformances:** Generated Swift enums conform to `CaseIterable`, `Hashable`, `Sendable`, and `KotlinBridgedEnum` (and `Codable`, encoded by entry `name`, when referenced by a `@SwiftStruct(codable = true)`).
- **Case naming:** `SCREAMING_SNAKE_CASE` and `PascalCase` entries are converted to idiomatic Swift `lowerCamelCase` (escaping Swift keywords with backticks when needed).
- **Forwarded members:** Public properties and methods declared on the Kotlin `enum class` (including default arguments, `@SwiftName`, and KDoc) are forwarded onto the Swift `enum`, along with `name: String` and `ordinal`.
- **Full interop refinement:** Properties, functions, constructors, `copy(...)`, sealed enum cases, collections (`List`, `Set`, `Map`), `@Identifiable` conformances, and Flows referencing hidden Kotlin enums are automatically refined to use the native Swift `enum`.
- **Legacy side-by-side mode (`hideKotlinTypes: false`):** Keeps the Kotlin enum class visible and emits a `*Enum` Swift enum with a `.enum` conversion property.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    enums:
      enabled: true
      hideKotlinTypes: true
      enumSuffix: ""
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable native Swift enum generation. |
| `hideKotlinTypes` | `true` | Hide Kotlin `enum class`es (`SwiftPrivate: true`) and expose the Swift enums under the original Kotlin names. |
| `enumSuffix` | `""` (`"Enum"` when `hideKotlinTypes: false`) | Optional suffix appended to generated Swift enum names. |
| `exclude` | `[]` | Simple or fully-qualified names of enum classes to skip. |

---

[← Back to README](../README.md)
