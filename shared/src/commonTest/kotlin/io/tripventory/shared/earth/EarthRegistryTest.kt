package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class EarthRegistryTest {
    private val now = Instant.parse("2026-12-25T12:00:00Z")
    private val syntheticExpiry = Instant.parse("2026-12-26T00:00:00Z")
    private val alicanteAirport = GeoBounds(38.2821, -0.5583, 38.2823, -0.5581)
    private val alicanteTile = EarthImageryTile(16, 32_666, 25_213, "1x", "default")
    private val rankingTile = EarthImageryTile(0, 0, 0, "1x", "default")
    private val pnoa = EarthRegistry.reviewed.first { it.endpoint == EarthImageryEndpoint.PNOA_WMTS }
    private val nasa = EarthRegistry.reviewed.first { it.endpoint == EarthImageryEndpoint.NASA_GIBS }
    private val gugik = EarthRegistry.reviewed.first { it.endpoint == EarthImageryEndpoint.GUGIK_WMTS }

    // Synthetic eligibility, never a new assertion about the live endpoint's edition.
    private val qualifiedPnoa = pnoa.copy(descriptor = pnoa.descriptor.copy(editionExpiresAt = syntheticExpiry))

    @Test
    fun reviewedRealRegistryRemainsOffUntilMutableEditionValidityIsEstablished() {
        assertEquals(
            setOf(EarthImageryEndpoint.NASA_GIBS, EarthImageryEndpoint.GUGIK_WMTS, EarthImageryEndpoint.PNOA_WMTS),
            EarthRegistry.reviewed.map { it.endpoint }.toSet(),
        )
        assertEquals(EarthImageryPermissionStatus.ALLOWED, pnoa.descriptor.permissions.display)
        assertEquals(EarthImageryPermissionStatus.ALLOWED, pnoa.descriptor.permissions.memory)
        assertNull(pnoa.descriptor.editionExpiresAt)
        assertNull(pnoa.descriptor.acquisitionInterval)
        assertTrue(EarthRegistry.reviewed.all { it.descriptor.editionExpiresAt == null })
        assertTrue(nasa.descriptor.permissions.display != EarthImageryPermissionStatus.ALLOWED)
        assertTrue(gugik.descriptor.permissions.display != EarthImageryPermissionStatus.ALLOWED)
        assertEquals(EarthImagerySelection.InstalledArt,
            EarthRegistry.select(EarthImageryUse.DISPLAY, alicanteAirport, alicanteTile, now))
    }

    @Test
    fun syntheticEligiblePnoaUsesExactTileFootprintAndApprovedFixedUrl() {
        val online = assertIs<EarthImagerySelection.Online>(select(listOf(qualifiedPnoa)))
        assertEquals(EarthImageryEndpoint.PNOA_WMTS, online.endpoint)
        val footprint = online.decision.requestedArea
        assertEquals(38.28131307922967, footprint.south, 1e-10)
        assertEquals(-0.560302734375, footprint.west, 1e-10)
        assertEquals(38.285624966683734, footprint.north, 1e-10)
        assertEquals(-0.5548095703125, footprint.east, 1e-10)
        assertEquals(
            "https://www.ign.es/wmts/pnoa-ma?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0" +
                "&LAYER=OI.OrthoimageCoverage&STYLE=default&TILEMATRIXSET=EPSG:3857" +
                "&TILEMATRIX=16&TILEROW=25213&TILECOL=32666&FORMAT=image/jpeg",
            EarthRegistry.tileUrl(online, now),
        )
        assertNull(EarthRegistry.tileUrl(online, syntheticExpiry))
        assertNull(EarthRegistry.tileUrl(online, Instant.parse("2026-12-24T00:00:00Z")))
    }

    @Test
    fun tileOutsideCoverageOrViewportCannotBorrowAllowedArea() {
        val sources = listOf(qualifiedPnoa)
        assertEquals(EarthImagerySelection.InstalledArt,
            select(sources, tile = alicanteTile.copy(x = 0, y = 0)))
        // A different tile WITHIN the qualified descriptor, but not visible in this area.
        assertEquals(EarthImagerySelection.InstalledArt,
            select(sources, tile = alicanteTile.copy(x = 32_676, y = 25_202)))
        // A tiny visible viewport cannot authorize the complete world tile.
        assertEquals(EarthImagerySelection.InstalledArt,
            select(sources, tile = EarthImageryTile(0, 0, 0, "1x", "default")))
        // The viewport is covered but the tile crosses the west edge (-0.57).
        assertEquals(EarthImagerySelection.InstalledArt,
            select(sources, area = GeoBounds(38.2821, -0.5683, 38.2823, -0.5681),
                tile = alicanteTile.copy(x = 32_664)))
        // A tile in a known coverage cannot authorize an outside or invalid visible area.
        assertEquals(EarthImagerySelection.InstalledArt,
            select(sources, area = GeoBounds(50.0772, 19.7843, 50.0782, 19.7853)))
        assertEquals(EarthImagerySelection.InstalledArt,
            select(sources, area = GeoBounds(Double.NaN, -0.5583, 38.2823, -0.5581)))
    }

    @Test
    fun rankingChoosesActualSharpestDescriptorThenNewerAndStableSourceId() {
        // Synthetic world coverage permits the same actual z0 matrix; at its center (equator)
        // projected and ground native scales are identical for the tie-break fixture.
        val coarse = qualifiedPnoa.copy(descriptor = qualifiedPnoa.descriptor.copy(
            coverage = GeoBounds.WORLD, nativeMetersPerPixel = 10.0, acquisitionInterval = "2020",
        ))
        val sharp = coarse.copy(descriptor = coarse.descriptor.copy(
            nativeMetersPerPixel = 5.0, acquisitionInterval = "2019",
        ))
        val newer = sharp.copy(descriptor = sharp.descriptor.copy(acquisitionInterval = "2021"))
        val nasaTie = nasa.copy(
            minimumZoom = 0,
            descriptor = nasa.descriptor.copy(
                coverage = GeoBounds.WORLD, nativeMetersPerPixel = 5.0, acquisitionInterval = "2021",
                permissions = allowedDisplay(), editionExpiresAt = syntheticExpiry,
            ),
        )
        val unknownDate = sharp.copy(descriptor = sharp.descriptor.copy(acquisitionInterval = null))
        assertEquals(sharp.descriptor, selectDescriptor(listOf(coarse, sharp)))
        assertEquals(newer.descriptor, selectDescriptor(listOf(sharp, newer)))
        assertEquals(sharp.descriptor, selectDescriptor(listOf(unknownDate, sharp)))
        assertEquals(newer.descriptor, selectDescriptor(listOf(nasaTie, newer)))
        assertEquals(newer.descriptor, selectDescriptor(listOf(newer, nasaTie)))
    }

    @Test
    fun deniedAndExpiredSourcesAreFilteredBeforeOrdering() {
        val valid = qualifiedPnoa.copy(descriptor = qualifiedPnoa.descriptor.copy(coverage = GeoBounds.WORLD))
        val denied = valid.copy(descriptor = valid.descriptor.copy(
            nativeMetersPerPixel = 0.1,
            permissions = EarthImageryPermissions(display = EarthImageryPermissionStatus.DENIED),
        ))
        val expired = valid.copy(descriptor = valid.descriptor.copy(
            nativeMetersPerPixel = 0.1, editionExpiresAt = now,
        ))
        val futureReview = valid.copy(descriptor = valid.descriptor.copy(
            accessedAt = syntheticExpiry,
        ))
        assertEquals(valid.descriptor, selectDescriptor(listOf(denied, expired, futureReview, valid)))
        assertEquals(EarthImagerySelection.InstalledArt,
            select(listOf(denied, expired, futureReview), tile = rankingTile))
        assertEquals(EarthImagerySelection.InstalledArt, select(emptyList()))
    }

    @Test
    fun overzoomProviderMatrixAndUnsupportedDensityRetainInstalledArt() {
        val overMaximum = qualifiedPnoa.copy(maximumZoom = 15)
        val overNativeDetail = qualifiedPnoa.copy(descriptor = qualifiedPnoa.descriptor.copy(nativeMetersPerPixel = 100.0))
        val justOverNativeAtAlicante = qualifiedPnoa.copy(
            descriptor = qualifiedPnoa.descriptor.copy(nativeMetersPerPixel = 0.5),
        )
        assertEquals(EarthImagerySelection.InstalledArt, select(listOf(overMaximum)))
        // z19 is ~0.299 projected m/px but ~0.234 ground m/px in Alicante:
        // 0.5m ground art would exceed 2x magnification, even though its equatorial test passes.
        assertEquals(EarthImagerySelection.InstalledArt,
            select(listOf(justOverNativeAtAlicante), tile = EarthImageryTile(19, 261_331, 201_710, "1x", "default")))
        assertEquals(EarthImagerySelection.InstalledArt,
            select(listOf(overNativeDetail), tile = EarthImageryTile(19, 261_331, 201_710, "1x", "default")))
        assertEquals(EarthImagerySelection.InstalledArt,
            select(listOf(qualifiedPnoa), tile = EarthImageryTile(20, 522_662, 403_420, "1x", "default")))
        assertEquals(EarthImagerySelection.InstalledArt,
            select(listOf(qualifiedPnoa), tile = alicanteTile.copy(density = "2x")))
    }

    @Test
    fun displayRightsCannotAuthorizeUnknownDiskRegionSamplingOrVideo() {
        for (use in listOf(EarthImageryUse.UNKNOWN, EarthImageryUse.DISK, EarthImageryUse.REGION,
            EarthImageryUse.SAMPLING_3D, EarthImageryUse.MODIFIED_VIDEO)) {
            assertEquals(EarthImagerySelection.InstalledArt,
                select(listOf(qualifiedPnoa), use = use))
        }
        assertIs<EarthImagerySelection.Online>(select(listOf(qualifiedPnoa), use = EarthImageryUse.MEMORY))
    }

    @Test
    fun advertisedMatrixIdsAndClippedRegionalLimitsAreNotGlobalAliases() {
        assertEquals("8", EarthImageryEndpoint.NASA_GIBS.matrixId(8))
        assertNull(EarthImageryEndpoint.NASA_GIBS.matrixId(9))
        assertEquals("19", EarthImageryEndpoint.PNOA_WMTS.matrixId(19))
        assertNull(EarthImageryEndpoint.PNOA_WMTS.matrixId(20))
        val endpoint = EarthImageryEndpoint.GUGIK_WMTS
        assertEquals("EPSG:3857:19", endpoint.matrixId(19))
        assertTrue(endpoint.supportsTile(EarthImageryTile(19, 282_263, 166_126, "1x", "default")))
        assertTrue(endpoint.supportsTile(EarthImageryTile(19, 298_123, 180_245, "1x", "default")))
        assertFalse(endpoint.supportsTile(EarthImageryTile(19, 298_124, 180_245, "1x", "default")))
        assertFalse(endpoint.supportsTile(EarthImageryTile(19, 282_263, 166_125, "1x", "default")))
        assertFalse(endpoint.supportsTile(EarthImageryTile(16, 32_666, 25_213, "1x", "default")))
    }

    private fun selectDescriptor(sources: List<EarthImagerySource>): EarthImageryDescriptor =
        assertIs<EarthImagerySelection.Online>(select(sources, tile = rankingTile)).decision.descriptor

    private fun select(
        sources: List<EarthImagerySource>,
        area: GeoBounds = alicanteAirport,
        tile: EarthImageryTile = alicanteTile,
        use: EarthImageryUse = EarthImageryUse.DISPLAY,
    ): EarthImagerySelection = EarthRegistry.selectFromSources(use, area, tile, now, sources)

    private fun allowedDisplay() = EarthImageryPermissions(display = EarthImageryPermissionStatus.ALLOWED)
}
