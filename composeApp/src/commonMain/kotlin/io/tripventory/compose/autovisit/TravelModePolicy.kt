package io.tripventory.compose.autovisit

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Pure limits for background detection (`EXPLORE_ARCHITECTURE.md#platform`); calibrated by TV-825. */
object TravelModePolicy {
    /** Android regions per plan, plus one separate re-arm region. */
    const val MAX_REGIONS = 60
    const val BURST_MAX_MS = 8 * 60_000L
    const val BURST_INTERVAL_MS = 10_000L
    /** Without an eligible place nearby for this long, a burst ends early. */
    const val BURST_IDLE_MS = 60_000L
    const val MAX_BURSTS_PER_HOUR = 3
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 24 * HOUR_MS
    const val REMINDER_INTERVAL_MS = 7 * DAY_MS
    /** The server needs an end; stopping narrows it. Not an expiry, so it is never shown. */
    const val UNTIL_OFF_BOUND_MS = 3_650 * DAY_MS

    fun endsAt(startedAtMs: Long, duration: TravelModeDuration, zone: TimeZone): Long = when (duration) {
        TravelModeDuration.TODAY -> Instant.fromEpochMilliseconds(startedAtMs).toLocalDateTime(zone).date
            .plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
        TravelModeDuration.WEEK -> startedAtMs + 7 * DAY_MS
        TravelModeDuration.MONTH -> startedAtMs + 30 * DAY_MS
        TravelModeDuration.UNTIL_OFF -> startedAtMs + UNTIL_OFF_BOUND_MS
    }

    /** Weekly from the start of the consent, so frequent restarts cannot postpone the reminder forever. */
    fun nextReminderAt(startedAtMs: Long, nowMs: Long): Long =
        startedAtMs + ((nowMs - startedAtMs).coerceAtLeast(0) / REMINDER_INTERVAL_MS + 1) * REMINDER_INTERVAL_MS

    /** A region entry is only a hint: consent and the hourly budget decide whether it may use precise location. */
    fun mayStartBurst(consent: AutoVisitConsent?, recentStartsMs: List<Long>, nowMs: Long): Boolean =
        consent != null && consent.travelModeActive(nowMs) &&
            recentStartsMs.count { it in (nowMs - HOUR_MS + 1)..nowMs } < MAX_BURSTS_PER_HOUR

    fun burstEndsAt(consent: AutoVisitConsent, startedAtMs: Long): Long =
        minOf(startedAtMs + BURST_MAX_MS, consent.backgroundEndsAtMs ?: startedAtMs)
}
