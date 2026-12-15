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

/** The visible endpoint clocks must use one basis. A diverted arrival cannot borrow a different airport's schedule. */
internal data class FlightHeaderTimes(
    val departure: String?,
    val arrival: String?,
    val actual: Boolean,
    val duration: FlightHeaderDuration?,
    val showBasis: Boolean = false
)

internal fun flightHeaderTimes(flight: SavedFlightOption): FlightHeaderTimes {
    val duration = flightHeaderDuration(flight)
    if (flight.dateOnly) return FlightHeaderTimes(flight.scheduledDepartureLocal, flight.scheduledArrivalLocal, false, null)
    if (duration?.scheduled == false) return FlightHeaderTimes(flight.actualDepartureLocal, flight.actualArrivalLocal, true, duration)
    if (flight.status == "DIVERTED" && !flight.actualDestinationIata.isNullOrBlank() && flight.actualDestinationIata != flight.destinationIata) {
        return FlightHeaderTimes(flight.actualDepartureLocal, flight.actualArrivalLocal, true, null, showBasis = true)
    }
    val partial = !flight.actualDepartureLocal.isNullOrBlank() || !flight.actualArrivalLocal.isNullOrBlank()
    return FlightHeaderTimes(flight.scheduledDepartureLocal, flight.scheduledArrivalLocal, false, duration, showBasis = partial && duration == null)
}
