package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.IdentifiableValidationException
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IdentifiableGeneratorTest {

    @Test
    fun `generates Identifiable conformances for valid classes objects enums and sealed types`() {
        val root = Files.createTempDirectory("identifiable-valid-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val modelsSrc = root.resolve("models/src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            modelsSrc.resolve("Entities.kt").writeText(
                """
                package com.example.models

                annotation class Identifiable

                open class BaseEntity(val id: Long)

                @Identifiable
                data class Post(
                    val id: Long,
                    val title: String,
                )

                @Identifiable
                class DerivedPost(id: Long, val slug: String) : BaseEntity(id)

                @Identifiable
                data class User(
                    val id: String,
                    val name: String,
                )

                @Identifiable
                object SingletonBanner {
                    val id = "banner"
                }

                @Identifiable
                enum class Category(val id: String) {
                    FOOTBALL("football"),
                    MUSIC("music");
                }

                @Identifiable
                @SwiftEnumRepresentable
                sealed interface FeedItem {
                    val id: String

                    data class News(override val id: String, val headline: String) : FeedItem
                    data object Header : FeedItem {
                        override val id: String = "header"
                    }
                }
                """.trimIndent(),
            )

            val pipeline = SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../models"), generateSwift = true, platformBitSize = 64),
            )
            val report = pipeline.run(iosModule, kotlinGeneratedDir = kotlinGenDir)

            assertEquals(6, report.identifiableCount)

            val swiftFile = iosModule.resolve("src/Generated/IdentifiableConformances.swift")
            assertTrue(swiftFile.exists())
            val swift = swiftFile.readText()

            assertTrue(
                swift.contains(
                    """
                    extension Post: Identifiable {
                        public typealias ID = Int
                    }
                    """.trimIndent(),
                ),
                swift,
            )
            assertTrue(
                swift.contains(
                    """
                    extension DerivedPost: Identifiable {
                        public typealias ID = Int
                    }
                    """.trimIndent(),
                ),
                swift,
            )
            assertTrue(
                swift.contains(
                    """
                    extension User: Identifiable {
                        public typealias ID = String
                    }
                    """.trimIndent(),
                ),
                swift,
            )
            assertTrue(
                swift.contains(
                    """
                    extension SingletonBanner: Identifiable {
                        public typealias ID = String
                    }
                    """.trimIndent(),
                ),
                swift,
            )
            assertTrue(
                swift.contains(
                    """
                    extension Category: Identifiable {
                        public typealias ID = String
                    }
                    """.trimIndent(),
                ),
                swift,
            )
            assertTrue(
                swift.contains(
                    """
                    extension FeedItem: Identifiable {
                        public typealias ID = String

                        public var id: String {
                            switch self {
                            case .news(let id, _):
                                return id
                            case .header:
                                return sealedValue.id
                            }
                        }
                    }
                    """.trimIndent(),
                ),
                swift,
            )

            val checkFile = kotlinGenDir.resolve("KotlinSwiftIdentifiableChecks_iosApp.kt")
            assertTrue(checkFile.exists())
            val checkContent = checkFile.readText()
            assertTrue(checkContent.contains("instance: com.example.models.Post"), checkContent)
            assertTrue(checkContent.contains("): Any = instance.id"), checkContent)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `respects 32-bit platform bit size for Identifiable ID typealias`() {
        val root = Files.createTempDirectory("identifiable-32bit-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val modelsSrc = root.resolve("models/src").createDirectories()

            modelsSrc.resolve("Ids.kt").writeText(
                """
                package com.example
                @Identifiable data class IntItem(val id: Int)
                @Identifiable data class LongItem(val id: Long)
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../models"), generateSwift = true, platformBitSize = 32),
            ).run(iosModule)

            val swift = iosModule.resolve("src/Generated/IdentifiableConformances.swift").readText()
            assertTrue(
                swift.contains("extension IntItem: Identifiable {\n    public typealias ID = Int\n}"),
                swift,
            )
            assertTrue(
                swift.contains("extension LongItem: Identifiable {\n    public typealias ID = Int64\n}"),
                swift,
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `rejects missing id property and non-property constructor id parameter`() {
        assertValidationFails(
            source = """
                package com.example
                @Identifiable data class MissingId(val title: String)
            """.trimIndent(),
            expectedMessageFragment = "missing public 'id' property",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable class NonPropParam(id: Long, val title: String)
            """.trimIndent(),
            expectedMessageFragment = "constructor parameter 'id' is not a property",
        )
    }

    @Test
    fun `rejects non-public id property and non-public annotated type`() {
        assertValidationFails(
            source = """
                package com.example
                @Identifiable data class PrivateId(private val id: Long)
            """.trimIndent(),
            expectedMessageFragment = "property 'id' must be public (found: private)",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable data class InternalId(internal val id: Long)
            """.trimIndent(),
            expectedMessageFragment = "property 'id' must be public (found: internal)",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable internal data class InternalClass(val id: Long)
            """.trimIndent(),
            expectedMessageFragment = "type must be public",
        )
    }

    @Test
    fun `rejects nullable id and non-Hashable id types`() {
        assertValidationFails(
            source = """
                package com.example
                @Identifiable data class NullableId(val id: Long?)
            """.trimIndent(),
            expectedMessageFragment = "must be non-nullable",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable data class AnyId(val id: Any)
            """.trimIndent(),
            expectedMessageFragment = "does not conform to Swift Hashable",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable data class GenericId<T>(val id: T)
            """.trimIndent(),
            expectedMessageFragment = "cannot use generic type parameter 'T'",
        )

        assertValidationFails(
            source = """
                package com.example
                interface KeyContract
                @Identifiable data class InterfaceId(val id: KeyContract)
            """.trimIndent(),
            expectedMessageFragment = "is a Kotlin interface",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable class InferredExprId {
                    val id = computeId()
                }
            """.trimIndent(),
            expectedMessageFragment = "must declare an explicit type",
        )
    }

    @Test
    fun `rejects non-sealed interfaces value classes and annotation classes`() {
        assertValidationFails(
            source = """
                package com.example
                @Identifiable interface PlainInterface {
                    val id: Long
                }
            """.trimIndent(),
            expectedMessageFragment = "Kotlin interfaces bridge as Swift protocols",
        )

        assertValidationFails(
            source = """
                package com.example
                @Identifiable value class InlineId(val id: Long)
            """.trimIndent(),
            expectedMessageFragment = "value/inline classes",
        )
    }

    @Test
    fun `validation-only mode emits Kotlin checks skips Swift files and still fails on invalid types`() {
        val root = Files.createTempDirectory("identifiable-validate-only-test")
        try {
            val modelsModule = root.resolve("models").createDirectories()
            val modelsSrc = modelsModule.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            modelsSrc.resolve("Post.kt").writeText(
                """
                package com.example.models
                @Identifiable data class Post(val id: Long, val title: String)
                """.trimIndent(),
            )

            val pipeline = SwiftSupportPipeline(
                testSettings(sourceModules = emptyList(), generateSwift = false),
            )
            val report = pipeline.run(modelsModule, kotlinGeneratedDir = kotlinGenDir)
            assertEquals(1, report.identifiableCount)
            assertEquals(0, report.generatedFiles)
            assertFalse(modelsModule.resolve("src/Generated").exists())
            assertTrue(kotlinGenDir.resolve("KotlinSwiftIdentifiableChecks_models.kt").exists())

            // Adding a broken @Identifiable fails compilation even in validation-only mode.
            modelsSrc.resolve("Broken.kt").writeText(
                """
                package com.example.models
                @Identifiable data class Broken(val name: String)
                """.trimIndent(),
            )
            val ex = assertFailsWith<IdentifiableValidationException> {
                pipeline.run(modelsModule, kotlinGeneratedDir = kotlinGenDir)
            }
            assertTrue(ex.message.orEmpty().contains("Broken"), ex.message)
            assertTrue(ex.message.orEmpty().contains("missing public 'id' property"), ex.message)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun assertValidationFails(
        source: String,
        expectedMessageFragment: String,
    ) {
        val root = Files.createTempDirectory("identifiable-fail-test")
        try {
            val moduleDir = root.resolve("models").createDirectories()
            moduleDir.resolve("src").createDirectories().resolve("Sample.kt").writeText(source)

            val pipeline = SwiftSupportPipeline(
                testSettings(sourceModules = emptyList(), generateSwift = true),
            )
            val ex = assertFailsWith<IdentifiableValidationException> {
                pipeline.run(moduleDir)
            }
            assertTrue(
                ex.message.orEmpty().contains(expectedMessageFragment),
                "Expected '$expectedMessageFragment' in:\n${ex.message}",
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        sourceModules: List<String>,
        generateSwift: Boolean,
        platformBitSize: Int = 64,
    ): Settings = object : Settings {
        override val sourceModules: List<String> = sourceModules
        override val outputDir: String = "src/Generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "../build/kotlin-swift-support/KotlinModules.apinotes"
        override val objcPrefix: String = ""
        override val platformBitSize: Int = platformBitSize
        override val generateSwift: Boolean = generateSwift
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
