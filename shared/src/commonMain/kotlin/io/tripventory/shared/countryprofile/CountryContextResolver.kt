package io.tripventory.shared.countryprofile

import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

data class TripEvidenceSummary(
    val tripId: String,
    val title: String? = null,
    val startDateIso: String? = null,
    val endDateIso: String? = null,
    val arrivalAirportIata: String? = null,
    val departureAirportIata: String? = null,
    val confirmed: Boolean = false,
    val isTransitOnly: Boolean = false,
    val cancelled: Boolean = false,
)

/**
 * Resolves the contextual Country Profile mode strictly from first-party confirmed trip evidence.
 * Never infers a stay from a transit, tentative import, cancelled flight, or one-way arrival with unknown return.
 */
object CountryContextResolver {
    fun resolve(
        todayIso: String,
        visitedPreviously: Boolean,
        trips: List<TripEvidenceSummary>,
    ): CountryTripContextDto {
        val today = runCatching { LocalDate.parse(todayIso) }.getOrNull()
        val eligible = trips.filter { it.confirmed && !it.isTransitOnly && !it.cancelled }

        val active = if (today != null) {
            eligible.firstOrNull { trip ->
                val start = trip.startDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val end = trip.endDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                start != null && end != null && today >= start && today <= end
            }
        } else null

        if (active != null) {
            val usable = usableDays(active.startDateIso, active.endDateIso)
            return CountryTripContextDto(
                mode = CountryProfileMode.TODAY,
                because = "Confirmed active stay (${active.startDateIso}–${active.endDateIso})",
                tripId = active.tripId,
                tripTitle = active.title,
                arrivalDate = active.startDateIso,
                departureDate = active.endDateIso,
                arrivalAirportIata = active.arrivalAirportIata,
                departureAirportIata = active.departureAirportIata,
                usableDays = usable,
            )
        }

        val upcoming = if (today != null) {
            eligible
                .filter { trip ->
                    val start = trip.startDateIso?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    start != null && start > today
                }
                .minByOrNull { it.startDateIso ?: "9999-12-31" }
        } else null

        if (upcoming != null) {
            val usable = usableDays(upcoming.startDateIso, upcoming.endDateIso)
            val mode = if (visitedPreviously) CountryProfileMode.RETURNING_UPCOMING else CountryProfileMode.UPCOMING
            return CountryTripContextDto(
                mode = mode,
                because = if (visitedPreviously) {
                    "Returning visitor with upcoming confirmed trip (${upcoming.startDateIso})"
                } else {
                    "Upcoming confirmed trip (${upcoming.startDateIso})"
                },
                tripId = upcoming.tripId,
                tripTitle = upcoming.title,
                arrivalDate = upcoming.startDateIso,
                departureDate = upcoming.endDateIso,
                arrivalAirportIata = upcoming.arrivalAirportIata,
                departureAirportIata = upcoming.departureAirportIata,
                usableDays = usable,
            )
        }

        if (visitedPreviously) {
            return CountryTripContextDto(
                mode = CountryProfileMode.PAST,
                because = "Previously visited country with no upcoming confirmed trip",
            )
        }

        return CountryTripContextDto(
            mode = CountryProfileMode.EXPLORE,
            because = "No confirmed visits or trips for this destination",
        )
    }

    /** Computes usable days on ground; returns null when return date is unknown (never invents one). */
    private fun usableDays(startIso: String?, endIso: String?): Int? {
        if (startIso == null || endIso == null) return null
        val start = runCatching { LocalDate.parse(startIso) }.getOrNull() ?: return null
        val end = runCatching { LocalDate.parse(endIso) }.getOrNull() ?: return null
        val span = start.daysUntil(end)
        return if (span < 0) null else (span + 1).coerceAtLeast(1)
    }

    /** Sorts personal checklist items by critical flag first, then real deadline, then key. */
    fun sortChecklist(items: List<ChecklistItemDto>): List<ChecklistItemDto> =
        items.sortedWith(
            compareByDescending<ChecklistItemDto> { it.critical }
                .thenBy { it.completed }
                .thenByDescending { it.dueDaysBefore ?: -1 }
                .thenBy { it.key }
        )
}
