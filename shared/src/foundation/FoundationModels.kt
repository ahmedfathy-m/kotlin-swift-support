package com.fathy.showcase.foundation

import com.fathy.showcase.annotations.Identifiable
import com.fathy.showcase.annotations.Immutable
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/**
 * Digital event pass showcasing `Foundation` type bridging:
 * - `kotlin.uuid.Uuid` → `UUID` (including as `@Identifiable` `ID`)
 * - `kotlin.time.Instant` → `Date`
 * - `kotlin.time.Duration` → `TimeInterval`
 * - `kotlinx.datetime.LocalDate` / `LocalTime` / `LocalDateTime` → `DateComponents`
 * - `kotlinx.datetime.TimeZone` → `TimeZone`
 * - `kotlin.ByteArray` → `Data`
 *
 * @property id Unique pass UUID used as the SwiftUI `Identifiable` ID.
 * @property holderName Attendee full name.
 * @property startsAt Exact UTC kickoff timestamp.
 * @property duration Expected event duration.
 * @property matchDay Calendar match date in the venue's local calendar.
 * @property doorsOpen Local turnstile opening time.
 * @property localKickoff Local wall-clock kickoff date and time.
 * @property venueTimeZone IANA time zone of the hosting venue.
 * @property qrText Text representation of the QR code payload (stored as `String` for deep immutability).
 */
@OptIn(ExperimentalUuidApi::class)
@Immutable
@Identifiable
data class EventPass(
    val id: Uuid = Uuid.NIL,
    val holderName: String = "Ahmed Fathy",
    val startsAt: Instant = Instant.fromEpochSeconds(1797879600L),
    val duration: Duration = 90.minutes,
    val matchDay: LocalDate = LocalDate(2026, 12, 21),
    val doorsOpen: LocalTime = LocalTime(18, 30),
    val localKickoff: LocalDateTime = LocalDateTime(2026, 12, 21, 20, 0),
    val venueTimeZone: TimeZone = TimeZone.of("Africa/Cairo"),
    val qrText: String = "KSS-PASS-2026",
) {
    /** Encodes [qrText] as UTF-8 bytes, bridged to Swift `Foundation.Data`. */
    fun qrData(): ByteArray = qrText.encodeToByteArray()

    /** Counts bytes in a Swift `Foundation.Data` payload sent back into Kotlin. */
    fun measurePayload(payload: ByteArray): Long = payload.size.toLong()

    /** Shifts [startsAt] forward by [by]. */
    fun postponed(by: Duration = 15.minutes): EventPass = copy(startsAt = startsAt + by)

    companion object {
        val sample: EventPass = EventPass(id = Uuid.parse("550e8400-e29b-41d4-a716-446655440000"))
    }
}
