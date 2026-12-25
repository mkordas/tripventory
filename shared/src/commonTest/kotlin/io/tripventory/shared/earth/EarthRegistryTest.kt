package io.tripventory.shared.earth

import io.tripventory.shared.explore.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

class EarthRegistryTest {
    private val now = Instant.parse("2026-12-25T12:00:00Z")
    private val alicanteAirport = GeoBounds(38.2821, -0.5583, 38.2823, -0.5581)
    private val alicanteTile = EarthImageryTile(
        zoom = 16,
        x = 32_666,
        y = 25_213,
        density = "1x",
        style = "default",
    )
    private val pnoa = EarthRegistry.reviewed.first { it.endpoint == EarthImageryEndpoint.PNOA_WMTS }
    private val nasa = EarthRegistry.reviewed.first { it.endpoint == EarthImageryEndpoint.NASA_GIBS }

    @Test
    fun reviewedAllowlistSelectsPnoaOnlyInsideVerifiedAlicanteCoverage() {
        assertEquals(
            setOf(
                EarthImageryEndpoint.NASA_GIBS,
                EarthImageryEndpoint.GUGIK_WMTS,
                EarthImageryEndpoint.PNOA_WMTS,
            ),
            EarthRegistry.reviewed.map { it.endpoint }.toSet(),
        )

        val selected = EarthRegistry.select(
            use = EarthImageryUse.DISPLAY,
            requestedArea = alicanteAirport,
            tile = alicanteTile,
            now = now,
        )

        val online = assertIs<EarthImagerySelection.Online>(selected)
        assertEquals(EarthImageryEndpoint.PNOA_WMTS, online.endpoint)
        assertEquals(
            "https://www.ign.es/wmts/pnoa-ma?SERVICE=WMTS&REQUEST=GetTile&VERSION=1.0.0" +
                "&LAYER=OI.OrthoimageCoverage&STYLE=default&TILEMATRIXSET=EPSG:3857" +
                "&TILEMATRIX=16&TILEROW=25213&TILECOL=32666&FORMAT=image/jpeg",
            EarthRegistry.tileUrl(online),
        )

        assertEquals(
            EarthImagerySelection.InstalledArt,
            EarthRegistry.select(
                use = EarthImageryUse.DISPLAY,
                requestedArea = GeoBounds(50.0772, 19.7843, 50.0782, 19.7853),
                tile = EarthImageryTile(16, 59_899, 35_113, "1x", "default"),
                now = now,
            ),
        )
    }

    @Test
    fun selectionPrefersSharpestScaleThenNewerCaptureThenStableSourceId() {
        val coarse = source(
            descriptor = pnoa.descriptor.copy(
                nativeMetersPerPixel = 10.0,
                acquisitionInterval = "2020",
                permissions = allowedDisplay(),
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
        )
        val sharp = source(
            descriptor = pnoa.descriptor.copy(
                nativeMetersPerPixel = 5.0,
                acquisitionInterval = "2019",
                permissions = allowedDisplay(),
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
        )
        val newer = sharp.copy(descriptor = sharp.descriptor.copy(acquisitionInterval = "2021"))
        val nasaTie = source(
            descriptor = nasa.descriptor.copy(
                coverage = pnoa.descriptor.coverage,
                nativeMetersPerPixel = 5.0,
                acquisitionInterval = "2021",
                permissions = allowedDisplay(),
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
            endpoint = EarthImageryEndpoint.NASA_GIBS,
            minimumZoom = 0,
            maximumZoom = 19,
        )

        assertEquals(
            EarthImageryEndpoint.PNOA_WMTS,
            selectEndpoint(listOf(coarse, sharp)),
        )
        assertEquals(
            EarthImageryEndpoint.PNOA_WMTS,
            selectEndpoint(listOf(sharp, newer)),
        )
        assertEquals(
            EarthImageryEndpoint.PNOA_WMTS,
            selectEndpoint(listOf(nasaTie, newer)),
        )
    }

    @Test
    fun expiredLicenceFallsBackToTheNextAuthorizedSource() {
        val expired = source(
            descriptor = pnoa.descriptor.copy(
                permissions = allowedDisplay(),
                editionExpiresAt = now,
            ),
        )
        val valid = source(
            descriptor = nasa.descriptor.copy(
                coverage = pnoa.descriptor.coverage,
                permissions = allowedDisplay(),
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
            endpoint = EarthImageryEndpoint.NASA_GIBS,
            minimumZoom = 0,
            maximumZoom = 19,
        )

        assertEquals(
            EarthImageryEndpoint.NASA_GIBS,
            selectEndpoint(listOf(expired, valid)),
        )
        assertEquals(
            EarthImagerySelection.InstalledArt,
            select(listOf(expired)),
        )
    }

    @Test
    fun overzoomAndEmptyRegistryRetainInstalledArt() {
        val overMaximum = source(
            descriptor = pnoa.descriptor.copy(permissions = allowedDisplay()),
            minimumZoom = 0,
            maximumZoom = 15,
        )
        val overNativeDetail = source(
            descriptor = pnoa.descriptor.copy(
                nativeMetersPerPixel = 100.0,
                permissions = allowedDisplay(),
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
            maximumZoom = 20,
        )

        assertEquals(EarthImagerySelection.InstalledArt, select(listOf(overMaximum)))
        assertEquals(
            EarthImagerySelection.InstalledArt,
            EarthRegistry.select(
                use = EarthImageryUse.DISPLAY,
                requestedArea = pnoa.descriptor.coverage,
                tile = EarthImageryTile(20, 522_662, 403_420, "1x", "default"),
                now = now,
                sources = listOf(overNativeDetail),
            ),
        )
        assertEquals(EarthImagerySelection.InstalledArt, select(emptyList()))
    }

    @Test
    fun deniedRequestNeverProducesAnOnlineSelectionOrUrl() {
        val denied = source(
            descriptor = pnoa.descriptor.copy(
                permissions = EarthImageryPermissions(
                    display = EarthImageryPermissionStatus.DENIED,
                ),
                editionExpiresAt = Instant.DISTANT_FUTURE,
            ),
        )

        val selection = select(listOf(denied))

        assertTrue(selection is EarthImagerySelection.InstalledArt)
    }

    private fun selectEndpoint(sources: List<EarthImagerySource>): EarthImageryEndpoint {
        val selection = select(sources)
        return assertIs<EarthImagerySelection.Online>(selection).endpoint
    }

    private fun select(sources: List<EarthImagerySource>): EarthImagerySelection =
        EarthRegistry.select(
            use = EarthImageryUse.DISPLAY,
            requestedArea = alicanteAirport,
            tile = alicanteTile,
            now = now,
            sources = sources,
        )

    private fun source(
        descriptor: EarthImageryDescriptor,
        endpoint: EarthImageryEndpoint = EarthImageryEndpoint.PNOA_WMTS,
        minimumZoom: Int = 0,
        maximumZoom: Int = 19,
    ): EarthImagerySource = EarthImagerySource(
        descriptor = descriptor,
        endpoint = endpoint,
        minimumZoom = minimumZoom,
        maximumZoom = maximumZoom,
    )

    private fun allowedDisplay(): EarthImageryPermissions =
        EarthImageryPermissions(display = EarthImageryPermissionStatus.ALLOWED)
}
