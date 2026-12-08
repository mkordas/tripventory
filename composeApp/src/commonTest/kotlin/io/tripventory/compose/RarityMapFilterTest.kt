package io.tripventory.compose

import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRoute
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class RarityMapFilterTest {
    private fun item(name: String, visitors: Long, visited: Boolean = true) =
        CountryItemDto(geoEntityId = name, name = name, isoAlpha2 = null, mapKey = name, visited = visited, annualVisitors = visitors)

    private fun route(a: String, b: String) = FlightRoute(a, b, FlightRouteStyle.COMPLETED, 1, emptyList())

    @Test
    fun otherTiersAreDrawnAsNotVisitedAndNothingChangesWithoutATier() {
        val countries = listOf(item("Tuvalu", 3_000), item("France", 90_000_000), item("Peru", 3_000_000, visited = false))
        assertSame(countries, withRarityFilter(countries, emptySet()))
        val filtered = withRarityFilter(countries, setOf(CountryRarity.MYTHIC))
        assertEquals(listOf(true, false, false), filtered.map { it.visited })
    }

    @Test
    fun onlyFlightsThatTouchTheChosenCountriesRemain() {
        val map = FlightRouteMap(
            routes = listOf(route("WAW", "FUN"), route("WAW", "LHR"), route("LHR", "JFK")),
            airports = mapOf("WAW" to GeoCoordinate(52.0, 21.0), "FUN" to GeoCoordinate(-8.5, 179.2), "LHR" to GeoCoordinate(51.4, -0.4), "JFK" to GeoCoordinate(40.6, -73.8)),
            unplottableFlights = 0
        )
        val countries = listOf(OverviewStatsCountryDto(isoAlpha2 = "TV", name = "Tuvalu", annualVisitors = 3_000, airportIatas = listOf("FUN")))
        val iatas = airportsOfTiers(countries, setOf(CountryRarity.MYTHIC))
        val filtered = withRarityFilter(map, setOf(CountryRarity.MYTHIC), iatas)!!
        assertEquals(listOf("WAW" to "FUN"), filtered.routes.map { it.originIata to it.destinationIata })
        assertEquals(setOf("WAW", "FUN"), filtered.airports.keys)
        assertSame(map, withRarityFilter(map, emptySet(), emptySet()))
    }
}
