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
import kotlin.test.assertEquals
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

            // Same name, no suffix; the Kotlin class becomes `__Name` and stays private inside the wrapper.
            assertContains(swift, "@MainActor\n@Observable\npublic final class ArticleListViewModel: _KotlinBridgedObservable {")
            assertContains(swift, "private nonisolated(unsafe) let kotlinObject: __ArticleListViewModel")
            assertContains(swift, "internal init(_ kotlinObject: __ArticleListViewModel) {")
            assertContains(swift, "internal nonisolated var kotlinValue: __ArticleListViewModel { kotlinObject }")
            assertContains(swift, "internal nonisolated static func _fromKotlin(_ value: __ArticleListViewModel) -> ArticleListViewModel {\n        MainActor.assumeIsolated { ArticleListViewModel(value) }\n    }")
            assertContains(apiNotes, "- Name: IosAppArticleListViewModel")
            assertContains(apiNotes, "SwiftName: __ArticleListViewModel")
            assertContains(flows, "extension __ArticleListViewModel {")

            // StateFlow -> tracked read-only property, seeded from `.value` and kept current.
            assertContains(swift, "/// Every loaded article.")
            assertContains(swift, "public private(set) var articles: [Article]")
            assertFalse(swift.contains("articlesFlow"), "tracked StateFlows should not emit redundant *Flow accessors")
            assertContains(swift, "public private(set) var isLoading: Bool")
            assertContains(swift, "public private(set) var errorMessage: String?")
            assertContains(swift, "self.articles = kotlinObject.articles.value")
            assertContains(swift, "bag.add(Task { [weak self, flow = kotlinObject.articles] in")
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
            assertContains(swift, "let bag = _KotlinObservationBag(onClose: { kotlinObject.close() })")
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

            import com.fathy.kotlinswiftsupport.annotations.Observable
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            @Observable
            class Store private constructor() {
                val count: StateFlow<Int> = MutableStateFlow(0)
            }
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            assertContains(swift, "public final class Store: _KotlinBridgedObservable {")
            assertContains(swift, "private nonisolated(unsafe) let kotlinObject: __Store")
            assertContains(swift, "public private(set) var count: Int32")
            assertFalse(swift.contains("countFlow"), "tracked StateFlows should not emit redundant *Flow accessors")
            assertContains(swift, "let bag = _KotlinObservationBag(onClose: nil)")
            assertFalse(swift.contains("convenience init"))
        }
    }

    @Test
    fun `rejects unsupported annotated declarations in both modes`() {
        val source = """
            package com.example.feed

            import com.fathy.kotlinswiftsupport.annotations.Observable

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
    fun `inherits generic base functions, skips protected overrides, and hides companion in API Notes`() {
        val source = """
            package com.example.mvi

            import com.fathy.kotlinswiftsupport.annotations.Observable
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.emptyFlow

            interface ViewState
            interface ViewEvent
            interface ViewEffect
            annotation class SwiftName(val value: String)

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent, Effect : ViewEffect>(
                initialState: State,
            ) {
                val viewState: StateFlow<State> = MutableStateFlow(initialState)
                val effect: Flow<Effect> = emptyFlow()
                protected abstract fun resolveEvents(event: Event)
                fun setEvent(event: Event) {}

                @SwiftName("awaitStateUpdate(until:)")
                suspend fun awaitStateUpdate(condition: (State) -> Boolean) {}
            }

            data class CounterState(val count: Long) : ViewState
            @SwiftEnumRepresentable
            sealed interface CounterEvent : ViewEvent {
                data object Increment : CounterEvent
            }
            @SwiftEnumRepresentable
            sealed interface CounterEffect : ViewEffect {
                data object Done : CounterEffect
            }

            @Observable
            class CounterViewModel : BaseViewModel<CounterState, CounterEvent, CounterEffect>(CounterState(0L)) {
                override fun resolveEvents(event: CounterEvent) {}
                companion object {
                    const val MAX = 10L
                }
            }

            object ViewModelFactory {
                fun counter(): CounterViewModel = CounterViewModel()
                fun inspect(vm: CounterViewModel): CounterState = vm.viewState.value
            }
        """.trimIndent()
        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            val suspendSwift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val suspendKotlin = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            val sealedSwift = root.resolve("generated/SealedEnums.swift").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()

            assertContains(swift, "public private(set) var viewState: CounterState")
            assertFalse(swift.contains("viewStateFlow"), "tracked StateFlows should not emit redundant *Flow accessors")
            assertContains(swift, "public var effect: KotlinFlow<CounterEffect>")
            assertContains(
                swift,
                "public func setEvent(event: CounterEvent) {\n        kotlinObject.setEvent(event: event.sealedValue)\n    }",
            )
            assertContains(
                swift,
                "public func awaitStateUpdate(until condition: @escaping (CounterState) -> Bool, isolation: isolated (any Actor)? = #isolation) async throws {\n" +
                    "        try await kotlinObject.awaitStateUpdate(until: condition, isolation: isolation)\n    }",
            )
            assertContains(
                suspendSwift,
                "func awaitStateUpdate(until condition: @escaping (CounterState) -> Bool, isolation: isolated (any Actor)? = #isolation) async throws {",
            )
            assertContains(suspendSwift, "condition: { _kssP0 in KotlinBoolean(bool: condition(_kssP0)) },")
            assertContains(
                suspendKotlin,
                "condition: (com.example.mvi.CounterState) -> Boolean,",
            )
            assertContains(swift, "public static var MAX: Int {\n        Int(__CounterViewModelCompanion.shared.MAX)\n    }")
            assertFalse(swift.contains("resolveEvents"), "protected override must not be exposed publicly")
            assertContains(apiNotes, "- Name: IosAppCounterViewModelCompanion")
            assertContains(apiNotes, "SwiftName: __CounterViewModelCompanion")
            assertContains(apiNotes, "Selector: \"awaitStateUpdateCondition:completionHandler:\"")
            assertContains(sealedSwift, "func counter() -> CounterViewModel {\n        CounterViewModel._fromKotlin(__counter())\n    }")
            assertContains(sealedSwift, "func inspect(vm: CounterViewModel) -> CounterState {\n        __inspect(vm: vm.kotlinValue)\n    }")
        }
    }

    @Test
    fun `emits fixed Observable annotation, ignores unrelated annotations, and cleans up when disabled`() {
        withFixture(FIXTURE) { root, kotlinGenDir ->
            val annFile = kotlinGenDir.resolve("KotlinSwiftObservableAnnotation.kt")

            SwiftSupportPipeline(testSettings(generateSwift = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertTrue(annFile.exists())
            val annText = annFile.readText()
            assertContains(annText, "package com.fathy.kotlinswiftsupport.annotations")
            assertContains(annText, "annotation class Observable")

            SwiftSupportPipeline(testSettings(emitAnnotation = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertFalse(annFile.exists(), "emitAnnotation = false must suppress/delete generated annotation")
            assertContains(root.resolve("generated/KotlinObservables.swift").readText(), "public final class ArticleListViewModel: _KotlinBridgedObservable {")

            SwiftSupportPipeline(testSettings(enabled = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertFalse(annFile.exists())
            assertFalse(root.resolve("generated/KotlinObservables.swift").exists())
            assertFalse(root.resolve("KotlinModules.apinotes").let { it.exists() && it.readText().contains("__ArticleListViewModel") })
        }

        val unrelatedSource = """
            package com.example.other

            annotation class Observable

            @Observable
            class NotPluginObservable
        """.trimIndent()
        withFixture(unrelatedSource) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertFalse(root.resolve("generated/KotlinObservables.swift").exists())
        }
    }

    @Test
    fun `bridges constrained top-level suspend extension functions only onto subclasses whose type arguments satisfy bounds`() {
        val root = Files.createTempDirectory("kss-observables-constrained-ext")
        try {
            val srcDir = root.resolve("src").createDirectories()
            srcDir.resolve("BaseViewModel.kt").writeText(
                """
                package com.example.base

                import kotlinx.coroutines.flow.MutableStateFlow
                import kotlinx.coroutines.flow.StateFlow
                import kotlinx.coroutines.flow.asStateFlow
                import kotlinx.coroutines.flow.first

                annotation class SwiftName(val value: String)

                interface ViewState
                interface RefreshableViewState : ViewState
                interface ViewEvent
                interface ViewEffect

                abstract class BaseViewModel<State : ViewState, Event : ViewEvent, Effect : ViewEffect>(
                    initialState: State,
                ) {
                    private val _viewState = MutableStateFlow(initialState)
                    val viewState: StateFlow<State> = _viewState.asStateFlow()
                }

                @SwiftName("awaitStateUpdate(until:)")
                suspend fun <State : RefreshableViewState> BaseViewModel<State, *, *>.awaitStateUpdate(
                    condition: (State) -> Boolean,
                ) {
                    viewState.first(condition)
                }
                """.trimIndent(),
            )
            srcDir.resolve("Features.kt").writeText(
                """
                package com.example.features

                import com.example.base.BaseViewModel
                import com.example.base.RefreshableViewState
                import com.example.base.ViewEffect
                import com.example.base.ViewEvent
                import com.example.base.ViewState
                import com.fathy.kotlinswiftsupport.annotations.Observable

                data class PostsState(val refreshing: Boolean = false) : RefreshableViewState
                sealed interface PostsEvent : ViewEvent
                sealed interface PostsEffect : ViewEffect

                @Observable
                class PostsViewModel : BaseViewModel<PostsState, PostsEvent, PostsEffect>(PostsState())

                data class PlainState(val ready: Boolean = false) : ViewState
                sealed interface PlainEvent : ViewEvent
                sealed interface PlainEffect : ViewEffect

                @Observable
                class PlainViewModel : BaseViewModel<PlainState, PlainEvent, PlainEffect>(PlainState())
                """.trimIndent(),
            )

            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val observablesSwift = root.resolve("generated/KotlinObservables.swift").readText()
            val suspendSwift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val suspendBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()

            // PostsViewModel (RefreshableViewState) gets awaitStateUpdate(until:)
            assertContains(
                observablesSwift,
                "public func awaitStateUpdate(until condition: @escaping (PostsState) -> Bool, isolation: isolated (any Actor)? = #isolation) async throws",
            )
            assertContains(
                observablesSwift,
                "try await kotlinObject.awaitStateUpdate(until: condition, isolation: isolation)",
            )
            assertContains(suspendSwift, "public extension __PostsViewModel {")
            assertContains(
                suspendSwift,
                "func awaitStateUpdate(until condition: @escaping (PostsState) -> Bool, isolation: isolated (any Actor)? = #isolation) async throws",
            )
            assertContains(suspendBridge, "import com.example.base.awaitStateUpdate")
            assertContains(suspendBridge, "fun s_PostsViewModel_awaitStateUpdate(")
            assertContains(suspendBridge, "kssReceiver_.awaitStateUpdate(condition)")

            // PlainViewModel (plain ViewState) must NOT get awaitStateUpdate
            assertFalse(observablesSwift.contains("(PlainState) -> Bool"), "Non-refreshable ViewModel must not receive constrained extension")
            assertFalse(suspendSwift.contains("__PlainViewModel"), "Non-refreshable ViewModel must not have suspend extension")
            assertFalse(suspendBridge.contains("PlainViewModel"), "Bridge must not include non-refreshable ViewModel")

            // Top-level extension function must not emit a bogus instance method hide in API Notes
            assertFalse(apiNotes.contains("awaitStateUpdate"), "Top-level extension should not emit instance method API Notes")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `traceInheritance mirrors scanned superclass hierarchy in Swift and stops before external library superclasses`() {
        val source = """
            package com.example.mvi

            import com.fathy.kotlinswiftsupport.annotations.Observable
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.MutableSharedFlow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.asStateFlow
            import kotlinx.coroutines.flow.receiveAsFlow

            interface ViewState
            interface ViewEvent
            interface ViewEffect

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent, Effect : ViewEffect>(
                initialState: State,
            ) : ExternalLibraryViewModel() {
                private val _viewState = MutableStateFlow(initialState)
                val viewState: StateFlow<State> = _viewState.asStateFlow()
                private val _effects = MutableSharedFlow<Effect>()
                val effect: Flow<Effect> = _effects
                protected abstract fun resolveEvents(event: Event)
                fun setEvent(event: Event) {}
            }

            data class PostsState(val count: Long = 0L) : ViewState
            @SwiftEnumRepresentable
            sealed interface PostsEvent : ViewEvent {
                data object Refresh : PostsEvent
            }
            @SwiftEnumRepresentable
            sealed interface PostsEffect : ViewEffect {
                data object Done : PostsEffect
            }

            @Observable
            class PostsViewModel : BaseViewModel<PostsState, PostsEvent, PostsEffect>(PostsState()) {
                override fun resolveEvents(event: PostsEvent) {}
            }

            @Observable
            class SearchPostsViewModel : BaseViewModel<PostsState, PostsEvent, PostsEffect>(PostsState()) {
                val searchQuery: StateFlow<String> = MutableStateFlow("")
                override fun resolveEvents(event: PostsEvent) {}
            }

            open class BaseStore {
                val status: StateFlow<String> = MutableStateFlow("idle")
            }

            @Observable
            class ChildStore : BaseStore() {
                val detail: StateFlow<Long> = MutableStateFlow(0L)
            }

            object StoreBridge {
                fun child(): ChildStore = ChildStore()
                fun consume(store: ChildStore): String = store.status.value
            }
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(traceInheritance = true)).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            val flows = root.resolve("generated/KotlinFlows.swift").readText()
            val sealedSwift = root.resolve("generated/SealedEnums.swift").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()

            // BaseViewModel is traced as a generic @Observable root (stopping before ExternalLibraryViewModel)
            assertContains(swift, "@MainActor\n@Observable\npublic class BaseViewModel<State: ViewState, Event, Effect> {")
            assertFalse(swift.contains("ExternalLibraryViewModel"), "External 3rd-party superclass must not be bridged")
            assertContains(swift, "public private(set) var viewState: State")
            assertContains(swift, "private nonisolated(unsafe) let kotlinObject: __BaseViewModel<AnyObject, AnyObject, AnyObject>")
            assertContains(swift, "internal let _kssBag: _KotlinObservationBag")
            assertContains(swift, "let _kssFlow_viewState: KotlinStateFlow<State> = kotlinObject.viewState()")
            assertContains(swift, "public var effect: KotlinFlow<Effect> {\n        kotlinObject.effect()\n    }")
            assertContains(swift, "public func setEvent(event: Event) {\n        kotlinObject.setEvent(event: _kotlinSwiftToKotlin(event)!)\n    }")
            assertContains(apiNotes, "- Name: IosAppBaseViewModel\n    SwiftPrivate: true\n    SwiftName: __BaseViewModel")
            assertContains(flows, "extension __BaseViewModel: ___BaseViewModelFlowRefined {}")

            // PostsViewModel inherits from BaseViewModel without duplicating viewState / effect / setEvent / deinit
            assertContains(
                swift,
                "@MainActor\n@Observable\npublic final class PostsViewModel: BaseViewModel<PostsState, PostsEvent, PostsEffect>, _KotlinBridgedObservable {",
            )
            assertContains(
                swift,
                "super.init((kotlinObject as AnyObject) as! __BaseViewModel<AnyObject, AnyObject, AnyObject>)",
            )
            val postsSection = swift.substringAfter("// MARK: - PostsViewModel").substringBefore("// MARK: -")
            assertFalse(postsSection.contains("var viewState"), "PostsViewModel should inherit viewState from BaseViewModel")
            assertFalse(postsSection.contains("var effect"), "PostsViewModel should inherit effect from BaseViewModel")
            assertFalse(postsSection.contains("func setEvent"), "PostsViewModel should inherit setEvent from BaseViewModel")
            assertFalse(postsSection.contains("deinit"), "PostsViewModel should inherit deinit from BaseViewModel")

            // SearchPostsViewModel adds its own tracked StateFlow using inherited _kssBag after super.init
            val searchSection = swift.substringAfter("// MARK: - SearchPostsViewModel").substringBefore("// MARK: -")
            assertContains(searchSection, "public private(set) var searchQuery: String")
            assertTrue(
                searchSection.indexOf("self.searchQuery = kotlinObject.searchQuery.value") <
                    searchSection.indexOf("super.init("),
                "Subclass stored properties must be initialized before super.init",
            )
            assertTrue(
                searchSection.indexOf("super.init(") < searchSection.indexOf("_kssBag.add("),
                "Inherited _kssBag must only be accessed after super.init",
            )

            // Concrete open superclass + subclass hierarchy
            assertContains(swift, "@MainActor\n@Observable\npublic class BaseStore {")
            assertContains(swift, "@MainActor\n@Observable\npublic final class ChildStore: BaseStore {")
            assertContains(swift, "super.init(kotlinObject)")
            assertContains(sealedSwift, "func child() -> ChildStore {\n        ChildStore._fromKotlin(__child())\n    }")
            assertContains(sealedSwift, "func consume(store: ChildStore) -> String {\n        __consume(store: (store.kotlinValue as! __ChildStore))\n    }")
        }
    }

    @Test
    fun `traceInheritance implements generic superclass suspend members once on the superclass`() {
        val source = """
            package com.example.mvi

            import androidx.lifecycle.ViewModel
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            interface ViewState
            interface ViewEvent

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent>(initialState: State) : ViewModel() {
                val viewState: StateFlow<State> = MutableStateFlow(initialState)
                fun setEvent(event: Event) {}

                /** Sends an event and waits for the state. */
                suspend fun setEvent(event: Event, until: (State) -> Boolean) {}
                suspend fun reload(force: Boolean) {}
                open suspend fun load(event: Event) {}
                protected suspend fun hidden(event: Event) {}
            }

            data class PostsState(val count: Long = 0L) : ViewState
            @SwiftEnumRepresentable
            sealed interface PostsEvent : ViewEvent {
                data object Refresh : PostsEvent
            }

            data class ProfileState(val name: String = "") : ViewState
            @SwiftEnumRepresentable
            sealed interface ProfileEvent : ViewEvent {
                data object Reload : ProfileEvent
            }

            abstract class FeedViewModel : BaseViewModel<PostsState, PostsEvent>(PostsState())
            open class PostsViewModel : FeedViewModel() {
                override suspend fun load(event: PostsEvent) {}
            }
            class SearchPostsViewModel : PostsViewModel()
            class ProfileViewModel : BaseViewModel<ProfileState, ProfileEvent>(ProfileState())
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(
                testSettings(traceInheritance = true, baseClasses = listOf("androidx.lifecycle.ViewModel")),
            ).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            val suspendBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            val suspendSwift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()
            fun section(name: String) = swift.substringAfter("// MARK: - $name\n").substringBefore("// MARK: -")

            val base = section("BaseViewModel")
            assertContains(base, "public func setEvent(event: Event) {")
            assertContains(
                base,
                "    /// Sends an event and waits for the state.\n" +
                    "    public func setEvent(event: Event, until: @escaping (State) -> Bool, " +
                    "isolation: isolated (any Actor)? = #isolation) async throws {\n" +
                    "        try await _kotlinSwiftAwait(isolation: isolation) { _kssSuccess, _kssFailure, _kssCancelled in\n" +
                    "            KotlinSwiftSuspendBridge.shared.s_BaseViewModel_setEvent(\n" +
                    "                kssReceiver_: kotlinObject,\n" +
                    "                event: _kotlinSwiftToKotlin(event),\n" +
                    "                until: { _kssP0 in KotlinBoolean(bool: until(_kotlinSwiftCast(_kssP0))) },\n" +
                    "                kssOnSuccess_: { _kssSuccess(()) },\n" +
                    "                kssOnFailure_: _kssFailure,\n" +
                    "                kssOnCancelled_: _kssCancelled\n" +
                    "            )\n" +
                    "        }\n" +
                    "    }",
            )
            assertContains(base, "public func reload(force: Bool, isolation: isolated (any Actor)? = #isolation) async throws {")
            assertContains(base, "public func load(event: Event, isolation: isolated (any Actor)? = #isolation) async throws {")

            // None of the subclasses repeat any of BaseViewModel's suspend functions.
            assertFalse(section("FeedViewModel").contains("public func "), "FeedViewModel inherits all methods from BaseViewModel")
            assertFalse(section("PostsViewModel").contains("public func "), "PostsViewModel inherits all methods from BaseViewModel")
            assertFalse(section("SearchPostsViewModel").contains("public func "), "SearchPostsViewModel inherits all methods")
            assertFalse(section("ProfileViewModel").contains("public func "), "ProfileViewModel inherits all methods from BaseViewModel")
            assertFalse(swift.contains("func hidden"), "protected members stay hidden")

            // Only one Kotlin bridge per BaseViewModel suspend method (not duplicated per subclass).
            assertContains(suspendBridge, "fun s_BaseViewModel_setEvent(")
            assertContains(suspendBridge, "kssReceiver_: com.example.mvi.BaseViewModel<*, *>,")
            assertContains(
                suspendBridge,
                "(kssReceiver_ as com.example.mvi.BaseViewModel<com.example.mvi.ViewState, com.example.mvi.ViewEvent>).setEvent(event as com.example.mvi.ViewEvent, { _kssP0 -> until(_kssP0) })",
            )
            assertContains(suspendBridge, "fun s_BaseViewModel_load(")
            assertFalse(suspendBridge.contains("s_PostsViewModel_"), "subclass must not emit duplicate Kotlin bridges")
            assertFalse(suspendBridge.contains("s_ProfileViewModel_"), "subclass must not emit duplicate Kotlin bridges")
            assertFalse(suspendSwift.contains("extension __PostsViewModel"), "subclass must not emit duplicate Swift suspend extensions")
            assertFalse(suspendSwift.contains("extension __ProfileViewModel"), "subclass must not emit duplicate Swift suspend extensions")
            assertContains(apiNotes, "Selector: \"setEventEvent:until:completionHandler:\"")
        }
    }

    @Test
    fun `traceInheritance handles same-arity suspend and non-suspend overloads on generic superclasses`() {
        val source = """
            package com.example.overloads

            import androidx.lifecycle.ViewModel
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            interface ViewState
            interface ViewEvent

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent>(initialState: State) : ViewModel() {
                val viewState: StateFlow<State> = MutableStateFlow(initialState)
                suspend fun send(raw: String) {}
                suspend fun send(event: Event) {}
                suspend fun load(event: Event) {}
            }

            data class PostsState(val count: Long = 0L) : ViewState
            @SwiftEnumRepresentable
            sealed interface PostsEvent : ViewEvent {
                data object Refresh : PostsEvent
            }

            class PostsViewModel : BaseViewModel<PostsState, PostsEvent>(PostsState()) {
                fun load(id: Long) {}
            }
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(
                testSettings(traceInheritance = true, baseClasses = listOf("androidx.lifecycle.ViewModel")),
            ).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            fun section(name: String) = swift.substringAfter("// MARK: - $name").substringBefore("// MARK: -")

            val base = section("BaseViewModel")
            assertEquals(1, Regex("public func send\\(raw: String").findAll(base).count())
            assertEquals(1, Regex("public func send\\(event: Event").findAll(base).count())
            assertEquals(1, Regex("public func load\\(event: Event").findAll(base).count())

            val posts = section("PostsViewModel")
            assertFalse(posts.contains("func send("), "PostsViewModel inherits both send overloads from BaseViewModel")
            assertContains(posts, "public func load(id: Int) {")
            assertFalse(posts.contains("load(event:"), "PostsViewModel inherits load(event:) from BaseViewModel")
        }
    }

    @Test
    fun `traceInheritance bridges generic superclass suspend returns, collections, Flow, Result, and extensions once`() {
        val source = """
            package com.example.rich

            import androidx.lifecycle.ViewModel
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.emptyFlow

            annotation class SwiftName(val value: String)

            interface ViewState
            interface RefreshableViewState : ViewState
            interface ViewEvent
            interface Loadable {
                suspend fun load()
            }

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent>(initialState: State) : ViewModel(), Loadable {
                val viewState: StateFlow<State> = MutableStateFlow(initialState)
                suspend fun fetch(): State = viewState.value
                suspend fun fetchNullable(event: Event?): State? = null
                suspend fun batch(events: List<Event>): List<State> = emptyList()
                suspend fun watch(): Flow<State> = emptyFlow()
                suspend fun tryLoad(event: Event): Result<State> = Result.success(viewState.value)
                suspend fun transform(mapper: (State) -> Event): State = viewState.value
            }

            @SwiftName("awaitStateUpdate(until:)")
            suspend fun <S : RefreshableViewState> BaseViewModel<S, *>.awaitStateUpdate(
                condition: (S) -> Boolean,
            ) {}

            suspend fun <S : ViewState> BaseViewModel<S, *>.awaitAny(
                condition: (S) -> Boolean,
            ) {}

            data class PostsState(val count: Long = 0L) : RefreshableViewState
            @SwiftEnumRepresentable
            sealed interface PostsEvent : ViewEvent {
                data object Refresh : PostsEvent
            }

            data class PlainState(val ready: Boolean = false) : ViewState
            @SwiftEnumRepresentable
            sealed interface PlainEvent : ViewEvent {
                data object Reset : PlainEvent
            }

            class PostsViewModel : BaseViewModel<PostsState, PostsEvent>(PostsState()) {
                override suspend fun load() {}
            }

            class PlainViewModel : BaseViewModel<PlainState, PlainEvent>(PlainState()) {
                override suspend fun load() {}
            }

            abstract class BaseStore : ViewModel(), Loadable {
                val ready: StateFlow<Boolean> = MutableStateFlow(false)
                suspend fun ping() {}
            }

            suspend fun BaseStore.syncNow(): Boolean = true

            class StoreA : BaseStore() {
                override suspend fun load() {}
            }

            class StoreB : BaseStore() {
                override suspend fun load() {}
            }
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(
                testSettings(traceInheritance = true, baseClasses = listOf("androidx.lifecycle.ViewModel")),
            ).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            val suspendBridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()
            fun section(name: String) = swift.substringAfter("// MARK: - $name\n").substringBefore("// MARK: -")

            val base = section("BaseViewModel")
            assertContains(base, "public func fetch(isolation: isolated (any Actor)? = #isolation) async throws -> State {")
            assertContains(base, "_kssSuccess(_kotlinSwiftCast(_kssRaw))")
            assertContains(base, "public func fetchNullable(event: Event?, isolation: isolated (any Actor)? = #isolation) async throws -> State? {")
            assertContains(base, "_kssSuccess(_kotlinSwiftOptionalCast(_kssRaw))")
            assertContains(base, "public func batch(events: [Event], isolation: isolated (any Actor)? = #isolation) async throws -> [State] {")
            assertContains(base, "public func watch(isolation: isolated (any Actor)? = #isolation) async throws -> KotlinFlow<State> {")
            assertContains(base, "_kssSuccess(KotlinFlow(_kssRaw))")
            assertContains(base, "public func tryLoad(event: Event, isolation: isolated (any Actor)? = #isolation) async throws -> Result<State, any Error> {")
            assertContains(base, "public func transform(mapper: @escaping (State) -> Event, isolation: isolated (any Actor)? = #isolation) async throws -> State {")
            assertContains(base, "mapper: { _kssP0 in _kotlinSwiftToKotlin(mapper(_kotlinSwiftCast(_kssP0))) }")
            assertContains(base, "public func load(isolation: isolated (any Actor)? = #isolation) async throws {")
            assertContains(base, "public func awaitAny(condition: @escaping (State) -> Bool, isolation: isolated (any Actor)? = #isolation) async throws {")
            assertContains(
                base,
                "public extension BaseViewModel where State: RefreshableViewState {\n" +
                    "    func awaitStateUpdate(until condition: @escaping (State) -> Bool, isolation: isolated (any Actor)? = #isolation) async throws {",
            )

            // Neither concrete subclass repeats any superclass member or extension.
            assertFalse(section("PostsViewModel").contains("public func "), "PostsViewModel inherits all methods from BaseViewModel")
            assertFalse(section("PlainViewModel").contains("public func "), "PlainViewModel inherits all methods from BaseViewModel")

            // Non-generic abstract superclass inherits Loadable.load() alongside its own ping() and syncNow() extension.
            val baseStore = section("BaseStore")
            assertContains(baseStore, "public func ping(isolation: isolated (any Actor)? = #isolation) async throws {")
            assertContains(baseStore, "public func load(isolation: isolated (any Actor)? = #isolation) async throws {")
            assertContains(baseStore, "public func syncNow(isolation: isolated (any Actor)? = #isolation) async throws -> Bool {")
            assertFalse(section("StoreA").contains("public func "), "StoreA inherits ping, load, and syncNow from BaseStore")
            assertFalse(section("StoreB").contains("public func "), "StoreB inherits ping, load, and syncNow from BaseStore")

            // Verify Kotlin bridge types for Flow, Result, nullable, lambda, and constrained extension.
            assertContains(suspendBridge, "kssOnSuccess_: (kotlinx.coroutines.flow.Flow<Any?>) -> Unit,")
            assertContains(suspendBridge, "event as com.example.rich.ViewEvent?")
            assertContains(suspendBridge, "events as List<com.example.rich.ViewEvent>")
            assertContains(suspendBridge, "{ _kssP0 -> mapper(_kssP0) as com.example.rich.ViewEvent }")
            assertContains(
                suspendBridge,
                "(kssReceiver_ as com.example.rich.BaseViewModel<com.example.rich.RefreshableViewState, com.example.rich.ViewEvent>).awaitStateUpdate({ _kssP0 -> condition(_kssP0) })",
            )
            assertFalse(suspendBridge.contains("s_PostsViewModel_"))
            assertFalse(suspendBridge.contains("s_PlainViewModel_"))
            assertFalse(suspendBridge.contains("s_StoreA_"))
            assertFalse(suspendBridge.contains("s_StoreB_"))
        }
    }

    @Test
    fun `traceInheritance falls back to concrete subclasses for multi-bound generic superclasses`() {
        val source = """
            package com.example.fallback

            import androidx.lifecycle.ViewModel
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            interface ViewState
            interface Named

            abstract class MultiBoundBase<State>(initialState: State) : ViewModel() where State : ViewState, State : Named {
                val viewState: StateFlow<State> = MutableStateFlow(initialState)
                suspend fun save(state: State) {}
            }

            data class ItemState(val name: String = "") : ViewState, Named

            class ItemViewModel : MultiBoundBase<ItemState>(ItemState())
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(
                testSettings(traceInheritance = true, baseClasses = listOf("androidx.lifecycle.ViewModel")),
            ).run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            fun section(name: String) = swift.substringAfter("// MARK: - $name\n").substringBefore("// MARK: -")

            assertFalse(section("MultiBoundBase").contains("func save("), "multi-bound generic superclass falls back safely")
            assertContains(
                section("ItemViewModel"),
                "public func save(state: ItemState, isolation: isolated (any Actor)? = #isolation) async throws {",
            )
        }
    }

    @Test
    fun `baseClasses resolves wildcard-imported scanned superclasses when simple names collide`() {
        val root = Files.createTempDirectory("kss-observable-wildcard-collision")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()
            srcDir.resolve("BaseA.kt").writeText(
                """
                package com.example.a
                import androidx.lifecycle.ViewModel
                import kotlinx.coroutines.flow.MutableStateFlow
                import kotlinx.coroutines.flow.StateFlow

                abstract class SharedBase : ViewModel() {
                    val ready: StateFlow<Boolean> = MutableStateFlow(true)
                }
                """.trimIndent(),
            )
            srcDir.resolve("BaseB.kt").writeText(
                """
                package com.example.b

                abstract class SharedBase
                """.trimIndent(),
            )
            srcDir.resolve("HomeViewModel.kt").writeText(
                """
                package com.example.c
                import com.example.a.*

                class HomeViewModel : SharedBase()
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings(baseClasses = listOf("androidx.lifecycle.ViewModel")))
                .run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            assertContains(swift, "public final class HomeViewModel")
            assertContains(swift, "public private(set) var ready: Bool")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `traceInheritance rejects sealed and non-public superclasses`() {
        val source = """
            package com.example.bad

            import com.fathy.kotlinswiftsupport.annotations.Observable

            internal open class InternalBase

            @Observable
            class BadChild : InternalBase()
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            val ex = assertFailsWith<ObservableValidationException> {
                SwiftSupportPipeline(testSettings(traceInheritance = true)).run(root, kotlinGeneratedDir = kotlinGenDir)
            }
            assertContains(ex.message.orEmpty(), "traced superclass 'InternalBase' must be public")
        }
    }

    @Test
    fun `type combine generates ObservableObject with Published properties standalone and with traceInheritance`() {
        val source = """
            package com.example.combineobs

            import com.fathy.kotlinswiftsupport.annotations.Observable
            import kotlinx.coroutines.flow.Flow
            import kotlinx.coroutines.flow.MutableSharedFlow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow
            import kotlinx.coroutines.flow.asStateFlow

            interface ViewState
            interface ViewEvent
            interface ViewEffect

            abstract class BaseViewModel<State : ViewState, Event : ViewEvent, Effect : ViewEffect>(
                initialState: State,
            ) : ExternalViewModel() {
                private val _viewState = MutableStateFlow(initialState)
                val viewState: StateFlow<State> = _viewState.asStateFlow()
                private val _effects = MutableSharedFlow<Effect>()
                val effect: Flow<Effect> = _effects
                fun setEvent(event: Event) {}
            }

            data class FeedState(val title: String = "") : ViewState
            @SwiftEnumRepresentable
            sealed interface FeedEvent : ViewEvent {
                data object Load : FeedEvent
            }
            @SwiftEnumRepresentable
            sealed interface FeedEffect : ViewEffect {
                data object Done : FeedEffect
            }

            @Observable
            class FeedViewModel : BaseViewModel<FeedState, FeedEvent, FeedEffect>(FeedState()) {
                val query: MutableStateFlow<String> = MutableStateFlow("")
            }

            @Observable
            class StandaloneStore {
                val count: StateFlow<Long> = MutableStateFlow(0L)
                val draft: MutableStateFlow<String> = MutableStateFlow("")
            }
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(type = "combine", traceInheritance = true))
                .run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()

            assertContains(swift, "import Combine\nimport Foundation")
            assertFalse(swift.contains("import Observation"), "combine mode must not import Observation")
            assertFalse(swift.contains("@Observable"), "combine mode must not emit @Observable macro")

            // Root superclass conforms to ObservableObject with @Published viewState
            assertContains(swift, "@MainActor\npublic class BaseViewModel<State: ViewState, Event, Effect>: ObservableObject {")
            assertContains(swift, "@Published public private(set) var viewState: State")

            // Subclass inherits ObservableObject (does NOT re-conform) and uses @Published for its own MutableStateFlow storage
            assertContains(
                swift,
                "@MainActor\npublic final class FeedViewModel: BaseViewModel<FeedState, FeedEvent, FeedEffect>, _KotlinBridgedObservable {",
            )
            assertContains(swift, "@Published private var _kssQuery: String")

            // Standalone root class conforms to ObservableObject + _KotlinBridgedObservable
            assertContains(swift, "@MainActor\npublic final class StandaloneStore: ObservableObject, _KotlinBridgedObservable {")
            assertContains(swift, "@Published public private(set) var count: Int")
            assertContains(swift, "@Published private var _kssDraft: String")
        }
    }

    @Test
    fun `baseClasses bridges unannotated subclasses alongside annotated classes`() {
        withFixture(BASE_CLASS_FIXTURE) { root, kotlinGenDir ->
            fun generatedClasses(vararg baseClasses: String, exclude: List<String> = emptyList()): Set<String> {
                SwiftSupportPipeline(testSettings(baseClasses = baseClasses.toList(), exclude = exclude))
                    .run(root, kotlinGeneratedDir = kotlinGenDir)
                val swift = root.resolve("generated/KotlinObservables.swift").readText()
                return Regex("public (?:final )?class (\\w+)").findAll(swift).map { it.groupValues[1] }.toSet()
            }

            assertEquals(setOf("AnnotatedStore"), generatedClasses())
            // Through an import, an import alias, and scanned abstract / open classes; unsupported shapes are skipped.
            assertEquals(
                setOf("AnnotatedStore", "Imported", "Aliased", "Home", "OpenScreen", "Details"),
                generatedClasses("androidx.lifecycle.ViewModel"),
            )
            assertEquals(
                setOf("AnnotatedStore", "Home", "OpenScreen", "Details"),
                generatedClasses("com.example.app.BaseViewModel"),
            )
            assertEquals(setOf("AnnotatedStore", "OtherLibrary"), generatedClasses("com.other.ViewModel"))
            // A simple name matches every package.
            assertEquals(
                setOf("AnnotatedStore", "Imported", "Aliased", "Home", "OpenScreen", "Details", "OtherLibrary"),
                generatedClasses("ViewModel"),
            )
            assertEquals(
                setOf("AnnotatedStore", "Home"),
                generatedClasses("BaseViewModel", exclude = listOf("OpenScreen", "com.example.app.Details")),
            )
        }
    }

    @Test
    fun `baseClasses subclasses are hidden, tracked, and converted like annotated classes`() {
        withFixture(BASE_CLASS_FIXTURE) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(baseClasses = listOf("androidx.lifecycle.ViewModel")))
                .run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            val home = swift.substringAfter("// MARK: - Home").substringBefore("// MARK: -")
            assertContains(home, "public private(set) var state: String")
            assertContains(home, "public private(set) var badge: Int32")
            assertContains(root.resolve("KotlinModules.apinotes").readText(), "SwiftName: __Home")
            assertContains(
                root.resolve("generated/KotlinMemberRefinements.swift").readText(),
                "func home() -> Home {\n        Home._fromKotlin(__home())\n    }",
            )
        }
    }

    @Test
    fun `baseClasses combines with traceInheritance and flattens superclasses that cannot be traced`() {
        withFixture(BASE_CLASS_FIXTURE) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(baseClasses = listOf("ViewModel"), traceInheritance = true))
                .run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            assertContains(swift, "public final class Home: BaseViewModel<String>")
            assertContains(swift, "public final class Details: OpenScreen")
        }
        val sealedBase = """
            package com.example.app
            import androidx.lifecycle.ViewModel
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            sealed class Flavor : ViewModel() {
                val taste: StateFlow<String> = MutableStateFlow("")
            }
            class Vanilla : Flavor()
        """.trimIndent()
        withFixture(sealedBase) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(baseClasses = listOf("ViewModel"), traceInheritance = true))
                .run(root, kotlinGeneratedDir = kotlinGenDir)
            val swift = root.resolve("generated/KotlinObservables.swift").readText()
            assertContains(swift, "public final class Vanilla: _KotlinBridgedObservable {")
            assertContains(swift, "public private(set) var taste: String")
        }
    }

    @Test
    fun `rejects invalid observables type setting`() {
        withFixture(FIXTURE) { root, kotlinGenDir ->
            val ex = assertFailsWith<IllegalStateException> {
                SwiftSupportPipeline(testSettings(type = "invalidBackend"))
                    .run(root, kotlinGeneratedDir = kotlinGenDir)
            }
            assertContains(ex.message.orEmpty(), "Unsupported observables.type: 'invalidBackend'")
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
        val BASE_CLASS_FIXTURE = """
            package com.example.app

            import androidx.lifecycle.ViewModel
            import androidx.lifecycle.ViewModel as AndroidViewModel
            import com.fathy.kotlinswiftsupport.annotations.Observable
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.StateFlow

            @Observable
            class AnnotatedStore {
                val count: StateFlow<Int> = MutableStateFlow(0)
            }

            class Imported : ViewModel()
            class Aliased : AndroidViewModel()
            class OtherLibrary : com.other.ViewModel()
            class Unrelated

            abstract class BaseViewModel<State : Any>(initial: State) : ViewModel() {
                val state: StateFlow<State> = MutableStateFlow(initial)
            }
            class Home : BaseViewModel<String>("") {
                val badge: StateFlow<Int> = MutableStateFlow(0)
            }
            open class OpenScreen : BaseViewModel<String>("")
            class Details : OpenScreen()

            internal class Hidden : ViewModel()
            class Generic<T> : ViewModel()
            object Singleton : ViewModel()

            object Screens {
                fun home(): Home = Home()
            }
        """.trimIndent()

        val FIXTURE = """
            package com.example.feed

            import com.fathy.kotlinswiftsupport.annotations.Observable
            import kotlinx.coroutines.flow.MutableSharedFlow
            import kotlinx.coroutines.flow.MutableStateFlow
            import kotlinx.coroutines.flow.SharedFlow
            import kotlinx.coroutines.flow.StateFlow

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
        emitAnnotation: Boolean = true,
        type: String = "swiftObservation",
        traceInheritance: Boolean = false,
        generateSwift: Boolean = true,
        baseClasses: List<String> = emptyList(),
        exclude: List<String> = emptyList(),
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
            override val emitAnnotation: Boolean = emitAnnotation
            override val type: String = type
            override val traceInheritance: Boolean = traceInheritance
            override val baseClasses: List<String> = baseClasses
            override val exclude: List<String> = exclude
        }
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
