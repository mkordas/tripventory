package io.tripventory.shared.explore

import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class WindowDiscoveryTest {
    @Test
    fun windowFilterAcrossDateLine() {
        val place = syntheticCatalogue(42, 1).first()
        val index = ExploreIndex(listOf(
            place.copy(id = "west", lat = 0.0, lon = 179.85),
            place.copy(id = "east", lat = 0.0, lon = -179.95)
        ))
        fun sights(side: WindowSide?) = index.windowViews(GeoPoint(0.0, 179.95), 0.0, 220.0, 10000.0, side)
        assertEquals(2, sights(null).size)
        assertEquals("west", sights(WindowSide.LEFT).single().place.id)
        assertEquals("east", sights(WindowSide.RIGHT).single().place.id)
    }

    @Test
    fun directionWrapAndUncertainFlight() {
        assertEquals(WindowSide.LEFT, windowSide(5.0, 275.0, 8000.0))
        assertEquals(WindowSide.RIGHT, windowSide(350.0, 80.0, 8000.0))
        assertEquals(WindowSide.AHEAD, windowSide(355.0, 5.0, 8000.0))
        assertEquals(WindowSide.BELOW, windowSide(null, 5.0, 400.0))
        assertEquals(WindowSide.UNKNOWN, windowSide(null, 5.0, 9000.0))
        assertEquals(WindowSide.BEHIND, windowSide(90.0, 270.0, 9000.0))
    }

    @Test
    fun solarCrossingsAtEquatorAndMidnightSun() {
        val now = Instant.parse("2026-06-21T00:00:00Z").toEpochMilliseconds()
        val equator = horizonEvents(GeoPoint(0.0, 0.0), now)
        assertEquals(listOf(true, false), equator.map { it.rising })
        assertTrue(equator.first().epochMs - now in 5L * 3600000..7L * 3600000)
        assertTrue(horizonEvents(GeoPoint(80.0, 20.0), now).isEmpty())
        assertTrue(horizonEvents(GeoPoint(-80.0, 20.0), now).isEmpty())
        assertTrue(horizonEvents(GeoPoint(0.0, 0.0), now, 10000.0).first().epochMs < equator.first().epochMs)
    }

    @Test
    fun historicalGapIsNotDistanceOrObservedTelemetry() {
        val points = listOf(
            FlightTrackPointDto("2026-06-21T11:00:00Z", 50.0, 10.0),
            FlightTrackPointDto("2026-06-21T11:01:00Z", 50.0, 10.1),
            FlightTrackPointDto("2026-06-21T11:40:00Z", 50.0, 15.0)
        )
        val gaps = FlightJourneyEngine.gapIndices(points)
        assertEquals(setOf(2), gaps)
        assertTrue(FlightJourneyEngine.polylineDistanceKm(points, gaps) in 6.0..8.0)
        val frame = checkNotNull(FlightJourneyEngine.replayFrameAt(points, emptyList(), 0.5, gaps))
        assertTrue(frame.inGap)
        assertEquals("2026-06-21T11:20:00Z", frame.recordedAtUtc)
    }
}
