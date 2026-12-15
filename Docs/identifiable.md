# `@Identifiable` → SwiftUI `Identifiable` (`identifiable`)

SwiftUI `List` and `ForEach` work cleanly without manual `id: \.id` key paths when model types conform to Swift's `Identifiable` protocol. Kotlin has no `Identifiable` interface, and adding `extension Post: Identifiable {}` manually in Swift is error-prone because Objective-C `NSObject` subclasses silently fall back to `ObjectIdentifier` if the `id` property doesn't match.

`identifiable` bridges `@Identifiable`-annotated Kotlin types to Swift's `Identifiable` protocol with compile-time validation and an explicit `public typealias ID`.

## Kotlin

Declare (or reuse) a marker annotation in your shared module:

```kotlin
@Target(AnnotationTarget.CLASS)
annotation class Identifiable
```

Annotate any public class, object, enum class, or sealed type that exposes a public non-nullable `id` property:

```kotlin
@Identifiable
data class Post(
    val id: Long,
    val title: String,
    val body: String,
)
```

## Swift

```swift
// Generated inside KotlinModules:
// extension Post: Identifiable {
//     public typealias ID = Int
// }

// SwiftUI — no `id: \.id` needed
List(posts) { post in
    PostRow(post: post)
}
```

## How It Works

- **Compile-time validation across all modules:** Even in validation-only mode (`generateSwift: false` on Android/JVM modules), every `@Identifiable` declaration is checked at build time:
  - Must be a public class, object, enum class, or hidden sealed type.
  - Must expose a public, non-nullable `id` property (direct or inherited) whose Swift type conforms to `Hashable` (primitives, `String`, `UUID`, bridged enums, `value class`es, `@SwiftStruct`s, etc.).
  - Emits a per-module `KotlinSwiftIdentifiableChecks_<module>.kt` check file so `kotlinc` verifies `instance.id` accessibility and non-nullability.
- **Explicit `ID` typealias:** Always emits `public typealias ID = <SwiftType>`, preventing Swift from silently falling back to `NSObject`'s `ObjectIdentifier` identity.
- **Hidden sealed types:** For hidden sealed hierarchies annotated with `@Identifiable`, synthesizes a `public var id: ID` switch over all generated enum cases.
- **Works with `@SwiftStruct` and `value class`:** A `@SwiftStruct` annotated with `@Identifiable` conforms directly (`public struct ArticleDraft: ..., Identifiable`), and `val id: EventID` emits `public typealias ID = EventID`.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    identifiable:
      enabled: true
      annotationName: Identifiable
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable `@Identifiable` validation and Swift conformance generation. |
| `annotationName` | `"Identifiable"` | Simple or fully-qualified name of your Kotlin marker annotation. |
| `exclude` | `[]` | Simple or fully-qualified names of types to exclude. |

---

[← Back to README](../README.md)
