package com.fathy.showcase.enums

import com.fathy.showcase.annotations.Identifiable

/**
 * Issue or ticket priority level bridged to a native Swift `enum` (`CaseIterable`, `Hashable`, `Sendable`, `Identifiable`).
 */
@Identifiable
enum class Priority(
    /** Stable numeric identifier used as the SwiftUI `Identifiable` ID. */
    val id: Long,
    /** Human-readable display label. */
    val label: String,
    /** Maximum response SLA in hours. */
    val slaHours: Long,
) {
    /** Non-urgent item handled during regular triage. */
    LOW(1L, "Low", 72L),

    /** Standard priority item. */
    MEDIUM(2L, "Medium", 24L),

    /** Urgent issue affecting user workflows. */
    HIGH(3L, "High", 4L),

    /** Severe outage requiring immediate response. */
    CRITICAL(4L, "Critical", 1L);

    /**
     * Raises this priority by [steps] levels, clamping at [CRITICAL].
     *
     * @param steps Number of priority tiers to escalate.
     * @return The escalated [Priority].
     */
    fun escalate(steps: Long = 1L): Priority {
        val target = (ordinal + steps.toInt()).coerceIn(0, entries.lastIndex)
        return entries[target]
    }
}

/** Order workflow status demonstrating `SCREAMING_SNAKE_CASE` → `lowerCamelCase` mapping. */
enum class OrderStatus {
    /** Waiting for payment confirmation. */
    PENDING,

    /** Currently being fulfilled. */
    IN_PROGRESS,

    /** Fulfilled and delivered. */
    COMPLETED,

    /** Cancelled before completion. */
    CANCELLED;

    /** Returns `true` when no further transitions are allowed. */
    val isTerminal: Boolean
        get() = this == COMPLETED || this == CANCELLED
}
