# kotlin-swift-support

A source-level plugin for Gradle and the Kotlin Toolchain that turns Kotlin Multiplatform's Objective-C export (`KotlinModules.framework`) into an idiomatic, Swift 6–ready Swift API.

It generates Clang API Notes, on-demand Kotlin bridge helpers, and a read-only Swift overlay compiled directly into `KotlinModules.framework` — no editable generated Swift files in Xcode.

## Compiler Plugin vs. Source Plugin

| | Compiler Plugin (e.g. SKIE, Swift Export) | Source Plugin (`kotlin-swift-support`) |
| --- | --- | --- |
| **Kotlin upgrades** | Tied to unstable `kotlinc` FIR/IR internals; breaks across releases. | Zero `kotlinc` coupling; works immediately on new Kotlin releases. |
| **Build systems** | Deep compiler hooks per build tool. | Pure JVM generator with thin Gradle and Kotlin Toolchain adapters. |
| **Visibility** | Full compiler symbols, inferred types, and external `.klib`s. | Scans `sourceModules` only; inferred public types and external types may need explicit annotations/hints. |
| **ABI** | Can rewrite IR or bypass Obj-C (Swift Export). | Refines Obj-C export via Clang API Notes + a compiled Swift overlay. |

**Why we chose a source plugin:** instant Kotlin version upgrades, first-class Gradle and Kotlin Toolchain support, fast iteration, and idiomatic Swift 6 / SwiftUI APIs today without maintaining fragile `kotlinc` internals.

## Installation

Add the repository as a git submodule, from the root of your project:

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

Then follow the steps for your build tool.

### Gradle

1. **Include the plugin build** in `settings.gradle.kts`:
   ```kotlin
   pluginManagement {
       includeBuild("plugins/kotlin-swift-support/gradle-plugin")
       repositories {
           gradlePluginPortal()
           google()
           mavenCentral()
       }
   }
   ```

2. **Apply it** in the module that builds the iOS framework. The framework must be static:
   ```kotlin
   plugins {
       kotlin("multiplatform")
       id("com.fathy.kotlin-swift-support")
   }

   kotlin {
       listOf(iosArm64(), iosSimulatorArm64()).forEach {
           it.binaries.framework {
               baseName = "Shared"
               isStatic = true
           }
       }
       sourceSets.commonMain.dependencies {
           implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
       }
   }
   ```

Then `import Shared` in Swift. There is no extra Xcode step: `embedAndSignAppleFrameworkForXcode`, `link*Framework*`, and `assemble*XCFramework` all produce frameworks with the Swift API built in. See [gradle-plugin/README.md](gradle-plugin/README.md) for configuration, multi-module projects, and limitations.

### Kotlin Toolchain

1. **Register the plugin** and its `core` library in `project.yaml`:
   ```yaml
   modules:
     - shared
     - iosApp
     - plugins/kotlin-swift-support/core
     - plugins/kotlin-swift-support/toolchain-plugin
   plugins:
     - ./plugins/kotlin-swift-support/toolchain-plugin
   ```

2. **Enable build-time validation** in shared KMP modules (`templates/kotlin.module-template.yaml`):
   ```yaml
   plugins:
     kotlin-swift-support:
       enabled: true
       generateSwift: false
   ```

3. **Enable Swift generation** in `iosApp/module.yaml`:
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

4. **Add an Xcode Run Script phase** (`Apply Kotlin Swift Support`) right after `Build Kotlin`:
   ```sh
   "${SRCROOT}/../plugins/kotlin-swift-support/core/scripts/apply-to-framework.sh"
   ```

Then `import KotlinModules` in Swift. See [toolchain-plugin/README.md](toolchain-plugin/README.md) for full configuration reference.

### Updating the plugin

Move the submodule to the latest commit (or check out a specific tag or commit inside it), then commit the new pointer:

```sh
git submodule update --remote plugins/kotlin-swift-support
git add plugins/kotlin-swift-support
git commit -m "Update kotlin-swift-support"
```

**Upgrading a Kotlin Toolchain project from a version with a `plugin/` folder:** that folder was split into `core/` and `toolchain-plugin/`. Update the two `modules` entries and the `plugins` entry in `project.yaml`, and the script path in the Xcode Run Script phase, as shown above. Settings are unchanged.

## Repository Layout

| Folder | Contents |
| --- | --- |
| `core/` | Parsers, validators, generators, and `apply-to-framework.sh`. No build tool dependencies. |
| `toolchain-plugin/` | Kotlin Toolchain adapter. |
| `gradle-plugin/` | Gradle adapter: a standalone Gradle build that compiles `core/` into the plugin. |
| `shared/`, `iosApp/` | Showcase app, built with the Kotlin Toolchain. |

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

- [Kotlin Interface Default Method Bridging *(on hold)*](Docs/roadmap/interface-default-methods.md)

## Build & Test

```sh
./kotlin test -m core
./kotlin test -m toolchain-plugin
./kotlin test -m shared -p jvm
xcodebuild -project iosApp/module.xcodeproj \
  -scheme Showcase \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath build/xcode \
  build
(cd gradle-plugin && ./gradlew check)   # links real frameworks on macOS, so it needs Xcode
```
