# `@Immutable` → Swift 6 `Sendable` (`immutable`)

Kotlin classes reach Swift as Objective-C classes, which Swift 6 treats as non-`Sendable`. Passing a `ViewState` or model into a `Task.detached` or across actor boundaries triggers a Swift 6 data-race compiler error.

`immutable` deeply verifies `@Immutable`-annotated Kotlin types at build time across all modules and emits `@unchecked Sendable` conformances for every type proven immutable.

## Kotlin

Use Compose's `androidx.compose.runtime.Immutable` or your own `@Immutable` annotation:

```kotlin
import androidx.compose.runtime.Immutable

@Immutable
data class PostsViewState(
    val content: LoadingState<List<Post>>,
    val selectedTag: String?,
)

data class Post(
    val id: Long,
    val title: String,
    val publishedAt: Instant,
)
```

## Swift

```swift
// Generated inside SendableConformances.swift:
// extension PostsViewState: @unchecked Sendable {}
// extension Post: @unchecked Sendable {}
// extension LoadingState: @unchecked Sendable where T: Sendable {}

// Swift 6 strict concurrency — compiles cleanly with no warnings
Task.detached {
    let summary = formatSnapshot(state)
    await MainActor.run { display(summary) }
}
```

## Validation Rules

Validation runs at build time in **every** module (both `generateSwift: false` and `generateSwift: true`):

- **Class rules:** No `var` or `lateinit var` (any visibility, including inherited properties), no property delegates other than `lazy`, explicit property types, and classes must be `final` (not `open` or `abstract`).
- **Accepted property types:**
  - Primitives, `String`, `Unit`, ranges, `Regex`, `Instant`, `Duration`, `Uuid`, and `kotlinx.datetime` value types
  - Read-only `List`, `Set`, `Map`, `Collection`, `Pair`, `Triple`, and `kotlinx.collections.immutable` types whose type arguments are immutable
  - Scanned classes, objects, enums, value classes, and sealed hierarchies (every subtype checked recursively)
  - External types explicitly listed in `assumeImmutable` (type arguments are still checked)
- **Rejected property types (fails the build with the exact property path):**
  - Arrays (`Array`, `ByteArray`, `IntArray`, …) — store bytes as a `String` (e.g. base64) and expose a `fun bytes(): ByteArray` helper instead
  - `MutableList` / `MutableSet` / `MutableMap` / `ArrayList` / `HashMap`
  - Function / lambda types, `Any`, `Flow` / `Channel` / `Job`, `Iterable` / `Sequence` / `Iterator`, atomics, `StringBuilder`, and non-sealed interfaces

Example build failure:
```text
FoundationSampleViewState.kt:10: error: @Immutable on 'FoundationSampleViewState':
  property 'pass': 'MatchPass' (MatchPass.kt:20) → property 'qrPayload': 'ByteArray' is a mutable array
```

## Generated Output

- Exported classes and objects: `extension Post: @unchecked Sendable {}`
- Generated sealed enums: `extension LoadingState: @unchecked Sendable where T: Sendable {}` (conditional on generic type arguments)
- Skipped automatically: bridged Kotlin enums and value classes (already `Sendable`), sealed subtypes (enum cases), interfaces, non-public types, generic classes (Objective-C generics cannot conform conditionally), and types not reachable from an `@Immutable` root (such as ViewModels and events).

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    immutable:
      enabled: true
      annotationName: Immutable
      assumeImmutable: []
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable build-time immutability validation and `Sendable` generation. |
| `annotationName` | `"Immutable"` | Simple or fully-qualified name of the immutability annotation (defaults to matching `Immutable`, e.g. Compose's `@Immutable`). |
| `assumeImmutable` | `[]` | Simple or fully-qualified names of third-party types outside `sourceModules` to trust as immutable (their type arguments are still validated). |
| `exclude` | `[]` | Simple or fully-qualified names of annotated types to skip entirely. |

---

[← Back to README](../README.md)
