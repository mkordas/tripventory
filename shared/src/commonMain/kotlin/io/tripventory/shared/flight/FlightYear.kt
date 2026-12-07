package io.tripventory.shared.flight

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * The calendar year a flight belongs to, the same way the Overview figures decide it: the departure instant read in the
 * viewer's time zone. Used to keep the flight map and the year figures on the same set of flights.
 */
object FlightYear {
    fun ofInstant(instantUtc: String, zoneId: String): Int? = runCatching {
        Instant.parse(instantUtc).toLocalDateTime(TimeZone.of(zoneId)).year
    }.getOrNull()

    /** Fallback when only a local date-time such as `2026-05-01T08:00` is known: its own year. */
    fun ofLocal(localDateTime: String): Int? = localDateTime.take(4).toIntOrNull()
}
