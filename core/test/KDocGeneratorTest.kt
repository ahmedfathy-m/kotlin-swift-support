package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFalse

class KDocGeneratorTest {

    @Test
    fun `preserves KDoc as Swift DocC across sealed enums, enums, value classes, refined members, init, copy, flows, and top-level`() {
        val root = Files.createTempDirectory("kss-kdoc")
        try {
            val srcDir = root.resolve("src").createDirectories()

            srcDir.resolve("Ticketing.kt").writeText(
                """
                package com.example.tickets

                import kotlin.jvm.JvmInline
                import kotlinx.coroutines.flow.Flow
                import kotlinx.coroutines.flow.StateFlow

                /**
                 * Unique identifier for a stadium event.
                 *
                 * See [VenueID] for the hosting stadium.
                 */
                @JvmInline
                value class EventID(
                    /** Raw numeric identifier from the backend. */
                    val value: Long,
                )

                /**
                 * Amount in Egyptian Pounds (EGP).
                 *
                 * @property amount Whole EGP amount.
                 */
                @JvmInline
                value class MoneyEGP(val amount: Long) {
                    /** Human-readable label such as `EGP 450`. */
                    val formatted: String
                        get() = "EGP ${'$'}amount"

                    /**
                     * Adds [other] to this amount.
                     *
                     * @param other Amount to add.
                     * @return Combined [MoneyEGP] total.
                     * @throws IllegalArgumentException if overflow occurs.
                     * @see EventID
                     */
                    fun adding(other: MoneyEGP): MoneyEGP = MoneyEGP(amount + other.amount)
                }

                /** Ticket lifecycle status. */
                enum class TicketStatus(
                    /** Numeric backend code. */
                    val code: Long,
                ) {
                    /** Reserved but not yet paid. */
                    PENDING(1L),

                    /** Paid and ready for gate entry. */
                    CONFIRMED(2L);

                    /**
                     * Checks whether entry is allowed at [gate].
                     *
                     * @param gate Stadium gate number.
                     * @return `true` when the ticket can scan in.
                     */
                    fun canEnter(gate: Long = 1L): Boolean = this == CONFIRMED
                }

                /** Represents an asynchronous load lifecycle. */
                @SwiftEnumRepresentable
                sealed interface LoadResult<out T> {
                    /** Not yet started. */
                    data object Idle : LoadResult<Nothing>

                    /** Loaded with [value]. */
                    data class Ready<T>(val value: T) : LoadResult<T>
                }

                /**
                 * A fan's ticket order.
                 *
                 * Details at [Tazkarti](https://tazkarti.com) and example:
                 * ```kotlin
                 * val order = Order(id = EventID(1L))
                 * ```
                 *
                 * @property id Event identifier.
                 */
                data class Order(
                    val id: EventID = EventID(1L),
                    /** Current order status. */
                    val status: TicketStatus = TicketStatus.PENDING,
                ) {
                    /**
                     * Computes the payable total after applying [discount].
                     *
                     * @param discount Optional coupon discount.
                     * @param includeFee Whether to add the service fee.
                     * @return Final payable [MoneyEGP].
                     */
                    fun computeTotal(discount: MoneyEGP? = null, includeFee: Boolean = true): MoneyEGP =
                        MoneyEGP(100L)
                }

                abstract class BaseStream<S> {
                    /** Emits the latest UI state snapshot. */
                    abstract val state: StateFlow<S>
                }

                class OrderStream : BaseStream<Order>() {
                    override val state: StateFlow<Order> get() = error("stub")

                    /** Streams one-shot status updates for [id]. */
                    fun watch(id: EventID): Flow<TicketStatus> = error("stub")
                }

                /** Default currency code used across checkout. */
                val defaultCurrency: String = "EGP"

                /**
                 * Boots shared ticket configuration for [eventID].
                 *
                 * @param eventID Target event identifier.
                 * @return Display banner text.
                 */
                fun formatEventHeader(eventID: EventID): String = "Event #${'$'}{eventID.value}"
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings(kdocEnabled = true)).run(root)

            // 1. Value classes
            val valueClasses = root.resolve("generated/KotlinValueClasses.swift").readText()
            assertContains(
                valueClasses,
                """
                |/// Unique identifier for a stadium event.
                |///
                |/// See `VenueID` for the hosting stadium.
                |public struct EventID:
                """.trimMargin(),
            )
            assertContains(
                valueClasses,
                """
                |    /// Raw numeric identifier from the backend.
                |    public var value: Int { rawValue }
                """.trimMargin(),
            )
            assertContains(
                valueClasses,
                """
                |    /// Whole EGP amount.
                |    public var amount: Int { rawValue }
                """.trimMargin(),
            )
            assertContains(
                valueClasses,
                """
                |    /// Human-readable label such as `EGP 450`.
                |    public var formatted: String {
                """.trimMargin(),
            )
            assertContains(
                valueClasses,
                """
                |    /// Adds `other` to this amount.
                |    ///
                |    /// - Parameter other: Amount to add.
                |    /// - Returns: Combined `MoneyEGP` total.
                |    /// - Throws: `IllegalArgumentException` — if overflow occurs.
                |    /// - SeeAlso: `EventID`
                |    public func adding(other: MoneyEGP) -> MoneyEGP {
                """.trimMargin(),
            )

            // 2. Kotlin enums
            val enums = root.resolve("generated/KotlinEnums.swift").readText()
            assertContains(
                enums,
                """
                |/// Ticket lifecycle status.
                |public enum TicketStatus:
                """.trimMargin(),
            )
            assertContains(
                enums,
                """
                |    /// Reserved but not yet paid.
                |    case pending
                |    /// Paid and ready for gate entry.
                |    case confirmed
                """.trimMargin(),
            )
            assertContains(
                enums,
                """
                |    /// Numeric backend code.
                |    public var code: Int {
                """.trimMargin(),
            )
            assertContains(
                enums,
                """
                |    /// Checks whether entry is allowed at `gate`.
                |    ///
                |    /// - Parameter gate: Stadium gate number.
                |    /// - Returns: `true` when the ticket can scan in.
                |    public func canEnter(gate: Int = 1) -> Bool {
                """.trimMargin(),
            )

            // 3. Sealed enums + refined members
            val sealed = root.resolve("generated/SealedEnums.swift").readText()
            assertContains(
                sealed,
                """
                |/// Represents an asynchronous load lifecycle.
                |public enum LoadResult<T>: Sealed {
                |    /// Not yet started.
                |    case idle
                |    /// Loaded with `value`.
                |    case ready(value: T)
                """.trimMargin(),
            )
            assertContains(
                sealed,
                """
                |    /// Event identifier.
                |    var id: EventID {
                """.trimMargin(),
            )
            assertContains(
                sealed,
                """
                |    /// Current order status.
                |    var status: TicketStatus {
                """.trimMargin(),
            )
            assertContains(
                sealed,
                """
                |    /// Computes the payable total after applying `discount`.
                |    ///
                |    /// - Parameters:
                |    ///   - discount: Optional coupon discount.
                |    ///   - includeFee: Whether to add the service fee.
                |    /// - Returns: Final payable `MoneyEGP`.
                |    func computeTotal(discount: MoneyEGP? = nil, includeFee: Bool = true) -> MoneyEGP {
                """.trimMargin(),
            )

            // 4. Defaults & copy (preserves Markdown links and fenced code blocks verbatim)
            val defaults = root.resolve("generated/KotlinDefaultsAndCopy.swift").readText()
            assertContains(defaults, "/// Details at [Tazkarti](https://tazkarti.com) and example:")
            assertContains(defaults, "/// ```kotlin")
            assertContains(defaults, "/// val order = Order(id = EventID(1L))")
            assertContains(defaults, "/// - Parameters:")
            assertContains(defaults, "///   - id: Event identifier.")
            assertContains(defaults, "///   - status: Current order status.")
            assertContains(defaults, "/// Returns a copy of this `Order` with the specified fields replaced.")

            // 5. Flows (including inherited KDoc from BaseStream)
            val flows = root.resolve("generated/KotlinFlows.swift").readText()
            assertContains(
                flows,
                """
                |    /// Emits the latest UI state snapshot.
                |    var state: KotlinStateFlow<Order> {
                """.trimMargin(),
            )
            assertContains(
                flows,
                """
                |    /// Streams one-shot status updates for `id`.
                |    func watch(id: EventID) -> KotlinFlow<TicketStatus> {
                """.trimMargin(),
            )

            // 6. Top-level functions & properties
            val topLevel = root.resolve("generated/KotlinTopLevel.swift").readText()
            assertContains(
                topLevel,
                """
                |/// Default currency code used across checkout.
                |public var defaultCurrency: String {
                """.trimMargin(),
            )
            assertContains(
                topLevel,
                """
                |/// Boots shared ticket configuration for `eventID`.
                |///
                |/// - Parameter eventID: Target event identifier.
                |/// - Returns: Display banner text.
                |public func formatEventHeader(eventID: EventID) -> String {
                """.trimMargin(),
            )
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `omits DocC comments when kdoc is disabled`() {
        val root = Files.createTempDirectory("kss-kdoc-disabled")
        try {
            val srcDir = root.resolve("src").createDirectories()
            srcDir.resolve("Sample.kt").writeText(
                """
                package com.example

                /** Should not appear when kdoc.enabled is false. */
                @JvmInline
                value class FanID(val value: Long)
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings(kdocEnabled = false)).run(root)

            val swift = root.resolve("generated/KotlinValueClasses.swift").readText()
            assertFalse(swift.contains("///"))
            assertContains(swift, "public struct FanID:")
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private fun testSettings(kdocEnabled: Boolean): Settings = object : Settings {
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
            override val enabled: Boolean = true
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {}
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {}
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {}
        override val cleanNaming: CleanNamingSettings = object : CleanNamingSettings {}
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {}
        override val kdoc: KDocSettings = object : KDocSettings {
            override val enabled: Boolean = kdocEnabled
        }
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {}
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {}
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
