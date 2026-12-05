package io.tripventory.geography.application

import io.tripventory.geography.api.AirportBoardFlightResponse
import io.tripventory.geography.api.AirportDelayIndexResponse
import java.time.Duration
import java.time.LocalDateTime

/** A transparent signal from flights whose current board status is known, not a historical airport KPI. */
object AirportDelayIndexCalculator {
    const val METHODOLOGY = "Current provider board window only. Disrupted means cancelled, explicitly delayed, or at least 15 minutes later than scheduled. Flights without operational status are not treated as on-time."

    private val operationalStatuses = setOf(
        "on time", "ontime", "delayed", "cancelled", "canceled", "canceleduncertain", "departed", "arrived",
        "landed", "boarding", "gateclosed", "checkin", "diverted", "en route", "enroute",
        "approaching", "in air", "inair", "airborne", "taxiing", "active"
    )

    fun calculate(flights: List<AirportBoardFlightResponse>): AirportDelayIndexResponse? {
        val observed = flights.filter { flight ->
            val status = flight.status.orEmpty().trim().lowercase().replace('_', ' ')
            flight.estimatedTimeLocal != null || status in operationalStatuses
        }
        if (observed.isEmpty()) return null
        val positiveDelays = observed.mapNotNull { it.delayMinutes?.takeIf { minutes -> minutes > 0 } }
        val disrupted = observed.count { flight ->
            val status = flight.status.orEmpty().lowercase()
            status.contains("cancel") || status.contains("delay") || (flight.delayMinutes ?: 0) >= 15
        }
        val percentage = (100.0 * disrupted / observed.size).toInt()
        val level = when {
            percentage < 15 -> "LOW"
            percentage < 35 -> "MODERATE"
            else -> "HIGH"
        }
        return AirportDelayIndexResponse(
            level = level,
            disruptedPercentage = percentage,
            disruptedFlights = disrupted,
            totalFlights = observed.size,
            averageDelayMinutes = positiveDelays.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            methodology = METHODOLOGY
        )
    }

    fun delayMinutes(scheduled: String?, estimated: String?): Int? {
        if (scheduled.isNullOrBlank() || estimated.isNullOrBlank()) return null
        val scheduledTime = parseLocalTime(scheduled) ?: return null
        val estimatedTime = parseLocalTime(estimated) ?: return null
        return Duration.between(scheduledTime, estimatedTime).toMinutes().toInt().coerceAtLeast(0)
    }

    private fun parseLocalTime(value: String): LocalDateTime? =
        runCatching { LocalDateTime.parse(value) }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(value).toLocalDateTime() }.getOrNull()
}
