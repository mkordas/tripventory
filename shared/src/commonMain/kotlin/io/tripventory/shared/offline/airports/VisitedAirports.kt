package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto

/** A flight reduced to what decides airport visits; built from synced flights and from still-queued manual flights alike. */
data class FlightEndpoints(val status: String, val originIata: String, val destinationIata: String, val actualDestinationIata: String? = null)

/**
 * Airports the user counts as visited. Sources, and nothing else (domain rule 7: a city or country visit never counts):
 *  - the origin and the (actual, if diverted) destination of every COMPLETED or DIVERTED flight; PLANNED and cancelled flights do not count;
 *  - explicit visit episodes recorded on an airport entity itself ([visitedEntityIds] only ever match airport ids here).
 */
object VisitedAirports {
    fun ids(airports: List<AirportSnapshotEntryDto>, flights: List<FlightEndpoints>, visitedEntityIds: Collection<String>): Set<String> {
        val byIata = airports.associateBy { it.iataCode.uppercase() }
        val fromFlights = flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .flatMap { listOfNotNull(it.originIata, it.actualDestinationIata ?: it.destinationIata) }
            .mapNotNull { byIata[it.trim().uppercase()]?.geoEntityId }
        return (fromFlights + visitedEntityIds).toSet()
    }
}
