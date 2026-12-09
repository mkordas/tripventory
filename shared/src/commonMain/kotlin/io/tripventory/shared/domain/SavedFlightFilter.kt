package io.tripventory.shared.domain

/**
 * Filters for the "My flights" list. Applied on the device to the flights already loaded, so it works offline and
 * needs no request. Every field narrows the list; `null` / blank means "all".
 */
data class SavedFlightFilter(
    val year: Int? = null,
    val airline: String? = null,
    /** Departure airport (IATA). */
    val from: String? = null,
    /** Arrival airport (IATA); a diverted flight counts where it landed. */
    val to: String? = null,
    /** Either end of the flight. */
    val airport: String? = null,
    /** Country of either airport. */
    val country: String? = null,
    val status: String? = null,
    val aircraft: String? = null,
    /** Free text matched against the flight number, route and airline. */
    val query: String = ""
) {
    val hasActiveFilters: Boolean
        get() = year != null || airline != null || from != null || to != null || airport != null ||
            country != null || status != null || aircraft != null || query.isNotBlank()

    /** [countryOf] maps an IATA code to its country name, or null when unknown. */
    fun apply(flights: List<SavedFlightOption>, countryOf: (String) -> String? = { null }): List<SavedFlightOption> {
        val needle = query.trim().uppercase()
        return flights.filter { flight ->
            (year == null || flight.year() == year) &&
                (airline == null || flight.airlineCode() == airline) &&
                (from == null || flight.fromIata() == from) &&
                (to == null || flight.toIata() == to) &&
                (airport == null || flight.fromIata() == airport || flight.toIata() == airport) &&
                (country == null || countryOf(flight.fromIata()) == country || countryOf(flight.toIata()) == country) &&
                (status == null || flight.status == status) &&
                (aircraft == null || flight.aircraftTypeCode == aircraft) &&
                (needle.isEmpty() || "${flight.flightNumber} ${flight.fromIata()} ${flight.toIata()} ${flight.airlineCode()}".uppercase().contains(needle))
        }
    }

    companion object {
        fun SavedFlightOption.year(): Int? =
            (actualDepartureLocal ?: scheduledDepartureLocal)?.take(4)?.toIntOrNull()

        fun SavedFlightOption.airlineCode(): String =
            (carrierCode ?: flightNumber.takeWhile { it.isLetter() || it.isDigit() }.take(2)).uppercase()

        fun SavedFlightOption.fromIata(): String = originIata ?: routeLabel.substringBefore(' ')

        fun SavedFlightOption.toIata(): String =
            actualDestinationIata?.takeIf { status == "DIVERTED" } ?: destinationIata ?: routeLabel.substringAfterLast(' ')

        /** Values the filter menus offer, taken from the flights the user actually has. */
        fun years(flights: List<SavedFlightOption>): List<Int> = flights.mapNotNull { it.year() }.distinct().sortedDescending()
        fun airlines(flights: List<SavedFlightOption>): List<String> = flights.map { it.airlineCode() }.filter { it.isNotBlank() }.distinct().sorted()
        fun airports(flights: List<SavedFlightOption>): List<String> =
            flights.flatMap { listOf(it.fromIata(), it.toIata()) }.distinct().sorted()
        fun origins(flights: List<SavedFlightOption>): List<String> = flights.map { it.fromIata() }.distinct().sorted()
        fun destinations(flights: List<SavedFlightOption>): List<String> = flights.map { it.toIata() }.distinct().sorted()
        fun statuses(flights: List<SavedFlightOption>): List<String> = flights.map { it.status }.distinct().sorted()
        fun aircraft(flights: List<SavedFlightOption>): List<String> = flights.mapNotNull { it.aircraftTypeCode }.distinct().sorted()
    }
}
