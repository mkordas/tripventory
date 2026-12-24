package io.tripventory.compose.autovisit

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import io.tripventory.shared.explore.autovisit.GeofencePlanner
import kotlin.time.Instant

/** What the system currently grants. [statusVisible] covers the app's notifications and the Travel Mode channel. */
class TravelModeAccess(
    val preciseLocation: Boolean,
    val backgroundLocation: Boolean,
    val statusVisible: Boolean,
    val providerEnabled: Boolean,
)

/** Pure limits for background detection (`EXPLORE_ARCHITECTURE.md#platform`); calibrated by TV-825. */
object TravelModePolicy {
    /** Android regions per plan, plus one separate re-arm region. */
    const val MAX_REGIONS = 60
    const val BURST_MAX_MS = 8 * 60_000L
    const val BURST_INTERVAL_MS = 10_000L
    /** Without an eligible place nearby for this long, a burst ends early. */
    const val BURST_IDLE_MS = 60_000L
    const val BURST_RETRY_MS = 60_000L
    const val MAX_BURSTS_PER_HOUR = 3
    /**
     * Oldest position a plan may be built on. A region reports leaving only after the device was seen inside it, so
     * a plan around a place left long ago would stay silent while claiming to be on.
     */
    const val MAX_PLANNING_AGE_MS = 10 * 60_000L
    /** High-speed rail: how far the device may have travelled since a planning position was measured. */
    const val MAX_TRAVEL_SPEED_MPS = 85.0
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

    /** The first missing requirement, or null when Travel Mode may be armed. */
    fun blockedBy(access: TravelModeAccess): TravelModeStatus? = when {
        !access.preciseLocation -> TravelModeStatus.PRECISE_LOCATION_REQUIRED
        !access.backgroundLocation -> TravelModeStatus.BACKGROUND_LOCATION_REQUIRED
        !access.statusVisible -> TravelModeStatus.NOTIFICATIONS_REQUIRED
        !access.providerEnabled -> TravelModeStatus.LOCATION_DISABLED
        else -> null
    }

    /**
     * A second, wider region to leave when the device may already be outside [rearm], whose exit would then never be
     * reported. The near region stays, because usually the device is still inside it.
     */
    fun outerRearm(rearm: TravelModeRegion?, positionAgeMs: Long): TravelModeRegion? {
        if (rearm == null) return null
        val reachM = positionAgeMs.coerceAtLeast(0) / 1_000.0 * MAX_TRAVEL_SPEED_MPS
        if (reachM < rearm.radiusM) return null
        return TravelModeRegion(rearm.latitude, rearm.longitude, (rearm.radiusM + reachM).coerceAtMost(GeofencePlanner.MAX_REARM_RADIUS_M))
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
