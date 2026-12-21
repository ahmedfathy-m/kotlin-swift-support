package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InterfaceDefaultsGeneratorTest {

    @Test
    fun `interfaceDefaults is disabled by default`() {
        withFixture(DELEGATE_FIXTURE) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(enabled = false)).run(root, kotlinGeneratedDir = kotlinGenDir)

            assertFalse(root.resolve("generated/KotlinInterfaceDefaults.swift").exists())
            assertFalse(kotlinGenDir.resolve("KotlinSwiftInterfaceDefaultsBridge.kt").exists())
        }
    }

    @Test
    fun `generates Swift mirror protocol, Kotlin super bridge, API Notes, and boundary refinements`() {
        withFixture(DELEGATE_FIXTURE) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(enabled = true)).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinInterfaceDefaults.swift").readText()
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftInterfaceDefaultsBridge.kt").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()
            val refinements = root.resolve("generated/KotlinMemberRefinements.swift").readText()
            val topLevel = root.resolve("generated/KotlinTopLevel.swift").readText()
            val runtime = root.resolve("generated/KotlinSwiftSupport.swift").readText()

            // API Notes hides the Obj-C protocol as __AnalyticsDelegate.
            assertContains(apiNotes, "Name: SharedAnalyticsDelegate\n    SwiftPrivate: true\n    SwiftName: __AnalyticsDelegate")

            // Swift mirror protocol keeps abstract + default members, with DocC and refined Swift types.
            assertContains(swift, "/// Receives SDK analytics callbacks.")
            assertContains(swift, "public protocol AnalyticsDelegate: AnyObject {")
            assertContains(swift, "    /// Identifier for the host screen.\n    var tag: String { get }")
            assertContains(swift, "    var enabled: Bool { get }")
            assertContains(swift, "    var threshold: Int { get set }")
            assertContains(swift, "    func onEvent(name: String)")
            assertContains(swift, "    func onError(code: Int, message: String) -> String")
            assertContains(swift, "    func format(prefix: String) -> String")

            // Swift extension implements Kotlin default members via the Kotlin super<Name> helper.
            assertContains(swift, "public extension AnalyticsDelegate {")
            assertContains(swift, "    var enabled: Bool {\n        KotlinSwiftInterfaceDefaultsBridge.shared.default_AnalyticsDelegate_get_enabled(kssReceiver: _AnalyticsDelegateBridge.toKotlin(self))\n    }")
            assertContains(swift, "    var threshold: Int {\n        get { Int(KotlinSwiftInterfaceDefaultsBridge.shared.default_AnalyticsDelegate_get_threshold(kssReceiver: _AnalyticsDelegateBridge.toKotlin(self))) }\n        set { KotlinSwiftInterfaceDefaultsBridge.shared.default_AnalyticsDelegate_set_threshold(kssReceiver: _AnalyticsDelegateBridge.toKotlin(self), value: Int64(newValue)) }\n    }")
            assertContains(swift, "    func onError(code: Int, message: String) -> String {\n        KotlinSwiftInterfaceDefaultsBridge.shared.default_AnalyticsDelegate_onError(kssReceiver: _AnalyticsDelegateBridge.toKotlin(self), code: Int64(code), message: message)\n    }")

            // Identity-preserving adapter & proxy.
            assertContains(swift, "internal enum _AnalyticsDelegateBridge {")
            assertContains(swift, "NSMapTable<AnyObject, _AnalyticsDelegateSwiftAdapter>.weakToWeakObjects()")
            assertContains(swift, "internal final class _AnalyticsDelegateSwiftAdapter: NSObject, __AnalyticsDelegate, _SwiftInterfaceAdapter {")
            assertContains(swift, "    func onError(code: Int64, message: String) -> String {\n        swiftObject.onError(code: Int(code), message: message)\n    }")
            assertContains(swift, "internal final class _AnalyticsDelegateKotlinProxy: AnalyticsDelegate, _KotlinInterfaceProxy {")
            assertContains(swift, "public extension __AnalyticsDelegate {\n    func asAnalyticsDelegate() -> any AnalyticsDelegate {\n        _AnalyticsDelegateBridge.fromKotlin(self)\n    }\n}")

            // Kotlin bridge uses `by delegate` + `super<Alias>`.
            assertContains(kotlinBridge, "import com.example.sdk.AnalyticsDelegate as _KssIface0")
            assertContains(kotlinBridge, "object KotlinSwiftInterfaceDefaultsBridge {")
            assertContains(kotlinBridge, ") : _KssIface0 by delegate {")
            assertContains(kotlinBridge, "fun __default_get_enabled(): Boolean = super<_KssIface0>.enabled")
            assertContains(kotlinBridge, "fun __default_set_threshold(value: Long) { super<_KssIface0>.threshold = value }")
            assertContains(kotlinBridge, "super<_KssIface0>.onError(code, message)")

            // Boundary refinements on classes and top-level functions convert to/from `any AnalyticsDelegate`.
            assertContains(refinements, "var delegate: (any AnalyticsDelegate)?")
            assertContains(refinements, "_AnalyticsDelegateBridge.fromKotlin")
            assertContains(refinements, "_AnalyticsDelegateBridge.toKotlin")
            assertContains(topLevel, "public func makeDefaultDelegate() -> any AnalyticsDelegate {")

            // Runtime cast helpers know how to bridge `any AnalyticsDelegate` (e.g. for Flows / generics).
            assertContains(runtime, "if T.self == (any AnalyticsDelegate).self, let raw = value as? any __AnalyticsDelegate {")
            assertContains(runtime, "if let bridgedInterface = value as? any AnalyticsDelegate {")
        }
    }

    @Test
    fun `supports superinterface inheritance, overrides, ARC do-prefix, SwiftName, and stale cleanup`() {
        val source = """
            package com.example.sdk

            annotation class SwiftName(val value: String)

            interface PureAbstract {
                fun id(): Long
            }

            interface BaseLogger : PureAbstract {
                fun log(message: String) {}
                fun initSession(): String = "default-session"
            }

            @SwiftName("RichLogger")
            interface DetailedLogger : BaseLogger {
                override fun log(message: String) {
                    // overridden default
                }
                fun tag(): String
            }
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(enabled = true)).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinInterfaceDefaults.swift").readText()
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftInterfaceDefaultsBridge.kt").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()

            // PureAbstract has no defaults -> not mirrored; its `id()` is flattened onto BaseLogger.
            assertFalse(swift.contains("public protocol PureAbstract"))
            assertContains(swift, "public protocol BaseLogger: AnyObject {")
            assertContains(swift, "    func id() -> Int")
            // ARC `do*` prefix stripped on Swift protocol, kept as `doInitSession` on Obj-C adapter.
            assertContains(swift, "    func initSession() -> String")
            assertContains(swift, "    func doInitSession() -> String {\n        swiftObject.initSession()\n    }")

            // DetailedLogger inherits mirrored BaseLogger and honors @SwiftName("RichLogger").
            assertContains(apiNotes, "Name: SharedDetailedLogger\n    SwiftPrivate: true\n    SwiftName: __RichLogger")
            assertContains(swift, "public protocol RichLogger: BaseLogger {\n    func tag() -> String\n}")
            assertContains(swift, "public extension RichLogger {\n    func log(message: String) {")
            assertContains(kotlinBridge, "super<_KssIface1>.log(message)")

            // Turning the feature off cleans up both generated files.
            SwiftSupportPipeline(testSettings(enabled = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertFalse(root.resolve("generated/KotlinInterfaceDefaults.swift").exists())
            assertFalse(kotlinGenDir.resolve("KotlinSwiftInterfaceDefaultsBridge.kt").exists())
        }
    }

    @Test
    fun `skips excluded and unsupported interfaces cleanly`() {
        val source = """
            package com.example.sdk

            import kotlinx.coroutines.flow.Flow

            interface NoDefaults {
                fun run()
            }

            sealed interface SealedWithDefault {
                fun ok(): Boolean = true
                data object A : SealedWithDefault
            }

            interface GenericWithDefault<T> {
                fun value(): T
                fun label(): String = "generic"
            }

            interface ExternalSuper : AutoCloseable {
                fun label(): String = "ext"
            }

            interface SuspendMember {
                suspend fun fetch(): String
                fun label(): String = "suspend"
            }

            interface FlowMember {
                val updates: Flow<String>
                fun label(): String = "flow"
            }

            interface ExcludedDelegate {
                fun label(): String = "excluded"
            }

            interface SupportedDelegate {
                fun required(): String
                fun optional(): String = required()
            }
        """.trimIndent()

        withFixture(source) { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(enabled = true, exclude = listOf("ExcludedDelegate")))
                .run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinInterfaceDefaults.swift").readText()
            assertContains(swift, "public protocol SupportedDelegate: AnyObject {")
            for (skipped in listOf("NoDefaults", "SealedWithDefault", "GenericWithDefault", "ExternalSuper", "SuspendMember", "FlowMember", "ExcludedDelegate")) {
                assertFalse(swift.contains("public protocol $skipped"), "$skipped must not be mirrored")
            }
        }
    }

    private fun withFixture(source: String, block: (Path, Path) -> Unit) {
        val root = Files.createTempDirectory("kss-interface-defaults-test")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()
            srcDir.resolve("Delegates.kt").writeText(source)
            block(root, kotlinGenDir)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        enabled: Boolean,
        exclude: List<String> = emptyList(),
    ): Settings = object : Settings {
        override val sourceModules: List<String> = listOf(".")
        override val outputDir: String = "generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "KotlinModules.apinotes"
        override val objcPrefix: String = "Shared"
        override val platformBitSize: Int = 64
        override val generateSwift: Boolean = true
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
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {
            override val enabled: Boolean = enabled
            override val exclude: List<String> = exclude
        }
    }

    private companion object {
        val DELEGATE_FIXTURE = """
            package com.example.sdk

            /** Receives SDK analytics callbacks. */
            interface AnalyticsDelegate {
                /** Identifier for the host screen. */
                val tag: String
                val enabled: Boolean get() = true
                var threshold: Long
                    get() = 10L
                    set(value) {}

                fun onEvent(name: String)

                fun onError(code: Long, message: String): String {
                    return "[${'$'}tag] Error ${'$'}code: ${'$'}message"
                }

                fun format(prefix: String): String = "${'$'}prefix:${'$'}tag:${'$'}{onError(0L, "ok")}"
            }

            class AnalyticsHub {
                var delegate: AnalyticsDelegate? = null
                fun dispatch(delegate: AnalyticsDelegate): String = delegate.format("HUB")
            }

            class ConsoleDelegate : AnalyticsDelegate {
                override val tag: String = "Console"
                override fun onEvent(name: String) {}
            }

            fun makeDefaultDelegate(): AnalyticsDelegate = ConsoleDelegate()
        """.trimIndent()
    }
}
