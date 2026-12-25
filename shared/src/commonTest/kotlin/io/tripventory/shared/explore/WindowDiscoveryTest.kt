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
            // Keep the west sight physically farther; equal distances can differ by roundoff.
            place.copy(id = "west", lat = 0.0, lon = 179.84),
            place.copy(id = "east", lat = 0.0, lon = -179.95)
        ))
        fun sights(side: WindowSide?) = index.windowViews(GeoPoint(0.0, 179.95), 0.0, 220.0, 10000.0, side)
        assertEquals(listOf("east", "west"), sights(null).map { it.place.id })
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
    fun finalLiveWindowBoundaries() {
        val place = syntheticCatalogue(42, 1).first()
        val natural = place.copy(
            id = "natural",
            lat = 0.0,
            lon = 0.5392,
            unescoKind = UnescoKind.NATURAL,
        )
        val index = ExploreIndex(listOf(natural))
        val origin = GeoPoint(0.0, 0.0)

        assertEquals(WindowSide.BELOW, windowSide(90.0, 0.0, 1_499.9))
        assertEquals(WindowSide.LEFT, windowSide(90.0, 0.0, 1_500.0))

        val atBoundary = index.windowViews(origin, 90.0, 100.0, 10_000.0, null).single()
        assertEquals(WindowSide.AHEAD, atBoundary.side)
        assertEquals(600, atBoundary.secondsToClosest)

        val pastBoundary = ExploreIndex(listOf(natural.copy(id = "past-boundary", lon = 0.5401)))
            .windowViews(origin, 90.0, 100.0, 10_000.0, null)
            .single()
        assertEquals(WindowSide.AHEAD, pastBoundary.side)
        assertEquals(null, pastBoundary.secondsToClosest)
        assertTrue(pastBoundary.closestMeters > 59_000.0)

        val withoutHeading = index.windowViews(origin, null, 100.0, 10_000.0, null).single()
        assertEquals(WindowSide.UNKNOWN, withoutHeading.side)
        assertEquals(null, withoutHeading.secondsToClosest)

        val atCruise = index.windowViews(origin, 90.0, null, 10_000.0, null).single()
        assertEquals(WindowSide.AHEAD, atCruise.side)
        assertTrue(atCruise.closestMeters < 60_100.0)

        val farNatural = ExploreIndex(
            listOf(natural.copy(id = "far", lon = 0.7185))
        )
        assertTrue(farNatural.windowViews(origin, 90.0, null, null, null).isEmpty())
        val farAtCruise = farNatural.windowViews(origin, 90.0, null, 10_000.0, null).single()
        assertEquals(WindowSide.AHEAD, farAtCruise.side)
        assertTrue(farAtCruise.closestMeters in 79_500.0..80_500.0)
    }

    @Test
    fun solarCrossingsAtEquatorAndMidnightSun() {
        val now = Instant.parse("2026-06-21T00:00:00Z").toEpochMilliseconds()
        val equator = horizonEvents(GeoPoint(0.0, 0.0), now)
        assertEquals(listOf(true, false), equator.map { it.rising })
        val dateLine = horizonEvents(GeoPoint(0.0, 180.0), now)
        // UTC midnight is approximately local solar noon at 180°, so sunset comes first.
        assertEquals(listOf(false, true), dateLine.map { it.rising })
        assertTrue(dateLine.first().epochMs < dateLine.last().epochMs)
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
