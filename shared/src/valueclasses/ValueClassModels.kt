package com.fathy.showcase.valueclasses

import com.fathy.showcase.annotations.Identifiable
import com.fathy.showcase.annotations.Immutable
import com.fathy.showcase.annotations.SwiftName
import com.fathy.showcase.sealed.LoadingState
import kotlin.jvm.JvmInline

/** Type-safe identifier for an event (compile-time distinct from [VenueID]). */
@JvmInline
value class EventID(val value: Long)

/** Type-safe identifier for a stadium or venue (compile-time distinct from [EventID]). */
@JvmInline
value class VenueID(val value: Long)

/**
 * Stadium seat identifier in `"<section>-<row>"` format (e.g. `"A-1"`).
 *
 * @property code Raw seat code string.
 */
@JvmInline
value class SeatCode(val code: String) {
    /** Section prefix before the `-` separator. */
    val section: String
        get() = code.substringBefore("-")

    /** Returns `true` when this seat is in the front row (`-1`). */
    fun isFrontRow(): Boolean = code.endsWith("-1")
}

/**
 * Monetary amount in whole Egyptian Pounds (EGP).
 *
 * @property amount Whole EGP amount.
 */
@JvmInline
value class MoneyEGP(val amount: Long) {
    /** Human-readable currency string (e.g. `"EGP 450"`). */
    val formatted: String
        get() = "EGP $amount"

    /**
     * Adds [other] to this monetary amount.
     *
     * @param other Amount to add.
     * @return Combined [MoneyEGP] total.
     */
    fun adding(other: MoneyEGP): MoneyEGP = MoneyEGP(amount + other.amount)
}

/** Demonstrates combining `@SwiftName` with a Kotlin `value class`. */
@SwiftName("TagLabel")
@JvmInline
value class RawTag(val text: String)

/**
 * Reservation model showcasing Kotlin `value class` wrappers across direct properties, nullable
 * properties, collections (`List`, `Set`), generics (`LoadingState<SeatCode>`), `init`/`copy(...)`,
 * `@Identifiable` (`ID = EventID`), and `@Immutable` (`Sendable`).
 *
 * @property id Event identifier used as the SwiftUI `Identifiable` ID.
 * @property venueID Hosting venue identifier.
 * @property seat Primary assigned seat.
 * @property total Gross ticket price before discount.
 * @property discount Optional discount amount.
 * @property extraSeats Companion seats booked alongside [seat].
 * @property tags Set of `@SwiftName`-renamed value class tags.
 * @property seatStatus Generic [LoadingState] holding a [SeatCode].
 */
@Immutable
@Identifiable
data class TicketReservation(
    val id: EventID = EventID(101L),
    val venueID: VenueID = VenueID(7L),
    val seat: SeatCode = SeatCode("A-1"),
    val total: MoneyEGP = MoneyEGP(450L),
    val discount: MoneyEGP? = null,
    val extraSeats: List<SeatCode> = listOf(SeatCode("A-2")),
    val tags: Set<RawTag> = setOf(RawTag("Front"), RawTag("Gate A")),
    val seatStatus: LoadingState<SeatCode> = LoadingState.Idle,
) {
    /** Net payable amount after subtracting [discount], clamped to `EGP 0`. */
    val netTotal: MoneyEGP
        get() = MoneyEGP((total.amount - (discount?.amount ?: 0L)).coerceAtLeast(0L))
}
