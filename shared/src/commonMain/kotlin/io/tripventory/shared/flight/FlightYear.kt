package io.tripventory.shared.flight

/**
 * The calendar year a flight belongs to on the client's route map: the year of its local departure date-time such as
 * `2026-05-01T08:00`. Pure string handling on purpose: a time-zone library would pull an extra npm package into the web bundle.
 * The Overview figures use the viewer's zone, so a flight that departs within hours of New Year can differ by one year.
 */
object FlightYear {
    fun ofLocal(localDateTime: String): Int? = localDateTime.take(4).takeIf { it.length == 4 }?.toIntOrNull()
}
