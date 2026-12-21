package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.SealedEnumValidationException
import com.fathy.kotlinswiftsupport.parser.SealedMemberParser
import com.fathy.kotlinswiftsupport.parser.SealedTypeParser
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import com.fathy.kotlinswiftsupport.swift.ApiNotesBuilder
import com.fathy.kotlinswiftsupport.swift.SealedEnumGenerator
import com.fathy.kotlinswiftsupport.swift.SwiftSupportRuntimeGenerator
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SealedEnumGeneratorTest {

    private val parser = SealedTypeParser()
    private val memberParser = SealedMemberParser()
    private val generator = SealedEnumGenerator(objcPrefix = "IosApp")

    @Test
    fun `generates shared runtime file with bidirectional Sealed protocol and cast helpers`() {
        val runtime = SwiftSupportRuntimeGenerator().generate(
            includeSealedProtocol = true,
            includeCastHelpers = true,
        )
        assertNotNull(runtime)
        assertEquals("KotlinSwiftSupport.swift", runtime.fileName)
        assertFalse(runtime.content.contains("import KotlinModules"))
        assertTrue(runtime.content.contains("public protocol Sealed {"))
        assertTrue(runtime.content.contains("static func _fromSealed(_ value: SealedType) -> Self"))
        assertTrue(runtime.content.contains("if let sealedType = T.self as? any Sealed.Type {"))
        assertTrue(runtime.content.contains("if let sealed = value as? any Sealed {"))
        assertTrue(runtime.content.contains("if T.self == Void.self, value is KotlinUnit {"))
        assertTrue(runtime.content.contains("return KotlinUnit.shared"))
    }

    @Test
    fun `hides @SwiftEnumRepresentable LoadingState and refines ViewState properties directly to Swift enum`() {
        val loadingStateSrc = """
            package com.example.base
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed interface LoadingState<out T> {
                data object Idle: LoadingState<Nothing>
                data object Loading: LoadingState<Nothing>
                data class Loaded<T>(val value: T): LoadingState<T>
                data class Failure(val message: String): LoadingState<Nothing>
            }
        """.trimIndent()

        val viewStateSrc = """
            package com.example.posts

            import com.example.base.LoadingState

            data class PostsViewState(
                val content: LoadingState<PostsContent> = LoadingState.Idle,
                val refreshState: LoadingState<Unit> = LoadingState.Idle,
            )
            data class PostsContent(val title: String)
        """.trimIndent()

        val sources = listOf(loadingStateSrc, viewStateSrc)
        val parsed = parser.parseFiles(sources)
        val owners = memberParser.parseFiles(sources, parsed.hierarchies.filter { it.isSwiftEnumRepresentable })
        val apiNotes = ApiNotesBuilder("KotlinModules")

        val file = generator.generate(parsed.hierarchies, parsed.interfaceNames, owners, apiNotes).single()
        val notes = apiNotes.render()

        assertTrue(notes.contains("Name: IosAppLoadingState"))
        assertTrue(notes.contains("SwiftName: __LoadingState"))
        assertTrue(notes.contains("Name: IosAppLoadingStateIdle"))
        assertTrue(notes.contains("SwiftName: __LoadingStateIdle"))
        assertTrue(notes.contains("Name: IosAppPostsViewState"))
        assertTrue(notes.contains("SwiftName: __content"))
        assertTrue(notes.contains("SwiftName: __refreshState"))

        assertTrue(file.content.contains("public enum LoadingState<T>: Sealed {"))
        assertTrue(file.content.contains("public var sealedValue: any __LoadingState {"))
        assertTrue(file.content.contains("return __LoadingStateIdle.shared"))
        assertTrue(file.content.contains("return __LoadingStateLoaded<AnyObject>(value: _kotlinSwiftToKotlin(value))"))
        assertTrue(file.content.contains("public static func _fromSealed(_ value: any __LoadingState) -> LoadingState<T> {"))
        assertTrue(file.content.contains("extension LoadingState: Equatable where T: Equatable {}"))
        assertTrue(file.content.contains("extension LoadingState: Hashable where T: Hashable {}"))

        assertTrue(file.content.contains("public extension PostsViewState {"))
        assertTrue(file.content.contains("var content: LoadingState<PostsContent> {"))
        assertTrue(file.content.contains("LoadingState._fromSealed(__content)"))
        assertTrue(file.content.contains("var refreshState: LoadingState<Void> {"))
        assertTrue(file.content.contains("LoadingState._fromSealed(__refreshState)"))
    }

    @Test
    fun `hides empty @SwiftEnumRepresentable sealed interfaces as uninhabited Hashable Sealed enums`() {
        val source = """
            package com.example.posts
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed interface PostsListViewEffect
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val apiNotes = ApiNotesBuilder("KotlinModules")
        val file = generator.generate(parsed.hierarchies, parsed.interfaceNames, emptyList(), apiNotes).single()

        assertTrue(apiNotes.render().contains("SwiftName: __PostsListViewEffect"))
        assertTrue(file.content.contains("public enum PostsListViewEffect: Sealed, Hashable {"))
        assertTrue(file.content.contains("public var sealedValue: any __PostsListViewEffect {"))
        assertTrue(file.content.contains("switch self {}"))
        assertTrue(file.content.contains("public static func _fromSealed(_ value: any __PostsListViewEffect) -> PostsListViewEffect {"))
    }

    @Test
    fun `skips empty unannotated sealed interfaces`() {
        val source = """
            package com.example.posts

            sealed interface EmptyUnannotated
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        assertTrue(parsed.hierarchies.isEmpty())
    }

    @Test
    fun `refines functions taking @SwiftEnumRepresentable subtypes and lists`() {
        val routeSrc = """
            package com.example.nav
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed class AppRoute
            data object LaunchRoute : AppRoute()
            data class PostDetailRoute(val postID: Int) : AppRoute()
        """.trimIndent()

        val bridgeSrc = """
            package com.example.bridge

            import com.example.nav.AppRoute
            import com.example.nav.PostDetailRoute

            object KoinBridge {
                fun retainViewModels(backStack: List<AppRoute>) {}
                fun postDetailViewModel(route: PostDetailRoute): String = ""
            }
        """.trimIndent()

        val sources = listOf(routeSrc, bridgeSrc)
        val parsed = parser.parseFiles(sources)
        val owners = memberParser.parseFiles(sources, parsed.hierarchies.filter { it.isSwiftEnumRepresentable })
        val apiNotes = ApiNotesBuilder("KotlinModules")
        val file = generator.generate(parsed.hierarchies, parsed.interfaceNames, owners, apiNotes).single()

        val notes = apiNotes.render()
        assertTrue(notes.contains("Selector: \"retainViewModelsBackStack:\""))
        assertTrue(notes.contains("SwiftName: \"__retainViewModels(backStack:)\""))
        assertTrue(notes.contains("Selector: \"postDetailViewModelRoute:\""))
        assertTrue(notes.contains("SwiftName: \"__postDetailViewModel(route:)\""))

        assertTrue(file.content.contains("public enum AppRoute: Sealed, Hashable {"))
        assertTrue(file.content.contains("public extension KoinBridge {"))
        assertTrue(file.content.contains("func retainViewModels(backStack: [AppRoute]) {"))
        assertTrue(file.content.contains("__retainViewModels(backStack: backStack.map { \$0.sealedValue })"))
        assertTrue(file.content.contains("func postDetailViewModel(route: AppRoute) -> String {"))
        assertTrue(file.content.contains("__postDetailViewModel(route: route.sealedValue as! __PostDetailRoute)"))
    }

    @Test
    fun `unannotated sealed class stays visible and emits NameSealed projection wrapping Kotlin instances`() {
        val source = """
            package com.example.socket

            sealed class SocketSession {
                data object Disconnected : SocketSession()
                class Connected private constructor(val url: String) : SocketSession() {
                    fun send(data: String) {}
                }
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val apiNotes = ApiNotesBuilder("KotlinModules")
        val file = generator.generate(parsed.hierarchies, parsed.interfaceNames, emptyList(), apiNotes).single()
        val swift = file.content
        val notes = apiNotes.render()

        assertFalse(notes.contains("__SocketSession"))
        assertTrue(swift.contains("public enum SocketSessionSealed: Hashable {"))
        assertTrue(swift.contains("case disconnected(SocketSession.Disconnected)"))
        assertTrue(swift.contains("case connected(SocketSession.Connected)"))
        assertTrue(swift.contains("public extension SocketSession {"))
        assertTrue(swift.contains("func sealedEnum() -> SocketSessionSealed {"))
        assertTrue(swift.contains("case let item as SocketSession.Disconnected:"))
        assertTrue(swift.contains("return .disconnected(item)"))
        assertTrue(swift.contains("case let item as SocketSession.Connected:"))
        assertTrue(swift.contains("return .connected(item)"))
    }

    @Test
    fun `unannotated multi-level sealed interface preserves subtyping via sealedEnum()`() {
        val source = """
            package com.example.err

            sealed interface AppError
            sealed interface NetworkError : AppError {
                data object Offline : NetworkError
                data class Http(val code: Long) : NetworkError
            }
            data object TokenExpired : AppError
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val apiNotes = ApiNotesBuilder("KotlinModules")
        val swift = generator.generate(parsed.hierarchies, parsed.interfaceNames, emptyList(), apiNotes).single().content

        assertTrue(swift.contains("public enum AppErrorSealed {"))
        assertTrue(swift.contains("case networkError(any NetworkError)"))
        assertTrue(swift.contains("case tokenExpired(TokenExpired)"))
        assertTrue(swift.contains("public extension AppError {"))
        assertTrue(swift.contains("func sealedEnum() -> AppErrorSealed {"))
        assertTrue(swift.contains("case let item as any NetworkError:"))
        assertTrue(swift.contains("return .networkError(item)"))

        assertTrue(swift.contains("public enum NetworkErrorSealed: Hashable {"))
        assertTrue(swift.contains("case offline(NetworkErrorOffline)"))
        assertTrue(swift.contains("case http(NetworkErrorHttp)"))
        assertTrue(swift.contains("public extension NetworkError {"))
        assertTrue(swift.contains("func sealedEnum() -> NetworkErrorSealed {"))
    }

    @Test
    fun `unannotated generic sealed class uses marker protocol and GADT interface takes zero args`() {
        val source = """
            package com.example.gen

            sealed class ResultBox<T> {
                class Ok<T>(val value: T) : ResultBox<T>()
                class Err(val msg: String) : ResultBox<Nothing>()
            }

            sealed interface Query<out R> {
                data class GetUser(val id: Long) : Query<String>
                data object GetCount : Query<Long>
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val swift = generator.generate(parsed.hierarchies, parsed.interfaceNames).single().content

        // Generic sealed class with generic subtype -> marker protocol + sealedEnum(as:)
        assertTrue(swift.contains("public enum ResultBoxSealed<T: AnyObject>: Hashable {"))
        assertTrue(swift.contains("case ok(ResultBoxOk<T>)"))
        assertTrue(swift.contains("case err(ResultBoxErr)"))
        assertTrue(swift.contains("public protocol _ResultBoxSealedProjection {}"))
        assertTrue(swift.contains("extension ResultBox: _ResultBoxSealedProjection {}"))
        assertTrue(swift.contains("public extension _ResultBoxSealedProjection {"))
        assertTrue(swift.contains("func sealedEnum<T: AnyObject>(as _: T.Type = T.self) -> ResultBoxSealed<T> {"))
        assertTrue(swift.contains("case let item as ResultBoxOk<AnyObject>:"))
        assertTrue(swift.contains("return .ok(unsafeBitCast(item, to: ResultBoxOk<T>.self))"))

        // GADT interface with only concrete subtypes -> non-generic QuerySealed + zero-arg sealedEnum()
        assertTrue(swift.contains("public enum QuerySealed: Hashable {"))
        assertTrue(swift.contains("case getUser(QueryGetUser)"))
        assertTrue(swift.contains("case getCount(QueryGetCount)"))
        assertTrue(swift.contains("public extension Query {"))
        assertTrue(swift.contains("func sealedEnum() -> QuerySealed {"))
    }

    @Test
    fun `pipeline handles mixed @SwiftEnumRepresentable and unannotated sealed types and emits annotation`() {
        val root = Files.createTempDirectory("sealed-mixed-test")
        try {
            val iosDir = root.resolve("iosApp").createDirectories()
            val sharedSrc = root.resolve("shared/src").createDirectories()
            val genDir = root.resolve("kotlin-gen").createDirectories()

            sharedSrc.resolve("Mixed.kt").writeText(
                """
                package com.example
                import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

                @SwiftEnumRepresentable
                sealed interface UiEvent {
                    data object Refresh : UiEvent
                }

                sealed class Session {
                    data object Closed : Session()
                    class Open(val count: Long) : Session()
                }

                class Holder(val event: UiEvent, val session: Session)
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings(listOf("../shared"), emitAnnotation = true))
                .run(iosDir, kotlinGeneratedDir = genDir)

            val annFile = genDir.resolve(SealedEnumGenerator.KOTLIN_ANNOTATION_FILE_NAME)
            assertTrue(annFile.exists())
            assertTrue(annFile.readText().contains("public annotation class SwiftEnumRepresentable"))

            val swift = iosDir.resolve("src/Generated/SealedEnums.swift").readText()
            val notes = root.resolve("build/kotlin-swift-support/KotlinModules.apinotes").readText()

            // UiEvent is hidden & refined
            assertTrue(notes.contains("SwiftName: __UiEvent"))
            assertTrue(swift.contains("public enum UiEvent: Sealed, Hashable {"))
            assertTrue(swift.contains("var event: UiEvent {"))

            // Session stays visible & gets SessionSealed + sealedEnum(), and nested Open gets Long -> Int refinement on Session.Open
            assertFalse(notes.contains("SwiftName: __Session"))
            assertTrue(swift.contains("public enum SessionSealed: Hashable {"))
            assertTrue(swift.contains("case closed(Session.Closed)"))
            assertTrue(swift.contains("case `open`(Session.Open)"))
            assertTrue(swift.contains("public extension Session {"))
            assertTrue(swift.contains("func sealedEnum() -> SessionSealed {"))
            assertTrue(swift.contains("public extension Session.Open {"))
            assertTrue(swift.contains("var count: Int {"))
            assertFalse(swift.contains("var session: SessionSealed"))

            // emitAnnotation = false deletes generated annotation file
            SwiftSupportPipeline(testSettings(listOf("../shared"), emitAnnotation = false))
                .run(iosDir, kotlinGeneratedDir = genDir)
            assertFalse(annFile.exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `validates invalid @SwiftEnumRepresentable placements`() {
        val nonSealed = """
            package com.example
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            class PlainClass
        """.trimIndent()
        val nonSealedErrors = parser.parseFiles(listOf(nonSealed)).errors
        assertEquals(1, nonSealedErrors.size)
        assertTrue(nonSealedErrors.single().reason.contains("only sealed classes and sealed interfaces"))

        val internalSealed = """
            package com.example
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            internal sealed interface Secret
        """.trimIndent()
        val internalErrors = parser.parseFiles(listOf(internalSealed)).errors
        assertEquals(1, internalErrors.size)
        assertTrue(internalErrors.single().reason.contains("must be public"))

        val unannotatedNestedSealed = """
            package com.example
            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed interface Outer {
                sealed interface Inner : Outer {
                    data object Leaf : Inner
                }
            }
        """.trimIndent()
        val nestedErrors = parser.parseFiles(listOf(unannotatedNestedSealed)).errors
        assertEquals(1, nestedErrors.size)
        assertTrue(nestedErrors.single().reason.contains("must also be annotated with @SwiftEnumRepresentable"))

        // Pipeline throws SealedEnumValidationException even when generateSwift = false
        val root = Files.createTempDirectory("sealed-validation-test")
        try {
            val moduleDir = root.resolve("shared").createDirectories()
            moduleDir.resolve("src").createDirectories().resolve("Bad.kt").writeText(nonSealed)
            assertFailsWith<SealedEnumValidationException> {
                SwiftSupportPipeline(testSettings(emptyList(), generateSwift = false)).run(moduleDir)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        sourceModules: List<String>,
        generateSwift: Boolean = true,
        emitAnnotation: Boolean = true,
    ): Settings = object : Settings {
        override val sourceModules: List<String> = sourceModules
        override val outputDir: String = "src/Generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "../build/kotlin-swift-support/KotlinModules.apinotes"
        override val generateSwift: Boolean = generateSwift
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {
            override val enabled: Boolean = true
            override val emitAnnotation: Boolean = emitAnnotation
        }
        override val enums: EnumsSettings = object : EnumsSettings {}
        override val flows: FlowsSettings = object : FlowsSettings { override val enabled: Boolean = false }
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
