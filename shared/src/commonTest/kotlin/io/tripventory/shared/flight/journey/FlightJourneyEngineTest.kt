package io.tripventory.shared.flight.journey

import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightJourneyEngineTest {
    private val bcn = GeoCoordinate(41.2974, 2.0833)
    private val hel = GeoCoordinate(60.3172, 24.9633)
    private val jfk = GeoCoordinate(40.6413, -73.7781)
    private val lhr = GeoCoordinate(51.4700, -0.4543)
    private val nrt = GeoCoordinate(35.7720, 140.3929)
    private val lax = GeoCoordinate(33.9416, -118.4085)
    private val syd = GeoCoordinate(-33.9399, 151.1753)

    @Test
    fun `european short-haul estimate interpolates position and never fabricates telemetry`() {
        val depMs = 1_766_400_000_000L
        val arrMs = depMs + 3 * 3_600_000L + 30 * 60_000L
        val midMs = depMs + (arrMs - depMs) / 2

        val mid = FlightJourneyEngine.estimateFromSchedule(bcn, hel, depMs, arrMs, midMs)
        assertEquals(FlightJourneyPhase.CRUISING, mid.phase)
        assertEquals(0.5, mid.progressFraction, 1e-4)
        assertTrue(mid.position.latitude in 48.0..54.0, "Midpoint latitude between BCN and HEL should be over Central Europe")
        assertTrue(mid.position.longitude in 10.0..16.0)
        assertTrue(mid.headingDegrees in 25.0..65.0, "BCN→HEL heading is roughly northeast")
        assertEquals(FlightDistanceCalculator.greatCircleKm(bcn, hel), mid.distanceTraveledKm + mid.distanceRemainingKm, 0.5)
    }

    @Test
    fun `intercontinental schedule estimate handles pre-departure and post-arrival clamping`() {
        val depMs = 1_766_400_000_000L
        val arrMs = depMs + 7 * 3_600_000L

        val before = FlightJourneyEngine.estimateFromSchedule(jfk, lhr, depMs, arrMs, depMs - 3_600_000L)
        assertEquals(FlightJourneyPhase.SCHEDULED, before.phase)
        assertEquals(0.0, before.progressFraction, 1e-6)
        assertEquals(jfk, before.position)

        val after = FlightJourneyEngine.estimateFromSchedule(jfk, lhr, depMs, arrMs, arrMs + 3_600_000L)
        assertEquals(FlightJourneyPhase.LANDED, after.phase)
        assertEquals(1.0, after.progressFraction, 1e-6)
        assertEquals(0.0, after.distanceRemainingKm, 1e-6)
    }

    @Test
    fun `antimeridian crossing interpolates smoothly across 180 degrees`() {
        val (mid, heading) = FlightJourneyEngine.interpolateGreatCircle(nrt, lax, 0.5)
        assertTrue(mid.latitude > 42.0, "NRT→LAX great circle arches north over the Pacific")
        assertTrue(abs(mid.longitude) > 155.0, "Midpoint should lie near the antimeridian, got ${mid.longitude}")
        assertTrue(heading in 40.0..135.0)

        val (sydMid, _) = FlightJourneyEngine.interpolateGreatCircle(syd, lax, 0.5)
        assertTrue(sydMid.latitude in -5.0..10.0)
        assertTrue(abs(sydMid.longitude) > 160.0)
    }

    @Test
    fun `computeProgressFromObserved credits origin leg when track starts offshore and skips gaps`() {
        val altDest = GeoCoordinate(51.1481, -0.1903) // LGW diversion
        val track = listOf(
            FlightTrackPointDto("2026-12-22T10:00:00Z", 50.0, -30.0, 10800, 860, 85.0),
            FlightTrackPointDto("2026-12-22T11:00:00Z", 50.8, -18.0, 10900, 870, 88.0),
            FlightTrackPointDto("2026-12-22T12:00:00Z", 51.0, -8.0, 10500, 820, 92.0)
        )
        val observed = GeoCoordinate(51.1, -4.0)
        val result = FlightJourneyEngine.computeProgressFromObserved(jfk, altDest, observed, track)
        assertEquals(DistanceBasis.RECORDED_TRACK, result.distanceBasis)
        assertTrue(result.distanceTraveledKm > 4_800.0, "Origin leg (>3,000 km) must not be dropped, got ${result.distanceTraveledKm}")
        assertTrue(result.progressFraction in 0.85..0.98)
        assertTrue(result.distanceRemainingKm < 350.0)

        val gapped = FlightJourneyEngine.computeProgressFromObserved(jfk, altDest, observed, track, gaps = setOf(1))
        assertTrue(gapped.distanceTraveledKm < result.distanceTraveledKm - 500.0, "Gap segment must be excluded from traveled distance")
        val invalidCoordinate = track[1].copy(latitude = 999.0)
        val acrossInvalid = FlightJourneyEngine.computeProgressFromObserved(
            jfk, altDest, observed, listOf(track[0], invalidCoordinate, track[1], track[2]), gaps = setOf(1)
        )
        assertEquals(gapped, acrossInvalid, "Filtering an invalid point must not hide a gap")
        assertEquals(gapped.distanceTraveledKm + gapped.distanceRemainingKm, gapped.totalDistanceKm, 1e-6)
        assertEquals(gapped.distanceTraveledKm / gapped.totalDistanceKm, gapped.progressFraction, 1e-6)
    }

    @Test
    fun `detectHoldingPattern identifies compact looping track and rejects straight cruise`() {
        val centerLat = 51.47
        val centerLon = -0.45
        val holdingTrack = (0..8).map { i ->
            val angleDeg = i * 50.0
            val rad = angleDeg * kotlin.math.PI / 180.0
            FlightTrackPointDto(
                recordedAtUtc = "2026-12-22T12:0$i:00Z",
                latitude = centerLat + 0.08 * kotlin.math.cos(rad),
                longitude = centerLon + 0.12 * kotlin.math.sin(rad),
                headingDegrees = (angleDeg + 90.0) % 360.0
            )
        }
        assertTrue(FlightJourneyEngine.detectHoldingPattern(holdingTrack))

        val cruiseTrack = (0..8).map { i ->
            FlightTrackPointDto(
                recordedAtUtc = "2026-12-22T12:0$i:00Z",
                latitude = 48.0 + i * 0.5,
                longitude = 5.0 + i * 0.7,
                headingDegrees = 45.0
            )
        }
        assertFalse(FlightJourneyEngine.detectHoldingPattern(cruiseTrack))
    }

    @Test
    fun `replayFrameAt interpolates recorded telemetry and falls back cleanly without inventing altitude`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-22T10:00:00Z", bcn.latitude, bcn.longitude, 0, 260, 35.0, 12.0),
            FlightTrackPointDto("2026-12-22T12:00:00Z", hel.latitude, hel.longitude, 10800, 820, 40.0, 0.0)
        )
        val recordedFrame = FlightJourneyEngine.replayFrameAt(track, emptyList(), 0.5)
        assertNotNull(recordedFrame)
        assertTrue(recordedFrame.fromRecordedTrack)
        assertEquals(5400, recordedFrame.altitudeMeters)
        assertEquals(540, recordedFrame.groundSpeedKmh)
        assertEquals("2026-12-22T11:00:00Z", recordedFrame.recordedAtUtc)

        val fallbackFrame = FlightJourneyEngine.replayFrameAt(emptyList(), listOf(bcn, hel), 0.5)
        assertNotNull(fallbackFrame)
        assertFalse(fallbackFrame.fromRecordedTrack)
        assertNull(fallbackFrame.altitudeMeters)
        assertNull(fallbackFrame.groundSpeedKmh)
        assertNull(fallbackFrame.recordedAtUtc)
    }

    @Test
    fun `distance weighted replay with malformed or nonmonotonic timestamps has no known instant`() {
        val start = FlightTrackPointDto("2026-12-22T10:00:00Z", bcn.latitude, bcn.longitude)
        for (invalidEnd in listOf("invalid", "2026-12-22T09:00:00Z", "2026-12-22T10:00:00Z")) {
            val end = FlightTrackPointDto(invalidEnd, hel.latitude, hel.longitude)
            val frame = assertNotNull(FlightJourneyEngine.replayFrameAt(listOf(start, end), emptyList(), 0.5))
            assertTrue(frame.fromRecordedTrack)
            assertNull(frame.recordedAtUtc)
        }
    }

    @Test
    fun `solarTerminatorCurve spans -180 to 180 within Mercator safe latitude bounds`() {
        val curve = FlightJourneyEngine.solarTerminatorCurve(1_766_412_000_000L, stepDegrees = 5)
        assertTrue(curve.size >= 72)
        assertEquals(-180.0, curve.first().longitude, 1e-6)
        assertEquals(180.0, curve.last().longitude, 1e-6)
        assertTrue(curve.all { it.latitude in -85.0..85.0 && it.latitude.isFinite() })
    }

    @Test
    fun `interpolateGreatCircle handles antipodal and polar arcs without NaN`() {
        val a = GeoCoordinate(0.0, 0.0)
        val antipode = GeoCoordinate(0.0, 180.0)
        val (mid, heading) = FlightJourneyEngine.interpolateGreatCircle(a, antipode, 0.5)
        assertTrue(mid.latitude.isFinite() && mid.longitude.isFinite() && heading.isFinite())
        assertEquals(0.0, FlightJourneyEngine.interpolateGreatCircle(a, antipode, 0.0).first.longitude, 1e-6)
        assertEquals(180.0, FlightJourneyEngine.interpolateGreatCircle(a, antipode, 1.0).first.longitude, 1e-6)

        val (polarMid, _) = FlightJourneyEngine.interpolateGreatCircle(GeoCoordinate(60.0, -10.0), GeoCoordinate(60.0, 170.0), 0.5)
        assertTrue(polarMid.latitude > 80.0, "Cross-polar arc must pass near the North Pole, got ${polarMid.latitude}")
    }

    @Test
    fun `prepareReplay aligns gap indices when track contains invalid coordinates`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-22T10:00:00Z", 50.0, 0.0),
            FlightTrackPointDto("2026-12-22T10:05:00Z", 999.0, 0.0), // invalid dropped
            FlightTrackPointDto("2026-12-22T10:30:00Z", 50.0, 5.0), // gap after dropped point
            FlightTrackPointDto("2026-12-22T10:35:00Z", 50.0, 6.0)
        )
        val rawGaps = setOf(2)
        val replay = FlightJourneyEngine.prepareReplay(track, emptyList(), rawGaps)
        val inFirstSeg = replay(0.25)
        assertNotNull(inFirstSeg)
        assertTrue(inFirstSeg.inGap, "Remapped gap must apply to valid segment (0 -> 1)")
        val inLastSeg = replay(0.95)
        assertNotNull(inLastSeg)
        assertFalse(inLastSeg.inGap)
    }

    @Test
    fun `solarTerminatorCurve keeps daytime hemisphere consistent across equinox`() {
        // March 20 2026 ~14:46 UTC (vernal equinox, declination crosses 0)
        val equinoxMs = kotlin.time.Instant.parse("2026-03-20T14:46:00Z").toEpochMilliseconds()
        val sun = FlightJourneyEngine.subsolarPoint(equinoxMs)
        val curve = FlightJourneyEngine.solarTerminatorCurve(equinoxMs, stepDegrees = 10)
        assertTrue(curve.all { it.latitude in -85.0..85.0 && it.latitude.isFinite() })
        val noonPt = curve.minBy { abs(it.longitude - sun.longitude) }
        if (sun.latitude >= 0.0) {
            assertTrue(noonPt.latitude < 0.0, "When sun is north (nightIsNorth=false), noon longitude terminator edge must lie south, got ${noonPt.latitude}")
        } else {
            assertTrue(noonPt.latitude > 0.0, "When sun is south (nightIsNorth=true), noon longitude terminator edge must lie north, got ${noonPt.latitude}")
        }
    }

    @Test
    fun `app route parses and formats FlightJourney hash`() {
        val id = "11111111-2222-3333-4444-555555555555"
        val route = AppRoute.FlightJourney(id)
        val hash = AppRoutes.toHash(route)
        assertEquals("#/flights/$id/journey", hash)
        assertEquals(route, AppRoutes.parse(hash))
        assertEquals(route, AppRoutes.parse("#/flights/$id/JOURNEY"))
    }
}
