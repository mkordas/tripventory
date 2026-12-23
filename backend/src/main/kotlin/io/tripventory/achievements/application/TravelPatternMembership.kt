package io.tripventory.achievements.application

import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.domain.TravelContinent

/** Flight patterns use canonical endpoint identities, not visited-country or city claims. */
internal object TravelPatternMembership {
    const val CONTINENT_PAIRS = "FLOWN_M49_CONTINENT_PAIRS"
    const val DOMESTIC_TERRITORIES = "FLOWN_DOMESTIC_TERRITORIES"
    const val PARALLEL_CITY_ROUTES = "PARALLEL_SERVED_CITY_ROUTES"
    const val GATEWAY_COUNTRIES = "BEST_GATEWAY_FOREIGN_TERRITORIES"
    val SET_IDS = setOf(CONTINENT_PAIRS, DOMESTIC_TERRITORIES, PARALLEL_CITY_ROUTES, GATEWAY_COUNTRIES)
    private val continents by lazy { ContinentCatalogLoader.loadResource() }

    fun resolve(events: List<CompletedFlightFact>): Map<String, Set<String>> {
        val routes = uniqueFlightEvents(events)
            .filter { it.actualEndpointKnown && it.originAirportId != it.destinationAirportId }
        val continentPairs = linkedSetOf<String>()
        val domestic = linkedSetOf<String>()
        val cityRoutes = linkedMapOf<String, MutableSet<String>>()
        val countriesByGateway = linkedMapOf<String, MutableSet<String>>()
        fun pair(a: String, b: String) = listOf(a, b).sorted().joinToString(":")
        for (flight in routes) {
            val a = flight.originTerritoryIso3
            val b = flight.destinationTerritoryIso3
            if (a != null && b != null) {
                val fromUnit = flight.originTerritoryId
                val toUnit = flight.destinationTerritoryId
                if (a != b && fromUnit != null && toUnit != null && fromUnit != toUnit) {
                    countriesByGateway.getOrPut(flight.originAirportId.toString()) { linkedSetOf() }.add(toUnit.toString())
                    countriesByGateway.getOrPut(flight.destinationAirportId.toString()) { linkedSetOf() }.add(fromUnit.toString())
                }
                val from = continents.assignmentOf(a)?.productContinent
                val to = continents.assignmentOf(b)?.productContinent
                if (from != null && to != null && from != to && from != TravelContinent.AN && to != TravelContinent.AN) {
                    continentPairs += pair(from.name, to.name)
                }
                if (a == b && flight.originTerritoryId != null && flight.originTerritoryId == flight.destinationTerritoryId) {
                    domestic += flight.originTerritoryId.toString()
                }
            }
            val fromCity = flight.originServedCityId
            val toCity = flight.destinationServedCityId
            if (fromCity != null && toCity != null && fromCity != toCity) {
                cityRoutes.getOrPut(pair(fromCity.toString(), toCity.toString())) { linkedSetOf() }
                    .add(pair(flight.originAirportId.toString(), flight.destinationAirportId.toString()))
            }
        }
        return mapOf(CONTINENT_PAIRS to continentPairs, DOMESTIC_TERRITORIES to domestic,
            PARALLEL_CITY_ROUTES to cityRoutes.filterValues { it.size >= 2 }.keys,
            GATEWAY_COUNTRIES to countriesByGateway.entries.sortedWith(
                compareByDescending<Map.Entry<String, MutableSet<String>>> { it.value.size }.thenBy { it.key }
            ).firstOrNull()?.value.orEmpty())
    }
}
