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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CombineGeneratorTest {

    @Test
    fun `combine bridge is disabled by default`() {
        withFixture { root ->
            SwiftSupportPipeline(testSettings()).run(root)
            assertTrue(root.resolve("generated/KotlinFlows.swift").exists())
            assertFalse(root.resolve("generated/KotlinCombine.swift").exists())
            assertFalse(root.resolve("generated/KotlinFlows.swift").readText().contains("Combine"))
        }
    }

    @Test
    fun `enabled combine bridge emits demand-driven asPublisher and is cleaned when disabled again`() {
        withFixture { root ->
            SwiftSupportPipeline(testSettings(combine = true)).run(root)
            val swift = root.resolve("generated/KotlinCombine.swift").readText()

            assertContains(swift, "#if canImport(Combine)\nimport Combine")
            assertContains(swift, "public struct KotlinFlowPublisher<Element>: Publisher {")
            assertContains(swift, "public typealias Failure = Never")
            assertContains(swift, "public extension KotlinFlow {")
            assertContains(swift, "func asPublisher() -> AnyPublisher<Element, Never> {")
            // Lazy start + one Kotlin element per unit of demand + cancellation propagation.
            assertContains(swift, "kotlinSubscription = KotlinSwiftFlowSubscription(flow: flow)")
            assertContains(swift, "guard subscriber != nil, !inFlight, demand > .none, let kotlin = kotlinSubscription else {")
            assertContains(swift, "kotlin?.cancel()")
            assertContains(swift, "subscriber?.receive(completion: .finished)")
            val deliverBody = swift.substringAfter("private func deliver(")
            val receiveIdx = deliverBody.indexOf("let more = subscriber.receive(element)")
            val clearInFlightIdx = deliverBody.indexOf("inFlight = false")
            assertTrue(receiveIdx in 0 until clearInFlightIdx, "inFlight must stay true across subscriber.receive(element) to serialize deliveries")

            SwiftSupportPipeline(testSettings()).run(root)
            assertFalse(root.resolve("generated/KotlinCombine.swift").exists())
        }
    }

    @Test
    fun `combine requires flows`() {
        withFixture { root ->
            val error = assertFailsWith<IllegalStateException> {
                SwiftSupportPipeline(testSettings(combine = true, flows = false)).run(root)
            }
            assertContains(error.message!!, "combine requires flows.enabled")
        }
    }

    private fun withFixture(block: (root: Path) -> Unit) {
        val root = Files.createTempDirectory("kss-combine")
        try {
            root.resolve("src").createDirectories().resolve("Counter.kt").writeText(
                """
                package com.example.counter

                import kotlinx.coroutines.flow.MutableStateFlow
                import kotlinx.coroutines.flow.StateFlow

                class Counter {
                    val count: StateFlow<Int> = MutableStateFlow(0)
                }
                """.trimIndent(),
            )
            block(root)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(combine: Boolean = false, flows: Boolean = true): Settings = object : Settings {
        override val sourceModules: List<String> = listOf(".")
        override val outputDir: String = "generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "KotlinModules.apinotes"
        override val objcPrefix: String = "IosApp"
        override val platformBitSize: Int = 64
        override val generateSwift: Boolean = true
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {}
        override val enums: EnumsSettings = object : EnumsSettings {}
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = flows
        }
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
        override val combine: CombineSettings = object : CombineSettings {
            override val enabled: Boolean = combine
        }
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
