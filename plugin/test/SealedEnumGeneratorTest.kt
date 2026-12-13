package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.parser.SealedMemberParser
import com.fathy.kotlinswiftsupport.parser.SealedTypeParser
import com.fathy.kotlinswiftsupport.swift.ApiNotesBuilder
import com.fathy.kotlinswiftsupport.swift.SealedEnumGenerator
import com.fathy.kotlinswiftsupport.swift.SwiftSupportRuntimeGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SealedEnumGeneratorTest {

    private val parser = SealedTypeParser()
    private val memberParser = SealedMemberParser()
    private val generator = SealedEnumGenerator(objcPrefix = "IosApp", hideKotlinTypes = true)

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
    fun `hides Kotlin LoadingState and refines ViewState properties directly to Swift enum`() {
        val loadingStateSrc = """
            package com.example.base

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
        val parsed = parser.parseFiles(sources, includeEmpty = true)
        val owners = memberParser.parseFiles(sources, parsed.hierarchies)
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
    fun `hides empty sealed interfaces as uninhabited Hashable Sealed enums`() {
        val source = """
            package com.example.posts

            sealed interface PostsListViewEffect
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source), includeEmpty = true)
        val apiNotes = ApiNotesBuilder("KotlinModules")
        val file = generator.generate(parsed.hierarchies, parsed.interfaceNames, emptyList(), apiNotes).single()

        assertTrue(apiNotes.render().contains("SwiftName: __PostsListViewEffect"))
        assertTrue(file.content.contains("public enum PostsListViewEffect: Sealed, Hashable {"))
        assertTrue(file.content.contains("public var sealedValue: any __PostsListViewEffect {"))
        assertTrue(file.content.contains("switch self {}"))
        assertTrue(file.content.contains("public static func _fromSealed(_ value: any __PostsListViewEffect) -> PostsListViewEffect {"))
    }

    @Test
    fun `refines functions taking sealed subtypes and lists of sealed types`() {
        val routeSrc = """
            package com.example.nav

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
        val parsed = parser.parseFiles(sources, includeEmpty = true)
        val owners = memberParser.parseFiles(sources, parsed.hierarchies)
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
    fun `supports opt-out non-hiding mode with Enum suffix and enum extension`() {
        val legacyGen = SealedEnumGenerator(objcPrefix = "IosApp", hideKotlinTypes = false)
        val source = """
            package com.example.misc

            sealed class Sample {
                data object Default : Sample()
                class Network(cause: Throwable? = null) : Sample()
                data class HTTP(val statusCode: Int, val description: String) : Sample()
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val file = legacyGen.generate(parsed.hierarchies, parsed.interfaceNames).single()

        assertTrue(file.content.contains("public enum SampleEnum: Sealed, Hashable {"))
        assertTrue(file.content.contains("return Sample.Network(cause: nil)"))
        assertTrue(file.content.contains("public extension Sample {"))
        assertTrue(file.content.contains("var `enum`: SampleEnum {"))
    }

    @Test
    fun `omits Sealed conformance when subtype has non-constructible constructor`() {
        val legacyGen = SealedEnumGenerator(objcPrefix = "IosApp", hideKotlinTypes = false)
        val source = """
            package com.example.nonconstructible

            sealed class Secret {
                class Hidden private constructor(val id: Int) : Secret()
            }
        """.trimIndent()

        val parsed = parser.parseFiles(listOf(source))
        val file = legacyGen.generate(parsed.hierarchies, parsed.interfaceNames).single()

        assertTrue(file.content.contains("public enum SecretEnum: Hashable {"))
        assertFalse(file.content.contains("Sealed"))
    }
}
