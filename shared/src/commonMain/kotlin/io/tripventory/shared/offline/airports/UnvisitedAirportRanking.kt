package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto

/**
 * Largest airports (by annual passengers, whatever the year) the user has not visited yet.
 *
 * Visited = the airport appears in [visitedAirportIds] (geoEntityId from flights or explicit airport visits). A city or country
 * visit never marks an airport visited (domain rule 7), so callers must not pass those. Airports without a passenger figure are
 * left out rather than guessed; ties are broken by IATA code so the list is stable.
 */
object UnvisitedAirportRanking {
    const val DEFAULT_LIMIT = 10
    const val MAX_LIMIT = 100

    fun top(
        airports: List<AirportSnapshotEntryDto>,
        visitedAirportIds: Set<String>,
        limit: Int = DEFAULT_LIMIT
    ): List<AirportSnapshotEntryDto> = airports.asSequence()
        .filter { (it.annualPassengers ?: 0L) > 0L && it.geoEntityId !in visitedAirportIds }
        .sortedWith(compareByDescending<AirportSnapshotEntryDto> { it.annualPassengers }.thenBy { it.iataCode })
        .take(limit.coerceIn(1, MAX_LIMIT))
        .toList()
}
