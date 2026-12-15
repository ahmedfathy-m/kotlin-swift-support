# Date, Time, UUID & Binary Bridging (`foundation`)

Kotlin date/time, UUID, and binary types (`Instant`, `Duration`, `Uuid`, `ByteArray`, and `kotlinx.datetime` types) cross Objective-C export as opaque Kotlin types (`KotlinByteArray`, `Kotlinx_datetimeLocalDate`, or raw `Int64` for `Duration`) that require tedious manual conversion on iOS.

`foundation` bridges them directly to native Swift `Foundation` types across properties, functions, constructors, `copy(...)`, sealed enum cases, enum members, collections, Flows, and `@Identifiable`.

## Type Mapping

| Kotlin Type | Swift `Foundation` Type | Dependency |
| --- | --- | --- |
| `kotlin.time.Instant` | `Date` | Kotlin stdlib |
| `kotlin.time.Duration` | `TimeInterval` (`Double` seconds) | Kotlin stdlib |
| `kotlin.uuid.Uuid` | `UUID` | Kotlin stdlib |
| `kotlin.ByteArray` | `Data` (toggleable via `bridgeByteArray`) | Kotlin stdlib |
| `kotlinx.datetime.Instant` | `Date` | Optional (`kotlinx-datetime`) |
| `kotlinx.datetime.LocalDate` | `DateComponents` (`year`, `month`, `day`) | Optional (`kotlinx-datetime`) |
| `kotlinx.datetime.LocalTime` | `DateComponents` (`hour`, `minute`, `second`, `nanosecond`) | Optional (`kotlinx-datetime`) |
| `kotlinx.datetime.LocalDateTime` | `DateComponents` (date + time fields) | Optional (`kotlinx-datetime`) |
| `kotlinx.datetime.TimeZone` | `TimeZone` | Optional (`kotlinx-datetime`) |

## Kotlin

```kotlin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.Uuid
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

data class MatchPass(
    val id: Uuid,
    val kickoff: Instant,
    val matchDate: LocalDate = LocalDate(2027, 1, 15),
    val duration: Duration = 90.minutes,
    val venueZone: TimeZone = TimeZone.of("Africa/Cairo"),
    val qrPayload: ByteArray,
)
```

## Swift

```swift
let pass = MatchPass(
    id: UUID(),
    kickoff: Date(),
    qrPayload: Data([0x01, 0x02, 0x03])
)

let formatted = pass.kickoff.formatted(date: .abbreviated, time: .shortened)
let minutes = pass.duration / 60.0       // TimeInterval (90.0)
let payload: Data = pass.qrPayload
```

## How It Works

- **On-demand Kotlin bridge (`KotlinSwiftFoundationBridge.kt`):** Emits conversion helpers ONLY for the Foundation types actually referenced in your scanned sources (and deletes the file when none are used). Projects without `kotlinx-datetime` incur zero extra dependencies or generated code.
- **Literal default translation:** Supports `90.minutes` → `5400.0`, `Instant.fromEpochSeconds(n)` → `Date(timeIntervalSince1970: n)`, `TimeZone.UTC` / `TimeZone.of("Africa/Cairo")` → `TimeZone(identifier: ...)!`, and positional integer `LocalDate(2027, 1, 15)` / `LocalTime(23, 30)` / `LocalDateTime(...)` → `DateComponents(...)`.
- **Generic & value-class safety:** Handles `kotlin.time.Duration` (a Kotlin `value class`) cleanly in both unboxed direct signatures (`Int64`) and boxed nullable/collection/Flow contexts (`Any?`), as well as generic wrappers like `LoadingState<Date>` and `KotlinFlow<UUID>`.

## Important Caveats (`DateComponents` & `TimeZone`)

Swift's `DateComponents` is a loose bag of optional fields, whereas `kotlinx.datetime` types are strict:

- `LocalDate` and `LocalDateTime` **require** `year`, `month`, and `day`. An unset field arrives as `NSDateComponentUndefined`, which `kotlinx.datetime` rejects.
- Unset `hour` / `minute` / `second` / `nanosecond` default to `0` (`LocalTime`, `LocalDateTime`).
- Out-of-range values (`month: 13`, `day: 30` in February, `hour: 24`) or unknown `TimeZone` identifiers throw an `IllegalArgumentException` inside the bridge. Because the bridge is not `@Throws`, invalid values **terminate the app** on iOS rather than throwing a catchable Swift error.
- Calendar metadata (`calendar`, `timeZone`, `era`, `weekday`, …) is ignored — fields are treated as ISO Gregorian values. Construct them with `Calendar(identifier: .gregorian)` (`calendar.dateComponents([.year, .month, .day], from: date)`), or modify a `DateComponents` received from Kotlin.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    foundation:
      enabled: true
      bridgeByteArray: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable Foundation type bridging. |
| `bridgeByteArray` | `true` | Bridge `kotlin.ByteArray` to Swift `Foundation.Data`. Set `false` to keep `KotlinByteArray`. |
| `exclude` | `[]` | Simple or fully-qualified names of classes/interfaces to skip. |

---

[← Back to README](../README.md)
