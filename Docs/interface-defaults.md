# Interface Default Method Bridging (`interfaceDefaults`, opt-in)

Kotlin/Native exports every Kotlin `interface` member as a **required** Objective-C `@protocol` method, dropping Kotlin's default method bodies and forcing Swift conformers to re-implement every default manually.

When enabled (`interfaceDefaults.enabled = true`), `kotlin-swift-support` uses **Swift Mirror Protocols** (Option A): each qualifying Kotlin interface is hidden as `__Name` in Clang API Notes and replaced by a same-named pure-Swift `protocol Name: AnyObject` where abstract members stay required (checked at compile time) and Kotlin defaults are provided in `public extension Name` backed by a generated Kotlin `super<Name>` helper.

This feature is **disabled by default** because crossing the boundary between a pure-Swift protocol and the hidden Objective-C protocol requires adapter allocation and identity tracking.

## Kotlin

```kotlin
package com.example.sdk

/** Receives SDK analytics callbacks. */
interface AnalyticsDelegate {
    val tag: String
    val enabled: Boolean get() = true

    fun onEvent(name: String)

    fun onError(code: Long, message: String): String = "[$tag] Error $code: $message"

    fun format(prefix: String): String = "$prefix:$tag:${onError(0L, "ok")}"
}

class AnalyticsHub {
    var delegate: AnalyticsDelegate? = null
    fun dispatch(delegate: AnalyticsDelegate): String = delegate.format("HUB")
}
```

## Swift

Any Swift class — including `UIViewController` subclasses or pure Swift classes without `NSObject` — can conform by implementing only the abstract Kotlin members:

```swift
import KotlinModules

final class AppAnalyticsDelegate: AnalyticsDelegate {
    var tag: String { "App" }

    func onEvent(name: String) {
        print("Event:", name)
    }

    // `enabled`, `onError`, and `format` use Kotlin's default implementations automatically.
    // Override any default you want to customize:
    func onError(code: Int, message: String) -> String {
        "Custom(\(code)): \(message)"
    }
}

let delegate = AppAnalyticsDelegate()
delegate.format(prefix: "LOG")     // Calls Kotlin's `format`, which dispatches back to Swift's `tag` and `onError`

let hub = AnalyticsHub()
hub.delegate = delegate
assert(hub.delegate === delegate)  // Identity is preserved across Swift ↔ Kotlin round-trips
```

Concrete Kotlin classes implementing the interface also receive a convenience helper (e.g. `ConsoleDelegate().asAnalyticsDelegate()`), and any Kotlin API returning or accepting `AnalyticsDelegate` converts automatically.

## How It Works

- **Swift mirror protocol (`KotlinInterfaceDefaults.swift`):**
  - The Objective-C protocol is hidden as `__Name` via Clang API Notes.
  - A pure-Swift `public protocol Name: AnyObject` is emitted with refined Swift types (unboxed primitives, sealed enums, `@SwiftStruct`, `@Observable`, `Foundation` types, `@SwiftName`, ARC `do*` cleanup, and DocC comments).
  - Mirrored superinterfaces are preserved as Swift protocol inheritance (`public protocol RichLogger: BaseLogger`); abstract non-mirrored superinterfaces are flattened.
  - Kotlin default methods and default properties are emitted in `public extension Name`.
- **Kotlin `super<Name>` bridge (`KotlinSwiftInterfaceDefaultsBridge.kt`):**
  - Each mirrored interface with defaults gets an internal delegating wrapper (`class _Bridge(private val delegate: Name) : Name by delegate`) that invokes `super<Name>.member(...)`.
  - When a Kotlin default body calls an abstract member or another default method overridden in Swift, Kotlin's `by delegate` dispatches dynamically back to the Swift conformer without recursion.
- **Identity-preserving bidirectional adapter:**
  - Passing a Swift conformer to Kotlin wraps it in an `NSObject, __Name` adapter cached in an `NSMapTable.weakToWeakObjects()` table (zero retain cycles; exact `===` identity preserved while alive, so `register(d)` / `unregister(d)` and round-trip `hub.delegate === d` work as expected).
  - Returning a Kotlin implementation to Swift unwraps Swift adapters back to the original Swift object, or wraps Kotlin objects in a cached Swift proxy that forwards directly to Kotlin's implementation.
- **Supported & skipped interfaces:**
  - Mirrors public, non-generic, non-sealed Kotlin interfaces declaring or inheriting at least one default method or complete default property accessor (`val` with `get()`, or `var` with both `get()` and `set()`).
  - Interfaces with unresolved external superinterfaces, generic members, `suspend` / `Flow` / `Result` / `Either` / `@Throws` / `vararg` / inferred-return members, or `NSObject`-colliding member names are skipped cleanly.

## Configuration

**Kotlin Toolchain (`module.yaml`):**

```yaml
plugins:
  kotlin-swift-support:
    interfaceDefaults:
      enabled: true   # disabled by default
      exclude: []
```

**Gradle (`build.gradle.kts`):**

```kotlin
kotlinSwiftSupport {
    interfaceDefaults {
        enabled = true
        exclude.add("InternalDelegate")
    }
}
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `false` | Opt-in: bridge public non-generic, non-sealed Kotlin interfaces with default members as pure-Swift mirror protocols. |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of interfaces to skip. |

---

[← Back to README](../README.md)
