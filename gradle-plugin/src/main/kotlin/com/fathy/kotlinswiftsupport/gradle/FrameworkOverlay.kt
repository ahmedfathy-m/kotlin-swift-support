package com.fathy.kotlinswiftsupport.gradle

import org.gradle.api.Action
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.logging.Logging
import org.gradle.api.provider.Property
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskProvider
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.plugin.mpp.Framework
import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFrameworkTask
import org.jetbrains.kotlin.gradle.tasks.FatFrameworkTask
import org.jetbrains.kotlin.gradle.tasks.KotlinNativeLink
import org.jetbrains.kotlin.konan.target.Family
import java.io.ByteArrayOutputStream
import java.io.File
import javax.inject.Inject

/**
 * Adds the Swift overlay to every iOS framework the Kotlin plugin produces.
 *
 * It is compiled as the last action of the link task, so it belongs to that task's output: incremental builds and
 * the build cache keep working, and tasks copying the linked framework (`embedAndSignAppleFrameworkForXcode`,
 * CocoaPods' `syncFramework`) need no extra step. Tasks that reassemble frameworks drop the overlay's files, so
 * those are copied over afterwards.
 */
internal fun configureFrameworkTasks(
    project: Project,
    extension: KotlinSwiftSupportExtension,
    generate: TaskProvider<GenerateSwiftSupport>,
) {
    project.tasks.withType(KotlinNativeLink::class.java).configureEach { task ->
        if (task.binary !is Framework || task.binary.target.konanTarget.family != Family.IOS) return@configureEach

        task.inputs.files(generate.flatMap { it.swiftDirectory }, generate.flatMap { it.apiNotesFile })
            .withPropertyName("kotlinSwiftSupportSources")
            .withPathSensitivity(PathSensitivity.RELATIVE)
        task.inputs.property("kotlinSwiftSupportEnabled", extension.generateSwift)
        task.inputs.property("kotlinSwiftSupportFramework", extension.kotlinFrameworkName)
        task.inputs.property("kotlinSwiftSupportDeploymentTarget", extension.iosDeploymentTarget)
        task.inputs.property("kotlinSwiftSupportCompiler", project.providers.of(SwiftCompilerVersion::class.java) {})

        task.doFirst(project.objects.newInstance(PrepareFramework::class.java).also {
            it.enabled.set(extension.generateSwift)
            it.frameworkName.set(extension.kotlinFrameworkName)
        })
        task.doLast(project.objects.newInstance(CompileOverlay::class.java).also {
            it.enabled.set(extension.generateSwift)
            it.frameworkName.set(extension.kotlinFrameworkName)
            it.deploymentTarget.set(extension.iosDeploymentTarget)
            it.generatedDirectory.set(project.layout.buildDirectory.dir("kotlin-swift-support"))
        })
    }

    // XCFramework tasks briefly modify the frameworks they read, so tasks sharing them must not overlap.
    val frameworkLock = project.gradle.sharedServices.registerIfAbsent("kotlinSwiftSupportFrameworks", FrameworkLock::class.java) {
        it.maxParallelUsages.set(1)
    }
    project.tasks.withType(FatFrameworkTask::class.java).configureEach { task ->
        task.usesService(frameworkLock)
        task.doLast(CopyOverlayToFatFramework())
    }
    project.tasks.withType(XCFrameworkTask::class.java).configureEach { task ->
        task.usesService(frameworkLock)
        task.doFirst(DetachOverlays())
        task.doLast(AttachOverlaysToXCFramework())
    }
    project.tasks.matching {
        it.name == "embedAndSignAppleFrameworkForXcode" || it.name == "syncFramework"
    }.configureEach { task ->
        task.usesService(frameworkLock)
    }
}

internal abstract class FrameworkLock : BuildService<BuildServiceParameters.None>

/** Part of the link task's inputs: a `.swiftmodule` can only be read by the compiler version that wrote it. */
internal abstract class SwiftCompilerVersion @Inject constructor(
    private val exec: ExecOperations,
) : ValueSource<String, ValueSourceParameters.None> {
    override fun obtain(): String = runCatching { exec.output("xcrun", "swiftc", "--version") }.getOrDefault("")
}

/**
 * Removes the previous overlay, as Kotlin/Native keeps files it did not write when linking again. Fails before the slow
 * link step for dynamic frameworks: the overlay's object file can only be added to a static archive.
 */
internal abstract class PrepareFramework : Action<Task> {
    abstract val enabled: Property<Boolean>
    abstract val frameworkName: Property<String>

    override fun execute(task: Task) {
        task as KotlinNativeLink
        if (task.frameworkName != frameworkName.get()) return
        val framework = task.outputFile.get()
        framework.overlayModule.deleteRecursively()
        framework.overlayApiNotes.delete()
        framework.listFiles { _, name -> name.startsWith(".kotlin-swift-support-") && name.endsWith(".sha256") }
            ?.forEach { it.delete() }
        if (!enabled.get() || task.isStaticFramework) return
        throw GradleException(
            "kotlin-swift-support can only add Swift support to static frameworks, but ${task.frameworkName}.framework " +
                "is dynamic. Set `isStatic = true` in its `binaries.framework { ... }` block.",
        )
    }
}

/** Runs core's `apply-to-framework.sh` on the framework linked by a [KotlinNativeLink] task. */
internal abstract class CompileOverlay @Inject constructor(private val exec: ExecOperations) : Action<Task> {
    abstract val enabled: Property<Boolean>
    abstract val frameworkName: Property<String>
    abstract val deploymentTarget: Property<String>
    abstract val generatedDirectory: DirectoryProperty

    override fun execute(task: Task) {
        task as KotlinNativeLink
        if (!enabled.get()) return
        if (task.frameworkName != frameworkName.get()) {
            logger.info("kotlin-swift-support: skipping ${task.frameworkName}.framework, only ${frameworkName.get()} is configured.")
            return
        }

        val platform = if (task.target == "ios_arm64") "iphoneos" else "iphonesimulator"
        val script = task.temporaryDir.resolve(SCRIPT_NAME)
        script.writeBytes(checkNotNull(CompileOverlay::class.java.getResource("/$SCRIPT_NAME")).readBytes())
        val sdk = exec.output("xcrun", "--sdk", platform, "--show-sdk-path")
        exec.exec {
            it.commandLine("/bin/sh", script.absolutePath)
            // Set everything the script reads: inside Xcode, Gradle inherits values meant for the app target.
            it.environment(
                mapOf(
                    "KOTLIN_SWIFT_SUPPORT_FRAMEWORK_NAME" to frameworkName.get(),
                    "KOTLIN_SWIFT_SUPPORT_FRAMEWORK_DIR" to task.outputFile.get().absolutePath,
                    "KOTLIN_SWIFT_SUPPORT_GEN_ROOT" to generatedDirectory.get().asFile.absolutePath,
                    "KOTLIN_SWIFT_SUPPORT_CACHE_DIR" to task.temporaryDir.resolve("overlay").absolutePath,
                    "SDKROOT" to sdk,
                    "PLATFORM_NAME" to platform,
                    "ARCHS" to if (task.target == "ios_x64") "x86_64" else "arm64",
                    "CONFIGURATION" to if (task.optimized) "Release" else "Debug",
                    "IPHONEOS_DEPLOYMENT_TARGET" to deploymentTarget.get(),
                ),
            )
        }
    }

    private companion object {
        const val SCRIPT_NAME = "apply-to-framework.sh"
        val logger = Logging.getLogger(CompileOverlay::class.java)
    }
}

/** `lipo` already merged the compiled overlay; only its Swift modules and API Notes are missing. */
internal class CopyOverlayToFatFramework : Action<Task> {
    override fun execute(task: Task) {
        task as FatFrameworkTask
        val fatFramework = task.fatFramework
        for (framework in task.frameworks.map { it.file }.filter { it.name == fatFramework.name }) {
            framework.overlayModule.copyRecursively(fatFramework.overlayModule, overwrite = true, onError = skipMissing)
            framework.overlayApiNotes.copyRecursively(fatFramework.overlayApiNotes, overwrite = true, onError = skipMissing)
        }
    }

    private companion object {
        val skipMissing = { _: File, error: java.io.IOException ->
            if (error is NoSuchFileException) OnErrorAction.SKIP else throw error
        }
    }
}

/**
 * `xcodebuild -create-xcframework` rejects Swift modules without a `.swiftinterface`, and the Kotlin plugin offers no
 * way to pass `-allow-internal-distribution`. So the overlay modules are set aside while it runs, then
 * [AttachOverlaysToXCFramework] puts them back and adds them to the XCFramework. If `xcodebuild` fails in between,
 * Gradle sees the changed link output and links again in the next build.
 */
internal class DetachOverlays : Action<Task> {
    override fun execute(task: Task) {
        val stash = task.overlayStash
        stash.deleteRecursively()
        task.inputFrameworks().forEachIndexed { index, framework ->
            val module = framework.overlayModule
            if (module.isDirectory) module.moveTo(stash.resolve("$index/${module.name}"))
        }
    }
}

internal class AttachOverlaysToXCFramework : Action<Task> {
    override fun execute(task: Task) {
        val stash = task.overlayStash
        val xcframework = task.outputs.files.single { it.extension == "xcframework" }
        val slices = xcframework.listFiles().orEmpty().filter {
            it.isDirectory && it.name.startsWith("ios-") && !it.name.endsWith("-maccatalyst")
        }

        task.inputFrameworks().forEachIndexed { index, framework ->
            val module = stash.resolve("$index/${framework.overlayModule.name}")
            if (!module.isDirectory) return@forEachIndexed
            for (slice in slices) {
                val sliceFramework = slice.resolve(framework.name)
                if (!sliceFramework.isDirectory) continue
                val isSimulator = slice.name.endsWith("-simulator")
                val files = module.listFiles().orEmpty().filter { it.nameWithoutExtension.endsWith("-simulator") == isSimulator }
                files.forEach { it.copyTo(sliceFramework.overlayModule.resolve(it.name), overwrite = true) }
            }
            module.moveTo(framework.overlayModule)
        }
        stash.deleteRecursively()
    }
}

private val Task.overlayStash: File get() = temporaryDir.resolve("kotlin-swift-support")

private fun Task.inputFrameworks(): List<File> =
    inputs.files.files.filter { it.extension == "framework" && it.isDirectory }.sorted()

private val KotlinNativeLink.frameworkName: String get() = outputFile.get().nameWithoutExtension
private val File.overlayModule: File get() = resolve("Modules/$nameWithoutExtension.swiftmodule")
private val File.overlayApiNotes: File get() = resolve("Headers/$nameWithoutExtension.apinotes")

private fun File.moveTo(target: File) {
    target.parentFile.mkdirs()
    java.nio.file.Files.move(toPath(), target.toPath())
}

private fun ExecOperations.output(vararg command: String): String {
    val output = ByteArrayOutputStream()
    val errors = ByteArrayOutputStream()
    val result = exec {
        it.commandLine(*command)
        it.standardOutput = output
        it.errorOutput = errors
        it.isIgnoreExitValue = true
    }
    if (result.exitValue != 0) throw GradleException("`${command.joinToString(" ")}` failed:\n$errors")
    return output.toString().trim()
}
