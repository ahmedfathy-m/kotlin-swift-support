# Roadmap: Gradle Plugin Wrapper

**Status:** Planned  
**Category:** Build System Support

## Problem

Today `kotlin-swift-support` is packaged exclusively as a Kotlin Toolchain plugin (`jvm/amper-plugin`). Most production Kotlin Multiplatform projects still build with Gradle, so they cannot adopt `kotlin-swift-support` without switching build systems.

## Proposed Architecture

Split the repository into three modules with **zero duplicated parsing, validation, or generation logic**:

```text
core/                 Pure JVM Kotlin: parsers, validators, generators,
                      SwiftSupportPipeline, and apply-to-framework.sh
                      (no Gradle or Kotlin Toolchain dependencies)
toolchain-plugin/     Thin Kotlin Toolchain adapter (@Configurable settings + @TaskAction)
gradle-plugin/        Thin Gradle adapter (Plugin<Project>, DSL extension, DefaultTask)
```

### How the Gradle Adapter Will Work

1. **DSL extension:** Expose a `kotlinSwiftSupport { ... }` block mirroring `Settings` so every feature toggle (`sealedEnums`, `enums`, `flows`, `primitives`, `observables`, `swiftStructs`, etc.) works identically in Gradle and Kotlin Toolchain.
2. **Task wiring:** Register a cacheable `DefaultTask` invoking `SwiftSupportPipeline` from `core`, feeding generated Kotlin bridge sources into the iOS source sets and generating Swift sources + `KotlinModules.apinotes` into `build/kotlin-swift-support/`.
3. **Automatic framework injection (zero manual Xcode scripts):** Automatically hook into Kotlin Multiplatform's Apple framework tasks:
   - `linkDebugFrameworkIos*` / `linkReleaseFrameworkIos*`
   - `embedAndSignAppleFrameworkForXcode`
   - `assembleXCFramework`
   
   After the framework links, the Gradle task invokes `apply-to-framework.sh` (or an equivalent JVM runner) to install the `.apinotes`, compile the `.swiftmodule`, and inject `KotlinSwiftSupport.o` into the framework binary automatically — no manual Xcode Run Script build phase required.

---

[← Back to README](../../README.md)
