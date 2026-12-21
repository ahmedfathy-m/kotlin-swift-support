package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SwiftSupportPipelineTest {

    @Test
    fun `scans modules skips unchanged writes and cleans stale generated files`() {
        val root = Files.createTempDirectory("kotlin-swift-support-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val sharedSrc = root.resolve("shared/src").createDirectories()
            val androidOnlySrc = root.resolve("shared/src@android").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            sharedSrc.resolve("Route.kt").writeText(
                """
                package com.example
                import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
                @SwiftEnumRepresentable
                sealed class Route {
                    data object Home : Route()
                    data class Detail(val id: Int) : Route()
                }
                """.trimIndent(),
            )
            // Must be ignored because it is Android-only.
            androidOnlySrc.resolve("AndroidOnly.kt").writeText(
                """
                package com.example
                sealed class AndroidOnly {
                    data object One : AndroidOnly()
                }
                """.trimIndent(),
            )

            val outputDir = iosModule.resolve("src/Generated").createDirectories()
            val handWritten = outputDir.resolve("HandWritten.swift")
            handWritten.writeText("// Manual helper\n")

            val settings = testSettings(sourceModules = listOf("../shared"), flowsEnabled = true)
            val pipeline = SwiftSupportPipeline(settings)

            val first = pipeline.run(iosModule, kotlinGeneratedDir = kotlinGenDir)
            assertEquals(1, first.scannedFiles)
            assertEquals(3, first.generatedFiles)
            assertEquals(3, first.writtenFiles)
            assertEquals(0, first.deletedFiles)
            assertTrue(outputDir.resolve("KotlinSwiftSupport.swift").exists())
            assertTrue(outputDir.resolve("SealedEnums.swift").exists())
            assertTrue(outputDir.resolve("KotlinFlows.swift").exists())
            assertTrue(kotlinGenDir.resolve("KotlinSwiftFlowBridge.kt").exists())
            assertTrue(root.resolve("build/kotlin-swift-support/KotlinModules.apinotes").exists())
            assertTrue(handWritten.exists())

            // Second run with no changes should not rewrite files.
            val second = pipeline.run(iosModule, kotlinGeneratedDir = kotlinGenDir)
            assertEquals(3, second.generatedFiles)
            assertEquals(0, second.writtenFiles)
            assertEquals(0, second.deletedFiles)

            // Deleting source removes stale SealedEnums.swift while keeping KotlinFlows.swift and hand-written files.
            sharedSrc.resolve("Route.kt").deleteIfExists()
            val third = pipeline.run(iosModule, kotlinGeneratedDir = kotlinGenDir)
            assertEquals(2, third.generatedFiles)
            assertEquals(1, third.writtenFiles) // KotlinSwiftSupport.swift updated (no longer needs Sealed)
            assertEquals(1, third.deletedFiles) // SealedEnums.swift deleted
            assertFalse(outputDir.resolve("SealedEnums.swift").exists())
            assertFalse(root.resolve("build/kotlin-swift-support/KotlinModules.apinotes").exists())
            assertTrue(outputDir.resolve("KotlinFlows.swift").exists())
            assertTrue(handWritten.exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        sourceModules: List<String>,
        exclude: List<String> = emptyList(),
        flowsEnabled: Boolean = false,
        platformBitSize: Int = 64,
        primitivesEnabled: Boolean = true,
    ): Settings = object : Settings {
        override val sourceModules: List<String> = sourceModules
        override val outputDir: String = "src/Generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "../build/kotlin-swift-support/KotlinModules.apinotes"
        override val objcPrefix: String = ""
        override val platformBitSize: Int = platformBitSize
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {
            override val enabled: Boolean = true
            override val exclude: List<String> = exclude
        }
        override val enums: EnumsSettings = object : EnumsSettings {
            override val enabled: Boolean = true
            override val hideKotlinTypes: Boolean = true
            override val enumSuffix: String = ""
            override val exclude: List<String> = emptyList()
        }
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = flowsEnabled
            override val exclude: List<String> = emptyList()
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {
            override val enabled: Boolean = primitivesEnabled
            override val exclude: List<String> = emptyList()
        }
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {
            override val enabled: Boolean = true
            override val annotationName: String = "Identifiable"
            override val exclude: List<String> = emptyList()
        }
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {
            override val defaultArguments: Boolean = true
            override val dataClassCopy: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {
            override val enabled: Boolean = true
            override val bridgeByteArray: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val cleanNaming: CleanNamingSettings = object : CleanNamingSettings {}
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {}
        override val kdoc: KDocSettings = object : KDocSettings {}
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {}
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {}
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
