package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto

/** A flight reduced to what decides airport visits; built from synced flights and from still-queued manual flights alike. */
data class FlightEndpoints(val status: String, val originIata: String, val destinationIata: String, val actualDestinationIata: String? = null,
    /** Optional UTC instants (epoch millis); without them a landing counts as a stay, never as a transit. */
    val departureUtcMillis: Long? = null, val arrivalUtcMillis: Long? = null)

/**
 * Airports the user counts as visited. Sources, and nothing else (domain rule 7: a city or country visit never counts):
 *  - the origin and the (actual, if diverted) destination of every COMPLETED or DIVERTED flight; PLANNED and cancelled flights do not count;
 *  - explicit visit episodes recorded on an airport entity itself ([visitedEntityIds] only ever match airport ids here).
 */
object VisitedAirports {
    fun ids(airports: List<AirportSnapshotEntryDto>, flights: List<FlightEndpoints>, visitedEntityIds: Collection<String>): Set<String> {
        // A code can belong to several entities (a closed airport and a newer one that reuses it); a flight cannot tell which, so all count.
        val byIata = airports.groupBy({ it.iataCode.uppercase() }, { it.geoEntityId })
        fun idsFor(code: String): List<String> {
            val normalized = code.trim().uppercase()
            val target = AirportIataAliases.target(normalized) ?: return byIata[normalized].orEmpty()
            val airport = airports.singleOrNull { target.matches(it.iataCode, it.icaoCode, it.lifecycleStatus) }
                ?: return emptyList()
            if (byIata[normalized].orEmpty().any { it != airport.geoEntityId }) return emptyList()
            return listOf(airport.geoEntityId)
        }
        val fromFlights = flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }
            .flatMap { listOfNotNull(it.originIata, it.actualDestinationIata ?: it.destinationIata) }
            .flatMap(::idsFor)
        return (fromFlights + visitedEntityIds).toSet()
    }
}
