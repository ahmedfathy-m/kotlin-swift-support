# KDoc → Swift DocC (`///`) Preservation (`kdoc`)

Kotlin/Native does not reliably carry KDoc tags and formatted comments into Swift Quick Help for refined or generated declarations.

`kdoc` captures `/** ... */` KDoc comments from your scanned Kotlin sources and emits formatted Swift DocC (`///`) comments across generated declarations. Because `apply-to-framework.sh` compiles the Swift overlay with `-emit-module-doc`, Xcode Quick Help (`⌥-Click`) and autocomplete display your Kotlin documentation directly in Swift.

## Kotlin

```kotlin
/**
 * Reserves a seat for an upcoming match.
 *
 * Calls [SeatInventory] to place a temporary hold before checkout.
 *
 * @param eventId Unique identifier of the match.
 * @param seat Target [SeatCode] to reserve.
 * @return Confirmation receipt when the hold succeeds.
 * @throws SeatUnavailableException if the seat was claimed concurrently.
 * @see SeatCode
 */
suspend fun reserveSeat(eventId: EventID, seat: SeatCode): ReservationReceipt
```

## Generated Swift DocC

```swift
/// Reserves a seat for an upcoming match.
///
/// Calls `SeatInventory` to place a temporary hold before checkout.
///
/// - Parameters:
///   - eventId: Unique identifier of the match.
///   - seat: Target `SeatCode` to reserve.
/// - Returns: Confirmation receipt when the hold succeeds.
/// - Throws: SeatUnavailableException if the seat was claimed concurrently.
/// - SeeAlso: `SeatCode`
public func reserveSeat(eventId: EventID, seat: SeatCode) async throws -> ReservationReceipt
```

## How It Works

- **Covered declarations:**
  - Sealed enums and their cases
  - Bridged Kotlin `enum class`es and enum entries
  - `value class` wrapper structs and their properties/methods
  - Refined properties and functions (falling back to enclosing class `@property` / `@param` tags when a primary constructor property has no inline KDoc)
  - `convenience init(...)` and `data class` `copy(...)`
  - Flows (including inherited Flow properties from base classes)
  - Cancellable `suspend` functions, `Result` / `Either` / `@Throws` wrappers, `@Observable` classes, `@SwiftStruct` mirrors, and top-level declarations
- **Automatic KDoc → DocC translation:**
  - Inline symbol links: `[Symbol]` → `` `Symbol` ``, `[label][Symbol]` → ``label (`Symbol`)`` (while preserving standard Markdown `[text](url)` links, inline backticks, and fenced code blocks)
  - Block tags: `@param`, `@return`/`@returns`, `@throws`/`@exception`, `@see`, `@deprecated`, and `@since` are converted into DocC callouts (`- Parameter:` / `- Parameters:`, `- Returns:`, `- Throws:`, `- SeeAlso:`, `- Note:`).

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    kdoc:
      enabled: true
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable KDoc → Swift DocC comment emission. |

---

[← Back to README](../README.md)
