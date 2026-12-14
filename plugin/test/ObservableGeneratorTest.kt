package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.ObservableValidationException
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
import kotlin.test.assertTrue

class ObservableGeneratorTest {

    @Test
    fun `generates a same-named MainActor Observable class and hides the Kotlin class`() {
        withFixture(FIXTURE) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            val flows = root.resolve("generated/KotlinFlows.swift").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()
            if (System.getenv("KSS_PRINT") != null) println(swift)

            // Same name, no suffix; the Kotlin class becomes `__Name`.
            assertContains(swift, "@MainActor\n@Observable\npublic final class ArticleListViewModel {")
            assertContains(swift, "public let kotlinObject: __ArticleListViewModel")
            assertContains(apiNotes, "- Name: IosAppArticleListViewModel")
            assertContains(apiNotes, "SwiftName: __ArticleListViewModel")
            assertContains(flows, "extension __ArticleListViewModel {")

            // StateFlow -> tracked read-only property, seeded from `.value` and kept current.
            assertContains(swift, "/// Every loaded article.")
            assertContains(swift, "public private(set) var articles: [Article]")
            assertContains(swift, "public private(set) var isLoading: Bool")
            assertContains(swift, "public private(set) var errorMessage: String?")
            assertContains(swift, "self.articles = kotlinObject.articles.value")
            assertContains(swift, "_kssBag.add(Task { [weak self, flow = kotlinObject.articles] in")
            // Inherited StateFlows are tracked too.
            assertContains(swift, "public private(set) var isBusy: Bool")

            // MutableStateFlow -> two-way property.
            assertContains(swift, "public var query: String {")
            assertContains(swift, "kotlinObject.__query.setValue(newValue)")
            assertContains(swift, "private var _kssQuery: String")
            assertContains(swift, "if !_kssSame(self._kssQuery, value) { self._kssQuery = value }")
            assertContains(swift, "kotlinObject.__selectedIds.setValue(newValue.map { KotlinLong(longLong: Int64(\$0)) })")

            // SharedFlow passes through untracked.
            assertContains(swift, "public var events: KotlinSharedFlow<String> {")
            assertFalse(swift.contains("private(set) var events"))

            // Constructor, plain members, suspend, Result, and AutoCloseable lifecycle.
            assertContains(swift, "public convenience init(pageSize: Int32 = 3) {")
            assertContains(swift, "self.init(__ArticleListViewModel(pageSize: pageSize))")
            assertContains(swift, "self._kssBag = _KotlinObservationBag(onClose: { kotlinObject.close() })")
            assertContains(swift, "deinit {\n        _kssBag.close()\n    }")
            assertContains(swift, "public var title: String {\n        kotlinObject.title\n    }")
            assertContains(swift, "public var pageSize: Int32 {\n        kotlinObject.pageSize\n    }")
            assertContains(swift, "public var draft: String {\n        get { kotlinObject.draft }\n        set { kotlinObject.draft = newValue }\n    }")
            assertContains(swift, "public func refresh() {\n        kotlinObject.refresh()\n    }")
            assertContains(swift, "public func select(id: Int) {")
            assertContains(
                swift,
                "public func bookmark(id: Int, isolation: isolated (any Actor)? = #isolation) async throws -> Bool {\n" +
                    "        try await kotlinObject.bookmark(id: id, isolation: isolation)",
            )
            assertContains(
                swift,
                "public func runScoped(isolation: String, _kssIsolation: isolated (any Actor)? = #isolation) async throws {\n" +
                    "        try await kotlinObject.runScoped(isolation: isolation, _kssIsolation: _kssIsolation)",
            )
            assertContains(swift, "public func parsePageSize(raw: String) -> Result<Int32, any Error> {")
            assertFalse(swift.contains("public func close("), "close() is owned by deinit")
            assertFalse(swift.contains("helper"), "Private members are not forwarded")
        }
    }

    @Test
    fun `non-closeable class without public constructor gets only the wrapping init`() {
        val source = """
            package com.example.feed

            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            annotation class Observable

            @Observable
            class Store private constructor() {
                val count: StateFlow<Int> = MutableStateFlow(0)
            }
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            assertContains(swift, "public final class Store {")
            assertContains(swift, "public private(set) var count: Int32")
            assertContains(swift, "self._kssBag = _KotlinObservationBag(onClose: nil)")
            assertFalse(swift.contains("convenience init"))
        }
    }

    @Test
    fun `rejects unsupported annotated declarations in both modes`() {
        val source = """
            package com.example.feed

            annotation class Observable

            @Observable
            interface Feed

            @Observable
            internal class Hidden

            @Observable
            class Box<T>
        """.trimIndent()
        for (generateSwift in listOf(true, false)) {
            withFixture(source) { root, kotlinGenDir ->
                val error = assertFailsWith<ObservableValidationException> {
                    SwiftSupportPipeline(testSettings(generateSwift = generateSwift)).run(root, kotlinGeneratedDir = kotlinGenDir)
                }
                assertContains(error.message!!, "'Feed': must be a class (found interface)")
                assertContains(error.message!!, "'Hidden': type must be public (found: internal)")
                assertContains(error.message!!, "'Box': generic classes are not supported")
            }
        }
    }

    @Test
    fun `custom annotation name and disabling`() {
        val source = FIXTURE.replace("annotation class Observable", "annotation class ViewModelState")
            .replace("@Observable", "@ViewModelState")
        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(annotationName = "ViewModelState")).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertContains(root.resolve("generated/KotlinObservables.swift").readText(), "public final class ArticleListViewModel {")

            SwiftSupportPipeline(testSettings(enabled = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertFalse(root.resolve("generated/KotlinObservables.swift").exists())
            assertFalse(root.resolve("KotlinModules.apinotes").let { it.exists() && it.readText().contains("__ArticleListViewModel") })
        }
    }

    private fun withFixture(source: String, block: (root: Path, kotlinGenDir: Path) -> Unit) {
        val root = Files.createTempDirectory("kss-observables")
        try {
            root.resolve("src").createDirectories().resolve("Feed.kt").writeText(source)
            block(root, root.resolve("kotlin-gen").createDirectories())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private companion object {
        val FIXTURE = """
            package com.example.feed

            import kotlinx.coroutines.flow.MutableSharedFlow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.SharedFlow
            import kotlinx.coroutines.flow.StateFlow

            annotation class Observable

            data class Article(val id: Long, val title: String)

            abstract class BaseViewModel {
                val isBusy: StateFlow<Boolean> = MutableStateFlow(false)
            }

            @Observable
            class ArticleListViewModel(val pageSize: Int = 3) : BaseViewModel(), AutoCloseable {
                private val _articles = MutableStateFlow<List<Article>>(emptyList())

                /** Every loaded article. */
                val articles: StateFlow<List<Article>> = _articles
                val isLoading: StateFlow<Boolean> = MutableStateFlow(false)
                val errorMessage: StateFlow<String?> = MutableStateFlow(null)
                val query = MutableStateFlow("")
                val selectedIds: MutableStateFlow<List<Long>> = MutableStateFlow(emptyList())
                val events: SharedFlow<String> = MutableSharedFlow()
                val title: String = "Articles"
                var draft: String = ""

                fun refresh() {}
                fun select(id: Long) {}
                suspend fun bookmark(id: Long): Boolean = true
                suspend fun runScoped(isolation: String) {}
                fun parsePageSize(raw: String): Result<Int> = runCatching { raw.toInt() }
                private fun helper() {}
                override fun close() {}
            }
        """.trimIndent()
    }

    private fun testSettings(
        enabled: Boolean = true,
        annotationName: String = "Observable",
        generateSwift: Boolean = true,
    ): Settings = object : Settings {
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
        override val observables: ObservablesSettings = object : ObservablesSettings {
            override val enabled: Boolean = enabled
            override val annotationName: String = annotationName
        }
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
    }
}
