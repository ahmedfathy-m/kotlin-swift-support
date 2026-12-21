package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DefaultsAndCopyGeneratorTest {

    @Test
    fun `generates convenience init with Kotlin defaults and idiomatic data class copy`() {
        val root = Files.createTempDirectory("defaults-and-copy-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val modelsSrc = root.resolve("models/src").createDirectories()

            modelsSrc.resolve("TicketDraft.kt").writeText(
                """
                package com.example.models

                enum class TicketCategory { GENERAL_ADMISSION, VIP_BOX }

                @SwiftEnumRepresentable
                sealed interface LoadState {
                    data object Idle : LoadState
                    data class Ready(val count: Long) : LoadState
                }

                data class TicketDraft(
                    val id: Long = 1L,
                    val title: String = "Cairo Derby",
                    val category: TicketCategory = TicketCategory.GENERAL_ADMISSION,
                    val loadState: LoadState = LoadState.Idle,
                    val promoCode: String? = null,
                    val includeParking: Boolean = false,
                    val tags: List<String> = emptyList(),
                    val history: List<TicketCategory> = listOf(TicketCategory.GENERAL_ADMISSION),
                    val presetNote: String = DEFAULT_NOTE,
                ) {
                    fun totalPriceEGP(
                        parkingFeeEGP: Long = 75L,
                        discountPercent: Long = 0L,
                    ): Long = id + parkingFeeEGP - discountPercent

                    companion object {
                        val DEFAULT_NOTE: String = "Standard"
                    }
                }

                data class DraftWrapper(
                    val draft: TicketDraft = TicketDraft(),
                )
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../models")),
            ).run(iosModule)

            val swift = iosModule.resolve("src/Generated/KotlinDefaultsAndCopy.swift").readText()
            val sealedSwift = iosModule.resolve("src/Generated/SealedEnums.swift").readText()
            val apiNotes = root.resolve("build/kotlin-swift-support/KotlinModules.apinotes").readText()

            // Convenience init with translated defaults and refined types
            assertTrue(swift.contains("public extension TicketDraft {"), swift)
            assertTrue(swift.contains("id: Int = 1,"), swift)
            assertTrue(swift.contains("title: String = \"Cairo Derby\","), swift)
            assertTrue(swift.contains("category: TicketCategory = .generalAdmission,"), swift)
            assertTrue(swift.contains("loadState: LoadState = .idle,"), swift)
            assertTrue(swift.contains("promoCode: String? = nil,"), swift)
            assertTrue(swift.contains("includeParking: Bool = false,"), swift)
            assertTrue(swift.contains("tags: [String] = [],"), swift)
            assertTrue(swift.contains("history: [TicketCategory] = [.generalAdmission],"), swift)
            assertTrue(swift.contains("presetNote: String = TicketDraft.companion.DEFAULT_NOTE"), swift)
            assertTrue(swift.contains("__id: Int64(id),"), swift)
            assertTrue(swift.contains("category: category.kotlinValue,"), swift)
            assertTrue(swift.contains("loadState: loadState.sealedValue,"), swift)

            // Idiomatic copy(...) with double-optional for nullable properties
            assertTrue(swift.contains("func copy("), swift)
            assertTrue(swift.contains("id: Int? = nil,"), swift)
            assertTrue(swift.contains("promoCode: String?? = .none,"), swift)
            assertTrue(swift.contains("let _promoCode = promoCode ?? self.promoCode"), swift)
            assertTrue(swift.contains("return __doCopy("), swift)

            // Zero-arg constructible class default (`TicketDraft()`) in another class
            assertTrue(swift.contains("draft: TicketDraft = TicketDraft()"), swift)

            // Function default arguments on class methods
            assertTrue(
                sealedSwift.contains("func totalPriceEGP(parkingFeeEGP: Int = 75, discountPercent: Int = 0) -> Int {"),
                sealedSwift,
            )

            // API Notes hide raw initWith... and doCopy...
            assertTrue(apiNotes.contains("Selector: \"initWithId:title:category:loadState:promoCode:includeParking:tags:history:presetNote:\""), apiNotes)
            assertTrue(apiNotes.contains("SwiftName: \"init(__id:title:category:loadState:promoCode:includeParking:tags:history:presetNote:)\""), apiNotes)
            assertTrue(apiNotes.contains("Selector: \"doCopyId:title:category:loadState:promoCode:includeParking:tags:history:presetNote:\""), apiNotes)
            assertTrue(apiNotes.contains("SwiftName: \"__doCopy(id:title:category:loadState:promoCode:includeParking:tags:history:presetNote:)\""), apiNotes)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `preserves default arguments on enum class methods and omits untranslatable dynamic defaults safely`() {
        val root = Files.createTempDirectory("defaults-enum-and-dynamic-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val modelsSrc = root.resolve("models/src").createDirectories()

            modelsSrc.resolve("Sample.kt").writeText(
                """
                package com.example

                enum class Tier(val priceEGP: Long) {
                    STANDARD(100L);

                    fun format(quantity: Long = 1L, currency: String = "EGP"): String = "${'$'}quantity ${'$'}currency"
                }

                data class DynamicDefaults(
                    val staticLabel: String = "ok",
                    val dynamicValue: String = computeDynamic(),
                )
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../models")),
            ).run(iosModule)

            val enumSwift = iosModule.resolve("src/Generated/KotlinEnums.swift").readText()
            val defaultsSwift = iosModule.resolve("src/Generated/KotlinDefaultsAndCopy.swift").readText()

            assertTrue(
                enumSwift.contains("public func format(quantity: Int = 1, currency: String = \"EGP\") -> String {"),
                enumSwift,
            )
            assertTrue(defaultsSwift.contains("staticLabel: String = \"ok\","), defaultsSwift)
            assertTrue(defaultsSwift.contains("dynamicValue: String\n"), defaultsSwift)
            assertFalse(defaultsSwift.contains("computeDynamic"), defaultsSwift)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        sourceModules: List<String>,
        platformBitSize: Int = 64,
    ): Settings = object : Settings {
        override val sourceModules: List<String> = sourceModules
        override val outputDir: String = "src/Generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "../build/kotlin-swift-support/KotlinModules.apinotes"
        override val objcPrefix: String = ""
        override val platformBitSize: Int = platformBitSize
        override val generateSwift: Boolean = true
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {
            override val enabled: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val enums: EnumsSettings = object : EnumsSettings {
            override val enabled: Boolean = true
            override val hideKotlinTypes: Boolean = true
            override val enumSuffix: String = ""
            override val exclude: List<String> = emptyList()
        }
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = false
            override val exclude: List<String> = emptyList()
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {
            override val enabled: Boolean = true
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
