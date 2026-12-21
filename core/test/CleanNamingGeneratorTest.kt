package com.fathy.kotlinswiftsupport

import com.fathy.kotlinswiftsupport.model.SwiftNameValidationException
import com.fathy.kotlinswiftsupport.pipeline.SwiftSupportPipeline
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CleanNamingGeneratorTest {

    @Test
    fun `bridges top-level functions and explicitly typed vals, hides fully bridged Kt facades, and skips untyped vals`() {
        val root = Files.createTempDirectory("kss-toplevel")
        val srcDir = root.resolve("src").createDirectories()

        srcDir.resolve("InitKoin.kt").writeText(
            """
            package com.example.app

            data class AppConfig(val baseURL: String)

            fun initKoin(config: AppConfig) {}
            """.trimIndent(),
        )
        srcDir.resolve("PriceFormatting.kt").writeText(
            """
            package com.example.app

            import kotlin.time.Instant

            val defaultCurrency: String = "EGP"

            fun formatAmount(amount: Long, currency: String = "EGP"): String = "${'$'}amount ${'$'}currency"

            fun formatKickoff(at: Instant): String = at.toString()
            """.trimIndent(),
        )
        srcDir.resolve("MixedModule.kt").writeText(
            """
            package com.example.app

            val untypedModule = Any()

            fun helperCount(): Long = 3L
            """.trimIndent(),
        )

        val kotlinGenDir = root.resolve("kotlin-gen")
        SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

        val swiftDir = root.resolve("generated")
        val topLevelSwift = swiftDir.resolve("KotlinTopLevel.swift").readText()
        val apiNotes = root.resolve("KotlinModules.apinotes").readText()

        // InitKoinKt is fully bridged -> hidden as __InitKoinKt, top-level initKoin calls doInitKoin
        assertContains(apiNotes, "- Name: IosAppInitKoinKt")
        assertContains(apiNotes, "SwiftName: __InitKoinKt")
        assertContains(topLevelSwift, "public func initKoin(config: AppConfig) {")
        assertContains(topLevelSwift, "__InitKoinKt.doInitKoin(config: config)")

        // PriceFormattingKt is fully bridged with primitive, default arg, and Foundation Instant -> Date
        assertContains(apiNotes, "- Name: IosAppPriceFormattingKt")
        assertContains(apiNotes, "SwiftName: __PriceFormattingKt")
        assertContains(topLevelSwift, "public var defaultCurrency: String {")
        assertContains(topLevelSwift, "__PriceFormattingKt.defaultCurrency")
        assertContains(topLevelSwift, "public func formatAmount(amount: Int, currency: String = \"EGP\") -> String {")
        assertContains(topLevelSwift, "__PriceFormattingKt.formatAmount(amount: Int64(amount), currency: currency)")
        assertContains(topLevelSwift, "public func formatKickoff(at: Date) -> String {")
        assertContains(topLevelSwift, "KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: at)")

        // MixedModuleKt has an untyped val, so facade stays visible and only helperCount is hidden as a Class method
        assertFalse(apiNotes.contains("SwiftName: __MixedModuleKt"), "Mixed facade should stay visible")
        assertContains(apiNotes, "Selector: \"helperCount\"")
        assertContains(apiNotes, "MethodKind: Class")
        assertContains(apiNotes, "SwiftName: \"__helperCount()\"")
        assertContains(topLevelSwift, "public func helperCount() -> Int {")
        assertContains(topLevelSwift, "Int(MixedModuleKt.__helperCount())")
    }

    @Test
    fun `bridges extension properties of hidden sealed types onto the generated Swift enums`() {
        val root = Files.createTempDirectory("kss-sealed-extension-props")
        val srcDir = root.resolve("src").createDirectories()
        srcDir.resolve("LoadingState.kt").writeText(
            """
            package com.example.base

            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed interface LoadingState<out T> {
                data object Idle : LoadingState<Nothing>
                data class Loaded<T>(val value: T) : LoadingState<T>
                data class Failure(val message: String) : LoadingState<Nothing>
            }

            /** Whether the value is available. */
            val LoadingState<*>.isLoaded: Boolean
                get() = when (this) {
                    is LoadingState.Loaded<*> -> true
                    else -> false
                }

            val <T> LoadingState<T>.attempts: Long get() = 1L

            // Not bridged.
            val LoadingState<*>.idle: Boolean get() = true
            val LoadingState<*>?.isMissing: Boolean get() = this == null
            val LoadingState<String>.isBlank: Boolean get() = true
            val <T : Any> LoadingState<T>.isBounded: Boolean get() = true
            val <T> LoadingState<T>.isWhereBounded: Boolean where T : Comparable<T> get() = true
            val <T> LoadingState<T>.valueOrNull: T? get() = null
            val LoadingState.Failure.isEmpty: Boolean get() = message.isEmpty()
            val LoadingState<*>.inferred get() = true
            private val LoadingState<*>.secret: Boolean get() = true
            var LoadingState<*>.flag: Boolean
                get() = true
                set(value) {}
            """.trimIndent(),
        )
        srcDir.resolve("AppErrorSupport.kt").writeText(
            """
            package com.example.ui

            import com.example.base.AppError

            val AppError.isRetryable: Boolean get() = true
            val String.isURL: Boolean get() = true

            fun retryLimit(): Long = 3L
            """.trimIndent(),
        )
        srcDir.resolve("WildcardSupport.kt").writeText(
            """
            package com.example.wildcard

            import com.example.base.*

            val AppError.isWildcardReachable: Boolean get() = true
            """.trimIndent(),
        )
        srcDir.resolve("UnrelatedAppError.kt").writeText(
            """
            package com.other.unrelated

            class AppError

            val AppError.isUnrelated: Boolean get() = true
            """.trimIndent(),
        )
        srcDir.resolve("OpaqueError.kt").writeText(
            """
            package com.example.base

            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed class OpaqueError {
                data object Network : OpaqueError()
                class Secret(private val token: String) : OpaqueError()
            }

            val OpaqueError.isOpaque: Boolean get() = true
            """.trimIndent(),
        )
        srcDir.resolve("AppError.kt").writeText(
            """
            package com.example.base

            import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable

            @SwiftEnumRepresentable
            sealed class AppError {
                data object Network : AppError()
            }
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings()).run(root)

        val swift = root.resolve("generated/KotlinTopLevel.swift").readText()
        val apiNotes = root.resolve("KotlinModules.apinotes").readText()

        // Interface receiver: a static function on the facade, which stays visible.
        assertContains(
            swift,
            "public extension LoadingState {\n" +
                "    /// Whether the value is available.\n" +
                "    var isLoaded: Bool {\n        LoadingStateKt.isLoaded(sealedValue)\n    }\n}",
        )
        assertContains(swift, "    var attempts: Int {\n        Int(LoadingStateKt.attempts(sealedValue))\n    }")
        assertFalse(apiNotes.contains("__LoadingStateKt"))

        // Class receiver: an Objective-C category property (explicit import and wildcard import).
        assertContains(swift, "public extension AppError {\n    var isRetryable: Bool {\n        sealedValue.isRetryable\n    }\n}")
        assertContains(swift, "public extension AppError {\n    var isWildcardReachable: Bool {\n        sealedValue.isWildcardReachable\n    }\n}")
        assertContains(swift, "public func retryLimit() -> Int {")

        for (
            name in listOf(
                "idle", "isMissing", "isBlank", "isBounded", "isWhereBounded", "valueOrNull",
                "isEmpty", "inferred", "secret", "flag", "isURL", "isUnrelated", "isOpaque",
            )
        ) {
            assertFalse(swift.contains("var $name"), "$name must not be bridged")
        }
    }

    @Test
    fun `strips Objective-C ARC do prefix on member methods without touching non-ARC prefixes`() {
        val root = Files.createTempDirectory("kss-do-prefix")
        val srcDir = root.resolve("src").createDirectories()

        srcDir.resolve("CheckoutSession.kt").writeText(
            """
            package com.example.checkout

            class CheckoutSession {
                fun initPayment(orderID: Long): Boolean = true
                fun copyReceiptText(): String = "ok"
                fun newAttempt(): CheckoutSession = this
                fun allocBuffer(size: Int): String = ""
                fun mutableCopyItems(): List<String> = emptyList()
                fun initialize(): String = "not arc"
                fun copyright(): String = "not arc"
                fun newsletter(): String = "not arc"
            }
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings()).run(root)

        val swiftDir = root.resolve("generated")
        val membersSwift = swiftDir.resolve("KotlinMemberRefinements.swift").readText()
        val apiNotes = root.resolve("KotlinModules.apinotes").readText()

        assertContains(apiNotes, "Selector: \"doInitPaymentOrderID:\"")
        assertContains(apiNotes, "SwiftName: \"__initPayment(orderID:)\"")
        assertContains(apiNotes, "Selector: \"doCopyReceiptText\"")
        assertContains(apiNotes, "SwiftName: \"__copyReceiptText()\"")
        assertContains(apiNotes, "Selector: \"doNewAttempt\"")
        assertContains(apiNotes, "SwiftName: \"__newAttempt()\"")
        assertContains(apiNotes, "Selector: \"doAllocBufferSize:\"")
        assertContains(apiNotes, "Selector: \"doMutableCopyItems\"")

        assertContains(membersSwift, "func initPayment(orderID: Int) -> Bool {")
        assertContains(membersSwift, "func copyReceiptText() -> String {")
        assertContains(membersSwift, "func newAttempt() -> CheckoutSession {")
        assertContains(membersSwift, "func allocBuffer(size: Int32) -> String {")
        assertContains(membersSwift, "func mutableCopyItems() -> [String] {")

        assertFalse(apiNotes.contains("initialize"), "initialize is not an ARC family prefix")
        assertFalse(apiNotes.contains("copyright"), "copyright is not an ARC family prefix")
        assertFalse(apiNotes.contains("newsletter"), "newsletter is not an ARC family prefix")
    }

    @Test
    fun `applies SwiftName across classes, enums, sealed types, properties, functions, copy, Identifiable, and Sendable`() {
        val root = Files.createTempDirectory("kss-swiftname")
        val srcDir = root.resolve("src").createDirectories()

        srcDir.resolve("Annotations.kt").writeText(
            """
            package com.example.swift

            annotation class SwiftName(val value: String)
            annotation class Identifiable
            annotation class Immutable
            """.trimIndent(),
        )
        srcDir.resolve("Pricing.kt").writeText(
            """
            package com.example.pricing

            import com.example.swift.Identifiable
            import com.example.swift.Immutable
            import com.example.swift.SwiftName

            @SwiftName("SeatTier")
            enum class TicketCategory(
                @SwiftName("displayTitle") val title: String,
            ) {
                VIP("VIP"),
                STANDARD("Standard");

                @SwiftName("price(forQuantity:)")
                fun computePrice(quantity: Long = 1L): Long = quantity * 100L
            }

            @SwiftName("PricingState")
            @SwiftEnumRepresentable
            sealed interface CalculationResult {
                data object Idle : CalculationResult
                data class Ready(val total: Long) : CalculationResult
            }

            @Immutable
            @Identifiable
            @SwiftName("TicketPricer")
            data class TicketPricingCalculator(
                val id: Long = 1L,
                @SwiftName("isVIP") val vip: Boolean = false,
                val tier: TicketCategory = TicketCategory.STANDARD,
            ) {
                @SwiftName("total(for:quantity:)")
                fun calculateTotal(category: TicketCategory, count: Long = 1L): Long = count * 100L

                @SwiftName("reset()")
                fun clearAllState() {}
            }

            @SwiftName("formatPrice(_:currency:)")
            fun formatAmount(amount: Long, code: String = "EGP"): String = "${'$'}amount ${'$'}code"

            @SwiftName("defaultCurrencyCode")
            val currencyCode: String = "EGP"
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings()).run(root)

        val swiftDir = root.resolve("generated")
        val apiNotes = root.resolve("KotlinModules.apinotes").readText()
        val enumsSwift = swiftDir.resolve("KotlinEnums.swift").readText()
        val sealedSwift = swiftDir.resolve("SealedEnums.swift").readText()
        val defaultsSwift = swiftDir.resolve("KotlinDefaultsAndCopy.swift").readText()
        val topLevelSwift = swiftDir.resolve("KotlinTopLevel.swift").readText()
        val identifiableSwift = swiftDir.resolve("IdentifiableConformances.swift").readText()
        val sendableSwift = swiftDir.resolve("SendableConformances.swift").readText()

        // Enum renamed to SeatTier with renamed property and labeled method
        assertContains(enumsSwift, "public enum SeatTier:")
        assertContains(enumsSwift, "public var displayTitle: String {")
        assertContains(enumsSwift, "public func price(forQuantity quantity: Int = 1) -> Int {")

        // Sealed interface renamed to PricingState
        assertContains(sealedSwift, "public enum PricingState: Sealed, Hashable {")

        // Class renamed via API Notes to TicketPricer (not SwiftPrivate)
        assertContains(apiNotes, "- Name: IosAppTicketPricingCalculator\n    SwiftName: TicketPricer")

        // Member refinements use TicketPricer, isVIP, custom function labels, and reset()
        assertContains(sealedSwift, "public extension TicketPricer {")
        assertContains(sealedSwift, "var isVIP: Bool {")
        assertContains(sealedSwift, "func total(for category: SeatTier, quantity count: Int = 1) -> Int {")
        assertContains(sealedSwift, "func reset() {")

        // Defaults & copy use TicketPricer, SeatTier, and renamed isVIP property
        assertContains(defaultsSwift, "public extension TicketPricer {")
        assertContains(defaultsSwift, "isVIP: Bool = false")
        assertContains(defaultsSwift, "tier: SeatTier = .standard")
        assertContains(defaultsSwift, "let _vip = isVIP ?? self.isVIP")
        assertContains(defaultsSwift, ") -> TicketPricer {")

        // Identifiable & Sendable conformances target TicketPricer & PricingState
        assertContains(identifiableSwift, "extension TicketPricer: Identifiable {")
        assertContains(sendableSwift, "extension TicketPricer: @unchecked Sendable {}")

        // Top-level @SwiftName with omitted `_` label, custom label, default arg, and renamed property
        assertContains(topLevelSwift, "public func formatPrice(_ amount: Int, currency code: String = \"EGP\") -> String {")
        assertContains(topLevelSwift, "public var defaultCurrencyCode: String {")
    }

    @Test
    fun `rejects invalid SwiftName syntax and parameter count mismatches even in validation-only mode`() {
        val root = Files.createTempDirectory("kss-swiftname-invalid")
        val srcDir = root.resolve("src").createDirectories()

        srcDir.resolve("Broken.kt").writeText(
            """
            package com.example.broken

            annotation class SwiftName(val value: String)

            @SwiftName("bad name!")
            class BadType

            class Holder {
                @SwiftName("onlyOne(_:)")
                fun twoArgs(a: Long, b: Long): Long = a + b

                @SwiftName("asyncCall()")
                suspend fun loadData(): String = ""

                @SwiftName("")
                val emptyName: String = ""
            }
            """.trimIndent(),
        )

        val ex = assertFailsWith<SwiftNameValidationException> {
            SwiftSupportPipeline(testSettings(generateSwift = false, suspendFunctionsEnabled = false)).run(root)
        }
        val msg = ex.message.orEmpty()
        assertContains(msg, "BadType")
        assertContains(msg, "not a valid Swift identifier")
        assertContains(msg, "Holder.twoArgs")
        assertContains(msg, "specifies 1 parameter label(s), but Kotlin function has 2 parameter(s)")
        assertContains(msg, "Holder.loadData")
        assertContains(msg, "suspend functions")
        assertContains(msg, "Holder.emptyName")
        assertContains(msg, "must not be blank")
        assertFalse(root.resolve("generated").exists(), "Validation-only mode should not emit Swift files")
    }

    @Test
    fun `can disable cleanNaming cleanly`() {
        val root = Files.createTempDirectory("kss-cleannaming-off")
        val srcDir = root.resolve("src").createDirectories()

        srcDir.resolve("InitKoin.kt").writeText(
            """
            package com.example.app
            fun initKoin() {}
            """.trimIndent(),
        )

        SwiftSupportPipeline(testSettings(cleanNamingEnabled = false)).run(root)

        assertFalse(root.resolve("generated/KotlinTopLevel.swift").exists())
        assertTrue(!root.resolve("KotlinModules.apinotes").exists() || !root.resolve("KotlinModules.apinotes").readText().contains("InitKoinKt"))
    }

    private fun testSettings(
        generateSwift: Boolean = true,
        cleanNamingEnabled: Boolean = true,
        suspendFunctionsEnabled: Boolean = true,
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
        override val flows: FlowsSettings = object : FlowsSettings {
            override val enabled: Boolean = false
        }
        override val primitives: PrimitivesSettings = object : PrimitivesSettings {}
        override val identifiable: IdentifiableSettings = object : IdentifiableSettings {}
        override val immutable: ImmutableSettings = object : ImmutableSettings {}
        override val defaultsAndCopy: DefaultsAndCopySettings = object : DefaultsAndCopySettings {}
        override val foundation: FoundationSettings = object : FoundationSettings {}
        override val cleanNaming: CleanNamingSettings = object : CleanNamingSettings {
            override val enabled: Boolean = cleanNamingEnabled
        }
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {}
        override val kdoc: KDocSettings = object : KDocSettings {}
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {
            override val enabled: Boolean = suspendFunctionsEnabled
        }
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {}
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
