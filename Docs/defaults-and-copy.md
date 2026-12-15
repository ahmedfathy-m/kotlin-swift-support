# Default Arguments & Idiomatic `copy(...)` (`defaultsAndCopy`)

Objective-C does not support default parameter values, so Kotlin/Native strips every default argument from constructors and methods. It also exports Kotlin `data class` `copy(...)` as `doCopy(...)` requiring every single field to be passed again.

`defaultsAndCopy` restores Kotlin default arguments in Swift and replaces `doCopy(...)` with an idiomatic `copy(...)` method where every parameter is optional.

## Kotlin

```kotlin
data class TicketFilter(
    val query: String = "",
    val status: TicketStatus = TicketStatus.CONFIRMED,
    val maxPrice: Long? = null,
    val tags: List<String> = emptyList(),
)

class TicketSearch {
    fun search(
        query: String,
        limit: Long = 20L,
        includeArchived: Boolean = false,
    ): List<Ticket> = ...
}
```

## Swift

```swift
// Convenience init with Kotlin defaults and refined Swift types
let filter = TicketFilter()
let activeFilter = TicketFilter(query: "Derby", maxPrice: 500)

// Idiomatic data class copy(...) — pass only the fields you want to change
let updated = activeFilter.copy(query: "Final")

// Clearing a nullable property uses Swift double-optional (.some(nil))
let unlimited = activeFilter.copy(maxPrice: .some(nil))

// Function default arguments
let results = search.search(query: "Derby")
let allResults = search.search(query: "Derby", includeArchived: true)
```

## How It Works

- **Convenience `init(...)`:** Hides Kotlin/Native's `initWith...` selector in `KotlinModules.apinotes` and generates a `public convenience init(...)` with refined Swift types and translated default values.
- **Supported default expressions:**
  - Literals (`String`, `Boolean`, numbers, `null` → `nil`)
  - Empty collections (`emptyList()` / `listOf()` → `[]`, `emptySet()` → `[]`, `emptyMap()` → `[:]`)
  - Bridged Kotlin enum entries (`TicketStatus.CONFIRMED` → `.confirmed`) and sealed `data object`s (`LoadingState.Idle` → `.idle`)
  - Value class literals (`EventID(101L)` → `EventID(101)`)
  - Foundation literals (`90.minutes`, `Instant.fromEpochSeconds(...)`, `TimeZone.UTC`, `LocalDate(2027, 1, 15)`, etc.)
  - Companion properties and zero-argument constructors
  - Any complex expression that cannot be safely translated in Swift becomes a required parameter rather than emitting broken code.
- **Idiomatic `copy(...)` on `data class`es:** Hides Objective-C `doCopy(...)` and emits `public func copy(...) -> Self`:
  - Non-nullable properties take `T? = nil` (omit to keep the current value).
  - Nullable properties take `T?? = .none`: omit to keep unchanged, pass a value (`500`) to set, or pass `.some(nil)` to explicitly clear to `nil`.
- **Function default arguments:** Generated for public methods on classes, objects, interfaces, `enum class`es, `value class`es, top-level functions, and `suspend` functions.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    defaultsAndCopy:
      defaultArguments: true
      dataClassCopy: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `defaultArguments` | `true` | Generate Swift convenience `init(...)` overloads and function wrappers preserving Kotlin default arguments. |
| `dataClassCopy` | `true` | Hide Objective-C `doCopy(...)` and generate idiomatic `copy(...)` methods on public `data class`es. |
| `exclude` | `[]` | Simple or fully-qualified names of classes/interfaces to exclude. |

---

[← Back to README](../README.md)
