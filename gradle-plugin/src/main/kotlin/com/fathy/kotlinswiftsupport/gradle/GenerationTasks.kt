package com.fathy.kotlinswiftsupport.gradle

import com.fathy.kotlinswiftsupport.pipeline.MarkerAnnotations
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileTree
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.Nested
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.nio.file.Path

@DisableCachingByDefault(because = "Writes two small constant files")
abstract class GenerateMarkerAnnotations : DefaultTask() {
    @get:Input
    abstract val emitSealedEnumAnnotation: Property<Boolean>

    @get:Input
    abstract val emitObservableAnnotation: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        MarkerAnnotations.sync(
            emitSealedEnumAnnotation = emitSealedEnumAnnotation.get(),
            emitObservableAnnotation = emitObservableAnnotation.get(),
            directory = outputDirectory.get().asFile.toPath(),
        )
    }
}

@CacheableTask
abstract class GenerateSwiftSupport : DefaultTask() {
    @get:Nested
    abstract val options: Property<KotlinSwiftSupportExtension>

    @get:Input
    abstract val moduleName: Property<String>

    /** Kotlin target names; each gets its own copy of the bridges in [kotlinBridgesDirectory]. */
    @get:Input
    abstract val iosTargets: ListProperty<String>

    @get:Internal
    abstract val sourceRoots: ConfigurableFileCollection

    @get:InputFiles
    @get:IgnoreEmptyDirectories
    @get:PathSensitive(PathSensitivity.RELATIVE)
    protected val kotlinSources: FileTree
        get() = sourceRoots.asFileTree.matching { it.include("**/*.kt") }

    @get:OutputDirectory
    abstract val swiftDirectory: DirectoryProperty

    /** Not written when no declaration needs API Notes. */
    @get:OutputFile
    abstract val apiNotesFile: RegularFileProperty

    @get:OutputDirectory
    abstract val kotlinBridgesDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val swiftDir = swiftDirectory.get().asFile
        val apiNotes = apiNotesFile.get().asFile
        val bridgesDir = kotlinBridgesDirectory.get().asFile
        val stagingDir = temporaryDir.resolve("bridges")
        listOf(swiftDir, bridgesDir, stagingDir).forEach { dir ->
            dir.deleteRecursively()
            dir.mkdirs()
        }
        apiNotes.delete()

        val settings = options.get().toCore(outputDir = swiftDir.absolutePath, apiNotesPath = apiNotes.absolutePath)
        val report = SwiftSupportPipeline(settings).run(
            // Only its name is used, as every path passed here is absolute.
            moduleRootDir = Path.of(moduleName.get()),
            kotlinGeneratedDir = stagingDir.toPath(),
            annotationsDir = null,
            sourceRoots = sourceRoots.files.map { it.toPath() },
        )
        for (target in iosTargets.get()) {
            stagingDir.copyRecursively(bridgesDir.resolve(target))
        }
        report.summary(settings.generateSwift)?.let(logger::lifecycle)
    }
}
