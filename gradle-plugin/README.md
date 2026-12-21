# kotlin-swift-support for Gradle

Gradle plugin (`com.fathy.kotlin-swift-support`) that generates Swift interop helpers for a Kotlin Multiplatform project and compiles them into its iOS framework. It runs the same generator as the Kotlin Toolchain plugin: see the [feature docs](../README.md#features) and the [operations reference](../toolchain-plugin/README.md#operations) for what is generated.

See the [root README](../README.md#gradle) for installation.

## Configuration

Everything is optional. The block mirrors the Kotlin Toolchain settings, with the same names and defaults:

```kotlin
kotlinSwiftSupport {
    platformBitSize = 64                 // 64 (default) or 32
    iosDeploymentTarget = "17.0"         // default: IPHONEOS_DEPLOYMENT_TARGET inside Xcode, otherwise 17.0
    sourceModules = listOf("../models")  // other projects to bridge, see below

    sealedEnums { exclude.add("InternalState") }
    observables { baseClasses.add("androidx.lifecycle.ViewModel") }
    combine { enabled = true }
    interfaceDefaults { enabled = true }
    resultsAndThrows {
        eitherTypes = listOf("arrow.core.Either")
        suspendEitherStyle = "typedThrows"
    }
}
```

Differences from the Kotlin Toolchain settings:

| Setting | In Gradle |
| --- | --- |
| `outputDir`, `apiNotesPath` | Not configurable; files are generated in `build/kotlin-swift-support/`. |
| `kotlinFrameworkName` | Defaults to the `baseName` of the project's iOS frameworks. |
| `objcPrefix` | Defaults to the prefix Kotlin/Native derives from the framework name. |
| `sourceModules` | Only lists *other* projects; the project's own sources are always scanned. |
| `iosDeploymentTarget` | Gradle only. Must not be higher than your app's deployment target. |

All [feature groups and their options](../toolchain-plugin/README.md#configuration) are available as nested blocks.

## What Gets Scanned

Source sets shared by every iOS target: `commonMain`, `iosMain`, and whatever sits between them. Sources specific to one of several targets (`iosArm64Main`) and other platforms are ignored.

Generated Kotlin bridges use `kotlinx-coroutines-core`, so the project needs that dependency unless both `flows` and `suspendFunctions` are disabled.

## Multi-Module Projects

Apply the plugin to the project that declares the iOS framework. To bridge types from another project, export it and list its directory:

```kotlin
kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "Shared"
            isStatic = true
            export(project(":models"))
        }
    }
    sourceSets.commonMain.dependencies {
        api(project(":models"))
    }
}

kotlinSwiftSupport {
    sourceModules = listOf("../models")
}
```

If `:models` uses `@SwiftEnumRepresentable` or `@Observable`, or you want its annotations validated whenever it builds, apply the plugin there as well. It then provides the annotations, so the framework project must not emit them a second time:

```kotlin
// models/build.gradle.kts
kotlinSwiftSupport {
    generateSwift = false
}

// shared/build.gradle.kts
kotlinSwiftSupport {
    sealedEnums { emitAnnotation = false }
    observables { emitAnnotation = false }
}
```

## Tasks

| Task | What happens |
| --- | --- |
| `generateSwiftSupport` | Writes Swift sources, API Notes, and Kotlin bridges to `build/kotlin-swift-support/`. Runs automatically. |
| `link*Framework*` | Compiles the Swift sources into the framework as the last step of the task. |
| `embedAndSignAppleFrameworkForXcode` | Copies the linked framework, Swift support included. |
| `assemble*XCFramework` | Adds the compiled Swift modules to every iOS slice. |

Incremental builds and the configuration cache are supported.

## Requirements and Limitations

- **Gradle 8.14 or newer**, which Kotlin 2.5.0 (used to build this plugin) requires. Tested with Gradle 8.14 and 9.8.1, and with Kotlin 2.3.21 and 2.5.0 in the consuming project.
- **Static frameworks only.** Linking a dynamic framework fails with a message asking for `isStatic = true`.
- **iOS only.** macOS, tvOS, and watchOS frameworks are built without Swift support.
- **One framework name per project.** If a project builds several, choose one with `kotlinFrameworkName`.
- **XCFrameworks are tied to a Swift compiler version.** They contain binary Swift modules without a `.swiftinterface`, so apps must build with the same Swift version that produced the XCFramework.

## Development

```sh
./gradlew check
```

`core/` is compiled directly into this plugin. The functional tests link real frameworks and compile Swift code against them on macOS; on other systems only the generation tests run.
