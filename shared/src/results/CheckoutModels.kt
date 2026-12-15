package com.fathy.showcase.results

import com.fathy.kotlinswiftsupport.annotations.SwiftEnumRepresentable
import com.fathy.showcase.annotations.Immutable
import kotlinx.coroutines.delay

/**
 * Minimal left-failure / right-success type (matches Arrow's `Either` shape).
 *
 * Configured via `resultsAndThrows.eitherTypes` (default: `Either`), so functions returning
 * `Either<E, T>` become Swift 6 typed `throws(E)` functions.
 */
sealed class Either<out L, out R> {
    /** Failure branch carrying [value]. */
    data class Left<out L>(val value: L) : Either<L, Nothing>()

    /** Success branch carrying [value]. */
    data class Right<out R>(val value: R) : Either<Nothing, R>()
}

/** Exhaustive checkout domain failures, bridged to a Swift `enum` conforming to `Error`. */
@Immutable
@SwiftEnumRepresentable
sealed interface CheckoutError {
    /** The coupon code is unknown. */
    data class InvalidCoupon(val code: String) : CheckoutError

    /** Not enough stock to fulfil the requested quantity. */
    data class OutOfStock(val available: Long) : CheckoutError

    /** The cart is empty. */
    data object EmptyCart : CheckoutError
}

/** Thrown when the payment gateway declines an authorization. */
class PaymentDeclinedException(message: String) : IllegalStateException(message)

/** Immutable receipt returned by successful checkout operations. */
@Immutable
data class CheckoutReceipt(
    val id: Long,
    val amountCents: Long,
    val quantity: Int,
)

/**
 * Clean Architecture repository demonstrating `kotlin.Result<T>`, `Either<E, T>`, and `@Throws`
 * bridging to Swift `Result` and Swift 6 typed `throws`.
 */
class CheckoutRepository {
    private var nextReceiptId = 1_000L
    private val couponDiscounts = mapOf("KOTLIN10" to 10L, "SWIFT25" to 25L)
    private val stock = 5L

    /**
     * Parses a quantity typed by the user.
     *
     * @param raw Raw text input.
     * @return The parsed quantity, or a failure carrying the `NumberFormatException`.
     */
    fun parseQuantity(raw: String): Result<Int> = runCatching { raw.trim().toInt() }

    /** The most recent receipt, or a failure if no order was placed yet. */
    val lastReceipt: Result<CheckoutReceipt>
        get() = receipts.lastOrNull()?.let { Result.success(it) }
            ?: Result.failure(IllegalStateException("No order placed yet"))

    private val receipts = mutableListOf<CheckoutReceipt>()

    /**
     * Looks up the discount percentage for [code].
     *
     * @param code Coupon code (case-insensitive).
     * @return Discount percentage, or [CheckoutError.InvalidCoupon].
     */
    fun applyCoupon(code: String): Either<CheckoutError, Long> =
        couponDiscounts[code.uppercase()]?.let { Either.Right(it) }
            ?: Either.Left(CheckoutError.InvalidCoupon(code))

    /**
     * Authorizes a card payment of [amountCents].
     *
     * @throws PaymentDeclinedException when the amount exceeds the card limit.
     */
    @Throws(PaymentDeclinedException::class)
    fun authorize(amountCents: Long): CheckoutReceipt {
        if (amountCents > 50_000L) throw PaymentDeclinedException("Card limit exceeded")
        return CheckoutReceipt(id = nextReceiptId++, amountCents = amountCents, quantity = 1)
    }

    /**
     * Refunds the receipt with [receiptId].
     *
     * @throws IllegalArgumentException for unknown receipts.
     * @throws PaymentDeclinedException when the gateway rejects the refund.
     */
    @Throws(PaymentDeclinedException::class, IllegalArgumentException::class)
    fun refund(receiptId: Long) {
        require(receiptId > 0L) { "Unknown receipt #$receiptId" }
        if (receiptId % 2L == 0L) throw PaymentDeclinedException("Gateway rejected refund #$receiptId")
    }

    /**
     * Submits an order for [quantity] items (cancellable `suspend` + typed domain failure).
     *
     * @return The receipt, or a [CheckoutError] describing why the order failed.
     */
    suspend fun submitOrder(quantity: Int): Either<CheckoutError, CheckoutReceipt> {
        delay(150L)
        return when {
            quantity <= 0 -> Either.Left(CheckoutError.EmptyCart)
            quantity > stock -> Either.Left(CheckoutError.OutOfStock(stock))
            else -> {
                val receipt = CheckoutReceipt(id = nextReceiptId++, amountCents = 1_999L * quantity, quantity = quantity)
                receipts += receipt
                Either.Right(receipt)
            }
        }
    }

    /**
     * Fetches the exchange rate for [currency] (cancellable `suspend` + `kotlin.Result`).
     *
     * @return The rate, or a failure for unsupported currencies.
     */
    suspend fun fetchExchangeRate(currency: String): Result<Double> {
        delay(100L)
        return when (currency.uppercase()) {
            "EGP" -> Result.success(48.5)
            "EUR" -> Result.success(0.92)
            else -> Result.failure(IllegalArgumentException("Unsupported currency: $currency"))
        }
    }
}

/**
 * Validates an ISO 4217 currency code (top-level `kotlin.Result` function).
 *
 * @param raw Raw currency code.
 * @return The upper-cased code, or a failure for malformed input.
 */
fun parseCurrencyCode(raw: String): Result<String> = runCatching {
    val code = raw.trim().uppercase()
    require(code.length == 3 && code.all { it in 'A'..'Z' }) { "Invalid currency code: $raw" }
    code
}
