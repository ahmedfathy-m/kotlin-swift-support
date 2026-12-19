package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.FlowKind
import com.fathy.kotlinswiftsupport.model.FlowMemberKind
import com.fathy.kotlinswiftsupport.parser.FlowMemberParser
import com.fathy.kotlinswiftsupport.swift.ApiNotesBuilder
import com.fathy.kotlinswiftsupport.swift.FlowGenerator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlowGeneratorTest {

    private val parser = FlowMemberParser()
    private val generator = FlowGenerator(objcPrefix = "IosApp")

    @Test
    fun `infers BaseViewModel flows and propagates concrete types with hidden sealed enums to subclasses`() {
        val baseVm = """
            package com.example.base

            import kotlinx.coroutines.channels.Channel
            import kotlinx.coroutines.flow.MutableSharedFlow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.asSharedFlow
            import kotlinx.coroutines.flow.asStateFlow
            import kotlinx.coroutines.flow.receiveAsFlow

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent, Effect : ViewEffect>(
                initialState: State
            ) : ViewModel() {
                private val _viewState = MutableStateFlow(initialState)
                val viewState = _viewState.asStateFlow()

                private val _event = MutableSharedFlow<Event>()
                protected val event = _event.asSharedFlow()

                private val _effects = Channel<Effect>(capacity = Channel.CONFLATED)
                val effect = _effects.receiveAsFlow()
            }
        """.trimIndent()

        val concreteVm = """
            package com.example.posts

            import com.example.base.BaseViewModel

            class PostsListViewModel : BaseViewModel<PostsListViewState, PostsListViewEvent, PostsListViewEffect>(PostsListViewState.initial)
        """.trimIndent()

        val owners = parser.parseFiles(listOf(baseVm, concreteVm))
        assertEquals(listOf("BaseViewModel", "PostsListViewModel"), owners.map { it.simpleName })

        val base = owners[0]
        assertEquals(2, base.declaredMembers.size)
        assertEquals(FlowKind.STATE_FLOW, base.declaredMembers[0].flowKind)
        assertEquals("viewState", base.declaredMembers[0].name)
        assertEquals("State", base.declaredMembers[0].elementType.name)
        assertEquals(FlowKind.FLOW, base.declaredMembers[1].flowKind)
        assertEquals("effect", base.declaredMembers[1].name)
        assertEquals("Effect", base.declaredMembers[1].elementType.name)

        val posts = owners[1]
        assertEquals(0, posts.declaredMembers.size)
        assertEquals(2, posts.inheritedMembers.size)

        val apiNotes = ApiNotesBuilder("KotlinModules")
        val artifacts = generator.generate(
            owners = owners,
            interfaceNames = setOf("PostsListViewEffect"),
            hiddenSealedEnumMap = mapOf("PostsListViewEffect" to "PostsListViewEffect"),
            apiNotes = apiNotes,
        )

        val notes = apiNotes.render()
        assertTrue(notes.contains("Name: IosAppBaseViewModel"))
        assertTrue(notes.contains("SwiftPrivate: true"))
        assertTrue(notes.contains("SwiftName: __viewState"))
        assertTrue(notes.contains("SwiftName: __effect"))

        val swift = artifacts.swiftFile.content
        assertTrue(swift.contains("public class KotlinFlow<Element>: AsyncSequence"))
        assertTrue(swift.contains("public class KotlinSharedFlow<Element>: KotlinFlow<Element>"))
        assertTrue(swift.contains("public class KotlinStateFlow<Element>: KotlinSharedFlow<Element>"))
        assertTrue(swift.contains("public extension Task where Success == Void, Failure == Never"))
        assertTrue(swift.contains("static func collect<Element>("))
        assertTrue(swift.contains("public extension View {"))
        assertTrue(swift.contains("func collect<Element>("))
        assertTrue(swift.contains("public extension KotlinStateFlow {"))
        assertTrue(swift.contains("until condition: (Element) -> Bool"))
        assertTrue(swift.contains("public protocol _BaseViewModelFlowRefined {}"))
        assertTrue(swift.contains("public extension PostsListViewModel {"))
        assertTrue(swift.contains("var viewState: KotlinStateFlow<PostsListViewState> {"))
        // Hidden sealed interface emits directly as `KotlinFlow<PostsListViewEffect>`, not `any PostsListViewEffect`.
        assertTrue(swift.contains("var effect: KotlinFlow<PostsListViewEffect> {"))

        assertEquals("KotlinSwiftFlowBridge.kt", artifacts.kotlinBridgeFileName)
        // Forces the export of protocols that KotlinFlows.swift always references.
        assertTrue(artifacts.kotlinBridgeContent.contains("val stateFlow: StateFlow<Any?>"))
        assertTrue(artifacts.kotlinBridgeContent.contains("class KotlinSwiftFlowSubscription"))
    }

    @Test
    fun `parses explicit Flow properties and Flow-returning functions`() {
        val repo = """
            package com.example.repo

            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.SharedFlow
            import kotlinx.coroutines.flow.StateFlow

            class FeedRepository {
                val items: StateFlow<List<String>>
                val events: SharedFlow<Int>
                fun observeItem(id: Int, includeArchived: Boolean): Flow<String?> = TODO()
                suspend fun fetchOnce(): Flow<String> = TODO()
            }
        """.trimIndent()

        val owners = parser.parseFiles(listOf(repo))
        val owner = owners.single()
        assertEquals(3, owner.declaredMembers.size)
        assertEquals(FlowMemberKind.PROPERTY, owner.declaredMembers[0].kind)
        assertEquals(FlowMemberKind.PROPERTY, owner.declaredMembers[1].kind)
        assertEquals(FlowMemberKind.FUNCTION, owner.declaredMembers[2].kind)

        val apiNotes = ApiNotesBuilder("KotlinModules")
        val artifacts = generator.generate(owners, interfaceNames = emptySet(), apiNotes = apiNotes)
        val notes = apiNotes.render()
        assertTrue(notes.contains("Selector: \"observeItemId:includeArchived:\""))
        assertTrue(notes.contains("SwiftName: \"__observeItem(id:includeArchived:)\""))
        assertTrue(artifacts.swiftFile.content.contains("var items: KotlinStateFlow<[String]> {"))
        assertTrue(artifacts.swiftFile.content.contains("var events: KotlinSharedFlow<Int32> {"))
        assertTrue(
            artifacts.swiftFile.content.contains(
                "func observeItem(id: Int32, includeArchived: Bool) -> KotlinFlow<String?> {",
            ),
        )
    }
}
