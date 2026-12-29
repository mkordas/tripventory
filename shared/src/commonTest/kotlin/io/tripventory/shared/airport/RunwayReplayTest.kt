package io.tripventory.shared.airport

import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyProgressDto
import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunwayReplayTest {
    private val krkViewport = GeoBounds(south = 50.060, west = 19.760, north = 50.090, east = 19.840)
    private val krkCentre = GeoPoint(50.075, 19.800)

    @Test
    fun `two close parallel strips with an observed track never produce an actual runway badge`() {
        val north = parallelStrip(id = "n", latShift = 0.0009, le = "07L", he = "25R")
        val south = parallelStrip(id = "s", latShift = -0.0009, le = "07R", he = "25L")
        val camera = localCamera(krkCentre, metersPerPixel = 4.0)
        val strips = RunwayOverlay.projectAll(listOf(north, south), RunwayEndIdentity.LE, camera)
        assertEquals(listOf("n", "s"), strips.map { it.runwayId })

        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.065, 19.740),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.070, 19.780),
            FlightTrackPointDto("2026-12-20T12:02:00Z", 50.075, 19.800),
            FlightTrackPointDto("2026-12-20T12:03:00Z", 50.080, 19.820),
            FlightTrackPointDto("2026-12-20T12:04:00Z", 50.085, 19.860)
        )
        val journey = journey(
            positionSource = "LIVE_OBSERVED",
            archiveState = "NONE",
            evaluatedAtUtc = "2026-12-20T12:05:00Z",
            track = track
        )

        val overlay = RunwayReplay.overlay(journey, krkViewport, camera)
        assertEquals(PositionSource.LIVE_OBSERVED, overlay.positionSource)
        assertEquals(RunwayTrackFreshness.FRESH, overlay.freshness)
        assertFalse(overlay.isStale)
        assertFalse(overlay.claimsActualRunway)
        assertFalse(overlay.actualRunwayBadgeAllowed)
        assertFalse(overlay.persistDerivedRunwaySelection)
        assertFalse(overlay.canPersistTrack)
        assertNull(overlay.blockedReason)
        assertEquals(1, overlay.segments.size)
        val segment = overlay.segments.single()
        assertEquals(5, segment.samples.size)
        assertFalse(segment.samples.first().isObservedSample)
        assertNull(segment.samples.first().recordedAtUtc)
        assertFalse(segment.samples.last().isObservedSample)
        assertNull(segment.samples.last().recordedAtUtc)
        assertEquals(3, overlay.observedSamplesInViewport)
        assertTrue(segment.samples.all { it.screenPoint != null })
        assertEquals(camera.project(GeoPoint(50.075, 19.800)), segment.samples[2].screenPoint)
    }

    @Test
    fun `isolated single point stays isolated and never produces an actual runway badge`() {
        val single = journey(
            positionSource = "RECORDED_TRAJECTORY",
            archiveState = "SAVED",
            providerCode = "WINGBITS",
            track = listOf(FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.800))
        )
        val overlay = RunwayReplay.overlay(single, krkViewport)
        assertTrue(overlay.segments.isEmpty())
        assertEquals(1, overlay.isolatedSamples.size)
        assertTrue(overlay.isolatedSamples.single().isObservedSample)
        assertEquals("2026-12-20T12:00:00Z", overlay.isolatedSamples.single().recordedAtUtc)
        assertFalse(overlay.canPersistTrack)
        assertFalse(overlay.claimsActualRunway)
        assertFalse(overlay.actualRunwayBadgeAllowed)
        assertFalse(overlay.persistDerivedRunwaySelection)

        val gapIsolated = journey(
            positionSource = "RECORDED_TRAJECTORY",
            archiveState = "SESSION",
            track = listOf(
                FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.700),
                FlightTrackPointDto("2026-12-20T12:15:00Z", 50.075, 19.800),
                FlightTrackPointDto("2026-12-20T12:30:00Z", 50.075, 19.900)
            )
        )
        val gapOverlay = RunwayReplay.overlay(gapIsolated, krkViewport)
        assertTrue(gapOverlay.segments.isEmpty())
        assertEquals(1, gapOverlay.isolatedSamples.size)
        assertEquals(2, gapOverlay.gapSplitCount)
        assertEquals(RunwayTrackArchiveRestriction.SESSION_ONLY, gapOverlay.archiveRestriction)
        assertFalse(gapOverlay.canPersistTrack)
        assertFalse(gapOverlay.actualRunwayBadgeAllowed)
    }

    @Test
    fun `stale live and last known tracks stay marked stale and never badge a runway`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.072, 19.785),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.078, 19.815)
        )
        val staleLive = RunwayReplay.overlay(
            journey(
                positionSource = "LIVE_OBSERVED",
                archiveState = "NONE",
                evaluatedAtUtc = "2026-12-20T12:10:00Z",
                track = track
            ),
            krkViewport
        )
        assertEquals(PositionSource.LIVE_OBSERVED, staleLive.positionSource)
        assertEquals(RunwayTrackFreshness.STALE, staleLive.freshness)
        assertTrue(staleLive.isStale)
        assertEquals(1, staleLive.segments.size)
        assertFalse(staleLive.claimsActualRunway)
        assertFalse(staleLive.actualRunwayBadgeAllowed)

        val lastKnown = RunwayReplay.overlay(
            journey(
                positionSource = "LAST_KNOWN",
                archiveState = "NONE",
                evaluatedAtUtc = "2026-12-20T12:02:00Z",
                track = track
            ),
            krkViewport
        )
        assertEquals(PositionSource.LAST_KNOWN, lastKnown.positionSource)
        assertEquals(RunwayTrackFreshness.STALE, lastKnown.freshness)
        assertTrue(lastKnown.isStale)
        assertFalse(lastKnown.claimsActualRunway)
        assertFalse(lastKnown.actualRunwayBadgeAllowed)
    }

    @Test
    fun `restricted and unknown archives withhold samples and never badge a runway`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.072, 19.785),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.078, 19.815)
        )
        for (state in listOf("RESTRICTED", "PARTNER_RESTRICTED")) {
            val overlay = RunwayReplay.overlay(
                journey(
                    positionSource = "RECORDED_TRAJECTORY",
                    archiveState = state,
                    providerCode = "WINGBITS",
                    track = track
                ),
                krkViewport
            )
            assertEquals(state, overlay.archiveState)
            assertEquals(RunwayReplayBlockReason.RESTRICTED_ARCHIVE, overlay.blockedReason)
            assertTrue(overlay.segments.isEmpty())
            assertTrue(overlay.isolatedSamples.isEmpty())
            assertEquals(0, overlay.observedSamplesInViewport)
            assertFalse(overlay.hasOverlayGeometry)
            assertFalse(overlay.canPersistTrack)
            assertFalse(overlay.claimsActualRunway)
            assertFalse(overlay.actualRunwayBadgeAllowed)
            assertFalse(overlay.persistDerivedRunwaySelection)
        }
    }

    @Test
    fun `non observed sources are blocked and provenance is preserved`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.072, 19.785),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.078, 19.815)
        )
        for (source in listOf("ESTIMATED", "ESTIMATED_HISTORICAL_ROUTE", "UNAVAILABLE", "FUTURE_UNKNOWN")) {
            val overlay = RunwayReplay.overlay(
                journey(
                    positionSource = source,
                    archiveState = "SAVED",
                    providerCode = "WINGBITS",
                    track = track
                ),
                krkViewport
            )
            assertEquals(RunwayReplayBlockReason.NON_OBSERVED_SOURCE, overlay.blockedReason)
            assertTrue(overlay.segments.isEmpty())
            assertFalse(overlay.canPersistTrack)
            assertFalse(overlay.actualRunwayBadgeAllowed)
        }
    }

    @Test
    fun `saved wingbits track allows track archive only when non synthetic and not cancelled`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.072, 19.785),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.078, 19.815)
        )
        val saved = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SAVED", providerCode = "WINGBITS", track = track),
            krkViewport
        )
        assertTrue(saved.canPersistTrack)
        assertEquals(RunwayTrackArchiveRestriction.SAVED, saved.archiveRestriction)
        assertEquals(RunwayTrackFreshness.HISTORICAL, saved.freshness)
        assertFalse(saved.persistDerivedRunwaySelection)
        assertFalse(saved.actualRunwayBadgeAllowed)

        val synthetic = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SAVED", providerCode = "WINGBITS", isSynthetic = true, track = track),
            krkViewport
        )
        assertTrue(synthetic.isSynthetic)
        assertFalse(synthetic.canPersistTrack)

        val otherProvider = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SAVED", providerCode = "AERODATABOX", track = track),
            krkViewport
        )
        assertEquals("AERODATABOX", otherProvider.providerCode)
        assertFalse(otherProvider.canPersistTrack)

        val cancelled = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SAVED", providerCode = "WINGBITS", status = "CANCELLED", track = track),
            krkViewport
        )
        assertFalse(cancelled.canPersistTrack)
    }

    @Test
    fun `timestamp gaps invalid timestamps and non increasing times split segments`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.070, 19.775),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.072, 19.785),
            // > 10 minute gap
            FlightTrackPointDto("2026-12-20T12:12:00Z", 50.075, 19.795),
            FlightTrackPointDto("2026-12-20T12:13:00Z", 50.077, 19.805),
            // non-increasing timestamp
            FlightTrackPointDto("2026-12-20T12:13:00Z", 50.079, 19.815),
            FlightTrackPointDto("2026-12-20T12:14:00Z", 50.081, 19.825),
            // invalid timestamp
            FlightTrackPointDto("not-a-time", 50.083, 19.830),
            FlightTrackPointDto("2026-12-20T12:16:00Z", 50.085, 19.835)
        )
        val overlay = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SAVED", providerCode = "WINGBITS", track = track),
            krkViewport
        )
        assertEquals(4, overlay.gapSplitCount)
        assertEquals(3, overlay.segments.size)
        assertFalse(overlay.segments[0].precededByGap)
        assertTrue(overlay.segments[1].precededByGap)
        assertTrue(overlay.segments[2].precededByGap)
        assertEquals(2, overlay.isolatedSamples.size)
        assertEquals(8, overlay.observedSamplesInViewport)
    }

    @Test
    fun `exiting and reentering viewport never bridges outside the box`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.780),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.075, 19.860),
            FlightTrackPointDto("2026-12-20T12:02:00Z", 50.078, 19.820)
        )
        val overlay = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SESSION", track = track),
            krkViewport
        )
        assertEquals(2, overlay.segments.size)
        assertEquals(2, overlay.observedSamplesInViewport)
        assertTrue(overlay.segments[0].samples.first().isObservedSample)
        assertFalse(overlay.segments[0].samples.last().isObservedSample)
        assertEquals(19.840, overlay.segments[0].samples.last().point.lon, 1e-6)
        assertFalse(overlay.segments[1].samples.first().isObservedSample)
        assertEquals(19.840, overlay.segments[1].samples.first().point.lon, 1e-6)
        assertTrue(overlay.segments[1].samples.last().isObservedSample)
    }

    @Test
    fun `transit segment crossing viewport emits only clipped vertices with no observed samples`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.700),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.075, 19.900)
        )
        val overlay = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "NONE", track = track),
            krkViewport
        )
        assertEquals(1, overlay.segments.size)
        assertEquals(0, overlay.observedSamplesInViewport)
        val samples = overlay.segments.single().samples
        assertEquals(2, samples.size)
        assertFalse(samples[0].isObservedSample)
        assertFalse(samples[1].isObservedSample)
        assertNull(samples[0].recordedAtUtc)
        assertNull(samples[1].recordedAtUtc)
        assertEquals(19.760, samples[0].point.lon, 1e-6)
        assertEquals(19.840, samples[1].point.lon, 1e-6)
    }

    @Test
    fun `antimeridian viewport clips crossing track locally`() {
        val viewport = GeoBounds(south = 11.98, west = 179.95, north = 12.02, east = -179.95)
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 12.0, 179.90),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 12.0, 179.99),
            FlightTrackPointDto("2026-12-20T12:02:00Z", 12.0, -179.99),
            FlightTrackPointDto("2026-12-20T12:03:00Z", 12.0, -179.90)
        )
        val camera = localCamera(GeoPoint(12.0, 180.0), metersPerPixel = 8.0)
        val overlay = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "SESSION", track = track),
            viewport,
            camera
        )
        assertEquals(1, overlay.segments.size)
        assertEquals(2, overlay.observedSamplesInViewport)
        val samples = overlay.segments.single().samples
        assertEquals(4, samples.size)
        assertEquals(179.95, samples.first().point.lon, 1e-6)
        assertEquals(-179.95, samples.last().point.lon, 1e-6)
        val startPx = assertNotNull(samples.first().screenPoint)
        val endPx = assertNotNull(samples.last().screenPoint)
        assertTrue(startPx.distanceTo(endPx) < 2000.0)
    }

    @Test
    fun `invalid coordinates break runs without bridging across corrupt points`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.070, 19.780),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.072, 19.790),
            FlightTrackPointDto("2026-12-20T12:02:00Z", Double.NaN, 19.800),
            FlightTrackPointDto("2026-12-20T12:03:00Z", 50.078, 19.810),
            FlightTrackPointDto("2026-12-20T12:04:00Z", 50.080, 19.820)
        )
        val overlay = RunwayReplay.overlay(
            journey("RECORDED_TRAJECTORY", "NONE", track = track),
            krkViewport
        )
        assertEquals(2, overlay.segments.size)
        assertFalse(overlay.segments[0].precededByGap)
        assertTrue(overlay.segments[1].precededByGap)
        assertEquals(4, overlay.observedSamplesInViewport)
    }

    @Test
    fun `boundary lying points do not emit synthetic duplicate vertices or degenerate segments`() {
        // Exit from west edge: stays isolated instead of [observed, synthetic].
        val exitFromEdge = RunwayReplay.overlay(
            journey(
                "RECORDED_TRAJECTORY", "NONE",
                track = listOf(
                    FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.760),
                    FlightTrackPointDto("2026-12-20T12:01:00Z", 50.075, 19.700)
                )
            ),
            krkViewport
        )
        assertTrue(exitFromEdge.segments.isEmpty())
        assertEquals(1, exitFromEdge.isolatedSamples.size)
        assertTrue(exitFromEdge.isolatedSamples.single().isObservedSample)

        // Enter to west edge: stays isolated instead of [synthetic, observed].
        val enterToEdge = RunwayReplay.overlay(
            journey(
                "RECORDED_TRAJECTORY", "NONE",
                track = listOf(
                    FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.700),
                    FlightTrackPointDto("2026-12-20T12:01:00Z", 50.075, 19.760)
                )
            ),
            krkViewport
        )
        assertTrue(enterToEdge.segments.isEmpty())
        assertEquals(1, enterToEdge.isolatedSamples.size)
        assertTrue(enterToEdge.isolatedSamples.single().isObservedSample)

        // Pass through east edge: no trailing synthetic duplicate.
        val passThroughEdge = RunwayReplay.overlay(
            journey(
                "RECORDED_TRAJECTORY", "NONE",
                track = listOf(
                    FlightTrackPointDto("2026-12-20T12:00:00Z", 50.075, 19.800),
                    FlightTrackPointDto("2026-12-20T12:01:00Z", 50.075, 19.840),
                    FlightTrackPointDto("2026-12-20T12:02:00Z", 50.075, 19.900)
                )
            ),
            krkViewport
        )
        val samples = passThroughEdge.segments.single().samples
        assertEquals(2, samples.size)
        assertTrue(samples.all { it.isObservedSample })
        assertEquals(19.840, samples.last().point.lon, 1e-9)

        // Grazing a single viewport corner outside-to-outside emits nothing.
        val cornerGraze = RunwayReplay.overlay(
            journey(
                "RECORDED_TRAJECTORY", "NONE",
                track = listOf(
                    FlightTrackPointDto("2026-12-20T12:00:00Z", 50.080, 19.750),
                    FlightTrackPointDto("2026-12-20T12:01:00Z", 50.100, 19.770)
                )
            ),
            krkViewport
        )
        assertTrue(cornerGraze.segments.isEmpty())
        assertTrue(cornerGraze.isolatedSamples.isEmpty())
        assertEquals(RunwayReplayBlockReason.NO_SAMPLES_IN_VIEWPORT, cornerGraze.blockedReason)
    }

    @Test
    fun `invalid viewport limit unavailable archives and freshness boundaries behave strictly`() {
        val track = listOf(
            FlightTrackPointDto("2026-12-20T12:00:00Z", 50.072, 19.785),
            FlightTrackPointDto("2026-12-20T12:01:00Z", 50.078, 19.815)
        )
        for (bad in listOf(
            GeoBounds(south = 50.100, west = 19.760, north = 50.060, east = 19.840),
            GeoBounds(south = Double.NaN, west = 19.760, north = 50.090, east = 19.840)
        )) {
            val overlay = RunwayReplay.overlay(
                journey("RECORDED_TRAJECTORY", "SAVED", providerCode = "WINGBITS", track = track),
                bad
            )
            assertEquals(RunwayReplayBlockReason.NO_SAMPLES_IN_VIEWPORT, overlay.blockedReason)
            assertFalse(overlay.hasOverlayGeometry)
        }

        for (state in listOf("LIMIT", "UNAVAILABLE")) {
            val overlay = RunwayReplay.overlay(
                journey("RECORDED_TRAJECTORY", state, providerCode = "WINGBITS", track = track),
                krkViewport
            )
            assertEquals(state, overlay.archiveState)
            assertFalse(overlay.canPersistTrack)
            assertFalse(overlay.actualRunwayBadgeAllowed)
        }

        val at300s = RunwayReplay.overlay(
            journey("LIVE_OBSERVED", "NONE", evaluatedAtUtc = "2026-12-20T12:06:00Z", track = track),
            krkViewport
        )
        assertEquals(RunwayTrackFreshness.FRESH, at300s.freshness)

        val at301s = RunwayReplay.overlay(
            journey("LIVE_OBSERVED", "NONE", evaluatedAtUtc = "2026-12-20T12:06:01Z", track = track),
            krkViewport
        )
        assertEquals(RunwayTrackFreshness.STALE, at301s.freshness)

        val futureSample = RunwayReplay.overlay(
            journey("LIVE_OBSERVED", "NONE", evaluatedAtUtc = "2026-12-20T12:00:30Z", track = track),
            krkViewport
        )
        assertEquals(RunwayTrackFreshness.UNKNOWN, futureSample.freshness)
    }

    private fun journey(
        positionSource: String,
        archiveState: String,
        providerCode: String? = "OPENSKY",
        isSynthetic: Boolean = false,
        status: String = "COMPLETED",
        evaluatedAtUtc: String = "2026-12-20T12:05:00Z",
        track: List<FlightTrackPointDto>
    ) = FlightJourneyDto(
        flightId = "f-tv1219",
        status = status,
        positionSource = positionSource,
        phase = "LANDED",
        providerCode = providerCode,
        flownTrack = track,
        progress = FlightJourneyProgressDto(distanceBasis = "RECORDED_TRACK"),
        isSynthetic = isSynthetic,
        evaluatedAtUtc = evaluatedAtUtc,
        archiveState = archiveState
    )

    private fun parallelStrip(id: String, latShift: Double, le: String, he: String) = AirportRunwayDto(
        runwayId = id,
        sourceEdition = "2026-12",
        lengthMeters = 2550.0,
        widthMeters = 45.0,
        closed = false,
        le = AirportRunwayEndDto(le, 50.070 + latShift, 19.780, trueHeadingDegrees = 70.5),
        he = AirportRunwayEndDto(he, 50.080 + latShift, 19.820, trueHeadingDegrees = 250.5)
    )

    private fun localCamera(centre: GeoPoint, metersPerPixel: Double) = RunwayCameraTransform { point ->
        var deltaLon = Geodesic.normalizeLon(point.lon) - Geodesic.normalizeLon(centre.lon)
        if (deltaLon > 180.0) deltaLon -= 360.0
        if (deltaLon < -180.0) deltaLon += 360.0
        val deltaLat = point.lat - centre.lat
        val metersPerDegLat = Geodesic.EARTH_RADIUS_M * PI / 180.0
        val metersPerDegLon = metersPerDegLat * cos(centre.lat * PI / 180.0)
        RunwayScreenPoint(
            x = deltaLon * metersPerDegLon / metersPerPixel,
            y = -deltaLat * metersPerDegLat / metersPerPixel
        )
    }
}
