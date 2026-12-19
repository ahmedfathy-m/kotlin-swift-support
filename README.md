# kotlin-swift-support

A source-level Kotlin Toolchain (`jvm/amper-plugin`) plugin that turns Kotlin Multiplatform's Objective-C export (`KotlinModules.framework`) into an idiomatic, Swift 6–ready Swift API.

It generates Clang API Notes, on-demand Kotlin bridge helpers, and a read-only Swift overlay compiled directly into `KotlinModules.framework` — no editable generated Swift files in Xcode.

## Compiler Plugin vs. Source Plugin

| | Compiler Plugin (e.g. SKIE, Swift Export) | Source Plugin (`kotlin-swift-support`) |
| --- | --- | --- |
| **Kotlin upgrades** | Tied to unstable `kotlinc` FIR/IR internals; breaks across releases. | Zero `kotlinc` coupling; works immediately on new Kotlin releases. |
| **Build systems** | Deep compiler hooks per build tool. | Pure JVM generator; native Kotlin Toolchain support, easy to wrap in Gradle. |
| **Visibility** | Full compiler symbols, inferred types, and external `.klib`s. | Scans `sourceModules` only; inferred public types and external types may need explicit annotations/hints. |
| **ABI** | Can rewrite IR or bypass Obj-C (Swift Export). | Refines Obj-C export via Clang API Notes + a compiled Swift overlay. |

**Why we chose a source plugin:** instant Kotlin version upgrades, first-class Kotlin Toolchain support, fast iteration, and idiomatic Swift 6 / SwiftUI APIs today without maintaining fragile `kotlinc` internals.

## Installation

1. **Add the plugin as a git submodule** from the root of your Kotlin Toolchain project:
   ```sh
   git submodule add https://github.com/ahmedfathy-m/kotlin-swift-support.git plugins/kotlin-swift-support
   git commit -m "Add kotlin-swift-support plugin"
   ```
   The submodule pins the plugin to a specific commit, so every teammate and CI machine builds against the same version. Anyone who clones your project needs the submodule too:
   ```sh
   git clone --recurse-submodules <your-project-url>
   # or, in an existing clone:
   git submodule update --init
   ```

2. **Register the plugin** in `project.yaml`. The plugin module lives in the submodule's `plugin/` folder:
   ```yaml
   modules:
     - shared
     - iosApp
     - plugins/kotlin-swift-support/plugin
   plugins:
     - ./plugins/kotlin-swift-support/plugin
   ```

3. **Enable build-time validation** in shared KMP modules (`templates/kotlin.module-template.yaml`):
   ```yaml
   plugins:
     kotlin-swift-support:
       enabled: true
       generateSwift: false
   ```

4. **Enable Swift generation** in `iosApp/module.yaml`:
   ```yaml
   plugins:
     kotlin-swift-support:
       enabled: true
       generateSwift: true
       platformBitSize: 64
       sourceModules:
         - ../shared
         - .
   ```

5. **Add an Xcode Run Script phase** (`Apply Kotlin Swift Support`) right after `Build Kotlin`:
   ```sh
   "${SRCROOT}/../plugins/kotlin-swift-support/plugin/scripts/apply-to-framework.sh"
   ```

Then `import KotlinModules` in Swift. See [plugin/README.md](plugin/README.md) for full configuration reference.

### Updating the plugin

Move the submodule to the latest commit (or check out a specific tag or commit inside it), then commit the new pointer:

```sh
git submodule update --remote plugins/kotlin-swift-support
git add plugins/kotlin-swift-support
git commit -m "Update kotlin-swift-support"
```

> In this repository the plugin sits at `./plugin` and the Showcase app uses it from there; the `plugins/kotlin-swift-support/...` paths above are for projects that consume the plugin.

## Features

- [Sealed classes & interfaces → Swift `enum`s](Docs/sealed-enums.md)
- [Kotlin `enum class` → Native Swift `enum`](Docs/enums.md)
- [Kotlin Flows → Swift `AsyncSequence`](Docs/flows.md)
- [Platform bit-size integers & primitive unboxing](Docs/primitives.md)
- [`@Identifiable` → SwiftUI `Identifiable`](Docs/identifiable.md)
- [Default arguments & idiomatic `copy(...)`](Docs/defaults-and-copy.md)
- [Date, Time, UUID & Binary bridging](Docs/foundation.md)
- [`@Immutable` → Swift 6 `Sendable`](Docs/immutable-sendable.md)
- [Clean naming, top-level bridging, `do*` cleanup & `@SwiftName`](Docs/clean-naming.md)
- [Kotlin `value class` → Type-safe Swift `struct`s](Docs/value-classes.md)
- [KDoc → Swift DocC (`///`) preservation](Docs/kdoc.md)
- [Cancellable `suspend` functions → Swift `async throws`](Docs/suspend-functions.md)
- [`kotlin.Result<T>`, `Either<E, T>` & Swift 6 typed `throws`](Docs/results-and-throws.md)
- [`@Observable` classes → `@MainActor @Observable` Swift classes](Docs/observables.md)
- [Combine `AnyPublisher` bridge *(opt-in)*](Docs/combine.md)
- [`@SwiftStruct` data classes → Swift value-type `struct`s](Docs/swift-structs.md)

## Roadmap

- [Gradle Plugin Wrapper](Docs/roadmap/gradle-plugin-wrapper.md)
- [Kotlin Interface Default Method Bridging *(on hold)*](Docs/roadmap/interface-default-methods.md)

## Build & Test

```sh
./kotlin test -m plugin
./kotlin test -m shared -p jvm
xcodebuild -project iosApp/module.xcodeproj \
  -scheme Showcase \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build/xcode \
  build
```
