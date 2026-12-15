# `@SwiftStruct` Data Classes → Swift Value-Type `struct`s (`swiftStructs`)

Kotlin/Native exports every Kotlin `data class` as an Objective-C reference type (`NSObject`). Reference types cannot be used directly where Swift APIs require true value semantics or `Codable`: TCA state, `@SceneStorage`, WidgetKit timeline entries, App Intents, or `UserDefaults` / JSON persistence.

`swiftStructs` mirrors annotated Kotlin `data class`es as same-named Swift value-type `struct`s (`Hashable`, `Sendable`, optional `Codable`, and `Identifiable` when also `@Identifiable`) and converts them automatically at every bridged API boundary.

## Kotlin

Declare a marker annotation in your shared module:

```kotlin
@Target(AnnotationTarget.CLASS)
annotation class SwiftStruct(val codable: Boolean = false)
```

Annotate your `data class`:

```kotlin
@SwiftStruct(codable = true)
@Identifiable
data class ArticleDraft(
    val id: EventID,
    val title: String,
    val priority: Priority = Priority.MEDIUM,
    val tags: List<String> = emptyList(),
    val author: DraftAuthor,                // another @SwiftStruct(codable = true)
    val updatedAt: Instant,
)

class DraftEditor {
    val drafts: StateFlow<List<ArticleDraft>> = ...
    fun save(draft: ArticleDraft): ArticleDraft = ...
}
```

## Generated Swift & Usage

```swift
// Generated inside KotlinModules (KotlinSwiftStructs.swift):
public struct ArticleDraft: KotlinBridgedStruct, Hashable, Sendable, Codable, Identifiable {
    public var id: EventID
    public var title: String
    public var priority: Priority
    public var tags: [String]
    public var author: DraftAuthor
    public var updatedAt: Date

    public init(
        id: EventID,
        title: String,
        priority: Priority = .medium,
        tags: [String] = [],
        author: DraftAuthor,
        updatedAt: Date
    )
    public init(_ kotlinValue: __ArticleDraft)    // Kotlin → Swift copy
    public var kotlinValue: __ArticleDraft        // Swift → new Kotlin instance
}

// Value semantics + Codable + bridged APIs all speak the struct directly
var draft = editor.drafts.value[0]
draft.title = "Edited"                            // local value copy; Kotlin untouched
let saved: ArticleDraft = editor.save(draft: draft)
let json = try JSONEncoder().encode(saved)
```

## How It Works

- **Same name, always:** The Swift `struct` takes the Kotlin class's name (or its `@SwiftName`). The Kotlin class is hidden as `__Name` in `KotlinModules.apinotes` and emits no refined members, `init`, or `copy` of its own because Swift structs provide mutable fields and memberwise `init` natively.
- **Automatic boundary conversion:** Values are copied across every bridged API — `StateFlow` / `Flow`, properties, function parameters and returns, `suspend` functions, sealed associated values, collections, and nested `@SwiftStruct`s.
- **Allowed field types (validated at build time):**
  - Primitives (except `Char`), `String`
  - Foundation-bridged types (`Date`, `TimeInterval`, `UUID`, `Data`, `DateComponents`, `TimeZone`)
  - Bridged Kotlin `enum class`es and `value class`es
  - Other `@SwiftStruct` types (no direct self-recursion outside collections)
  - `List`, `Set`, `Map`, and nullables of any of the above
  - Unsupported field types (plain classes, interfaces, sealed types, `Char`) fail the build naming the offending field.
- **Conformances:**
  - Always: `KotlinBridgedStruct`, `Hashable` (and `Equatable`), `Sendable`.
  - When also `@Identifiable`: `Identifiable`.
  - **`Codable` is opt-in per type:** Pass `@SwiftStruct(codable = true)` (or `@SwiftStruct(true)`). The argument must be a boolean literal (`true` / `false`). Nested `@SwiftStruct` fields inside a `Codable` struct must also set `codable = true`, and referenced bridged enums (encoded by Kotlin entry `name`, matching `kotlinx.serialization`) and `value class`es (encoded as their raw value) automatically gain `Codable` conformance.
- **Validation:** Must be a public, non-generic `data class` with a public primary constructor whose parameters are all public properties (checked in both `generateSwift` modes).

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    swiftStructs:
      enabled: true
      annotationName: SwiftStruct
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable `@SwiftStruct` mirror generation. |
| `annotationName` | `"SwiftStruct"` | Simple or fully-qualified name of your marker annotation. |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of annotated types to skip. |

---

[← Back to README](../README.md)
