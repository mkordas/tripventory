package io.tripventory.shared.domain

import io.tripventory.shared.domain.SavedFlightFilter.Companion.fromIata
import io.tripventory.shared.domain.SavedFlightFilter.Companion.toIata
import io.tripventory.shared.flight.ConnectionLeg
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.toInstant

enum class AirportVisitKind { TAKEOFF, STAY, TRANSIT }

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
    val statuses: Set<String> = emptySet(),
    val aircraft: String? = null,
    val airportVisitKind: AirportVisitKind? = null,
    /** Free text matched against the flight number, route and airline. */
    val query: String = ""
) {
    val hasActiveFilters: Boolean
        get() = year != null || airline != null || from != null || to != null || airport != null ||
            country != null || status != null || statuses.isNotEmpty() || aircraft != null ||
            airportVisitKind != null || query.isNotBlank()

    /** [countryOf] maps an IATA code to its country name, or null when unknown. */
    fun apply(flights: List<SavedFlightOption>, countryOf: (String) -> String? = { null }): List<SavedFlightOption> {
        // The default history does not need to visit or copy every saved flight.
        if (!hasActiveFilters) return flights
        val needle = query.trim().uppercase()
        val nextDepartures = if (airportVisitKind == null) emptyMap() else airportNextDepartures(flights)
        return flights.filter { flight ->
            (year == null || flight.year() == year) &&
                (airline == null || flight.airlineCode() == airline) &&
                (from == null || flight.fromIata() == from) &&
                (to == null || flight.toIata() == to) &&
                (airport == null || flight.fromIata() == airport || flight.toIata() == airport) &&
                (country == null || countryOf(flight.fromIata()) == country || countryOf(flight.toIata()) == country) &&
                (status == null || flight.status == status) &&
                (statuses.isEmpty() || flight.status in statuses) &&
                (aircraft == null || flight.aircraftTypeCode == aircraft) &&
                (airportVisitKind == null || airportVisitKind in airportVisitKinds(flight, nextDepartures)) &&
                (needle.isEmpty() || "${flight.flightNumber} ${flight.fromIata()} ${flight.toIata()} ${flight.airlineCode()}".uppercase().contains(needle))
        }
    }

    companion object {
        fun SavedFlightOption.year(): Int? =
            (actualDepartureLocal ?: scheduledDepartureLocal ?: departureSpanStart)?.take(4)?.toIntOrNull()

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

private const val AIRPORT_TRANSIT_THRESHOLD_MILLIS = 6 * 60 * 60 * 1000L

private fun airportNextDepartures(flights: List<SavedFlightOption>): Map<String, List<Long>> =
    flights.asSequence()
        .filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
        .flatMap { flight ->
            val airport = flight.fromIata()
            val millis = flight.departureMillis()
            if (airport.isBlank() || millis == null) emptySequence() else sequenceOf(airport to millis)
        }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, departures) -> departures.sorted() }

private fun airportVisitKinds(flight: SavedFlightOption, nextDepartures: Map<String, List<Long>>): Set<AirportVisitKind> {
    if (flight.status != "COMPLETED" && flight.status != "DIVERTED") return emptySet()
    val kinds = mutableSetOf<AirportVisitKind>()
    if (flight.fromIata().isNotBlank()) kinds += AirportVisitKind.TAKEOFF
    val arrivalAirport = flight.toIata()
    if (arrivalAirport.isBlank()) return kinds
    val arrivalMillis = flight.arrivalMillis()
    val nextDeparture = arrivalMillis?.let { arrival ->
        nextDepartures[arrivalAirport]?.let { times ->
            val match = times.binarySearch(arrival)
            times.getOrNull(if (match >= 0) match else -match - 1)
        }
    }
    kinds += if (arrivalMillis != null && nextDeparture != null &&
        nextDeparture - arrivalMillis < AIRPORT_TRANSIT_THRESHOLD_MILLIS
    ) AirportVisitKind.TRANSIT else AirportVisitKind.STAY
    return kinds
}

private fun SavedFlightOption.departureMillis(): Long? =
    localMillis(actualDepartureLocal, actualDepartureOffset)
        ?: scheduledDepartureInstant?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

private fun SavedFlightOption.arrivalMillis(): Long? =
    localMillis(actualArrivalLocal, actualArrivalOffset)
        ?: scheduledArrivalInstant?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

private fun localMillis(localDateTime: String?, utcOffset: String?): Long? {
    if (localDateTime == null || utcOffset == null) return null
    return runCatching {
        LocalDateTime.parse(localDateTime).toInstant(UtcOffset.parse(utcOffset)).toEpochMilliseconds()
    }.getOrNull()
}

/** Use the same actual/scheduled UTC precedence as the flight list's airport filters. */
fun SavedFlightOption.plannedConnectionLeg(): ConnectionLeg? {
    if (status != "PLANNED" || dateOnly || timePrecision != "EXACT_INSTANT") return null
    return ConnectionLeg(id, originIata ?: return null, actualDestinationIata ?: destinationIata ?: return null,
        departureMillis(), arrivalMillis())
}
