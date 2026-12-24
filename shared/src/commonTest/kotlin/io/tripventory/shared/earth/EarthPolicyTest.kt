package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

class EarthPolicyTest {
    private val now = Instant.parse("2026-12-24T12:00:00Z")
    private val coverage = GeoBounds(south = 45.0, west = 5.0, north = 55.0, east = 25.0)
    private val requestedArea = GeoBounds(south = 48.0, west = 10.0, north = 52.0, east = 20.0)
    private val descriptor = EarthImageryDescriptor(
        sourceId = "nasa-gibs",
        edition = "2026-12",
        authoritativeUrl = "https://example.com/capabilities",
        accessedAt = Instant.parse("2026-12-20T00:00:00Z"),
        layer = "BlueMarble",
        crs = "EPSG:3857",
        matrixOrder = "GoogleMapsCompatible",
        coverage = coverage,
        nativeMetersPerPixel = 10.0,
        acquisitionInterval = "2026-01/2026-06",
        credit = "NASA",
        networkDestination = "example.com",
        attributionRequired = true,
        rateLimit = "1 request/second",
        imageryKind = EarthImageryKind.SATELLITE,
        permissions = EarthImageryPermissions(display = EarthImageryPermissionStatus.ALLOWED),
        editionExpiresAt = Instant.parse("2026-12-25T00:00:00Z"),
    )
    private val request = EarthImageryRequest(
        sourceId = "nasa-gibs",
        edition = "2026-12",
        layer = "BlueMarble",
        matrix = "GoogleMapsCompatible",
        zoom = 7,
        x = 60,
        y = 40,
        density = "1x",
        style = "natural",
    )

    @Test
    fun displayOnlySourceFailsExportAndRegionRequests() {
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.PERMISSION_NOT_ALLOWED),
            EarthPolicy.resolve(descriptor, request, EarthImageryUse.MODIFIED_VIDEO, requestedArea, now),
        )
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.PERMISSION_NOT_ALLOWED),
            EarthPolicy.resolve(descriptor, request, EarthImageryUse.REGION, requestedArea, now),
        )
    }

    @Test
    fun unknownUseAlwaysFailsClosed() {
        val permissive = descriptor.copy(
            permissions = EarthImageryPermissions.from(mapOf(EarthImageryUse.UNKNOWN to EarthImageryPermissionStatus.ALLOWED)),
        )

        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.UNKNOWN_USE),
            EarthPolicy.resolve(permissive, request, EarthImageryUse.UNKNOWN, requestedArea, now),
        )
    }

    @Test
    fun editionStyleAndDensityIsolateCacheEntries() {
        assertNotEquals(request.cacheKey, request.copy(edition = "2026-11").cacheKey)
        assertNotEquals(request.cacheKey, request.copy(style = "streets").cacheKey)
        assertNotEquals(request.cacheKey, request.copy(density = "2x").cacheKey)
    }

    @Test
    fun allowedUseRequiresPermissionUnexpiredEditionAndCoverage() {
        assertEquals(
            EarthImageryDecision.Allowed(descriptor, request, EarthImageryUse.DISPLAY, requestedArea),
            EarthPolicy.resolve(descriptor, request, EarthImageryUse.DISPLAY, requestedArea, now),
        )

        val denied = descriptor.copy(
            permissions = EarthImageryPermissions(display = EarthImageryPermissionStatus.DENIED),
        )
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.PERMISSION_NOT_ALLOWED),
            EarthPolicy.resolve(denied, request, EarthImageryUse.DISPLAY, requestedArea, now),
        )

        val expired = descriptor.copy(editionExpiresAt = now)
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.EDITION_EXPIRED),
            EarthPolicy.resolve(expired, request, EarthImageryUse.DISPLAY, requestedArea, now),
        )

        val unknownExpiry = descriptor.copy(editionExpiresAt = null)
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.EDITION_EXPIRED),
            EarthPolicy.resolve(unknownExpiry, request, EarthImageryUse.DISPLAY, requestedArea, now),
        )

        val outsideArea = GeoBounds(south = -10.0, west = -10.0, north = -5.0, east = -5.0)
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.OUTSIDE_COVERAGE),
            EarthPolicy.resolve(descriptor, request, EarthImageryUse.DISPLAY, outsideArea, now),
        )
    }

    @Test
    fun permissionSnapshotCannotBeEscalatedByMutableInput() {
        val input = mutableMapOf(EarthImageryUse.DISPLAY to EarthImageryPermissionStatus.ALLOWED)
        val snapshot = descriptor.copy(permissions = EarthImageryPermissions.from(input))
        input[EarthImageryUse.REGION] = EarthImageryPermissionStatus.ALLOWED
        input[EarthImageryUse.DISPLAY] = EarthImageryPermissionStatus.DENIED
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.PERMISSION_NOT_ALLOWED),
            EarthPolicy.resolve(snapshot, request, EarthImageryUse.REGION, requestedArea, now),
        )
        assertEquals(
            EarthImageryDecision.Allowed(snapshot, request, EarthImageryUse.DISPLAY, requestedArea),
            EarthPolicy.resolve(snapshot, request, EarthImageryUse.DISPLAY, requestedArea, now),
        )
    }

    @Test
    fun coverageRequiresEntireValidAreaIncludingAcrossTheDateline() {
        for (area in listOf(
            GeoBounds(48.0, 10.0, 56.0, 20.0),
            GeoBounds(48.0, 10.0, 52.0, 26.0),
            GeoBounds(48.0, 10.0, 52.0, -170.0),
        )) {
            assertEquals(
                EarthImageryDecision.Refused(EarthImageryRefusalReason.OUTSIDE_COVERAGE),
                EarthPolicy.resolve(descriptor, request, EarthImageryUse.DISPLAY, area, now),
            )
        }
        for (area in listOf(
            GeoBounds(Double.NaN, 10.0, 52.0, 20.0),
            GeoBounds(48.0, 10.0, 47.0, 20.0),
            GeoBounds(48.0, 181.0, 52.0, 20.0),
        )) {
            assertEquals(
                EarthImageryDecision.Refused(EarthImageryRefusalReason.REQUEST_NOT_SUPPORTED),
                EarthPolicy.resolve(descriptor, request, EarthImageryUse.DISPLAY, area, now),
            )
        }
        val seam = descriptor.copy(coverage = GeoBounds(-10.0, 170.0, 10.0, -170.0))
        val inside = GeoBounds(-5.0, 175.0, 5.0, -175.0)
        assertEquals(EarthImageryDecision.Allowed(seam, request, EarthImageryUse.DISPLAY, inside),
            EarthPolicy.resolve(seam, request, EarthImageryUse.DISPLAY, inside, now))
        val incorrectArc = GeoBounds(-5.0, -175.0, 5.0, 175.0)
        assertEquals(EarthImageryDecision.Refused(EarthImageryRefusalReason.OUTSIDE_COVERAGE),
            EarthPolicy.resolve(seam, request, EarthImageryUse.DISPLAY, incorrectArc, now))
        val global = descriptor.copy(coverage = GeoBounds.WORLD)
        assertEquals(EarthImageryDecision.Allowed(global, request, EarthImageryUse.DISPLAY, incorrectArc),
            EarthPolicy.resolve(global, request, EarthImageryUse.DISPLAY, incorrectArc, now))
    }

    @Test
    fun unsupportedSourceAndInvalidResolutionCannotResolve() {
        assertFailsWith<IllegalArgumentException> { descriptor.copy(nativeMetersPerPixel = Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { descriptor.copy(coverage = GeoBounds(Double.NaN, 0.0, 10.0, 10.0)) }
        assertEquals(
            EarthImageryDecision.Refused(EarthImageryRefusalReason.REQUEST_NOT_SUPPORTED),
            EarthPolicy.resolve(descriptor.copy(imageryKind = EarthImageryKind.UNKNOWN), request, EarthImageryUse.DISPLAY, requestedArea, now),
        )
    }
}
