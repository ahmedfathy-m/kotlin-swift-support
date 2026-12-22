# Clean Naming, Top-Level Bridging & `@SwiftName` (`cleanNaming`)

Kotlin/Native's Objective-C export introduces three common ergonomic rough edges in Swift:
1. Top-level Kotlin functions and properties are trapped inside synthetic `*Kt` facade classes (`PricingKt.formatPrice(...)`).
2. Methods whose names begin with Objective-C ARC family keywords (`init*`, `copy*`, `mutableCopy*`, `new*`, `alloc*`) receive an awkward `do` prefix (`doInitKoin()`, `doCopyDraft()`).
3. Swift idioms often want custom argument labels (`formatPrice(_:currency:)`) or Swift-specific names without renaming the Kotlin API.

`cleanNaming` solves all three.

## Kotlin

Declare (or reuse) a `@SwiftName` annotation in your shared module:

```kotlin
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
)
annotation class SwiftName(val name: String)
```

Use top-level declarations, ARC-prefixed names, and `@SwiftName`:

```kotlin
// Pricing.kt
@SwiftName("formatPrice(_:currency:)")
fun formatAmount(amount: Long, currency: String = "EGP"): String = "$amount $currency"

val defaultCurrency: String = "EGP"

// SessionManager.kt
class SessionManager {
    fun initSession(token: String) { ... }      // Objective-C exports as doInitSession
    fun newDraft(title: String): Draft = ...    // Objective-C exports as doNewDraft

    @SwiftName("isVIP")
    val isVipMember: Boolean = false
}
```

## Swift

```swift
// Module-level Swift function & property — no `PricingKt.` facade!
let label = formatPrice(250)                     // "250 EGP"
let usd = formatPrice(250, currency: "USD")      // "250 USD"
let currency = defaultCurrency                   // "EGP"

// Clean method names — no `doInitSession` / `doNewDraft`
sessionManager.initSession(token: "abc")
let draft = sessionManager.newDraft(title: "Ticket")
let vip = sessionManager.isVIP
```

## How It Works

- **Top-level bridging (`bridgeTopLevel: true`, default):** Emits real module-level Swift functions and explicitly typed top-level properties into `KotlinTopLevel.swift`, with full primitive, enum, sealed, Foundation, value-class, and default-argument refinement. Also bridges top-level extension functions and read-only extension properties targeting generated Kotlin enums, `@SwiftEnumRepresentable` sealed enums, primitives/`String`, and Foundation types (including nullable receivers via `extension Optional where Wrapped == ...`, routing nullable Kotlin-class receivers through an on-demand `KotlinSwiftExtensionBridge.kt` so they execute properly on `nil`). Hides fully bridged `*Kt` facade classes in `KotlinModules.apinotes` (`__PricingKt`), or hides only the bridged methods when a file contains unbridged declarations.
- **`do*` prefix cleanup (`stripDoPrefix: true`, default):** Strips Kotlin/Native's Objective-C ARC `do` prefix on `init*`, `copy*`, `mutableCopy*`, `new*`, and `alloc*` methods without touching non-ARC words like `initialize`, `copyright`, or `newsletter`.
- **`@SwiftName("...")`:** Supported on classes, objects, interfaces, enums, sealed types, value classes, properties, functions, and top-level extension functions/properties (both non-suspend and `suspend`, including nullable receivers):
  - Types & properties: `@SwiftName("TicketPricer")`, `@SwiftName("isVIP")`
  - Shorthand function rename: `@SwiftName("startDI")`
  - Full labeled function signature (including `_` omitted labels): `@SwiftName("formatPrice(_:currency:)")`, `@SwiftName("reset()")`
  - Validated at compile time in both validation-only (`generateSwift: false`) and full Swift generation builds.

## Configuration

```yaml
plugins:
  kotlin-swift-support:
    cleanNaming:
      enabled: true
      bridgeTopLevel: true
      stripDoPrefix: true
      annotationName: SwiftName
      exclude: []
```

| Option | Default | Description |
| --- | --- | --- |
| `enabled` | `true` | Enable or disable clean naming features. |
| `bridgeTopLevel` | `true` | Expose public top-level functions and explicitly typed properties at Swift module scope and hide `*Kt` facades. |
| `stripDoPrefix` | `true` | Strip Objective-C ARC `do*` prefixes (`doInit*`, `doCopy*`, `doNew*`, `doAlloc*`, `doMutableCopy*`). |
| `annotationName` | `"SwiftName"` | Simple or fully-qualified name of your custom-naming annotation. |
| `exclude` | `[]` | Simple, relative qualified, or fully-qualified names of types or top-level files/members to skip. |

---

[← Back to README](../README.md)
