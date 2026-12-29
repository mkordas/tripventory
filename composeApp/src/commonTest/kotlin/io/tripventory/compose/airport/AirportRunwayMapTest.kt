package io.tripventory.compose.airport

import androidx.compose.ui.geometry.Rect
import io.tripventory.shared.airport.RunwayEndIdentity
import io.tripventory.shared.airport.RunwayOverlay
import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import io.tripventory.shared.explore.GeoPoint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportRunwayMapTest {
    private fun end(name: String?, lat: Double?, lon: Double?) =
        AirportRunwayEndDto(designator = name, latitude = lat, longitude = lon)

    private val eastWest = AirportRunwayDto(
        "1", "TEST", le = end("09", 50.0, 19.98), he = end("27", 50.0, 20.02),
    )
    private val crossing = AirportRunwayDto(
        "2", "TEST", le = end("18", 50.01, 20.0), he = end("36", 49.99, 20.0),
    )

    @Test
    fun closedAndUnpositionedStripsCannotBeChosen() {
        val closed = eastWest.copy(runwayId = "3", closed = true)
        val unpositioned = crossing.copy(runwayId = "4", he = end("36", null, null))
        val runways = listOf(eastWest, closed, unpositioned)

        assertEquals(listOf("1"), drawableRunways(runways).map { it.runwayId })
        assertEquals(1, unmappedRunwayCount(runways))
    }

    @Test
    fun wholeAirportFitsInsideThePaddedFrame() {
        val frame = assertNotNull(RunwayFrame.fit(listOf(eastWest, crossing), 400.0, 250.0, 40.0))

        listOf(eastWest, crossing).flatMap { listOf(it.le, it.he) }.forEach {
            val point = frame.project(GeoPoint(it.latitude!!, it.longitude!!))
            assertTrue(point.x in 39.9..360.1 && point.y in 39.9..210.1, "$point")
        }
        assertTrue(frame.scaleMeters(120.0) * frame.pixelsPerMeter <= 120.0)
    }

    @Test
    fun antimeridianStripStaysInOnePiece() {
        val strip = AirportRunwayDto(
            "5", "TEST", le = end("09", -17.0, 179.99), he = end("27", -17.0, -179.99),
        )
        val frame = assertNotNull(RunwayFrame.fit(listOf(strip), 400.0, 250.0, 40.0))

        val west = frame.project(GeoPoint(-17.0, 179.99))
        val east = frame.project(GeoPoint(-17.0, -179.99))
        assertTrue(west.x < east.x && abs(east.x - west.x - 320.0) < 1.0, "$west $east")
    }

    @Test
    fun tapPicksTheNearestEndAndIgnoresTheCrossing() {
        val frame = assertNotNull(RunwayFrame.fit(listOf(eastWest, crossing), 400.0, 250.0, 40.0))
        val shapes = listOf(eastWest, crossing).mapNotNull { RunwayOverlay.project(it, RunwayEndIdentity.LE, frame) }
        val north = frame.project(GeoPoint(50.01, 20.0))

        assertEquals(RunwayEndChoice("2", RunwayEndIdentity.LE), nearestRunwayEnd(shapes, north.x + 5, north.y, 28.0))
        assertNull(nearestRunwayEnd(shapes, 200.0, 125.0, 28.0))
    }

    @Test
    fun displacedLabelTakesPriorityOverNearbyPhysicalEndpoint() {
        val frame = assertNotNull(RunwayFrame.fit(listOf(eastWest, crossing), 400.0, 250.0, 40.0))
        val shapes = listOf(eastWest, crossing).mapNotNull { RunwayOverlay.project(it, RunwayEndIdentity.LE, frame) }
        val north = frame.project(GeoPoint(50.01, 20.0))
        val displayed = RunwayEndChoice("1", RunwayEndIdentity.HE)
        val labels = listOf(Rect(180f, 20f, 220f, 60f) to displayed)
        assertEquals(displayed, nearestRunwayEnd(shapes, north.x, north.y, 32.0, labels))
        assertEquals(displayed, nearestRunwayEnd(shapes, 181.0, 21.0, 8.0, labels))
        assertNull(nearestRunwayEnd(shapes, 200.0, 125.0, 32.0, labels))
    }

    @Test
    fun repeatedDesignatorGetsItsRowInTheTag() {
        val twin = eastWest.copy(runwayId = "6")

        assertEquals("airport-runway-end-09", runwayEndTag(listOf(eastWest), eastWest, RunwayEndIdentity.LE))
        assertEquals("airport-runway-end-09-6", runwayEndTag(listOf(eastWest, twin), twin, RunwayEndIdentity.LE))
    }
}
