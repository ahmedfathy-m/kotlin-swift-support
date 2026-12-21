package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KotlinEnumGeneratorTest {

    @Test
    fun `bridges Kotlin enum classes to native Swift enums with properties methods and API notes`() {
        val root = Files.createTempDirectory("kotlin-enum-bridge-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val modelsSrc = root.resolve("models/src").createDirectories()

            modelsSrc.resolve("TicketStatus.kt").writeText(
                """
                package com.example.models

                annotation class Identifiable

                @Identifiable
                enum class TicketStatus(
                    val id: Long,
                    val label: String,
                    private val secret: String = "",
                ) {
                    PENDING(1L, "Pending"),
                    IN_PROGRESS(2L, "In Progress") {
                        override fun badge(prefix: String): String = "${'$'}prefix: active"
                    },
                    HTTP_ERROR(3L, "Error"),
                    DEFAULT(4L, "Default");

                    val isTerminal: Boolean get() = this == HTTP_ERROR
                    var retryCount: Long = 0L

                    open fun badge(prefix: String): String = "${'$'}prefix: ${'$'}label"

                    companion object {
                        val defaultStatus: TicketStatus = PENDING
                    }
                }

                internal enum class InternalOnly { A, B }
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../models"), hideKotlinTypes = true),
            ).run(iosModule)

            val swift = iosModule.resolve("src/Generated/KotlinEnums.swift").readText()
            val runtime = iosModule.resolve("src/Generated/KotlinSwiftSupport.swift").readText()
            val apiNotes = root.resolve("build/kotlin-swift-support/KotlinModules.apinotes").readText()
            val identifiable = iosModule.resolve("src/Generated/IdentifiableConformances.swift").readText()

            assertTrue(swift.contains("public enum TicketStatus: KotlinBridgedEnum, CaseIterable, Hashable, Sendable {"), swift)
            assertTrue(swift.contains("    case pending"), swift)
            assertTrue(swift.contains("    case inProgress"), swift)
            assertTrue(swift.contains("    case httpError"), swift)
            assertTrue(swift.contains("    case `default`"), swift)
            assertTrue(swift.contains("public var kotlinValue: __TicketStatus {"), swift)
            assertTrue(swift.contains("public static func _fromKotlin(_ value: __TicketStatus) -> TicketStatus {"), swift)
            assertTrue(swift.contains("public var id: Int {\n        Int(kotlinValue.id)\n    }"), swift)
            assertTrue(swift.contains("public var label: String {\n        kotlinValue.label\n    }"), swift)
            assertTrue(swift.contains("public var isTerminal: Bool {\n        kotlinValue.isTerminal\n    }"), swift)
            assertTrue(swift.contains("public var retryCount: Int {\n        get { Int(kotlinValue.retryCount) }\n        nonmutating set { kotlinValue.retryCount = Int64(newValue) }\n    }"), swift)
            assertTrue(swift.contains("public func badge(prefix: String) -> String {\n        kotlinValue.badge(prefix: prefix)\n    }"), swift)
            assertFalse(swift.contains("secret"), swift)
            assertFalse(swift.contains("defaultStatus"), swift)
            assertFalse(swift.contains("InternalOnly"), swift)

            assertTrue(apiNotes.contains("- Name: IosAppTicketStatus"), apiNotes)
            assertTrue(apiNotes.contains("SwiftName: __TicketStatus"), apiNotes)
            assertTrue(apiNotes.contains("SwiftPrivate: true"), apiNotes)

            assertTrue(runtime.contains("public protocol KotlinBridgedEnum {"), runtime)
            assertTrue(identifiable.contains("extension TicketStatus: Identifiable {\n    public typealias ID = Int\n}"), identifiable)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `refines classes sealed enums and flows referencing hidden Kotlin enums`() {
        val root = Files.createTempDirectory("kotlin-enum-integration-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val sharedSrc = root.resolve("shared/src").createDirectories()
            val kotlinGen = root.resolve("kotlin-gen").createDirectories()

            sharedSrc.resolve("Orders.kt").writeText(
                """
                package com.example

                import kotlinx.coroutines.flow.Flow
                import kotlinx.coroutines.flow.StateFlow

                enum class OrderStatus { OPEN, PAID, CANCELLED }

                @SwiftEnumRepresentable
                sealed interface OrderEvent {
                    data class FilterChanged(val status: OrderStatus?) : OrderEvent
                }

                data class OrderSummary(
                    val status: OrderStatus,
                    val history: List<OrderStatus>,
                    val counts: Map<OrderStatus, Long>,
                )

                class OrderRepository(
                    val currentStatus: StateFlow<OrderStatus>,
                ) {
                    fun observeByStatus(status: OrderStatus): Flow<List<OrderStatus>> = error("stub")
                    fun filter(status: OrderStatus?): OrderStatus = status ?: OrderStatus.OPEN
                }
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../shared"), flowsEnabled = true),
            ).run(iosModule, kotlinGeneratedDir = kotlinGen)

            val sealed = iosModule.resolve("src/Generated/SealedEnums.swift").readText()
            val flows = iosModule.resolve("src/Generated/KotlinFlows.swift").readText()
            val runtime = iosModule.resolve("src/Generated/KotlinSwiftSupport.swift").readText()

            // Sealed enum associated value + bidirectional conversion
            assertTrue(sealed.contains("case filterChanged(status: OrderStatus?)"), sealed)
            assertTrue(sealed.contains("status: status?.kotlinValue"), sealed)
            assertTrue(sealed.contains("status: item.status.map(OrderStatus._fromKotlin)"), sealed)

            // Refined class properties (direct, List, Map)
            assertTrue(sealed.contains("var status: OrderStatus {\n        OrderStatus._fromKotlin(__status)\n    }"), sealed)
            assertTrue(sealed.contains("var history: [OrderStatus] {\n        __history.map { OrderStatus._fromKotlin(\$0) }\n    }"), sealed)
            assertTrue(
                sealed.contains(
                    "var counts: [OrderStatus: Int] {\n        Dictionary(uniqueKeysWithValues: __counts.map { (OrderStatus._fromKotlin(\$0.key), Int(\$0.value.int64Value)) })\n    }",
                ),
                sealed,
            )

            // Refined class method
            assertTrue(
                sealed.contains(
                    "func filter(status: OrderStatus?) -> OrderStatus {\n        OrderStatus._fromKotlin(__filter(status: status?.kotlinValue))\n    }",
                ),
                sealed,
            )

            // Flows returning and accepting hidden Kotlin enum
            assertTrue(flows.contains("var currentStatus: KotlinStateFlow<OrderStatus> {"), flows)
            assertTrue(flows.contains("func observeByStatus(status: OrderStatus) -> KotlinFlow<[OrderStatus]> {"), flows)
            assertTrue(flows.contains("__observeByStatus(status: status.kotlinValue)"), flows)

            // Runtime cast helpers support KotlinBridgedEnum
            assertTrue(runtime.contains("if let enumType = T.self as? any KotlinBridgedEnum.Type {"), runtime)
            assertTrue(runtime.contains("if let bridgedEnum = value as? any KotlinBridgedEnum {"), runtime)
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `supports opt-out non-hiding mode and empty enum classes`() {
        val root = Files.createTempDirectory("kotlin-enum-legacy-test")
        try {
            val iosModule = root.resolve("iosApp").createDirectories()
            val sharedSrc = root.resolve("shared/src").createDirectories()

            sharedSrc.resolve("Simple.kt").writeText(
                """
                package com.example
                enum class Color { RED, GREEN }
                enum class EmptyEnum {}
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(sourceModules = listOf("../shared"), hideKotlinTypes = false),
            ).run(iosModule)

            val swift = iosModule.resolve("src/Generated/KotlinEnums.swift").readText()
            assertTrue(swift.contains("public enum ColorEnum: KotlinBridgedEnum, CaseIterable, Hashable, Sendable {"), swift)
            assertTrue(swift.contains("public extension Color {\n    var `enum`: ColorEnum {\n        ColorEnum._fromKotlin(self)\n    }\n}"), swift)
            assertTrue(swift.contains("public enum EmptyEnumEnum: KotlinBridgedEnum, Hashable, Sendable {"), swift)
            assertFalse(root.resolve("build/kotlin-swift-support/KotlinModules.apinotes").exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        sourceModules: List<String>,
        hideKotlinTypes: Boolean = true,
        flowsEnabled: Boolean = false,
        platformBitSize: Int = 64,
    ): Settings = object : Settings {
        override val sourceModules: List<String> = sourceModules
        override val outputDir: String = "src/Generated"
        override val kotlinFrameworkName: String = "KotlinModules"
        override val apiNotesPath: String = "../build/kotlin-swift-support/KotlinModules.apinotes"
        override val objcPrefix: String = ""
        override val platformBitSize: Int = platformBitSize
        override val generateSwift: Boolean = true
        override val sealedEnums: SealedEnumsSettings = object : SealedEnumsSettings {
            override val enabled: Boolean = true
            override val exclude: List<String> = emptyList()
        }
        override val enums: EnumsSettings = object : EnumsSettings {
            override val enabled: Boolean = true
            override val hideKotlinTypes: Boolean = hideKotlinTypes
            override val enumSuffix: String = ""
            override val exclude: List<String> = emptyList()
        }
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = flowsEnabled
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
