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

        // Generic sealed nullable receiver (`LoadingState<*>?`) and built-in `String` are also bridged.
        assertContains(
            swift,
            "public extension Optional where Wrapped: Sealed, Wrapped.SealedType == any __LoadingState {\n" +
                "    var isMissing: Bool {\n        LoadingStateKt.isMissing(self?.sealedValue)\n    }\n}",
        )
        assertContains(
            swift,
            "public extension String {\n    var isURL: Bool {\n        AppErrorSupportKt.isURL(self)\n    }\n}",
        )

        for (
            name in listOf(
                "idle", "isBlank", "isBounded", "isWhereBounded", "valueOrNull",
                "isEmpty", "inferred", "secret", "flag", "isUnrelated", "isOpaque",
            )
        ) {
            assertFalse(swift.contains("var $name"), "$name must not be bridged")
        }
    }

    @Test
    fun `bridges extension functions and computed properties across enum classes, sealed enums, primitives, and Foundation types with nullable receivers and SwiftName`() {
        val root = Files.createTempDirectory("kss-all-extensions")
        try {
            val srcDir = root.resolve("src").createDirectories()
            val kotlinGenDir = root.resolve("kotlin-gen").createDirectories()

            srcDir.resolve("Extensions.kt").writeText(
                """
                package com.example.ext

                import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
                import kotlin.time.Duration
                import kotlin.time.Instant
                import kotlin.uuid.Uuid
                import kotlinx.datetime.LocalDate
                import kotlinx.datetime.TimeZone

                annotation class SwiftName(val value: String)

                enum class TicketStatus {
                    ACTIVE,
                    USED,
                }

                @SwiftEnumRepresentable
                sealed interface LoadResult<out T> {
                    data object Idle : LoadResult<Nothing>
                    data class Ok<T>(val value: T) : LoadResult<T>
                }

                @SwiftEnumRepresentable
                sealed class AppError {
                    data object Network : AppError()
                    data class Unknown(val code: Long) : AppError()
                }

                // 1. Kotlin enum class (non-null + nullable)
                val TicketStatus.displayName: String get() = name
                val TicketStatus?.fallbackName: String get() = this?.name ?: "none"
                fun TicketStatus.badge(prefix: String = "#"): String = "${'$'}prefix${'$'}name"
                @SwiftName("label(orDefault:)")
                fun TicketStatus?.labelOr(fallback: String): String = this?.name ?: fallback

                // 2. Sealed interface & sealed class (non-null + nullable)
                val LoadResult<*>.isOk: Boolean get() = this is LoadResult.Ok<*>
                val LoadResult<*>?.isMissing: Boolean get() = this == null
                @SwiftName("describe(withPrefix:)")
                fun <T> LoadResult<T>.format(prefix: String): String = prefix
                fun LoadResult<*>?.summaryOr(fallback: String): String = fallback

                val AppError.errorCode: Long get() = 1L
                val AppError?.codeOrZero: Long get() = 0L
                fun AppError.formatMessage(verbose: Boolean = false): String = ""
                @SwiftName("message(defaultingTo:)")
                fun AppError?.messageOr(fallback: String): String = fallback

                // 3. Primitives & String (non-null + nullable)
                val String.isSlug: Boolean get() = true
                val String?.orEmptyLabel: String get() = this ?: ""
                @SwiftName("slugified(_:)")
                fun String.toSlug(separator: String = "-"): String = this
                @SwiftName("orFallback(_:)")
                fun String?.orDefault(fallback: String): String = this ?: fallback

                val Int.isEven: Boolean get() = this % 2 == 0
                val Int?.orZeroInt: Int get() = this ?: 0
                fun Long.clamped(max: Long): Long = if (this > max) max else this
                val Long?.orZeroLong: Long get() = this ?: 0L
                val Boolean.yesNo: String get() = if (this) "yes" else "no"
                val Boolean?.orFalse: Boolean get() = this ?: false
                fun Double.roundedTo(digits: Int): Double = this
                val Double?.orZeroDouble: Double get() = this ?: 0.0

                // 4. Foundation types (non-null + nullable)
                val Instant.epochSec: Long get() = 0L
                val Instant?.orEpoch: Instant get() = TODO()
                @SwiftName("isAfter(_:)")
                fun Instant.after(other: Instant): Boolean = true
                @SwiftName("formatted(orFallback:)")
                fun Instant?.formatOr(fallback: String): String = fallback

                val Uuid.shortTag: String get() = ""
                fun Uuid?.orRandom(): Uuid = TODO()

                val Duration.isPositiveSec: Boolean get() = true
                val Duration?.orZeroSec: Duration get() = TODO()

                fun ByteArray.toHex(): String = ""
                fun ByteArray?.orEmptyHex(): String = ""

                val LocalDate.isWeekend: Boolean get() = false
                val LocalDate?.orDefaultDate: LocalDate get() = TODO()

                val TimeZone.displayCode: String get() = ""
                fun TimeZone?.orUtc(): TimeZone = TODO()
                """.trimIndent(),
            )

            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinTopLevel.swift").readText()
            val foundationBridge = kotlinGenDir.resolve("KotlinSwiftFoundationBridge.kt").readText()
            val extensionBridge = kotlinGenDir.resolve("KotlinSwiftExtensionBridge.kt").readText()

            // 1. Kotlin enum class (non-null via Obj-C category; nullable via KotlinSwiftExtensionBridge)
            assertContains(swift, "public extension TicketStatus {\n    var displayName: String {\n        kotlinValue.displayName\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == TicketStatus {\n    var fallbackName: String {\n        KotlinSwiftExtensionBridge.shared.e_Extensions_fallbackName(kssReceiver_: self?.kotlinValue)\n    }\n}")
            assertContains(swift, "public extension TicketStatus {\n    func badge(prefix: String = \"#\") -> String {\n        kotlinValue.badge(prefix: prefix)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == TicketStatus {\n    func label(orDefault fallback: String) -> String {\n        KotlinSwiftExtensionBridge.shared.e_Extensions_labelOr(kssReceiver_: self?.kotlinValue, kssP0_: fallback)\n    }\n}")

            // 2. Sealed interface & sealed class
            assertContains(swift, "public extension LoadResult {\n    var isOk: Bool {\n        ExtensionsKt.isOk(sealedValue)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped: Sealed, Wrapped.SealedType == any __LoadResult {\n    var isMissing: Bool {\n        ExtensionsKt.isMissing(self?.sealedValue)\n    }\n}")
            assertContains(swift, "public extension LoadResult {\n    func describe(withPrefix prefix: String) -> String {\n        ExtensionsKt.format(sealedValue, prefix: prefix)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped: Sealed, Wrapped.SealedType == any __LoadResult {\n    func summaryOr(fallback: String) -> String {\n        ExtensionsKt.summaryOr(self?.sealedValue, fallback: fallback)\n    }\n}")

            assertContains(swift, "public extension AppError {\n    var errorCode: Int {\n        Int(sealedValue.errorCode)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == AppError {\n    var codeOrZero: Int {\n        Int(KotlinSwiftExtensionBridge.shared.e_Extensions_codeOrZero(kssReceiver_: self?.sealedValue))\n    }\n}")
            assertContains(swift, "public extension AppError {\n    func formatMessage(verbose: Bool = false) -> String {\n        sealedValue.formatMessage(verbose: verbose)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == AppError {\n    func message(defaultingTo fallback: String) -> String {\n        KotlinSwiftExtensionBridge.shared.e_Extensions_messageOr(kssReceiver_: self?.sealedValue, kssP0_: fallback)\n    }\n}")

            // 3. Primitives & String
            assertContains(swift, "public extension String {\n    var isSlug: Bool {\n        ExtensionsKt.isSlug(self)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == String {\n    var orEmptyLabel: String {\n        ExtensionsKt.orEmptyLabel(self)\n    }\n}")
            assertContains(swift, "public extension String {\n    func slugified(_ separator: String = \"-\") -> String {\n        ExtensionsKt.toSlug(self, separator: separator)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == String {\n    func orFallback(_ fallback: String) -> String {\n        ExtensionsKt.orDefault(self, fallback: fallback)\n    }\n}")

            assertContains(swift, "public extension Int32 {\n    var isEven: Bool {\n        ExtensionsKt.isEven(self)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Int32 {\n    var orZeroInt: Int32 {\n        ExtensionsKt.orZeroInt(self.map { KotlinInt(int: \$0) })\n    }\n}")
            assertContains(swift, "public extension Int {\n    func clamped(max: Int) -> Int {\n        Int(ExtensionsKt.clamped(Int64(self), max: Int64(max)))\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Int {\n    var orZeroLong: Int {\n        Int(ExtensionsKt.orZeroLong(self.map { KotlinLong(longLong: Int64(\$0)) }))\n    }\n}")
            assertContains(swift, "public extension Bool {\n    var yesNo: String {\n        ExtensionsKt.yesNo(self)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Bool {\n    var orFalse: Bool {\n        ExtensionsKt.orFalse(self.map { KotlinBoolean(bool: \$0) })\n    }\n}")
            assertContains(swift, "public extension Double {\n    func roundedTo(digits: Int32) -> Double {\n        ExtensionsKt.roundedTo(self, digits: digits)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Double {\n    var orZeroDouble: Double {\n        ExtensionsKt.orZeroDouble(self.map { KotlinDouble(double: \$0) })\n    }\n}")

            // 4. Foundation types
            assertContains(swift, "public extension Date {\n    var epochSec: Int {\n        Int(KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: self).epochSec)\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Date {\n    var orEpoch: Date {\n        KotlinSwiftFoundationBridge.shared.instantToNSDate(instant: KotlinSwiftExtensionBridge.shared.e_Extensions_orEpoch(kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: \$0) }))\n    }\n}")
            assertContains(swift, "public extension Date {\n    func isAfter(_ other: Date) -> Bool {\n        KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: self).after(other: KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: other))\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Date {\n    func formatted(orFallback fallback: String) -> String {\n        KotlinSwiftExtensionBridge.shared.e_Extensions_formatOr(kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsDateToInstant(date: \$0) }, kssP0_: fallback)\n    }\n}")

            assertContains(swift, "public extension UUID {\n    var shortTag: String {\n        KotlinSwiftFoundationBridge.shared.nsUUIDToUuid(uuid: self).shortTag\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == UUID {\n    func orRandom() -> UUID {\n        KotlinSwiftFoundationBridge.shared.uuidToNSUUID(uuid: KotlinSwiftExtensionBridge.shared.e_Extensions_orRandom(kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsUUIDToUuid(uuid: \$0) }))\n    }\n}")

            assertContains(swift, "public extension TimeInterval {\n    var isPositiveSec: Bool {\n        ExtensionsKt.isPositiveSec(KotlinSwiftFoundationBridge.shared.secondsToDuration(seconds: self))\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == TimeInterval {\n    var orZeroSec: TimeInterval {\n        KotlinSwiftFoundationBridge.shared.durationToSeconds(duration: ExtensionsKt.orZeroSec(self.map { KotlinSwiftFoundationBridge.shared.secondsToBoxedDuration(seconds: \$0) }))\n    }\n}")

            assertContains(swift, "public extension Data {\n    func toHex() -> String {\n        KotlinSwiftFoundationBridge.shared.nsDataToByteArray(data: self).toHex()\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == Data {\n    func orEmptyHex() -> String {\n        KotlinSwiftExtensionBridge.shared.e_Extensions_orEmptyHex(kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsDataToByteArray(data: \$0) })\n    }\n}")

            assertContains(swift, "public extension DateComponents {\n    var isWeekend: Bool {\n        KotlinSwiftFoundationBridge.shared.nsDateComponentsToLocalDate(components: self).isWeekend\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == DateComponents {\n    var orDefaultDate: DateComponents {\n        KotlinSwiftFoundationBridge.shared.localDateToNSDateComponents(date: KotlinSwiftExtensionBridge.shared.e_Extensions_orDefaultDate(kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsDateComponentsToLocalDate(components: \$0) }))\n    }\n}")

            assertContains(swift, "public extension TimeZone {\n    var displayCode: String {\n        KotlinSwiftFoundationBridge.shared.nsTimeZoneToTimeZone(timeZone: self).displayCode\n    }\n}")
            assertContains(swift, "public extension Optional where Wrapped == TimeZone {\n    func orUtc() -> TimeZone {\n        KotlinSwiftFoundationBridge.shared.timeZoneToNSTimeZone(timeZone: KotlinSwiftExtensionBridge.shared.e_Extensions_orUtc(kssReceiver_: self.map { KotlinSwiftFoundationBridge.shared.nsTimeZoneToTimeZone(timeZone: \$0) }))\n    }\n}")

            // KotlinSwiftExtensionBridge.kt generated on-demand for nullable Kotlin-class receivers
            assertContains(extensionBridge, "object KotlinSwiftExtensionBridge {")
            assertContains(extensionBridge, "import com.example.ext.fallbackName")
            assertContains(extensionBridge, "import com.example.ext.labelOr")
            assertContains(extensionBridge, "fun e_Extensions_fallbackName(kssReceiver_: com.example.ext.TicketStatus?): String =\n        kssReceiver_.fallbackName")
            assertContains(extensionBridge, "fun e_Extensions_labelOr(kssReceiver_: com.example.ext.TicketStatus?, kssP0_: String): String =\n        kssReceiver_.labelOr(kssP0_)")
            assertContains(extensionBridge, "fun e_Extensions_codeOrZero(kssReceiver_: com.example.ext.AppError?): Long =\n        kssReceiver_.codeOrZero")
            assertContains(extensionBridge, "fun e_Extensions_messageOr(kssReceiver_: com.example.ext.AppError?, kssP0_: String): String =\n        kssReceiver_.messageOr(kssP0_)")
            assertContains(extensionBridge, "fun e_Extensions_orEpoch(kssReceiver_: kotlin.time.Instant?): kotlin.time.Instant =\n        kssReceiver_.orEpoch")
            assertContains(extensionBridge, "fun e_Extensions_formatOr(kssReceiver_: kotlin.time.Instant?, kssP0_: String): String =\n        kssReceiver_.formatOr(kssP0_)")
            assertContains(extensionBridge, "fun e_Extensions_orRandom(kssReceiver_: kotlin.uuid.Uuid?): kotlin.uuid.Uuid =\n        kssReceiver_.orRandom()")
            assertContains(extensionBridge, "fun e_Extensions_orEmptyHex(kssReceiver_: ByteArray?): String =\n        kssReceiver_.orEmptyHex()")
            assertContains(extensionBridge, "fun e_Extensions_orDefaultDate(kssReceiver_: kotlinx.datetime.LocalDate?): kotlinx.datetime.LocalDate =\n        kssReceiver_.orDefaultDate")
            assertContains(extensionBridge, "fun e_Extensions_orUtc(kssReceiver_: kotlinx.datetime.TimeZone?): kotlinx.datetime.TimeZone =\n        kssReceiver_.orUtc()")

            // Foundation bridge generated on-demand with all used Foundation types
            assertContains(foundationBridge, "nsDateToInstant")
            assertContains(foundationBridge, "nsUUIDToUuid")
            assertContains(foundationBridge, "secondsToDuration")
            assertContains(foundationBridge, "nsDataToByteArray")
            assertContains(foundationBridge, "nsDateComponentsToLocalDate")
            assertContains(foundationBridge, "nsTimeZoneToTimeZone")

            // Stale KotlinSwiftExtensionBridge.kt is cleaned up when cleanNaming is disabled
            SwiftSupportPipeline(testSettings(cleanNamingEnabled = false)).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertFalse(kotlinGenDir.resolve("KotlinSwiftExtensionBridge.kt").exists())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun `validates SwiftName on non-suspend and suspend extension functions`() {
        val root = Files.createTempDirectory("kss-ext-swiftname-invalid")
        try {
            val srcDir = root.resolve("src").createDirectories()
            srcDir.resolve("BadExt.kt").writeText(
                """
                package com.example.badext

                annotation class SwiftName(val value: String)

                @SwiftName("wrongArity(_:_:)")
                fun String.onlyOne(a: Int): String = this

                @SwiftName("privateExt()")
                private fun String?.hidden(): String = ""

                @SwiftName("badSuspend(_:)")
                suspend fun Int?.zeroArgSuspend(): Int = 0
                """.trimIndent(),
            )

            val ex = assertFailsWith<SwiftNameValidationException> {
                SwiftSupportPipeline(testSettings(generateSwift = false)).run(root)
            }
            val msg = ex.message.orEmpty()
            assertContains(msg, "String.onlyOne")
            assertContains(msg, "specifies 2 parameter label(s), but Kotlin function has 1 parameter(s)")
            assertContains(msg, "String.hidden")
            assertContains(msg, "function must be public")
            assertContains(msg, "Int.zeroArgSuspend")
            assertContains(msg, "specifies 1 parameter label(s), but Kotlin function has 0 parameter(s)")
        } finally {
            root.toFile().deleteRecursively()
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
