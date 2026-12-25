package io.tripventory.compose.explore.map

import androidx.compose.ui.unit.IntSize
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EarthGridTest {
    private val originX = -20_037_508.342789244
    private val originY = 20_037_508.342789244
    private val levelOneResolution = originY / 256.0

    private fun globalGrid(tileSizePx: Int = 256): EarthGrid? = EarthGrid.fromWmts(
        id = "synthetic-global",
        level = 1,
        matrixWidth = 512 / tileSizePx,
        matrixHeight = 512 / tileSizePx,
        minColumn = 0,
        maxColumn = 512 / tileSizePx - 1,
        minRow = 0,
        maxRow = 512 / tileSizePx - 1,
        originX = originX,
        originY = originY,
        resolution = levelOneResolution,
        tileSizePx = tileSizePx,
    )

    private fun camera(
        center: GeoPoint,
        viewport: IntSize = IntSize(512, 512),
        density: Float = 1f,
    ): MapCameraState = MapCameraState(center = center, zoom = 1.0).apply {
        updateViewport(viewport, density)
    }

    @Test
    fun globalCornersUseColumnBeforeRow() {
        val grid = globalGrid()!!
        assertNull(grid.tileAt(GeoPoint(Double.NaN, 0.0)))
        assertEquals(TileKey(1, 0, 0), grid.tileAt(GeoPoint(Geodesic.MAX_MERCATOR_LAT, -180.0)))
        assertEquals(TileKey(1, 1, 1), grid.tileAt(GeoPoint(-Geodesic.MAX_MERCATOR_LAT, 0.0)))

        val tiles = grid.visibleTiles(camera(GeoPoint(0.0, 0.0)))
        assertEquals(listOf(TileKey(1, 0, 0), TileKey(1, 1, 0), TileKey(1, 0, 1), TileKey(1, 1, 1)), tiles.map { it.key })
        assertEquals(0.0, tiles.first { it.key == TileKey(1, 0, 0) }.left, 1e-9)
        assertEquals(0.0, tiles.first { it.key == TileKey(1, 0, 0) }.top, 1e-9)
        assertEquals(256.0, tiles.first { it.key == TileKey(1, 1, 1) }.left, 1e-9)
        assertEquals(256.0, tiles.first { it.key == TileKey(1, 1, 1) }.top, 1e-9)
    }

    @Test
    fun densityKeepsCoordinatesButDoublesRenderedTileSize() {
        val grid = globalGrid()!!
        val center = GeoPoint(-45.0, -90.0)
        val small = grid.visibleTiles(camera(center, IntSize(128, 128), density = 1f))
        val large = grid.visibleTiles(camera(center, IntSize(128, 128), density = 2f))

        assertEquals(1, small.size)
        assertEquals(1, large.size)
        assertEquals(small.single().key, large.single().key)
        assertEquals(256.0, small.single().sizePx, 1e-9)
        assertEquals(512.0, large.single().sizePx, 1e-9)
    }

    @Test
    fun compatibleGlobalSourceTileCanUse512Pixels() {
        val grid = globalGrid(tileSizePx = 512)!!
        val tiles = grid.visibleTiles(camera(GeoPoint(0.0, 0.0)))

        assertEquals(listOf(TileKey(1, 0, 0)), tiles.map { it.key })
        assertEquals(512.0, tiles.single().sizePx, 1e-9)
    }

    @Test
    fun globalSeamWrapsColumnsWithoutWrappingRows() {
        val grid = globalGrid()!!
        val tiles = grid.visibleTiles(camera(GeoPoint(0.0, 180.0), IntSize(256, 128)))

        assertEquals(listOf(TileKey(1, 1, 0), TileKey(1, 0, 0), TileKey(1, 1, 1), TileKey(1, 0, 1)), tiles.map { it.key })
        assertEquals(-128.0, tiles.first { it.key == TileKey(1, 1, 0) }.left, 1e-9)
        assertEquals(128.0, tiles.first { it.key == TileKey(1, 0, 0) }.left, 1e-9)
        assertTrue(tiles.all { it.key.y in 0..1 })
    }

    @Test
    fun polarLimitsClipRows() {
        val grid = globalGrid()!!
        val north = grid.visibleTiles(camera(GeoPoint(Geodesic.MAX_MERCATOR_LAT, -90.0), IntSize(128, 128)))
        val south = grid.visibleTiles(camera(GeoPoint(-Geodesic.MAX_MERCATOR_LAT, -90.0), IntSize(128, 128)))

        assertEquals(listOf(TileKey(1, 0, 0)), north.map { it.key })
        assertEquals(listOf(TileKey(1, 0, 1)), south.map { it.key })
    }

    @Test
    fun compatibleRegionalLimitsDirectDisplayAndIncompatibleGridsAreRejected() {
        val regional = EarthGrid.fromWmts(
            id = "synthetic-regional",
            level = 1,
            matrixWidth = 2,
            matrixHeight = 2,
            minColumn = 1,
            maxColumn = 1,
            minRow = 1,
            maxRow = 1,
            originX = originX,
            originY = originY,
            resolution = levelOneResolution,
            tileSizePx = 256,
        )!!
        val inside = regional.visibleTiles(camera(GeoPoint(-45.0, 90.0), IntSize(128, 128)))
        assertEquals(listOf(TileKey(1, 1, 1)), inside.map { it.key })
        assertNull(regional.tileAt(GeoPoint(45.0, -90.0)))

        assertNull(
            EarthGrid.fromWmts(
                id = " ",
                level = 1,
                matrixWidth = 2,
                matrixHeight = 2,
                minColumn = 1,
                maxColumn = 1,
                minRow = 1,
                maxRow = 1,
                originX = originX,
                originY = originY,
                resolution = levelOneResolution,
                tileSizePx = 256,
            ),
        )
        assertNull(
            EarthGrid.fromWmts(
                id = "synthetic-incompatible",
                level = 1,
                matrixWidth = 1,
                matrixHeight = 1,
                minColumn = 0,
                maxColumn = 0,
                minRow = 0,
                maxRow = 0,
                originX = 0.0,
                originY = originY,
                resolution = levelOneResolution,
                tileSizePx = 256,
            ),
        )
        assertNull(
            EarthGrid.fromWmts(
                id = "synthetic-low-resolution",
                level = 1,
                matrixWidth = 1,
                matrixHeight = 1,
                minColumn = 0,
                maxColumn = 0,
                minRow = 0,
                maxRow = 0,
                originX = originX,
                originY = originY,
                resolution = levelOneResolution * 2.0,
                tileSizePx = 512,
            ),
        )
    }
}
