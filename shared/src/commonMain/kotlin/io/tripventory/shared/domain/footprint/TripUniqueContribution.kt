package io.tripventory.shared.domain.footprint

/**
 * Read-time unique atlas credit of one completed trip (`TV-367`).
 * Evaluates the footprint with and without that trip's non-transit stops; flights and visits stay.
 */
data class TripUniqueItem(
    val entityId: String,
    val stopId: String,
)

data class TripUniqueContributionResult(
    val countries: List<TripUniqueItem>,
    val cities: List<TripUniqueItem>,
) {
    val isEmpty: Boolean get() = countries.isEmpty() && cities.isEmpty()
}

object TripUniqueContribution {
    fun evaluate(
        tripId: String,
        flights: List<FlightSegmentFact>,
        stops: List<TripStopFact>,
        visits: List<DirectVisitFact>,
        nodes: Map<String, GeoNode>,
        transitThresholdMinutes: Int = FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES,
        achievements: List<AchievementVisitFact> = emptyList(),
    ): TripUniqueContributionResult {
        val tripStops = stops.filter { it.roadTripId == tripId }
        if (tripStops.isEmpty()) return TripUniqueContributionResult(emptyList(), emptyList())
        val before = FootprintPolicy.evaluate(flights, stops, visits, nodes, transitThresholdMinutes, achievements)
        val after = FootprintPolicy.evaluate(
            flights, stops.filter { it.roadTripId != tripId }, visits, nodes, transitThresholdMinutes, achievements,
        )
        val tripStopIds = tripStops.mapTo(linkedSetOf()) { it.id }
        val countries = (before.countedCountries - after.countedCountries).sorted().mapNotNull { countryId ->
            stopFor(before.territorialUnits[countryId].orEmpty(), tripStopIds)?.let { TripUniqueItem(countryId, it) }
        }
        val cities = (before.cities.keys - after.cities.keys).sorted().mapNotNull { cityId ->
            stopFor(before.cities[cityId].orEmpty(), tripStopIds)?.let { TripUniqueItem(cityId, it) }
        }
        return TripUniqueContributionResult(countries, cities)
    }

    private fun stopFor(reasons: List<Because>, tripStopIds: Set<String>): String? =
        reasons.firstOrNull { it.sourceKind == EvidenceSourceKind.TRIP_STOP && it.sourceId in tripStopIds }?.sourceId
}
