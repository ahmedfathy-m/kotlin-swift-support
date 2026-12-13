package com.fathy.showcase.naming

import com.fathy.showcase.annotations.SwiftName

/** Default currency code bridged as a module-level Swift `public var defaultCurrencyCode`. */
val defaultCurrencyCode: String = "EGP"

/**
 * Formats a greeting message directly as a module-level Swift function (`formatGreeting(name:enthusiastic:)`).
 *
 * @param name Recipient name.
 * @param enthusiastic Appends an exclamation mark when `true`.
 * @return Formatted greeting string.
 */
fun formatGreeting(name: String, enthusiastic: Boolean = false): String =
    if (enthusiastic) "Welcome, $name!" else "Welcome, $name."

/**
 * Formats a numeric [amount] with [currency], exposed in Swift as `formatMoney(_:currency:)`.
 *
 * @param amount Whole currency amount.
 * @param currency ISO currency code.
 * @return Formatted amount string.
 */
@SwiftName("formatMoney(_:currency:)")
fun formatCurrencyAmount(amount: Long, currency: String = "EGP"): String = "$currency $amount"

/**
 * Demonstrates `@SwiftName` on classes, properties, and functions, plus automatic Objective-C ARC
 * `do*` prefix stripping (`initSession` and `newQuote` stay `initSession` / `newQuote` in Swift).
 */
@SwiftName("PricingCalculator")
class RawPricingEngine(
    /** Renamed in Swift to `isDiscountActive`. */
    @SwiftName("isDiscountActive")
    val discountActive: Boolean = true,
) {
    /** ARC `init*` prefix is automatically stripped from `doInitSession(code:)`. */
    fun initSession(code: String): String = "Session[$code] active=$discountActive"

    /** ARC `new*` prefix is automatically stripped from `doNewQuote(base:)`. */
    fun newQuote(base: Long): Long = if (discountActive) (base * 90L) / 100L else base

    /**
     * Computes a tax-inclusive quote, exposed in Swift as `quote(for:taxPercent:)`.
     *
     * @param subtotal Pre-tax amount.
     * @param taxPercent Tax percentage (default `14`).
     * @return Total including tax.
     */
    @SwiftName("quote(for:taxPercent:)")
    fun calculateQuote(subtotal: Long, taxPercent: Long = 14L): Long {
        val discounted = newQuote(subtotal)
        return discounted + (discounted * taxPercent / 100L)
    }
}
