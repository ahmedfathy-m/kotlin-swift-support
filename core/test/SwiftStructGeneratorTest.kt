package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.SwiftStructValidationException
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class SwiftStructGeneratorTest {

    @Test
    fun `mirrors data classes as same-named Codable structs and bridges them everywhere`() {
        withFixture(FIXTURE) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinSwiftStructs.swift").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()
            val runtime = root.resolve("generated/KotlinSwiftSupport.swift").readText()
            if (System.getenv("KSS_PRINT") != null) {
                println(swift)
                root.resolve("generated").toFile().listFiles()!!.forEach { println("== ${it.name}\n${it.readText()}") }
            }

            // Same name, value semantics, Kotlin class hidden as `__Name`.
            assertContains(swift, "/// A draft article.")
            assertContains(swift, "public struct ArticleDraft: KotlinBridgedStruct, Hashable, Sendable, Codable, Identifiable {")
            assertContains(apiNotes, "- Name: IosAppArticleDraft")
            assertContains(apiNotes, "SwiftName: __ArticleDraft")

            // Fields map to Swift value types (primitives, Foundation, enum, value class, nested struct, collections).
            assertContains(swift, "    public var id: DraftID\n")
            assertContains(swift, "    public var title: String\n")
            assertContains(swift, "    public var wordCount: Int\n")
            assertContains(swift, "    public var priority: Priority\n")
            assertContains(swift, "    public var tags: [String]\n")
            assertContains(swift, "    public var author: Author?\n")
            assertContains(swift, "    public var revisions: [Author]\n")
            assertContains(swift, "    public var updatedAt: Date\n")

            // Memberwise init with Kotlin defaults.
            assertContains(swift, "        wordCount: Int = 0,")
            assertContains(swift, "        priority: Priority = .medium,")
            assertContains(swift, "        tags: [String] = [],")
            assertContains(swift, "        author: Author? = nil,")

            // Bidirectional conversion.
            assertContains(swift, "    public init(_ kotlinValue: __ArticleDraft) {")
            assertContains(swift, "self.priority = Priority._fromKotlin(kotlinValue.priority)")
            assertContains(swift, "self.author = kotlinValue.author.map(Author._fromKotlin)")
            assertContains(swift, "    public var kotlinValue: __ArticleDraft {\n        __ArticleDraft(\n")
            assertContains(swift, "            priority: priority.kotlinValue,")
            assertContains(swift, "            author: author?.kotlinValue,")
            assertContains(swift, "public struct Author: KotlinBridgedStruct, Hashable, Sendable, Codable {")

            // Codable conformances for the bridged enum / value class used by fields.
            assertContains(swift, "extension Priority: Codable {")
            assertContains(swift, "guard let value = Self.allCases.first(where: { \$0.name == name }) else {")
            assertContains(swift, "extension DraftID: Codable {")
            assertContains(swift, "self.init(rawValue: try decoder.singleValueContainer().decode(RawValue.self))")

            // Runtime casts handle struct mirrors (Flows, collections, generics).
            assertContains(runtime, "public protocol KotlinBridgedStruct {")
            assertContains(runtime, "if let structType = T.self as? any KotlinBridgedStruct.Type {")
            assertContains(runtime, "if let bridgedStruct = value as? any KotlinBridgedStruct {")

            // Other APIs see the struct, not `__ArticleDraft`.
            val flows = root.resolve("generated/KotlinFlows.swift").readText()
            assertContains(flows, "var draft: KotlinStateFlow<ArticleDraft> {")
            val refined = root.resolve("generated").toFile().listFiles()!!
                .filter { it.name != "KotlinSwiftStructs.swift" }
                .joinToString("\n") { it.readText() }
            assertContains(refined, "func save(draft: ArticleDraft) -> ArticleDraft {")
            assertFalse(refined.contains("extension __ArticleDraft {"), "No refinements / init / copy on the hidden class")
            assertFalse(refined.contains("extension ArticleDraft: Identifiable"), "Identifiable lives on the struct")
        }
    }

    @Test
    fun `Codable is opt-in per type through the annotation`() {
        val source = """
            package com.example.drafts

            annotation class SwiftStruct(val codable: Boolean = false)

            enum class Mood { CALM, BUSY }

            @SwiftStruct
            data class Note(val text: String, val mood: Mood)

            @SwiftStruct(codable = false)
            data class Tag(val label: String)

            @SwiftStruct(true)
            data class Pin(val x: Int)
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinSwiftStructs.swift").readText()
            assertContains(swift, "public struct Note: KotlinBridgedStruct, Hashable, Sendable {")
            assertContains(swift, "public struct Tag: KotlinBridgedStruct, Hashable, Sendable {")
            assertContains(swift, "public struct Pin: KotlinBridgedStruct, Hashable, Sendable, Codable {")
            // Enums used only by non-Codable structs don't get a Codable conformance.
            assertFalse(swift.contains("extension Mood: Codable"))
        }
    }

    @Test
    fun `Codable structs require Codable nested structs and literal arguments`() {
        val source = """
            package com.example.drafts

            annotation class SwiftStruct(val codable: Boolean = false)

            const val YES = true

            @SwiftStruct
            data class Author(val name: String)

            @SwiftStruct(codable = true)
            data class Draft(val title: String, val authors: List<Author>)

            @SwiftStruct(codable = YES)
            data class Pin(val x: Int)
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            val argError = assertFailsWith<SwiftStructValidationException> {
                SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            }
            assertContains(argError.message!!, "'Pin': `codable` must be the literal `true` or `false` (found: `codable = YES`)")

            root.resolve("src/Drafts.kt").writeText(source.replace("codable = YES", "codable = false"))
            val nestedError = assertFailsWith<SwiftStructValidationException> {
                SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            }
            assertContains(nestedError.message!!, "'Draft': field 'authors': 'Author' must also be @SwiftStruct(codable = true)")
        }
    }

    @Test
    fun `rejects non data classes and unsupported field types`() {
        val source = """
            package com.example.drafts

            annotation class SwiftStruct

            class Holder(val value: Int)

            @SwiftStruct
            class NotData(val value: Int)

            @SwiftStruct
            data class Wrapper<T>(val value: T)

            @SwiftStruct
            data class HoldsClass(val holder: Holder)

            @SwiftStruct
            data class HoldsCollection(val items: Collection<String>)

            @SwiftStruct
            data class Node(val value: Int, val next: Node?)

            @SwiftStruct
            data class Tree(val value: Int, val children: List<Tree> = emptyList())
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            val shapeError = assertFailsWith<SwiftStructValidationException> {
                SwiftSupportPipeline(testSettings(generateSwift = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            }
            assertContains(shapeError.message!!, "'NotData': must be a data class (add the `data` modifier)")
            assertContains(shapeError.message!!, "'Wrapper': generic data classes are not supported")
            assertFalse(shapeError.message!!.contains("HoldsClass"), "Field types are only checked when generating Swift")

            root.resolve("src/Drafts.kt").writeText(
                source.replace("@SwiftStruct\nclass NotData", "class NotData").replace("@SwiftStruct\ndata class Wrapper", "data class Wrapper"),
            )
            val typeError = assertFailsWith<SwiftStructValidationException> {
                SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            }
            assertContains(typeError.message!!, "'HoldsClass': field 'holder': 'Holder' is not a Swift value type")
            assertContains(typeError.message!!, "'HoldsCollection': field 'items': 'Collection' is not a Swift value type")
            assertContains(typeError.message!!, "'Node': recursive non-collection fields (Node.next)")
            assertFalse(typeError.message!!.contains("'Tree'"), "Recursion through a List is fine")
        }
    }

    @Test
    fun `emits collection runtime bridging for Flows of SwiftStructs and skips redundant Sendable on hidden class`() {
        val source = """
            package com.example.drafts

            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            annotation class SwiftStruct(val codable: Boolean = false)
            annotation class Immutable

            @Immutable
            @SwiftStruct
            data class Item(val id: Long, val name: String)

            class Store {
                val items: StateFlow<List<Item>> = MutableStateFlow(emptyList())
            }
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            val runtime = root.resolve("generated/KotlinSwiftSupport.swift").readText()
            assertContains(runtime, "extension Array: _KotlinSwiftCollectionFromKotlin")
            assertContains(runtime, "extension Set: _KotlinSwiftCollectionFromKotlin")
            assertContains(runtime, "extension Dictionary: _KotlinSwiftCollectionFromKotlin")
            assertContains(runtime, "extension Array: _KotlinSwiftCollectionToKotlin")
            assertContains(runtime, "guard let value, !(value is NSNull) else { return nil }")
            assertFalse(
                root.resolve("generated/SendableConformances.swift").exists(),
                "SwiftStruct mirrors already conform to Sendable and should not emit extension __Item: @unchecked Sendable",
            )
        }
    }

    private fun withFixture(source: String, block: (root: Path, kotlinGenDir: Path) -> Unit) {
        val root = Files.createTempDirectory("kss-structs")
        try {
            root.resolve("src").createDirectories().resolve("Drafts.kt").writeText(source)
            block(root, root.resolve("kotlin-gen").createDirectories())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private companion object {
        val FIXTURE = """
            package com.example.drafts

            import kotlin.time.Instant
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            annotation class SwiftStruct(val codable: Boolean = false)
            annotation class Identifiable

            enum class Priority { LOW, MEDIUM, HIGH }

            @JvmInline
            value class DraftID(val value: Long)

            @SwiftStruct(codable = true)
            data class Author(val name: String, val email: String? = null)

            /**
             * A draft article.
             *
             * @property title Headline.
             */
            @SwiftStruct(codable = true)
            @Identifiable
            data class ArticleDraft(
                val id: DraftID,
                val title: String,
                val wordCount: Long = 0L,
                val priority: Priority = Priority.MEDIUM,
                val tags: List<String> = emptyList(),
                val author: Author? = null,
                val revisions: List<Author> = emptyList(),
                val updatedAt: Instant,
            )

            class DraftStore {
                val draft: StateFlow<ArticleDraft> = MutableStateFlow(ArticleDraft(DraftID(1), "", updatedAt = Instant.DISTANT_PAST))
                fun save(draft: ArticleDraft): ArticleDraft = draft
            }
        """.trimIndent()
    }

    private fun testSettings(generateSwift: Boolean = true): Settings = object : Settings {
        override val sourceModules: List<String> = listOf(".")
        override val outputDir: String = "generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "KotlinModules.apinotes"
        override val objcPrefix: String = "IosApp"
        override val platformBitSize: Int = 64
        override val generateSwift: Boolean = generateSwift
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {}
        override val enums: EnumsSettings = object : EnumsSettings {}
        override val flows: FlowsSettings = object : FlowsSettings {}
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {}
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {}
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {}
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
