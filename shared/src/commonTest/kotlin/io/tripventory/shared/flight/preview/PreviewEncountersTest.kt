package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals

class PreviewEncountersTest {
    private fun place(id: String, lon: Double): ExplorePlace = ExplorePlace(
        id = id,
        name = id,
        lat = 0.0,
        lon = lon,
        categoryCode = "PEAK",
        unescoKind = null,
        rarity = null,
        prominence = 1,
        countryIso3 = emptyList(),
        setCodes = emptyList(),
        artKey = null,
        componentCount = 0,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF,
    )

    @Test
    fun gapsAreNotBridgedAndEachPlaceHasOneClosestPass() {
        val input = PreviewInput(
            flightId = "SYNTHETIC-FLIGHT",
            origin = PreviewAirport("AAA", GeoPoint(0.0, 0.0)),
            destination = PreviewAirport("BBB", GeoPoint(0.0, 4.0)),
            geometry = listOf(
                PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0))),
                PreviewPathPart(listOf(GeoPoint(0.0, 3.0), GeoPoint(0.0, 4.0))),
            ),
            pathKind = PreviewPathKind.GREAT_CIRCLE,
        )

        val encounters = PreviewEncounters(ExploreIndex(listOf(place("gap", 2.5), place("close", 3.1))))
            .closestPasses(input)

        assertEquals(listOf("close"), encounters.map { it.pass.placeId })
        assertEquals(1, encounters.single().pathPartIndex)
    }
}
