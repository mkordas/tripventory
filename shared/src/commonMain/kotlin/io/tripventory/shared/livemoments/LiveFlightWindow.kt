package io.tripventory.shared.livemoments

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** User-triggered live flight state transitions (`POST /api/v1/flights/{id}/live-state`, TV-1060). */
enum class LiveFlightState {
    DEPARTED,
    LANDED,
}

/**
 * Pure schedule snapshot evaluated by [LiveFlightWindow].
 *
 * Shared by both backend validation and Compose UI action visibility so neither side maintains a shadow window rule.
 */
data class LiveFlightWindowInput(
    val status: String,
    val timePrecision: String = "EXACT_INSTANT",
    val scheduledDeparture: Instant? = null,
    val scheduledArrival: Instant? = null,
    val scheduledDepartureDate: LocalDate? = null,
    val departureTimeZoneId: String? = null,
)

/**
 * Pure, platform-independent flight live-state window rules (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * - Only `PLANNED` or `COMPLETED` segments are eligible (`CANCELLED`, `DIVERTED`, `UNCONFIRMED` are rejected).
 * - Timed (`EXACT_INSTANT`) segments accept `DEPARTED` in `[scheduledDeparture - 1 h, scheduledDeparture + 6 h]`
 *   and `LANDED` in `[scheduledArrival - 1 h, scheduledArrival + 6 h]`, so long-haul flights land inside their window.
 * - Untimed `DATE_ONLY` segments are historical (the persisted precision invariant disallows `PLANNED`).
 *   A `COMPLETED` date-only segment accepts both only on `scheduledDepartureDate` and the next calendar day in
 *   the departure airport's time zone (falling back to UTC when unknown).
 * - Coarse historical (`MONTH`, `YEAR`) segments never accept live states.
 */
object LiveFlightWindow {
    val WINDOW_BEFORE: Duration = 1.hours
    val WINDOW_AFTER: Duration = 6.hours

    private val ELIGIBLE_STATUSES = setOf("PLANNED", "COMPLETED")

    fun isStatusEligible(status: String): Boolean = status in ELIGIBLE_STATUSES

    fun isDepartedAllowed(input: LiveFlightWindowInput, at: Instant): Boolean =
        isAllowed(input, LiveFlightState.DEPARTED, at)

    fun isLandedAllowed(input: LiveFlightWindowInput, at: Instant): Boolean =
        isAllowed(input, LiveFlightState.LANDED, at)

    fun isAllowed(input: LiveFlightWindowInput, state: LiveFlightState, at: Instant): Boolean {
        if (!isStatusEligible(input.status)) return false
        return when (input.timePrecision) {
            "EXACT_INSTANT" -> {
                val anchor = when (state) {
                    LiveFlightState.DEPARTED -> input.scheduledDeparture
                    LiveFlightState.LANDED -> input.scheduledArrival
                } ?: return false
                at >= anchor - WINDOW_BEFORE && at <= anchor + WINDOW_AFTER
            }

            "DATE_ONLY" -> {
                if (input.status != "COMPLETED") return false
                val depDate = input.scheduledDepartureDate ?: return false
                val zone = input.departureTimeZoneId
                    ?.takeIf(String::isNotBlank)
                    ?.let { runCatching { TimeZone.of(it) }.getOrNull() }
                    ?: TimeZone.UTC
                val localDay = at.toLocalDateTime(zone).date
                localDay == depDate || localDay == depDate.plus(1, DateTimeUnit.DAY)
            }

            else -> false
        }
    }
}
