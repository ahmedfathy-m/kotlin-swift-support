package com.fathy.showcase.defaults

import com.fathy.showcase.annotations.Immutable
import com.fathy.showcase.enums.Priority

/**
 * Draft booking model showcasing Swift `convenience init(...)` default arguments, idiomatic
 * `data class` `copy(...)` (including `.some(nil)` to clear nullable fields), and method defaults.
 *
 * @property title Event or session title.
 * @property priority Booking priority level.
 * @property seats Number of seats requested.
 * @property promoCode Optional discount coupon code.
 * @property includeWorkshop Whether to include the hands-on workshop add-on.
 * @property tags Free-form labels attached to this draft.
 */
@Immutable
data class BookingDraft(
    val title: String = "Swift Interop Summit",
    val priority: Priority = Priority.MEDIUM,
    val seats: Long = 2L,
    val promoCode: String? = null,
    val includeWorkshop: Boolean = false,
    val tags: List<String> = listOf("KMP", "SwiftUI"),
) {
    /**
     * Calculates the total price in USD after applying [discountPercent].
     *
     * @param discountPercent Percentage discount (`0`–`100`).
     * @return Payable total in whole USD.
     */
    fun totalUSD(discountPercent: Long = 0L): Long {
        val basePerSeat = when (priority) {
            Priority.LOW -> 50L
            Priority.MEDIUM -> 100L
            Priority.HIGH -> 180L
            Priority.CRITICAL -> 300L
        }
        val workshopFee = if (includeWorkshop) 75L else 0L
        val gross = (basePerSeat * seats) + workshopFee
        val clamped = discountPercent.coerceIn(0L, 100L)
        return gross - (gross * clamped / 100L)
    }
}
