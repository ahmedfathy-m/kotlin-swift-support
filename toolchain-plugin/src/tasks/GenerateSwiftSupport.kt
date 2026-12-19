package com.fathy.kotlinswiftsupport.toolchain.tasks

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import com.fathy.kotlinswiftsupport.toolchain.Settings
import com.fathy.kotlinswiftsupport.toolchain.toCore
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import java.nio.file.Path
import kotlin.io.path.createDirectories

/**
 * Generates Swift interop helpers into [Settings.outputDir], Kotlin runtime bridge sources into
 * [markerDir], and Clang API Notes for framework refinement.
 *
 * Execution avoidance is disabled because inputs live in sibling modules ([Settings.sourceModules])
 * outside [moduleRootDir]; the pipeline skips rewriting files whose content is unchanged so Xcode
 * incremental builds remain fast.
 */
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun generateSwiftSupport(
    @Input moduleRootDir: Path,
    @Output markerDir: Path,
    settings: Settings,
) {
    markerDir.createDirectories()
    val report = SwiftSupportPipeline(settings.toCore()).run(
        moduleRootDir = moduleRootDir,
        kotlinGeneratedDir = markerDir,
    )
    report.summary(settings.generateSwift)?.let(::println)
}
