package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.ImmutableValidationException
import com.fathy.kotlinswiftsupport.parser.ImmutableValidator
import com.fathy.kotlinswiftsupport.parser.ScannedSource
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImmutableValidatorTest {

    private val loadingState = """
        package com.example.base

        @SwiftEnumRepresentable
        sealed interface LoadingState<out T> {
            data object Idle : LoadingState<Nothing>
            data class Loaded<T>(val value: T) : LoadingState<T>
            data class Failure(val message: String) : LoadingState<Nothing>
        }
    """.trimIndent()

    private fun validate(
        vararg files: String,
        requireResolvedTypes: Boolean = true,
        assumeImmutable: Set<String> = emptySet(),
    ) = ImmutableValidator().validate(
        sources = files.mapIndexed { index, content -> ScannedSource("src/File$index.kt", content) },
        assumeImmutable = assumeImmutable,
        requireResolvedTypes = requireResolvedTypes,
    )

    private fun singleError(vararg files: String, requireResolvedTypes: Boolean = true): String {
        val result = validate(*files, requireResolvedTypes = requireResolvedTypes)
        assertEquals(1, result.errors.size, "errors: ${result.errors.map { it.format() }}")
        return result.errors.single().format()
    }

    @Test
    fun `accepts a view state built from vals, read-only collections, enums, sealed generics and Foundation values`() {
        val result = validate(
            loadingState,
            """
            package com.example.model

            import kotlin.time.Instant
            import kotlin.uuid.Uuid
            import kotlinx.datetime.LocalDate

            enum class Category(val title: String) { GENERAL, VIP }

            data class Ticket(
                val id: Uuid,
                val category: Category,
                val kickoff: Instant,
                val matchDay: LocalDate,
                val tags: List<String>,
                val seats: Map<String, Set<Long>>,
                val pair: Pair<Long, String?>,
            ) {
                val summary: String get() = "${'$'}id"
                val lazyLabel: String by lazy { category.title }
            }

            data class Node(val label: String, val children: List<Node>)
            """.trimIndent(),
            """
            package com.example.feature

            import androidx.compose.runtime.Immutable
            import com.example.base.LoadingState
            import com.example.model.Node
            import com.example.model.Ticket

            interface ViewState

            @Immutable
            data class TicketViewState(
                val tickets: LoadingState<List<Ticket>> = LoadingState.Idle,
                val tree: Node? = null,
                private val secret: Long = 0L,
            ) : ViewState {
                companion object {
                    var counter = 0
                    val initial = TicketViewState()
                }
            }
            """.trimIndent(),
        )

        assertTrue(result.errors.isEmpty(), "errors: ${result.errors.map { it.format() }}")
        assertEquals(1, result.rootCount)
        val verified = result.verifiedTypes.map { it.relativeQualifiedName }.toSet()
        for (name in listOf("TicketViewState", "Ticket", "Category", "Node", "LoadingState", "LoadingState.Loaded", "LoadingState.Idle")) {
            assertTrue(name in verified, "'$name' should be verified, got $verified")
        }
        assertFalse("TicketViewState.Companion" in verified, "companion state isn't instance state")
        assertTrue(result.verifiedTypes.single { it.simpleName == "TicketViewState" }.isRoot)
    }

    @Test
    fun `rejects var, lateinit and private var properties`() {
        assertContains(
            singleError("@Immutable data class A(var name: String)"),
            "@Immutable on 'A': property 'name' is a 'var' (make it 'val')",
        )
        assertContains(
            singleError("@Immutable class B { lateinit var name: String }"),
            "property 'name' is a 'lateinit var'",
        )
        assertContains(
            singleError("@Immutable class C(val id: Long) { private var cache: String = \"\" }"),
            "property 'cache' is a 'var'",
        )
    }

    @Test
    fun `rejects mutable and unverifiable property types with the reason`() {
        assertContains(singleError("@Immutable data class A(val bytes: ByteArray)"), "'ByteArray' is a mutable array")
        assertContains(singleError("@Immutable data class A(val items: MutableList<String>)"), "'MutableList<String>' is a mutable collection")
        assertContains(singleError("@Immutable data class A(val items: List<ArrayList<Long>>)"), "'ArrayList<Long>' is a mutable collection")
        assertContains(singleError("@Immutable data class A(val onClick: () -> Unit)"), "function types can capture mutable state")
        assertContains(singleError("@Immutable data class A(val value: Any)"), "'Any' can hold any (possibly mutable) object")
        assertContains(singleError("@Immutable data class A(val state: StateFlow<Long>)"), "'StateFlow<Long>' is a stateful stream")
        assertContains(
            singleError("@Immutable class A(val id: Long) { val label by Delegates.notNull<String>() }"),
            "property 'label' is delegated to 'Delegates'",
        )
        assertContains(
            singleError("@Immutable class A(val id: Long) { val label = buildLabel() }"),
            "property 'label' must declare its type explicitly",
        )
    }

    @Test
    fun `reports the path to a mutable property inside a referenced model`() {
        val error = singleError(
            """
            package com.example.model

            data class MatchPass(val holder: String, val qrPayload: ByteArray)
            """.trimIndent(),
            """
            package com.example.feature

            import com.example.model.MatchPass

            @Immutable
            data class PassViewState(val pass: MatchPass)
            """.trimIndent(),
        )
        assertContains(error, "src/File1.kt:5: error: @Immutable on 'PassViewState'")
        assertContains(error, "property 'pass': 'MatchPass' (File0.kt:3) → property 'qrPayload': 'ByteArray' is a mutable array")
    }

    @Test
    fun `rejects open classes, non-sealed interfaces, mutable sealed subtypes and mutable superclasses`() {
        assertContains(
            singleError("open class Base(val id: Long)", "@Immutable data class A(val base: Base)"),
            "'Base' is open/abstract, so subclasses could add mutable state",
        )
        assertContains(
            singleError("interface Shape", "@Immutable data class A(val shape: Shape)"),
            "'Shape' is a non-sealed interface",
        )
        assertContains(
            singleError(
                "sealed interface Event { data class Typed(var text: String) : Event }",
                "@Immutable data class A(val event: Event)",
            ),
            "sealed subtype 'Event.Typed' (File0.kt:1) → property 'text' is a 'var'",
        )
        assertContains(
            singleError("abstract class Base { var count: Long = 0 }", "@Immutable class A(val id: Long) : Base()"),
            "superclass 'Base' (File0.kt:1) → property 'count' is a 'var'",
        )
    }

    @Test
    fun `unknown types fail in the iOS module but are deferred in validation-only modules or when trusted`() {
        val source = """
            import com.vendor.Money

            @Immutable
            data class Price(val amount: Money, val history: List<Money>)
        """.trimIndent()

        assertContains(
            singleError(source),
            "property 'amount': type 'Money' isn't in the scanned sources, so it can't be verified immutable " +
                "(add its module to sourceModules, or list it in immutable.assumeImmutable)",
        )
        assertTrue(validate(source, requireResolvedTypes = false).errors.isEmpty())
        assertTrue(validate(source, assumeImmutable = setOf("com.vendor.Money")).errors.isEmpty())
        // Trusted containers still check their type arguments.
        assertContains(
            validate(
                "@Immutable data class Box(val values: Money<IntArray>)",
                assumeImmutable = setOf("Money"),
            ).errors.single().format(),
            "'IntArray' is a mutable array",
        )
    }

    @Test
    fun `pipeline throws for invalid types and emits Sendable conformances for verified ones`() {
        val invalidRoot = Files.createTempDirectory("kss-immutable-invalid")
        invalidRoot.resolve("src").createDirectories().resolve("State.kt")
            .writeText("@Immutable data class BadState(var count: Long)")
        val failure = assertFailsWith<ImmutableValidationException> {
            SwiftSupportPipeline(testSettings()).run(invalidRoot)
        }
        assertContains(failure.message.orEmpty(), "kotlin-swift-support: @Immutable validation failed:")
        assertContains(failure.message.orEmpty(), "@Immutable on 'BadState': property 'count' is a 'var'")

        val root = Files.createTempDirectory("kss-immutable")
        val src = root.resolve("src").createDirectories()
        src.resolve("LoadingState.kt").writeText(loadingState)
        src.resolve("Models.kt").writeText(
            """
            package com.example.model

            import kotlin.time.Instant

            enum class Category { GENERAL, VIP }

            data class Ticket(val id: Long, val category: Category, val kickoff: Instant)

            class Page<T>(val items: List<T>)

            @SwiftEnumRepresentable
            sealed class Route {
                data object Home : Route()
                data class Detail(val ticketID: Long) : Route()
            }

            data class Outer(val id: Long) {
                data class Inner(val name: String)
            }

            internal data class Hidden(val id: Long)

            data class Unreferenced(val id: Long)
            """.trimIndent(),
        )
        src.resolve("State.kt").writeText(
            """
            package com.example.feature

            import androidx.compose.runtime.Immutable
            import com.example.base.LoadingState
            import com.example.model.*

            interface ViewState

            @Immutable
            data class TicketViewState(
                val ticket: LoadingState<Ticket>,
                val page: Page<Ticket>,
                val backStack: List<Route>,
                val inner: Outer.Inner,
                private val hidden: Hidden,
            ) : ViewState
            """.trimIndent(),
        )

        val report = SwiftSupportPipeline(testSettings()).run(root)
        assertEquals(1, report.immutableCount)

        val swift = root.resolve("generated/SendableConformances.swift").readText()
        assertContains(swift, "extension TicketViewState: @unchecked Sendable {}")
        assertContains(swift, "extension Ticket: @unchecked Sendable {}")
        assertContains(swift, "extension Outer.Inner: @unchecked Sendable {}")
        assertContains(swift, "extension LoadingState: @unchecked Sendable where T: Sendable {}")
        assertContains(swift, "extension Route: @unchecked Sendable {}")
        assertFalse("extension Category" in swift, "bridged Kotlin enums are already Sendable")
        assertFalse("Page" in swift, "generic classes can't conform conditionally")
        assertFalse("Hidden" in swift, "non-public types aren't exported")
        assertFalse("ViewState:" in swift.replace("TicketViewState:", ""), "interfaces bridge as protocols")
        assertFalse("Unreferenced" in swift, "only types reachable from @Immutable roots")
        assertFalse("Loaded" in swift || "Detail" in swift, "sealed subtypes are enum cases")
        assertFalse("Outer:" in swift, "Outer isn't referenced")

        // Removing the annotation removes the generated file.
        src.resolve("State.kt").writeText("package com.example.feature\n\ndata class TicketViewState(val id: Long)\n")
        SwiftSupportPipeline(testSettings()).run(root)
        assertFalse(root.resolve("generated/SendableConformances.swift").exists())
    }

    @Test
    fun `disabled setting skips validation`() {
        val root = Files.createTempDirectory("kss-immutable-disabled")
        root.resolve("src").createDirectories().resolve("State.kt")
            .writeText("@Immutable data class BadState(var count: Long)")
        val report = SwiftSupportPipeline(testSettings(immutableEnabled = false)).run(root)
        assertEquals(0, report.immutableCount)
        assertNull(root.resolve("generated/SendableConformances.swift").takeIf { it.exists() })
    }

    private fun testSettings(immutableEnabled: Boolean = true): Settings = object : Settings {
        override val sourceModules: List<String> = listOf(".")
        override val outputDir: String = "generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "KotlinModules.apinotes"
        override val objcPrefix: String = "IosApp"
        override val platformBitSize: Int = 64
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
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {}
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {}
        override val immutable: ImmutableSettings = object : ImmutableSettings {
            override val enabled: Boolean = immutableEnabled
        }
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
