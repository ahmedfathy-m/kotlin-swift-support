package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ValueClassGeneratorTest {

    @Test
    fun `generates RawRepresentable Swift structs and Kotlin bridge with body members, defaults, copy, collections, Identifiable, and Sendable`() {
        val root = Files.createTempDirectory("kss-value-classes")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen")

            srcDir.resolve("ValueModels.kt").writeText(
                """
                package com.example.tickets

                import kotlin.jvm.JvmInline
                import kotlin.uuid.Uuid

                annotation class Identifiable
                annotation class Immutable
                annotation class SwiftName(val name: String)

                @JvmInline
                value class EventID(val value: Long)

                @JvmInline
                value class VenueID(val value: Long)

                @JvmInline
                value class SeatCode(val code: String) {
                    val section: String
                        get() = code.substringBefore("-")

                    fun isFrontRow(): Boolean = code.endsWith("-1")
                }

                @JvmInline
                value class MoneyEGP(val amount: Long) {
                    val formatted: String
                        get() = "EGP ${'$'}amount"

                    fun adding(other: MoneyEGP): MoneyEGP = MoneyEGP(amount + other.amount)
                }

                @JvmInline
                value class TokenID(val raw: Uuid)

                @SwiftName("MatchTag")
                @JvmInline
                value class RawTag(val label: String)

                @SwiftEnumRepresentable
                sealed interface LoadingState<out T> {
                    data object Idle : LoadingState<Nothing>
                    data class Loaded<T>(val value: T) : LoadingState<T>
                }

                @Immutable
                @Identifiable
                data class TicketReservation(
                    val id: EventID,
                    val venueID: VenueID = VenueID(10L),
                    val seat: SeatCode,
                    val total: MoneyEGP,
                    val discount: MoneyEGP? = null,
                    val extraSeats: List<SeatCode> = emptyList(),
                    val tags: Set<RawTag> = emptySet(),
                    val priceBySeat: Map<SeatCode, MoneyEGP> = emptyMap(),
                    val token: TokenID,
                    val lastSeat: LoadingState<SeatCode> = LoadingState.Idle,
                )

                @SwiftEnumRepresentable
                sealed interface TicketAction {
                    data class SelectSeat(val seat: SeatCode, val price: MoneyEGP?) : TicketAction
                }
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings()).run(root, kotlinGenDir)

            val valueClassesSwift = root.resolve("generated/KotlinValueClasses.swift").readText()
            assertContains(valueClassesSwift, "public struct EventID: RawRepresentable, Hashable, Sendable, CustomStringConvertible {")
            assertContains(valueClassesSwift, "public let rawValue: Int")
            assertContains(valueClassesSwift, "public var value: Int { rawValue }")
            assertContains(valueClassesSwift, "public struct VenueID: RawRepresentable, Hashable, Sendable, CustomStringConvertible {")
            assertContains(valueClassesSwift, "public struct SeatCode: RawRepresentable, Hashable, Sendable, CustomStringConvertible {")
            assertContains(valueClassesSwift, "public let rawValue: String")
            assertContains(valueClassesSwift, "public var code: String { rawValue }")
            assertContains(valueClassesSwift, "public var description: String { rawValue }")
            assertContains(valueClassesSwift, "public var section: String {")
            assertContains(valueClassesSwift, "KotlinSwiftValueClassBridge.shared.vcSeatCode_section(vcReceiver_: rawValue)")
            assertContains(valueClassesSwift, "public func isFrontRow() -> Bool {")
            assertContains(valueClassesSwift, "KotlinSwiftValueClassBridge.shared.vcSeatCode_isFrontRow(vcReceiver_: rawValue)")
            assertContains(valueClassesSwift, "public func adding(other: MoneyEGP) -> MoneyEGP {")
            assertContains(valueClassesSwift, "MoneyEGP(rawValue: Int(KotlinSwiftValueClassBridge.shared.vcMoneyEGP_adding(vcReceiver_: Int64(rawValue), other: Int64(other.rawValue))))")
            // Foundation-backed value class
            assertContains(valueClassesSwift, "public struct TokenID: RawRepresentable, Hashable, Sendable, CustomStringConvertible {")
            assertContains(valueClassesSwift, "public let rawValue: UUID")
            // @SwiftName on value class
            assertContains(valueClassesSwift, "public struct MatchTag: RawRepresentable, Hashable, Sendable, CustomStringConvertible {")

            // Kotlin bridge file
            val kotlinBridge = kotlinGenDir.resolve("KotlinSwiftValueClassBridge.kt").readText()
            assertContains(kotlinBridge, "object KotlinSwiftValueClassBridge")
            assertContains(kotlinBridge, "fun unboxEventID(boxed: Any?): Long? = when (boxed) {")
            assertContains(kotlinBridge, "is com.example.tickets.SeatCode -> boxed.code")
            assertContains(kotlinBridge, "is String -> boxed")
            assertContains(kotlinBridge, "fun unboxEventIDNonNull(boxed: Any): Long = when (boxed) {")
            assertContains(kotlinBridge, "fun boxEventID(raw: Long): Any")
            assertContains(kotlinBridge, "fun vcSeatCode_section(vcReceiver_: String): String")
            assertContains(kotlinBridge, "fun vcSeatCode_isFrontRow(vcReceiver_: String): Boolean")
            assertContains(kotlinBridge, "fun vcMoneyEGP_adding(vcReceiver_: Long, other: com.example.tickets.MoneyEGP): com.example.tickets.MoneyEGP")

            // Foundation bridge generated because TokenID uses Uuid
            assertTrue(kotlinGenDir.resolve("KotlinSwiftFoundationBridge.kt").exists())

            // Refined members on TicketReservation + sealed TicketAction
            val sealedSwift = root.resolve("generated/SealedEnums.swift").readText()
            assertContains(sealedSwift, "var id: EventID {")
            assertContains(sealedSwift, "EventID(rawValue: Int(__id))")
            assertContains(sealedSwift, "var seat: SeatCode {")
            assertContains(sealedSwift, "SeatCode(rawValue: KotlinSwiftValueClassBridge.shared.unboxSeatCodeNonNull(boxed: __seat))")
            assertContains(sealedSwift, "var discount: MoneyEGP? {")
            assertContains(sealedSwift, "KotlinSwiftValueClassBridge.shared.unboxMoneyEGP(boxed: __discount).map { Int(\$0.int64Value) }.map(MoneyEGP.init(rawValue:))")
            assertContains(sealedSwift, "var extraSeats: [SeatCode] {")
            assertContains(sealedSwift, "__extraSeats.map { SeatCode(rawValue: KotlinSwiftValueClassBridge.shared.unboxSeatCodeNonNull(boxed: \$0)) }")
            assertContains(sealedSwift, "var tags: Set<MatchTag> {")
            assertContains(sealedSwift, "var priceBySeat: [SeatCode: MoneyEGP] {")
            assertContains(sealedSwift, "case selectSeat(seat: SeatCode, price: MoneyEGP?)")

            // Defaults & copy
            val defaultsSwift = root.resolve("generated/KotlinDefaultsAndCopy.swift").readText()
            assertContains(defaultsSwift, "venueID: VenueID = VenueID(rawValue: 10)")
            assertContains(defaultsSwift, "discount: MoneyEGP? = nil")
            assertContains(defaultsSwift, "func copy(")
            assertContains(defaultsSwift, "id: EventID? = nil")
            assertContains(defaultsSwift, "discount: MoneyEGP?? = .none")
            assertContains(defaultsSwift, "id: Int64(_id.rawValue)")
            assertContains(defaultsSwift, "seat: _seat.rawValue")
            assertContains(defaultsSwift, "discount: _discount.map { KotlinSwiftValueClassBridge.shared.boxMoneyEGP(raw: Int64(\$0.rawValue)) }")
            assertContains(defaultsSwift, "extraSeats: _extraSeats.map { KotlinSwiftValueClassBridge.shared.boxSeatCode(raw: \$0.rawValue) }")
            assertContains(defaultsSwift, "KotlinSwiftValueClassBridge.shared.boxRawTag(raw: \$0.rawValue) as! AnyHashable")

            // Identifiable conformance uses EventID as ID
            val identifiableSwift = root.resolve("generated/IdentifiableConformances.swift").readText()
            assertContains(identifiableSwift, "extension TicketReservation: Identifiable {")
            assertContains(identifiableSwift, "public typealias ID = EventID")

            // Sendable conformance emitted for TicketReservation but NOT duplicated for value classes
            val sendableSwift = root.resolve("generated/SendableConformances.swift").readText()
            assertContains(sendableSwift, "extension TicketReservation: @unchecked Sendable {}")
            assertFalse(sendableSwift.contains("extension EventID:"))
            assertFalse(sendableSwift.contains("extension SeatCode:"))
            assertFalse(sendableSwift.contains("extension MatchTag:"))

            // Runtime cast helpers handle value classes inside generics (`LoadingState<SeatCode>`)
            val runtimeSwift = root.resolve("generated/KotlinSwiftSupport.swift").readText()
            assertContains(runtimeSwift, "if T.self == SeatCode.self, let unboxed = KotlinSwiftValueClassBridge.shared.unboxSeatCode(boxed: value) {")
            assertContains(runtimeSwift, "return SeatCode(rawValue: unboxed) as! T")
            assertContains(runtimeSwift, "if let v = value as? SeatCode { return KotlinSwiftValueClassBridge.shared.boxSeatCode(raw: v.rawValue) as AnyObject }")

            // Value classes are NOT emitted as Obj-C rename entries in API Notes
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()
            assertFalse(apiNotes.contains("IosAppRawTag"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `deletes stale KotlinSwiftValueClassBridge when no value classes exist or feature is disabled`() {
        val root = Files.createTempDirectory("kss-value-classes-cleanup")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()
            val bridgePath = kotlinGenDir.resolve("KotlinSwiftValueClassBridge.kt")

            srcDir.resolve("Ids.kt").writeText(
                """
                package com.example
                @JvmInline
                value class UserID(val value: Long)
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings(valueClassesEnabled = true)).run(root, kotlinGenDir)
            assertTrue(bridgePath.exists())
            assertTrue(root.resolve("generated/KotlinValueClasses.swift").exists())

            SwiftSupportPipeline(testSettings(valueClassesEnabled = false)).run(root, kotlinGenDir)
            assertFalse(bridgePath.exists())
            assertFalse(root.resolve("generated/KotlinValueClasses.swift").exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `skips generic, private, internal, and nullable-wrapped value classes and honors exclude`() {
        val root = Files.createTempDirectory("kss-value-classes-filters")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen")

            srcDir.resolve("Mixed.kt").writeText(
                """
                package com.example

                @JvmInline value class KeptID(val value: Long)
                @JvmInline value class ExcludedID(val value: Long)
                @JvmInline value class GenericBox<T>(val value: T)
                @JvmInline value class NullableCode(val value: String?)
                @JvmInline internal value class InternalID(val value: Long)
                @JvmInline private value class PrivateID(val value: Long)
                """.trimIndent(),
            )

            SwiftSupportPipeline(
                testSettings(valueClassesExclude = listOf("ExcludedID")),
            ).run(root, kotlinGenDir)

            val swift = root.resolve("generated/KotlinValueClasses.swift").readText()
            assertContains(swift, "public struct KeptID:")
            assertFalse(swift.contains("ExcludedID"))
            assertFalse(swift.contains("GenericBox"))
            assertFalse(swift.contains("NullableCode"))
            assertFalse(swift.contains("InternalID"))
            assertFalse(swift.contains("PrivateID"))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(
        valueClassesEnabled: Boolean = true,
        valueClassesExclude: List<String> = emptyList(),
    ): Settings = object : Settings {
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
            override val enabled: Boolean = false
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {}
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {}
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {}
        override val cleanNaming: CleanNamingSettings = object : CleanNamingSettings {}
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {
            override val enabled: Boolean = valueClassesEnabled
            override val exclude: List<String> = valueClassesExclude
        }
        override val kdoc: KDocSettings = object : KDocSettings {}
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {}
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {}
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
