package io.tripventory.compose.explore.map

import io.tripventory.compose.explore.lens.plannedTripAirport
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** A country the traveller flies to, with the first departure date. */
internal data class OfflineTrip(val key: String, val date: LocalDate)

/** [trips] are to be downloaded, nearest first. [keep] also holds the countries of a trip that is still going on. */
internal data class OfflineTripPlan(val trips: List<OfflineTrip>, val keep: Set<String>)

private const val RECENT_DAYS = 60
private const val STAY_DAYS = 30

/**
 * The countries of all upcoming flights, except home. Home is where an earlier flight started without any flight
 * having arrived there before, so the way back is not a trip. A domestic flight always counts as one.
 */
internal fun offlineTrips(flights: List<SavedFlightOption>, today: LocalDate, countryOf: (String) -> String?): OfflineTripPlan {
    class Leg(val from: String?, val to: String?, val date: LocalDate, val arrival: LocalDate)

    val legs = flights.asSequence()
        .filter { it.status !in setOf("CANCELLED", "SOFT_DELETED", "DELETED") && !it.isCoarseHistorical }
        .mapNotNull { flight ->
            val date = (flight.scheduledDepartureLocal ?: flight.actualDepartureLocal)
                ?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return@mapNotNull null
            if (date < today.minus(RECENT_DAYS, DateTimeUnit.DAY)) return@mapNotNull null
            val destination = flight.actualDestinationIata ?: flight.destinationIata ?: flight.scheduledDestinationIata
            Triple(flight, date, destination)
        }
        .sortedWith(compareBy({ it.second }, { it.first.scheduledDepartureLocal }, { it.first.id }))
        .map { (flight, date, destination) ->
            // The destination's local arrival may be on another calendar day.
            // Prefer a recorded actual arrival, then the schedule; older records
            // without either retain the conservative departure-date fallback.
            val arrival = sequenceOf(flight.actualArrivalLocal, flight.scheduledArrivalLocal)
                .filterNotNull().mapNotNull { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() }
                .firstOrNull() ?: date
            Leg(flight.originIata?.let(countryOf), destination?.let(countryOf), date, arrival)
        }
        .toList()
    val trips = LinkedHashMap<String, OfflineTrip>()
    val keep = mutableSetOf<String>()
    val home = mutableSetOf<String>()
    val arrived = mutableSetOf<String>()
    for (leg in legs) {
        val upcoming = leg.date >= today
        if (leg.to != null) {
            if (upcoming && (leg.to !in home || leg.to == leg.from) && leg.to !in trips) trips[leg.to] = OfflineTrip(leg.to, leg.date)
            if (!upcoming && leg.arrival >= today.minus(STAY_DAYS, DateTimeUnit.DAY)) keep += leg.to
        }
        if (upcoming && leg.from != null) keep += leg.from
        if (leg.from != null && leg.from !in arrived) home += leg.from
        leg.to?.let(arrived::add)
    }
    return OfflineTripPlan(trips.values.toList(), keep + trips.keys)
}

/** Map key of an airport's country. The outlines are simplified, so an airport on the shore can lie just outside. */
internal fun offlineCountryAt(lon: Double, lat: Double): String? {
    WorldMapData.countryAt(lon, lat)?.let { return it }
    for (distance in listOf(0.05, 0.15, 0.3, 0.6)) for (step in 0 until 8) {
        val angle = step * PI / 4
        WorldMapData.countryAt(lon + distance * cos(angle), lat + distance * sin(angle))?.let { return it }
    }
    return null
}

internal fun airportCountries(airports: List<AirportSnapshotEntryDto>): (String) -> String? {
    val known = HashMap<String, String?>()
    val byCode = airports.groupBy { it.iataCode.uppercase() }
    return { code ->
        known.getOrPut(code.uppercase()) {
            val airport = plannedTripAirport(byCode[code.uppercase()].orEmpty(), code)
            val lat = airport?.latitude
            val lon = airport?.longitude
            if (lat == null || lon == null) null else offlineCountryAt(lon, lat)
        }
    }
}
