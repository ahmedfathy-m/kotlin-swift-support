# Roadmap: Kotlin Interface Default Method Bridging

**Status:** On hold  
**Category:** Shared Multi-Module SDKs & Large Teams

## Problem

When Swift classes conform to a Kotlin `interface` (for example, SDK delegates or callback interfaces), Kotlin's default method implementations are lost. Kotlin/Native exports every interface member as a **required** Objective-C `@protocol` method, forcing Swift conformers to re-implement every default method manually.

## Technical Constraint

Swift protocol extensions cannot satisfy Objective-C protocol requirements: a non-`@objc` extension method on an `@objc` protocol is ignored by Objective-C conformance checking (verified with `swiftc`). Because of this, the straightforward idea of forwarding Kotlin `DefaultImpls` from a Swift protocol extension is not viable.

## Candidate Designs

### Option A: Swift Mirror Protocol
- Hide the Objective-C protocol as `__Name` in Clang API Notes.
- Generate a same-named pure-Swift `protocol Name: AnyObject`:
  - Abstract Kotlin interface members remain required protocol requirements (checked at compile time).
  - Kotlin methods with default bodies are implemented in a Swift `extension Name` that invokes the Kotlin default implementation via a generated Kotlin `super<Name>` bridge helper.
- Convert between Swift conformers and Kotlin `__Name` at every bridged API boundary via a generated adapter object.
- **Pros:** Any Swift class (including `UIViewController` subclasses) can conform cleanly; abstract members are enforced at compile time.
- **Cons:** Requires adapter allocation/identity tracking at every API boundary where the interface crosses between Swift and Kotlin.

### Option B: Kotlin Open Base Class
- Generate `open class NameDefaults : Name` in Kotlin whose methods delegate to the interface's defaults.
- Swift callers subclass `NameDefaults` and override only the methods they need.
- **Pros:** Minimal codegen, zero boundary adapter overhead.
- **Cons:** Forces single inheritance (cannot be used by `UIViewController` or other subclasses), and missing abstract members are only caught at runtime instead of compile time.

---

[← Back to README](../../README.md)
