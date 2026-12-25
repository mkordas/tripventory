package io.tripventory.shared.explore

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExploreIndexPassesAlongTest {
    private data class Expected(val lat: Double, val lon: Double, val offsetMeters: Double)

    private val expectedOffsets = listOf(
        Expected(46.5775, 8.0053, 16_000.0),
        Expected(46.5369, 7.9625, 18_100.0),
        Expected(45.9766, 7.6585, 26_100.0),
        Expected(45.8326, 6.8652, 82_100.0),
        Expected(46.91667, 9.25, -66_500.0),
        Expected(45.8889, 8.9139, -70_500.0),
        Expected(45.4575, 7.86917, -3_500.0),
        Expected(43.70169, 7.27231, -3_300.0),
    )

    private fun place(id: String, lat: Double, lon: Double, prominence: Int = 1000): ExplorePlace =
        ExplorePlace(
            id = id,
            name = id,
            lat = lat,
            lon = lon,
            categoryCode = "PEAK",
            unescoKind = null,
            rarity = null,
            prominence = prominence,
            countryIso3 = emptyList(),
            setCodes = emptyList(),
            artKey = null,
            componentCount = 0,
            componentPoints = emptyList(),
            autoVisit = AutoVisitMode.OFF,
        )

    @Test
    fun goldenFixtureOffsetsMatchWithinOneHundredMetersAndReverseMirrorsSigns() {
        val places = expectedOffsets.mapIndexed { index, expected ->
            place("p$index", expected.lat, expected.lon, index + 1)
        }
        val index = ExploreIndex(places)
        val forward = index.passesAlong(
            listOf(GeoPoint(47.4647, 8.5492), GeoPoint(43.6584, 7.2159)),
            130_000.0,
        ).associateBy { it.placeId }
        val reverse = index.passesAlong(
            listOf(GeoPoint(43.6584, 7.2159), GeoPoint(47.4647, 8.5492)),
            130_000.0,
        ).associateBy { it.placeId }

        expectedOffsets.forEachIndexed { expectedIndex, expected ->
            val hit = assertNotNull(forward["p$expectedIndex"])
            assertTrue(
                abs(hit.sideOffsetMeters - expected.offsetMeters) <= 100.0,
                "Expected ${expected.offsetMeters}, got ${hit.sideOffsetMeters}",
            )
            assertEquals(hit.sideOffsetMeters < 0.0, reverse.getValue("p$expectedIndex").sideOffsetMeters > 0.0)
        }
    }

    @Test
    fun handlesAntimeridianPolarCurvesComponentsAndZeroLengthSegments() {
        val dateline = place("dateline", 0.0, 180.0)
        val datelineHit = ExploreIndex(listOf(dateline)).passesAlong(
            listOf(GeoPoint(0.0, 179.0), GeoPoint(0.0, -179.0)),
            130_000.0,
        ).single()
        assertTrue(datelineHit.isInterior)

        // This great circle peaks at 84.27° N; 85° N is inside the corridor, 89° N is not.
        val polarHit = ExploreIndex(
            listOf(place("polar", 85.0, 0.0), place("beyond-polar-corridor", 89.0, 0.0)),
        ).passesAlong(
            listOf(GeoPoint(60.0, -80.0), GeoPoint(60.0, 80.0)),
            130_000.0,
        ).single()
        assertEquals("polar", polarHit.placeId)
        assertTrue(polarHit.distanceMeters in 70_000.0..100_000.0)
        assertTrue(polarHit.isInterior)

        val curvedIndex = ExploreIndex(listOf(place("left", 0.5, -0.1), place("right", 0.9, 0.5)))
        val curvedHits = curvedIndex.passesAlong(
            listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 0.0), GeoPoint(1.0, 1.0)),
            130_000.0,
        ).associateBy { it.placeId }
        assertTrue(curvedHits.getValue("left").sideOffsetMeters < 0.0)
        assertTrue(curvedHits.getValue("right").sideOffsetMeters > 0.0)
        assertTrue(curvedHits.values.all { it.isInterior })

        val component = GeoPoint(0.0, 0.5)
        val serial = place("far", 89.0, 89.0).copy(
            componentCount = 2,
            componentPoints = listOf(GeoPoint(0.1, 0.2), component),
        )
        assertEquals(
            component,
            ExploreIndex(listOf(serial)).passesAlong(
                listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0)),
                130_000.0,
            ).single().matchedPoint,
        )

        val zeroHit = ExploreIndex(listOf(place("zero", 0.0, 0.5))).passesAlong(
            listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0)),
            130_000.0,
        ).single()
        assertTrue(zeroHit.distanceAlongMeters > 0.0)
        assertTrue(zeroHit.isInterior)
    }

    @Test
    fun equivalentEndpointAliasesDoNotAddRouteDistanceOrChangeClosestPass() {
        val cases = listOf(
            listOf(GeoPoint(0.0, 179.0), GeoPoint(0.0, 180.0), GeoPoint(0.0, -180.0)),
            listOf(GeoPoint(89.0, 0.0), GeoPoint(90.0, 0.0), GeoPoint(90.0, 120.0)),
            listOf(GeoPoint(0.0, -1.0), GeoPoint(0.0, 0.0), GeoPoint(0.0, 1e-13)),
        )
        for (route in cases) {
            val terminal = route[1]
            val index = ExploreIndex(listOf(place("terminal", terminal.lat, terminal.lon)))
            val ordinary = index.passesAlong(route.dropLast(1), 130_000.0).single()
            val aliased = index.passesAlong(route, 130_000.0).single()
            assertEquals(ordinary.distanceAlongMeters, aliased.distanceAlongMeters, 1e-6)
            assertEquals(ordinary.isInterior, aliased.isInterior)
            assertEquals(ordinary.sideOffsetMeters, aliased.sideOffsetMeters, 1e-6)
        }
    }

    @Test
    fun ordinaryLegacyCorridorKeepsTheOriginalHitShapeAndOrdering() {
        val index = ExploreIndex(listOf(place("east", 0.4, 0.1), place("west", 0.3, -0.2)))
        val route = listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 0.0))
        val legacy = index.along(route, 130_000.0)
        val passes = index.passesAlong(route, 130_000.0).map {
            Hit(it.placeId, it.distanceMeters, it.initialBearingDegrees, it.matchedPoint)
        }
        assertEquals(passes, legacy)
        assertEquals(index.within(route.first(), 130_000.0), index.along(listOf(route.first()), 130_000.0))
    }

    @Test
    fun tiedComponentsChooseEarlierPassRegardlessOfCatalogueOrder() {
        val early = GeoPoint(0.0, 0.2)
        val late = GeoPoint(0.0, 0.5)
        val route = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 1.0))
        val serial = place("serial", 89.0, 89.0).copy(componentCount = 2, componentPoints = listOf(late, early))
        val hit = ExploreIndex(listOf(serial)).passesAlong(route, 130_000.0).single()
        assertEquals(early, hit.matchedPoint)
        assertTrue(abs(hit.distanceAlongMeters - Geodesic.distanceMeters(route.first(), early)) < 1.0)
    }

    @Test
    fun repeatedTerminalCoordinateIsInteriorAtItsEarlierOccurrence() {
        val point = GeoPoint(0.0, 1.0)
        val route = listOf(GeoPoint(0.0, 0.0), point, GeoPoint(1.0, 1.0), point)
        val hit = ExploreIndex(listOf(place("loop", point.lat, point.lon))).passesAlong(route, 130_000.0).single()
        assertTrue(hit.isInterior)
        assertTrue(abs(hit.distanceAlongMeters - Geodesic.distanceMeters(route.first(), point)) < 1.0)
    }

    @Test
    fun cornerCourseUsesOutgoingPositiveSegmentAfterDuplicateWaypoint() {
        val corner = GeoPoint(1.0, 0.0)
        val route = listOf(GeoPoint(0.0, 0.0), corner, corner, GeoPoint(1.0, 1.0), GeoPoint(0.0, 1.0))
        val hit = ExploreIndex(listOf(place("corner", 1.1, -0.1))).passesAlong(route, 130_000.0).single()
        assertTrue(hit.isInterior)
        assertTrue(hit.sideOffsetMeters < 0.0)
        assertTrue(abs(hit.distanceAlongMeters - Geodesic.distanceMeters(route.first(), corner)) < 1.0)
    }
}
