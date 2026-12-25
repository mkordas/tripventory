package io.tripventory.compose.explore.map

import androidx.compose.ui.unit.IntSize
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    @Test
    fun budgetedPlacementsMatchBruteForceWithDeterministicTies() {
        val grid = globalGrid(tileSizePx = 64)!!
        val camera = camera(GeoPoint(0.0, 0.0))
        val expected = (0 until 8).flatMap { row -> (0 until 8).map { col ->
            PlacedTile(TileKey(1, col, row), col * 64.0, row * 64.0, 64.0)
        } }.sortedWith(compareBy<PlacedTile> { tile ->
            val dx = tile.left + tile.sizePx / 2.0 - 256.0
            val dy = tile.top + tile.sizePx / 2.0 - 256.0
            dx * dx + dy * dy
        }.thenBy { it.top }.thenBy { it.left })
        val nearest = grid.visibleTiles(camera, maxTiles = 5)
        assertEquals(expected.take(5).map { it.key }, nearest.map { it.key })
        nearest.zip(expected.take(5)).forEach { (actual, reference) ->
            assertEquals(reference.left, actual.left, 1e-9)
            assertEquals(reference.top, actual.top, 1e-9)
            assertEquals(reference.sizePx, actual.sizePx, 1e-9)
        }
        assertEquals(expected.take(MAX_VISIBLE_TILES).map { it.key },
            grid.visibleTiles(camera, maxTiles = Int.MAX_VALUE).map { it.key })
        assertTrue(grid.visibleTiles(camera, maxTiles = 0).isEmpty())
        assertTrue(grid.visibleTiles(camera, maxTiles = -1).isEmpty())
    }

    @Test
    fun tinyCompatibleTilesAndExtremeViewportStillReturnOnlyNearestBudget() {
        val grid = globalGrid(tileSizePx = 1)!!
        val camera = camera(GeoPoint(0.0, 0.0), IntSize(Int.MAX_VALUE, Int.MAX_VALUE), density = 0.5f)
        val tiles = grid.visibleTiles(camera, maxTiles = Int.MAX_VALUE)
        assertEquals(MAX_VISIBLE_TILES, tiles.size)
        assertEquals(TileKey(1, 255, 255), tiles.first().key)
        assertEquals(0.5, tiles.first().sizePx, 1e-9)
        assertEquals(tiles.first(), grid.visibleTiles(camera, maxTiles = 1).single())
        assertTrue(tiles.all { it.key.x in 0..511 && it.key.y in 0..511 })
        assertEquals(tiles.size, tiles.map { it.left to it.top }.distinct().size)
    }

    @Test
    fun exactRegionalWorldEdgesClipNumericalToleranceWithoutInventingCoverage() {
        val regional = EarthGrid.fromWmts(
            id = "rounded-southeast",
            level = 1,
            matrixWidth = 2,
            matrixHeight = 2,
            minColumn = 1,
            maxColumn = 1,
            minRow = 1,
            maxRow = 1,
            originX = originX - 0.000005,
            originY = originY + 0.000005,
            resolution = levelOneResolution * (1.0 - 5e-10),
            tileSizePx = 256,
        )!!
        assertEquals(TileKey(1, 1, 1), regional.tileAt(GeoPoint(-90.0, 180.0)))
        assertNull(regional.tileAt(GeoPoint(-90.0, -180.0)))
        assertNull(regional.tileAt(GeoPoint(90.0, 180.0)))
        val northwest = regional.copy(
            id = "rounded-northwest",
            minColumn = 0, maxColumn = 0, minRow = 0, maxRow = 0,
            originX = originX + 0.000005, originY = originY - 0.000005,
        )
        assertEquals(TileKey(1, 0, 0), northwest.tileAt(GeoPoint(90.0, -180.0)))
        assertNull(northwest.tileAt(GeoPoint(90.0, 180.0)))
        val global = regional.copy(minColumn = 0, maxColumn = 1, minRow = 0, maxRow = 1)
        assertEquals(TileKey(1, 0, 1), global.tileAt(GeoPoint(-90.0, 180.0)))
        assertEquals(TileKey(1, 0, 0), global.tileAt(GeoPoint(90.0, -180.0)))

        val partial = EarthGrid.fromWmts("partial", 1, 1, 1, 0, 0, 0, 0,
            originX, originY, levelOneResolution, 300)!!
        assertNull(partial.tileAt(GeoPoint(-90.0, 180.0)))
    }

    @Test
    fun incompatibleConstructionAndCopyFailClosedLikeFactory() {
        val grid = globalGrid()!!
        assertFailsWith<IllegalArgumentException> { grid.copy(originX = 0.0) }
        assertFailsWith<IllegalArgumentException> { grid.copy(resolution = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { grid.copy(matrixWidth = 3, maxColumn = 2) }
        assertFailsWith<IllegalArgumentException> { grid.copy(minRow = 2) }
        assertFailsWith<IllegalArgumentException> { grid.copy(tileSizePx = 0) }
        assertFailsWith<IllegalArgumentException> {
            EarthGrid("bad-direct", 1, 2, 2, 0, 1, 0, 1, 0.0, originY, levelOneResolution, 256)
        }
        // Numeric tile addresses alone do not identify provider matrices.
        val otherMatrix = grid.copy(id = "a-different-matrix")
        assertEquals(grid.tileAt(GeoPoint(0.0, 0.0)), otherMatrix.tileAt(GeoPoint(0.0, 0.0)))
        assertTrue(grid.id != otherMatrix.id)
    }
}
