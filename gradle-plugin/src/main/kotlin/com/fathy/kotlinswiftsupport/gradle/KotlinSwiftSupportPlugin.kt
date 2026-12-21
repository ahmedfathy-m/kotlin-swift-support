package com.fathy.kotlinswiftsupport.gradle

import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet
import org.jetbrains.kotlin.gradle.plugin.mpp.Framework
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget
import org.jetbrains.kotlin.konan.target.Family
import java.io.File
import java.util.concurrent.Callable

/**
 * Gradle adapter around `SwiftSupportPipeline`: generates the Kotlin bridges and the Swift overlay for a Kotlin
 * Multiplatform project, then compiles the overlay into every iOS framework the Kotlin plugin links.
 */
class KotlinSwiftSupportPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val extension = project.extensions.create("kotlinSwiftSupport", KotlinSwiftSupportExtension::class.java)

        project.pluginManager.withPlugin(KOTLIN_MULTIPLATFORM) {
            val kotlin = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
            configureConventions(project, kotlin, extension)
            val generate = registerGeneration(project, kotlin, extension)
            configureFrameworkTasks(project, extension, generate)
        }
        project.afterEvaluate {
            if (!project.pluginManager.hasPlugin(KOTLIN_MULTIPLATFORM)) {
                throw GradleException("kotlin-swift-support requires the '$KOTLIN_MULTIPLATFORM' plugin in ${project.displayName}.")
            }
        }
    }

    private fun configureConventions(
        project: Project,
        kotlin: KotlinMultiplatformExtension,
        extension: KotlinSwiftSupportExtension,
    ) {
        extension.kotlinFrameworkName.convention(
            project.provider {
                val names = kotlin.iosTargets()
                    .flatMap { it.binaries.withType(Framework::class.java) }
                    .map { frameworkModuleName(it.baseName) }
                    .distinct()
                if (names.size > 1 && extension.generateSwift.get()) {
                    throw GradleException(
                        "kotlin-swift-support: ${project.displayName} builds iOS frameworks named ${names.joinToString()}. " +
                            "Choose the one to add Swift support to with kotlinSwiftSupport { kotlinFrameworkName = \"...\" }.",
                    )
                }
                names.singleOrNull() ?: frameworkModuleName(project.name)
            },
        )
        extension.objcPrefix.convention(extension.kotlinFrameworkName.map(::defaultObjCPrefix))
        extension.iosDeploymentTarget.convention(
            project.providers.environmentVariable("IPHONEOS_DEPLOYMENT_TARGET").orElse("17.0"),
        )
    }

    private fun registerGeneration(
        project: Project,
        kotlin: KotlinMultiplatformExtension,
        extension: KotlinSwiftSupportExtension,
    ): TaskProvider<GenerateSwiftSupport> {
        val outputRoot = project.layout.buildDirectory.dir("kotlin-swift-support")
        val annotationsDir = outputRoot.map { it.dir("kotlin/annotations") }
        val bridgesDir = outputRoot.map { it.dir("kotlin/bridges") }

        // Separate from the generate task: common sources compile against the annotations and are its input.
        val annotations = project.tasks.register("generateSwiftSupportAnnotations", GenerateMarkerAnnotations::class.java) { task ->
            task.description = "Generates the kotlin-swift-support marker annotations."
            task.emitSealedEnumAnnotation.set(
                extension.sealedEnums.enabled.zip(extension.sealedEnums.emitAnnotation) { enabled, emit -> enabled && emit },
            )
            task.emitObservableAnnotation.set(
                extension.observables.enabled.zip(extension.observables.emitAnnotation) { enabled, emit -> enabled && emit },
            )
            task.outputDirectory.set(annotationsDir)
        }
        kotlin.sourceSets.named(KotlinSourceSet.COMMON_MAIN_SOURCE_SET_NAME) { commonMain ->
            commonMain.kotlin.srcDir(annotations.flatMap { it.outputDirectory })
        }

        val generate = project.tasks.register("generateSwiftSupport", GenerateSwiftSupport::class.java) { task ->
            task.group = "kotlin-swift-support"
            task.description = "Generates Swift sources, API Notes, and Kotlin bridges for the iOS framework."
            task.options.set(extension)
            task.moduleName.set(project.name)
            task.iosTargets.set(project.provider { kotlin.iosTargets().map { it.name } })
            task.sourceRoots.from(
                Callable { ownSourceRoots(kotlin, listOf(annotationsDir.get().asFile, bridgesDir.get().asFile)) },
                Callable { siblingSourceRoots(project, extension.sourceModules.get()) },
            )
            task.swiftDirectory.set(outputRoot.map { it.dir("swift") })
            task.apiNotesFile.set(outputRoot.zip(extension.kotlinFrameworkName) { root, name -> root.file("$name.apinotes") })
            task.kotlinBridgesDirectory.set(bridgesDir)
        }

        // Bridges go to each target's own source set (one copy each, as IDEs reject shared source roots): unlike
        // `iosMain` it always exists, whatever source set hierarchy the project uses.
        kotlin.targets.withType(KotlinNativeTarget::class.java).configureEach { target ->
            if (target.konanTarget.family != Family.IOS) return@configureEach
            target.compilations.named(KotlinCompilation.MAIN_COMPILATION_NAME) { main ->
                main.defaultSourceSet.kotlin.srcDir(generate.flatMap { it.kotlinBridgesDirectory.dir(target.name) })
            }
        }
        // Validation also runs on non-iOS compilations (e.g. JVM/Android modules with `generateSwift = false`) and `check`.
        kotlin.targets.configureEach { target ->
            if (target is KotlinNativeTarget && target.konanTarget.family == Family.IOS) return@configureEach
            if (target.platformType == KotlinPlatformType.common) return@configureEach
            target.compilations.configureEach { compilation ->
                if (!compilation.name.endsWith("Test")) {
                    compilation.compileTaskProvider.configure { it.dependsOn(generate) }
                }
            }
        }
        project.tasks.matching { it.name == "check" }.configureEach { it.dependsOn(generate) }
        return generate
    }

    /**
     * Source directories shared by every iOS target (`commonMain`, `iosMain`, ...). Sources specific to one of
     * several targets are skipped: a declaration there would be missing from the other frameworks.
     */
    private fun ownSourceRoots(kotlin: KotlinMultiplatformExtension, generatedDirs: List<File>): List<Any> {
        val mains = kotlin.iosTargets().map { it.compilations.getByName(KotlinCompilation.MAIN_COMPILATION_NAME) }
        val shared = mains
            .map { it.allKotlinSourceSets.toSet() }
            .reduceOrNull { common, sourceSets -> common intersect sourceSets }
            ?: setOf(kotlin.sourceSets.getByName(KotlinSourceSet.COMMON_MAIN_SOURCE_SET_NAME))
        val targetSpecific = mains.map { it.defaultSourceSet }
        return shared.sortedBy { it.name }.map { sourceSet ->
            if (sourceSet in targetSpecific) {
                // Plain files: this source set contains our own bridges, so its task dependencies would be circular.
                sourceSet.kotlin.srcDirs.filterNot { dir -> generatedDirs.any { dir.startsWith(it) } }
            } else {
                sourceSet.kotlin.sourceDirectories.filter { dir -> generatedDirs.none { dir.startsWith(it) } }
            }
        }
    }

    private fun siblingSourceRoots(project: Project, modules: List<String>): List<File> =
        modules.flatMap { path ->
            val module = project.layout.projectDirectory.dir(path).asFile.normalize()
            if (!module.isDirectory) {
                throw GradleException("kotlin-swift-support: sourceModules entry \"$path\" is not a directory ($module).")
            }
            if (module == project.projectDir) emptyList()
            else SHARED_SOURCE_SETS.map { module.resolve("src/$it/kotlin") }
        }

    private fun KotlinMultiplatformExtension.iosTargets(): List<KotlinNativeTarget> =
        targets.withType(KotlinNativeTarget::class.java).filter { it.konanTarget.family == Family.IOS }

    private companion object {
        const val KOTLIN_MULTIPLATFORM = "org.jetbrains.kotlin.multiplatform"
        val SHARED_SOURCE_SETS = listOf("commonMain", "nativeMain", "appleMain", "iosMain")
    }
}

/** Kotlin/Native replaces dashes in framework file and module names. */
internal fun frameworkModuleName(baseName: String): String = baseName.replace('-', '_')

/**
 * The class prefix Kotlin/Native derives from a framework name: its capitals when there are at least three
 * (`MySharedKit` -> `MSK`), the capitalized name otherwise (`shared` -> `Shared`).
 */
internal fun defaultObjCPrefix(frameworkName: String): String {
    val capitalized = frameworkName.replaceFirstChar { it.uppercaseChar() }
    val capitals = capitalized.filterIndexed { index, char -> index == 0 || char.isUpperCase() }
    return if (capitals.length >= 3) capitals else capitalized
}
