package com.fathy.showcase.immutable

import com.fathy.showcase.annotations.Immutable
import com.fathy.showcase.defaults.BookingDraft
import com.fathy.showcase.foundation.EventPass
import com.fathy.showcase.primitives.MetricsSnapshot
import com.fathy.showcase.sealed.LoadingState
import com.fathy.showcase.valueclasses.SeatCode
import com.fathy.showcase.valueclasses.TicketReservation

/**
 * Deeply immutable composite state verified at build time across every referenced model, enum,
 * sealed generic, Foundation value, and value class, exported as Swift `Sendable`.
 */
@Immutable
data class ConcurrencyPayload(
    val metrics: MetricsSnapshot = MetricsSnapshot(),
    val draft: BookingDraft = BookingDraft(),
    val pass: EventPass = EventPass(),
    val reservation: TicketReservation = TicketReservation(),
    val activeSeat: LoadingState<SeatCode> = LoadingState.Idle,
)
