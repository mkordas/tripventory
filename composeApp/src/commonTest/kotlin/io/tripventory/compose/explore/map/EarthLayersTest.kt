package io.tripventory.compose.explore.map

import io.tripventory.shared.earth.EarthImagerySelection
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImageryPermissions
import io.tripventory.shared.earth.EarthImageryEndpoint
import io.tripventory.shared.earth.EarthRegistry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant

class EarthLayersTest {
    private val now = Instant.parse("2026-12-26T12:00:00Z")
    private val pnoa = EarthRegistry.reviewed.first { it.endpoint == EarthImageryEndpoint.PNOA_WMTS }

    private fun licensed(
        display: EarthImageryPermissionStatus = EarthImageryPermissionStatus.ALLOWED,
        memory: EarthImageryPermissionStatus = EarthImageryPermissionStatus.ALLOWED,
        expires: Instant? = Instant.parse("2027-01-01T00:00:00Z"),
    ) = pnoa.copy(
        descriptor = pnoa.descriptor.copy(
            permissions = EarthImageryPermissions(display = display, memory = memory),
            editionExpiresAt = expires,
        ),
    )

    @Test
    fun `shipped registry has no source permitted for display so the control stays hidden`() {
        assertFalse(displayImageryAvailable(now))
        assertEquals(emptyList(), availableLayers(osmAvailable = true, imageryAvailable = false))
        assertEquals(emptyList(), availableLayers(osmAvailable = false, imageryAvailable = false))
    }

    @Test
    fun `display needs allowed display and memory rights plus an unexpired edition`() {
        assertTrue(displayImageryAvailable(now, listOf(licensed())))
        assertFalse(displayImageryAvailable(now, listOf(licensed(display = EarthImageryPermissionStatus.UNKNOWN))))
        assertFalse(displayImageryAvailable(now, listOf(licensed(memory = EarthImageryPermissionStatus.DENIED))))
        assertFalse(displayImageryAvailable(now, listOf(licensed(expires = null))))
        assertFalse(displayImageryAvailable(now, listOf(licensed(expires = Instant.parse("2026-12-26T12:00:00Z")))))
        assertFalse(displayImageryAvailable(Instant.parse("2020-01-01T00:00:00Z"), listOf(licensed())))
    }

    @Test
    fun `eligible editions retire independently while another source remains permitted`() {
        val first = licensed(expires=Instant.parse("2026-12-26T12:00:01Z"))
        val second = licensed(expires=Instant.parse("2026-12-26T12:00:02Z"))
        val sources = listOf(first,second)
        assertEquals(sources,eligibleDisplaySources(now,sources))
        assertEquals(listOf(second),eligibleDisplaySources(Instant.parse("2026-12-26T12:00:01Z"),sources))
        assertEquals(emptyList(),eligibleDisplaySources(Instant.parse("2026-12-26T12:00:02Z"),sources))
    }

    @Test
    fun `exact current descriptor and live consent are required for every request`() {
        val descriptor = licensed().descriptor
        val changed = descriptor.copy(edition = "new-reviewed-edition")
        val accepted = setOf(descriptor)
        fun allowed(
            selected: ExploreLayer? = ExploreLayer.HYBRID,
            consent: Set<io.tripventory.shared.earth.EarthImageryDescriptor> = accepted,
            current: Set<io.tripventory.shared.earth.EarthImageryDescriptor> = accepted,
            active: Boolean = true,
            disconnected: Boolean = false,
            at: Instant = now,
        ) = earthLayerRequestAllowed(descriptor, selected, consent, current, active, disconnected, at)
        assertTrue(allowed())
        assertFalse(allowed(selected = ExploreLayer.ATLAS))
        assertFalse(allowed(consent = emptySet()))
        assertFalse(allowed(current = setOf(changed)))
        assertFalse(allowed(current = setOf(descriptor, changed)))
        assertFalse(allowed(active = false))
        assertFalse(allowed(disconnected = true))
        assertFalse(allowed(at = descriptor.editionExpiresAt!!))
    }

    @Test
    fun `capped tile set cannot report a fully covered large viewport`() {
        val width = 2048.0
        val height = 2048.0
        val capped = placeVisibleTiles(0.5, 0.5, 8192.0, width, height, 5.0)
        val uncapped = placeVisibleTiles(0.5, 0.5, 8192.0, width, height, 5.0, maxTiles = 128)
        assertEquals(MAX_VISIBLE_TILES, capped.size)
        assertEquals(64, uncapped.size)
        assertFalse(coversImageryViewport(capped, width, height))
        assertTrue(coversImageryViewport(uncapped, width, height))
    }

    @Test
    fun `available layers offer four choices and drop Map only when tiles are absent`() {
        assertEquals(
            listOf(ExploreLayer.ATLAS, ExploreLayer.MAP, ExploreLayer.SATELLITE, ExploreLayer.HYBRID),
            availableLayers(osmAvailable = true, imageryAvailable = true),
        )
        assertEquals(
            listOf(ExploreLayer.ATLAS, ExploreLayer.SATELLITE, ExploreLayer.HYBRID),
            availableLayers(osmAvailable = false, imageryAvailable = true),
        )
    }

    @Test
    fun `choice survives until its layer cannot exist and defaults to today's basemap`() {
        val all = availableLayers(osmAvailable = true, imageryAvailable = true)
        assertEquals(ExploreLayer.HYBRID, resolveLayerChoice(ExploreLayer.HYBRID, all, osmAvailable = true))
        assertEquals(ExploreLayer.MAP, resolveLayerChoice(null, all, osmAvailable = true))
        assertEquals(ExploreLayer.ATLAS, resolveLayerChoice(null, emptyList(), osmAvailable = false))
        assertEquals(ExploreLayer.MAP, resolveLayerChoice(ExploreLayer.SATELLITE, emptyList(), osmAvailable = true))
    }

    @Test
    fun `test tags follow the registered scheme`() {
        assertEquals(
            listOf("atlas", "map", "satellite", "hybrid"),
            ExploreLayer.entries.map { it.tag },
        )
    }

    @Test
    fun `coverage distinguishes none partial and full and ignores a map that shows no tiles`() {
        assertEquals(ImageryCoverage.NOT_VISIBLE, coverageOf(visible = 0, covered = 0))
        assertEquals(ImageryCoverage.NONE, coverageOf(visible = 6, covered = 0))
        assertEquals(ImageryCoverage.PARTIAL, coverageOf(visible = 6, covered = 2))
        assertEquals(ImageryCoverage.FULL, coverageOf(visible = 6, covered = 6))
    }

    @Test
    fun `actual drawn rather than planned cells determine loading failures and partial coverage`() {
        val a = TileKey(5,17,11)
        val b = TileKey(5,18,11)
        val stale = TileKey(5,19,11)
        val visible = setOf(a,b)
        assertEquals(ImageryCoverage.LOADING,drawnCoverage(visible,setOf(stale),pending=true))
        assertEquals(ImageryCoverage.NONE,drawnCoverage(visible,setOf(stale),pending=false))
        assertEquals(ImageryCoverage.PARTIAL,drawnCoverage(visible,setOf(a,stale),pending=false))
        assertEquals(ImageryCoverage.FULL,drawnCoverage(visible,visible,pending=false))
        assertEquals(ImageryCoverage.NOT_VISIBLE,drawnCoverage(emptySet(),setOf(stale),pending=true))
    }

    @Test
    fun `an empty registry plan has no cells and says none`() {
        val plan = planImagery(listOf(TileKey(5, 17, 11), TileKey(5, 17, 11), TileKey(5, 18, 11))) { _, _ ->
            EarthImagerySelection.InstalledArt
        }
        assertTrue(plan.cells.isEmpty())
        assertEquals(ImageryCoverage.NONE, plan.coverage)
        assertEquals(ImageryCoverage.NOT_VISIBLE, planImagery(emptyList()) { _, _ -> EarthImagerySelection.InstalledArt }.coverage)
    }

    @Test
    fun `synthetic fixture has no registry selection and retires local pixels on expiry`() = runTest {
        var clock = now
        val expiry = Instant.parse("2026-12-26T12:01:00Z")
        val fixture = SyntheticEarthFixture(byteArrayOf(1, 2, 3), { clock }, expiry)
        val tile = TileKey(5, 17, 11)
        val decision = assertNotNull(fixture.decision(tile))
        assertTrue(EarthRegistry.reviewed.none { it.descriptor.sourceId == SYNTHETIC_EARTH_SOURCE })
        assertEquals(EarthImagerySelection.InstalledArt,
            EarthRegistry.select(io.tripventory.shared.earth.EarthImageryUse.DISPLAY, tileBounds(tile),
                io.tripventory.shared.earth.EarthImageryTile(5, 17, 11, "1x", "default"), now))
        val job = fixture.job(decision) { true }
        assertTrue(job.valid())
        assertEquals(200, job.fetch().status)
        assertTrue(job.fetch().jpeg!!.contentEquals(byteArrayOf(1, 2, 3)))
        val credit = creditsFor(listOf(decision)).single()
        assertTrue(credit.credit.contains("not satellite data"))
        assertNull(credit.metersPerPixel)
        assertNull(credit.captured)
        clock = expiry
        assertFalse(job.valid())
        assertNull(fixture.decision(tile))
        val failed = SyntheticEarthFixture(byteArrayOf(1), { now }, expiry, failTiles = true)
        val failedJob = failed.job(assertNotNull(failed.decision(tile))) { true }
        assertEquals(503, failedJob.fetch().status)
        assertNull(failedJob.fetch().jpeg)
        val partial = SyntheticEarthFixture(byteArrayOf(1), { now }, expiry, partialTiles = true)
        assertNull(partial.decision(TileKey(5, 16, 11)))
        assertNotNull(partial.decision(tile))
    }

    @Test
    fun `tile bounds use the same global numbering as the registry`() {
        val whole = tileBounds(TileKey(0, 0, 0))
        assertEquals(-180.0, whole.west)
        assertEquals(180.0, whole.east)
        val quarter = tileBounds(TileKey(1, 1, 0))
        assertEquals(0.0, quarter.west)
        assertEquals(180.0, quarter.east)
        assertTrue(quarter.south > -1e-9 && quarter.north > 85.0)
    }
}
