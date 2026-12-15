package io.tripventory.compose

import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant

internal data class FlightHeaderDuration(val minutes: Long, val scheduled: Boolean)

/** Never subtract a scheduled instant from an actual one or guess an ambiguous local offset. */
internal fun flightHeaderDuration(flight: SavedFlightOption): FlightHeaderDuration? {
    if (flight.dateOnly) return null
    fun actual(local: String?, offset: String?): Long? {
        if (local.isNullOrBlank() || offset.isNullOrBlank()) return null
        return runCatching { LocalDateTime.parse(local).toInstant(UtcOffset.parse(offset)).toEpochMilliseconds() }.getOrNull()
    }
    fun duration(start: Long?, end: Long?, scheduled: Boolean): FlightHeaderDuration? =
        if (start != null && end != null && end > start) FlightHeaderDuration((end - start) / 60_000, scheduled) else null

    if (flight.status == "COMPLETED" || flight.status == "DIVERTED") {
        duration(actual(flight.actualDepartureLocal, flight.actualDepartureOffset), actual(flight.actualArrivalLocal, flight.actualArrivalOffset), false)?.let { return it }
    }
    return duration(flight.scheduledDepartureInstant?.let(::parseInstantMillis), flight.scheduledArrivalInstant?.let(::parseInstantMillis), true)
}
