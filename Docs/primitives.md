# Platform Bit-Size Integers & Primitive Unboxing (`platformBitSize` + `primitives`)

Objective-C cannot represent nullable primitives or primitives inside generic collections, so Kotlin/Native exports `Int?`, `Long?`, `Double?`, `Boolean?`, and `List<Long>` as boxed `KotlinInt?`, `KotlinLong?`, `KotlinDouble?`, `KotlinBoolean?`, and `[KotlinLong]`. In addition, Kotlin `Long` arrives as `Int64` while Swift APIs overwhelmingly expect pointer-sized `Int`.

`platformBitSize` + `primitives` maps integers cleanly for your target pointer width and eliminates all `Kotlin*` primitive box classes from your Swift APIs.

## Integer Mapping

| Kotlin Type | `platformBitSize: 64` (default) | `platformBitSize: 32` |
| --- | --- | --- |
| `Int` / `UInt` | `Int32` / `UInt32` | `Int` / `UInt` |
| `Long` / `ULong` | `Int` / `UInt` | `Int64` / `UInt64` |
| `Byte` / `Short` | `Int8` / `Int16` | `Int8` / `Int16` |
| `Float` / `Double` | `Float` / `Double` | `Float` / `Double` |
| `Boolean` | `Bool` | `Bool` |

> **Tip for 64-bit iOS/macOS:** Prefer `Long` over `Int` for IDs, counts, and indices in shared Kotlin models so Swift receives native `Int` with zero `Int32` casts.

## Kotlin

```kotlin
data class SeatSelection(
    val eventId: Long,
    val rowNumber: Int?,
    val discountPercent: Double?,
    val selectedSeatIds: List<Long>,
    val scoresByRound: Map<Long, Double>,
)
```

## Swift

```swift
// No KotlinInt, KotlinLong, KotlinDouble, or Int64 casts (on 64-bit)
let id: Int = selection.eventId
let row: Int32? = selection.rowNumber
let discount: Double? = selection.discountPercent
let seatIds: [Int] = selection.selectedSeatIds
let scores: [Int: Double] = selection.scoresByRound
```

## How It Works

- **Nullable unboxing:** Eliminates `KotlinInt`, `KotlinLong`, `KotlinDouble`, `KotlinFloat`, `KotlinBoolean`, `KotlinByte`, `KotlinShort`, `KotlinUByte`, `KotlinUShort`, `KotlinUInt`, and `KotlinULong` from Swift signatures, replacing them with native Swift Optionals (`Int?`, `Int32?`, `Double?`, `Bool?`, …).
- **Collection unboxing:** Refines `List<T>`, `Set<T>`, and `Map<K, V>` containing primitive elements into native Swift arrays, sets, and dictionaries (`[Int]`, `Set<Int>`, `[Int: Double]`).
- **Mutable properties:** Kotlin `var` properties receive both refined getters and setters.
- **Applies everywhere:** Refined consistently across class/interface/object properties and methods, constructors, `copy(...)`, sealed enum associated values, enum members, `suspend` functions, Flows, and top-level declarations.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    platformBitSize: 64   # 64 (default) or 32
    primitives:
      enabled: true
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `platformBitSize` | `64` | Target Apple pointer width (`64` or `32`). Controls which Kotlin integer maps to Swift `Int`/`UInt`. |
| `primitives.enabled` | `true` | Enable or disable primitive & nullable/collection unboxing. |
| `primitives.exclude` | `[]` | Simple or fully-qualified names of classes/interfaces to exclude from primitive refinement. |

---

[← Back to README](../README.md)
