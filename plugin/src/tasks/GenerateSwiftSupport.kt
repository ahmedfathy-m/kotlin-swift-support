package com.fathy.kotlinswiftsupport.tasks

import com.fathy.kotlinswiftsupport.Settings
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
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
    val report = SwiftSupportPipeline(settings).run(
        moduleRootDir = moduleRootDir,
        kotlinGeneratedDir = markerDir,
    )
    if (settings.generateSwift) {
        println(
            "kotlin-swift-support: scanned ${report.scannedFiles} Kotlin files, " +
                "validated ${report.identifiableCount} @Identifiable types, " +
                "${report.immutableCount} @Immutable types, " +
                "${report.swiftNameCount} @SwiftName annotations, " +
                "generated ${report.generatedFiles} Swift files " +
                "(${report.writtenFiles} written, ${report.deletedFiles} deleted).",
        )
    } else if (report.identifiableCount > 0 || report.immutableCount > 0 || report.swiftNameCount > 0) {
        println(
            "kotlin-swift-support: validated ${report.identifiableCount} @Identifiable types, " +
                "${report.immutableCount} @Immutable types, and " +
                "${report.swiftNameCount} @SwiftName annotations across ${report.scannedFiles} Kotlin files.",
        )
    }
}
