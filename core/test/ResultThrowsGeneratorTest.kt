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

class ResultThrowsGeneratorTest {

    @Test
    fun `bridges Result, Either, and Throws functions with typed errors and no duplicate wrappers`() {
        withFixture { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinResultsAndThrows.swift").readText()
            val bridge = kotlinGenDir.resolve("KotlinSwiftResultBridge.kt").readText()
            val apiNotes = root.resolve("KotlinModules.apinotes").readText()
            val sealed = root.resolve("generated/SealedEnums.swift").readText()

            // Error conformances: KotlinThrowable + sealed Either failure, never exception subclasses.
            assertContains(swift, "extension KotlinThrowable: Error, LocalizedError {")
            assertContains(swift, "extension PaymentError: @unchecked Sendable {}")
            assertContains(swift, "extension PaymentError: Error {}")
            assertFalse(swift.contains("extension PaymentException"), "Exception subclasses inherit Error from KotlinThrowable")
            assertFalse(swift.contains("extension GatewayException"), "Exception subclasses inherit Error from KotlinThrowable")

            // kotlin.Result<T> -> Result<T, any Error> (functions, Unit, and properties).
            assertContains(swift, "/// Parses an amount.")
            assertContains(swift, "func parseAmount(raw: String) -> Result<Int, any Error> {")
            assertContains(swift, "_kssSuccess(Int(_kssRaw.int64Value))")
            assertContains(swift, "func ping() -> Result<Void, any Error> {")
            assertContains(swift, "var lastReceipt: Result<Receipt, any Error> {")
            assertContains(swift, "public func parsePort(raw: String) -> Result<Int32, any Error> {")

            // Either<E, T> -> typed throws(E), with sealed-enum failure conversion.
            assertContains(swift, "/// Charges the card.")
            assertContains(swift, "func charge(amount: Int) throws(PaymentError) -> Receipt {")
            assertContains(swift, "_kssFailure(PaymentError._fromSealed(_kssErr))")

            // @Throws: single exception -> typed throws, multiple -> untyped throws.
            assertContains(swift, "func authorize(amount: Int) throws(PaymentException) -> Receipt {")
            assertContains(swift, "func refund(receipt: Receipt) throws {")
            assertContains(swift, "public func connectGateway(host: String) throws(GatewayException) -> Bool {")

            // Either with a failure type that can't conform to Error stays with the refined-member generator.
            assertFalse(swift.contains("func validate("))
            assertContains(sealed, "func validate(code: String) -> Either<String, Bool> {")
            // ...and nothing bridged here is duplicated there.
            for (name in listOf("parseAmount(", "charge(", "authorize(", "refund(", "ping(")) {
                assertFalse(sealed.contains("func $name"), "Refined members must not re-wrap $name")
            }

            // Kotlin bridge destructures Result / Either and catches declared exceptions.
            assertContains(bridge, "object KotlinSwiftResultBridge {")
            assertContains(bridge, "kssOnFailure_(res.exceptionOrNull()!!)")
            assertContains(bridge, "is com.example.pay.Either.Right -> kssOnSuccess_(res.value as com.example.pay.Receipt)")
            assertContains(bridge, "is com.example.pay.Either.Left -> kssOnFailure_(res.value as com.example.pay.PaymentError)")
            assertContains(bridge, "} catch (e: com.example.pay.PaymentException) {")
            assertContains(bridge, "} catch (e: IllegalArgumentException) {")
            assertContains(bridge, "val res = com.example.pay.parsePort(raw)")

            // Raw Objective-C exports are hidden (throwing selectors keep the Swift-imported name).
            assertContains(apiNotes, "Selector: \"parseAmountRaw:\"")
            assertContains(apiNotes, "Selector: \"authorizeAmount:error:\"")
            assertContains(apiNotes, "SwiftName: \"__authorize(amount:)\"")
            assertContains(apiNotes, "Selector: \"refundReceipt:error:\"")
            assertContains(apiNotes, "SwiftName: __lastReceipt")
            assertContains(apiNotes, "SwiftName: __PaymentsKt")
        }
    }

    @Test
    fun `suspend Result and Either use Result style by default`() {
        withFixture { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)

            val swift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val bridge = kotlinGenDir.resolve("KotlinSwiftSuspendBridge.kt").readText()

            assertContains(swift, "func fetchReceipt(id: Int, isolation: isolated (any Actor)? = #isolation) async throws -> Result<Receipt, any Error> {")
            assertContains(swift, "func chargeAsync(amount: Int, isolation: isolated (any Actor)? = #isolation) async throws -> Result<Receipt, PaymentError> {")
            // KotlinThrowable is an Error once resultsAndThrows is enabled: no NSError round-trip.
            assertContains(swift, "state.resolve(.failure(error))")
            assertFalse(swift.contains("KotlinSuspendError"))

            assertContains(bridge, "kssOnResultFailure_: (Throwable) -> Unit,")
            assertContains(bridge, "kssOnResultFailure_: (com.example.pay.PaymentError) -> Unit,")
            assertContains(bridge, "is com.example.pay.Either.Left -> kssOnResultFailure_(res.value as com.example.pay.PaymentError)")
        }
    }

    @Test
    fun `suspend Either uses KotlinSuspendError with typedThrows style`() {
        withFixture { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings(suspendEitherStyle = "typedThrows")).run(root, kotlinGeneratedDir = kotlinGenDir)

            val suspendSwift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            val rtSwift = root.resolve("generated/KotlinResultsAndThrows.swift").readText()

            assertContains(
                suspendSwift,
                "func chargeAsync(amount: Int, isolation: isolated (any Actor)? = #isolation) async throws(KotlinSuspendError<PaymentError>) -> Receipt {",
            )
            assertContains(suspendSwift, "internal func _kotlinSwiftAwaitTyped<Value, Failure: Error>(")
            assertContains(rtSwift, "public enum KotlinSuspendError<Failure: Error>: Error {")
            assertContains(rtSwift, "extension KotlinSuspendError: Sendable where Failure: Sendable {}")
        }
    }

    @Test
    fun `disabling resultsAndThrows removes generated files and restores standard bridging`() {
        withFixture { root, kotlinGenDir ->
            SwiftSupportPipeline(testSettings()).run(root, kotlinGeneratedDir = kotlinGenDir)
            assertTrue(kotlinGenDir.resolve("KotlinSwiftResultBridge.kt").exists())

            SwiftSupportPipeline(testSettings(enabled = false)).run(root, kotlinGeneratedDir = kotlinGenDir)

            assertFalse(root.resolve("generated/KotlinResultsAndThrows.swift").exists())
            assertFalse(kotlinGenDir.resolve("KotlinSwiftResultBridge.kt").exists())
            val suspendSwift = root.resolve("generated/KotlinSuspendFunctions.swift").readText()
            assertContains(suspendSwift, "error.asError()")
            assertFalse(suspendSwift.contains("Result<Receipt, PaymentError>"))
        }
    }

    private fun withFixture(block: (root: Path, kotlinGenDir: Path) -> Unit) {
        val root = Files.createTempDirectory("kss-results-throws")
        try {
            root.resolve("src").createDirectories().resolve("Payments.kt").writeText(FIXTURE)
            block(root, root.resolve("kotlin-gen").createDirectories())
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    private companion object {
        val FIXTURE = """
            package com.example.pay

            annotation class SwiftName(val value: String)

            @SwiftEnumRepresentable
            sealed class Either<out L, out R> {
                data class Left<out L>(val value: L) : Either<L, Nothing>()
                data class Right<out R>(val value: R) : Either<Nothing, R>()
            }

            @SwiftEnumRepresentable
            sealed interface PaymentError {
                data object InsufficientFunds : PaymentError
                data class Declined(val reason: String) : PaymentError
            }

            class PaymentException(message: String) : IllegalStateException(message)
            class GatewayException(message: String) : PaymentException(message)

            data class Receipt(val id: Long, val amount: Long)

            class PaymentService {
                /** Parses an amount. */
                fun parseAmount(raw: String): Result<Long> = runCatching { raw.toLong() }

                fun ping(): Result<Unit> = Result.success(Unit)

                val lastReceipt: Result<Receipt> get() = Result.failure(IllegalStateException("none"))

                /** Charges the card. */
                fun charge(amount: Long): Either<PaymentError, Receipt> = Either.Right(Receipt(1L, amount))

                fun validate(code: String): Either<String, Boolean> = Either.Right(true)

                @Throws(PaymentException::class)
                fun authorize(amount: Long): Receipt = Receipt(1L, amount)

                @Throws(PaymentException::class, IllegalArgumentException::class)
                fun refund(receipt: Receipt) {}

                suspend fun fetchReceipt(id: Long): Result<Receipt> = Result.success(Receipt(id, 0L))

                suspend fun chargeAsync(amount: Long): Either<PaymentError, Receipt> = Either.Right(Receipt(1L, amount))
            }

            fun parsePort(raw: String): Result<Int> = runCatching { raw.toInt() }

            @Throws(GatewayException::class)
            fun connectGateway(host: String): Boolean = true
        """.trimIndent()
    }

    private fun testSettings(
        enabled: Boolean = true,
        suspendEitherStyle: String = "result",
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
        override val valueClasses: ValueClassesSettings = object : ValueClassesSettings {}
        override val kdoc: KDocSettings = object : KDocSettings {}
        override val suspendFunctions: SuspendFunctionsSettings = object : SuspendFunctionsSettings {}
        override val resultsAndThrows: ResultsAndThrowsSettings = object : ResultsAndThrowsSettings {
            override val enabled: Boolean = enabled
            override val suspendEitherStyle: String = suspendEitherStyle
        }
        override val observables: ObservablesSettings = object : ObservablesSettings {}
        override val combine: CombineSettings = object : CombineSettings {}
        override val swiftStructs: SwiftStructsSettings = object : SwiftStructsSettings {}
        override val interfaceDefaults: InterfaceDefaultsSettings = object : InterfaceDefaultsSettings {}
    }
}
