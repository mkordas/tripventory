package io.tripventory.compose.airport

import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.airport.RunwayEndIdentity
import io.tripventory.shared.airport.RunwayReplayOverlay
import io.tripventory.shared.airport.RunwayTrackArchiveRestriction
import io.tripventory.shared.airport.RunwayTrackFreshness
import io.tripventory.shared.airport.RunwayTrackSample
import io.tripventory.shared.airport.RunwayTrackSegment
import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.api.AirportRunwayEndDto
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.earth.EarthImageryKind
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImageryPermissions
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class EarthAirportRunwayTest {
    private fun end(name: String, lat: Double, lon: Double) =
        AirportRunwayEndDto(designator = name, latitude = lat, longitude = lon)

    private val krkRunway = AirportRunwayDto(
        runwayId = "KRK-07-25",
        sourceEdition = "TEST",
        lengthMeters = 2550.0,
        widthMeters = 60.0,
        le = end("07", 50.07549, 19.76765),
        he = end("25", 50.07994, 19.80200),
    )

    private val alcRunway = AirportRunwayDto(
        runwayId = "ALC-10-28",
        sourceEdition = "TEST",
        lengthMeters = 3000.0,
        widthMeters = 45.0,
        le = end("10", 38.28419, -0.57503),
        he = end("28", 38.28019, -0.54132),
    )

    private fun descriptor(sourceId: String, metersPerPixel: Double) = EarthImageryDescriptor(
        sourceId = sourceId,
        edition = "2026-12-29",
        authoritativeUrl = "https://example.invalid/$sourceId",
        accessedAt = Instant.parse("2026-12-29T00:00:00Z"),
        layer = "ortho",
        crs = "EPSG:3857",
        matrixOrder = "EPSG:3857",
        coverage = GeoBounds(-85.0, -180.0, 85.0, 180.0),
        nativeMetersPerPixel = metersPerPixel,
        acquisitionInterval = "2026",
        credit = "Synthetic test source",
        networkDestination = "example.invalid",
        attributionRequired = true,
        rateLimit = null,
        imageryKind = EarthImageryKind.AERIAL,
        permissions = EarthImageryPermissions(
            display = EarthImageryPermissionStatus.ALLOWED,
            memory = EarthImageryPermissionStatus.ALLOWED,
        ),
        editionExpiresAt = Instant.parse("2027-01-01T00:00:00Z"),
    )

    @Test
    fun fitRunwayCameraFramesAllEndpointsAndPreservesScaleOnZoom() {
        val fitted = assertNotNull(fitRunwayCamera(listOf(krkRunway), 600, 420, density = 1f, paddingPx = 52.0))
        val camera = MapCameraState(center = fitted.first, zoom = fitted.second, preventRepeatedWorld = true)
        camera.updateViewport(IntSize(600, 420), density = 1f)
        val transform = CameraRunwayTransform(camera)

        listOf(krkRunway.le, krkRunway.he).forEach { end ->
            val pt = transform.project(GeoPoint(end.latitude!!, end.longitude!!))
            assertTrue(pt.x in 51.0..549.0 && pt.y in 51.0..369.0, "Projected endpoint outside padding: $pt")
        }

        val airportScale = transform.scaleMeters(180.0)
        assertTrue(airportScale * transform.pixelsPerMeter() <= 180.0)

        // Zoom in to close-up scale and verify pixels-per-meter increases while scale bar stays valid.
        val zoomBefore = camera.zoom
        val ppmBefore = transform.pixelsPerMeter()
        camera.moveTo(camera.center, (zoomBefore + 1.5).coerceAtMost(MapCameraState.MAX_ZOOM))
        assertTrue(transform.pixelsPerMeter() > ppmBefore * 2.0)
        assertTrue(transform.scaleMeters(180.0) * transform.pixelsPerMeter() <= 180.0)
    }

    @Test
    fun fitRunwayCameraKeepsAntimeridianRunwayContiguous() {
        val strip = AirportRunwayDto(
            runwayId = "ANTIMERIDIAN",
            sourceEdition = "TEST",
            le = end("09", -17.0, 179.99),
            he = end("27", -17.0, -179.99),
        )
        val fitted = assertNotNull(fitRunwayCamera(listOf(strip), 400, 260, density = 1f, paddingPx = 40.0))
        val camera = MapCameraState(center = fitted.first, zoom = fitted.second, preventRepeatedWorld = true)
        camera.updateViewport(IntSize(400, 260), density = 1f)
        val transform = CameraRunwayTransform(camera)

        val west = transform.project(GeoPoint(-17.0, 179.99))
        val east = transform.project(GeoPoint(-17.0, -179.99))
        assertTrue(west.x < east.x && abs((east.x - west.x) - 320.0) < 2.0, "$west $east")
    }

    @Test
    fun krkAndAlcControlPointsWithinDocumentedUncertaintyAllowOverlay() {
        val uncertainty = documentedSourceUncertaintyMeters(listOf(descriptor("gugik-orto-standard", 0.299)))
        assertEquals(15.0, uncertainty, 1e-6)

        // Independent control points within ~3-6 m of published endpoints (well below 15 m budget).
        val controls = listOf(
            RunwayControlPoint("KRK-07-25", RunwayEndIdentity.LE, GeoPoint(50.07552, 19.76769), "independent-krk-aip"),
            RunwayControlPoint("KRK-07-25", RunwayEndIdentity.HE, GeoPoint(50.07991, 19.80196), "independent-krk-aip"),
            RunwayControlPoint("ALC-10-28", RunwayEndIdentity.LE, GeoPoint(38.28422, -0.57500), "independent-alc-aip"),
            RunwayControlPoint("ALC-10-28", RunwayEndIdentity.HE, GeoPoint(38.28016, -0.54135), "independent-alc-aip"),
        )
        val report = evaluateRunwayAlignment(listOf(krkRunway, alcRunway), controls, uncertainty)

        assertEquals(4, report.residuals.size)
        assertFalse(report.suppressOverlay, "Aligned KRK/ALC endpoints must not suppress overlay")
        assertTrue(report.maxResidualMeters in 1.0..10.0, "Unexpected max residual: ${report.maxResidualMeters}")
        assertTrue(report.rmsResidualMeters > 0.0 && report.rmsResidualMeters <= report.maxResidualMeters)
    }

    @Test
    fun misregisteredEndpointBeyondSourceUncertaintySuppressesOverlay() {
        val uncertainty = documentedSourceUncertaintyMeters(listOf(descriptor("synthetic-ortho", 1.0)))
        val shifted = syntheticOffsetControlPoints(listOf(krkRunway), offsetMeters = 42.0)

        val report = evaluateRunwayAlignment(listOf(krkRunway), shifted, uncertainty)

        assertTrue(report.suppressOverlay, "42 m residual must suppress overlay beyond 15 m uncertainty")
        assertTrue(abs(report.maxResidualMeters - 42.0) < 0.5, "Expected ~42 m residual, got ${report.maxResidualMeters}")
        assertEquals(2, report.residuals.size)
    }

    @Test
    fun documentedSourceUncertaintyScalesWithCoarseImagery() {
        assertEquals(15.0, documentedSourceUncertaintyMeters(emptyList()), 1e-6)
        assertEquals(15.0, documentedSourceUncertaintyMeters(listOf(descriptor("gugik", 0.299))), 1e-6)
        assertEquals(50.0, documentedSourceUncertaintyMeters(listOf(descriptor("sentinel", 10.0))), 1e-6)
    }

    @Test
    fun projectReplayOverlayPreservesTrackGapsAndIsolatedSamples() {
        val fitted = assertNotNull(fitRunwayCamera(listOf(krkRunway), 500, 360, density = 1f, paddingPx = 52.0))
        val camera = MapCameraState(center = fitted.first, zoom = fitted.second, preventRepeatedWorld = true)
        camera.updateViewport(IntSize(500, 360), density = 1f)
        val transform = CameraRunwayTransform(camera)

        val overlay = RunwayReplayOverlay(
            flightId = "FL-SYNTH-1",
            positionSource = PositionSource.RECORDED_TRAJECTORY,
            providerCode = "WINGBITS",
            isSynthetic = false,
            archiveState = "SAVED",
            archiveRestriction = RunwayTrackArchiveRestriction.SAVED,
            freshness = RunwayTrackFreshness.HISTORICAL,
            segments = listOf(
                RunwayTrackSegment(
                    samples = listOf(
                        RunwayTrackSample(GeoPoint(50.0740, 19.7600), "2026-12-28T10:00:00Z", isObservedSample = true),
                        RunwayTrackSample(GeoPoint(50.0755, 19.7680), "2026-12-28T10:00:10Z", isObservedSample = true),
                    ),
                    precededByGap = false,
                ),
                RunwayTrackSegment(
                    samples = listOf(
                        RunwayTrackSample(GeoPoint(50.0785, 19.7920), "2026-12-28T10:08:00Z", isObservedSample = true),
                        RunwayTrackSample(GeoPoint(50.0802, 19.8050), "2026-12-28T10:08:10Z", isObservedSample = true),
                    ),
                    precededByGap = true,
                ),
            ),
            isolatedSamples = listOf(
                RunwayTrackSample(GeoPoint(50.0770, 19.7800), "2026-12-28T10:04:00Z", isObservedSample = true),
            ),
            sourceSampleCount = 5,
            observedSamplesInViewport = 5,
            gapSplitCount = 1,
            canPersistTrack = true,
            blockedReason = null,
        )

        val projected = projectReplayOverlay(overlay, transform)
        assertEquals(2, projected.segments.size, "Gap-separated segments must stay distinct and never be bridged")
        assertEquals(2, projected.segments[0].size)
        assertEquals(2, projected.segments[1].size)
        assertEquals(1, projected.isolatedPoints.size)
        assertEquals(1, projected.gapSplitCount)
        assertFalse(overlay.claimsActualRunway)
        assertFalse(overlay.actualRunwayBadgeAllowed)
    }
}
