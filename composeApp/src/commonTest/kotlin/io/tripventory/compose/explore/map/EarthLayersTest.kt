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
    fun `an empty registry plan has no cells and says none`() {
        val plan = planImagery(listOf(TileKey(5, 17, 11), TileKey(5, 17, 11), TileKey(5, 18, 11))) { _, _ ->
            EarthImagerySelection.InstalledArt
        }
        assertTrue(plan.cells.isEmpty())
        assertEquals(ImageryCoverage.NONE, plan.coverage)
        assertEquals(ImageryCoverage.NOT_VISIBLE, planImagery(emptyList()) { _, _ -> EarthImagerySelection.InstalledArt }.coverage)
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
