package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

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
    fun antipodalRenderAndEncounterGeometryUseTheSameArc() {
        val start = GeoPoint(0.0, 0.0)
        val sight = GeoPoint(45.0, 0.0)
        val index = ExploreIndex(listOf(place("north", sight.lon).copy(lat = sight.lat), place("equator", 45.0)))
        for (end in listOf(GeoPoint(0.0, 180.0), GeoPoint(0.0, 179.99996))) {
            val part = PreviewPathPart(listOf(start, end))
            val input = PreviewInput("SYNTHETIC", PreviewAirport("AAA", start), PreviewAirport("BBB", end), listOf(part), PreviewPathKind.GREAT_CIRCLE)
            val encounter = PreviewEncounters(index).closestPasses(input).single()
            assertEquals("north", encounter.pass.placeId)
            assertEquals(0, encounter.pathPartIndex)
            assertTrue(encounter.pass.isInterior)
            assertTrue(encounter.pass.distanceMeters < 1.0)
            val sought = assertNotNull(PreviewPath(part).seek(encounter.pass.distanceAlongMeters))
            assertTrue(Geodesic.distanceMeters(sought.point, sight) < 1.0)
        }
        // Existing Explore along() does not opt into the new preview fallback.
        assertTrue(index.along(listOf(start, GeoPoint(0.0, 180.0)), 130_000.0).isEmpty())
        val ordinary = listOf(start, GeoPoint(0.0, 179.9998))
        assertEquals("equator", index.passesAlong(ordinary, 130_000.0).single().placeId)
    }

    @Test
    fun gapsAreNotBridgedAndEachPlaceHasOneClosestPass() {
        val input = PreviewInput(
            flightId = "SYNTHETIC-FLIGHT",
            origin = PreviewAirport("AAA", GeoPoint(0.0, 0.0)),
            destination = PreviewAirport("BBB", GeoPoint(0.0, 6.0)),
            geometry = listOf(
                PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0))),
                PreviewPathPart(listOf(GeoPoint(0.0, 1.2), GeoPoint(0.0, 2.2))),
                PreviewPathPart(listOf(GeoPoint(0.0, 5.0), GeoPoint(0.0, 6.0))),
            ),
            pathKind = PreviewPathKind.GREAT_CIRCLE,
        )
        val repeated = place("repeat", 0.5)
            .copy(lat = 0.1, componentCount = 1, componentPoints = listOf(GeoPoint(0.0, 5.2)))
        val encounters = PreviewEncounters(
            ExploreIndex(
                listOf(
                    place("gap", 3.6),
                    place("multi", 1.1),
                    place("near-endpoint", 4.5),
                    place("close", 5.1),
                    repeated,
                ),
            ),
        ).closestPasses(input)

        val byId = encounters.associateBy { it.pass.placeId }
        assertEquals(4, encounters.size)
        assertEquals(setOf("close", "repeat", "near-endpoint", "multi"), byId.keys)
        assertEquals(2, byId.getValue("close").pathPartIndex)
        assertEquals(2, byId.getValue("near-endpoint").pathPartIndex)
        assertEquals(2, byId.getValue("repeat").pathPartIndex)
        assertEquals(0, byId.getValue("multi").pathPartIndex)
        assertTrue(byId.getValue("close").pass.isInterior)
        assertFalse(byId.getValue("near-endpoint").pass.isInterior)
    }
}
