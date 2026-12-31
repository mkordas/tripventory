package io.tripventory.compose.explore.map

import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.explore.GeoBounds
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineRegionPlanTest {
    private fun lon(x: Double, z: Int) = x / (1 shl z) * 360.0 - 180.0
    private fun lat(y: Double, z: Int) = atan(sinh(PI * (1.0 - 2.0 * y / (1 shl z)))) * 180.0 / PI
    private fun cells(runs: List<TileRun>) = TilePlan(runs).keys().map { it.x to it.y }.toSet()

    /** Closed ring through tile coordinates of level [z]. */
    private fun ring(z: Int, vararg points: Pair<Double, Double>): WorldMapRing {
        val coordinates = points.flatMap { (x, y) -> listOf(lon(x, z).toFloat(), lat(y, z).toFloat()) }.toFloatArray()
        return WorldMapRing("SYNTH", coordinates, -180f, 180f, -85f, 85f)
    }

    @Test
    fun indexFollowsPlanOrderAndRejectsTilesOutside() {
        val plan = TilePlan(listOf(TileRun(3, 2, 1, 3), TileRun(3, 2, 6, 7), TileRun(4, 5, 0, 1)))
        assertEquals(7, plan.size)
        plan.keys().forEachIndexed { index, key -> assertEquals(index, plan.indexOf(key)) }
        assertEquals(-1, plan.indexOf(TileKey(3, 4, 2)))
        assertEquals(-1, plan.indexOf(TileKey(4, 1, 2)))
        // Cutting the finest level keeps every remaining position.
        val shorter = plan.through(3)
        assertEquals(5, shorter.size)
        shorter.keys().forEach { assertEquals(plan.indexOf(it), shorter.indexOf(it)) }
    }

    @Test
    fun boundsCoverExactlyTheTouchedTiles() {
        val z = 5
        val inside = GeoBounds(south = lat(11.9, z), west = lon(4.1, z), north = lat(10.1, z), east = lon(6.5, z))
        assertEquals((4..6).flatMap { x -> (10..11).map { x to it } }.toSet(), cells(boundsLevel(inside, z)))
        assertEquals(1 shl 6, TilePlan(boundsLevel(GeoBounds.WORLD, 3)).size)
    }

    @Test
    fun boundsAcrossTheAntimeridianKeepBothSidesOnly() {
        val z = 4
        val fiji = GeoBounds(south = lat(8.9, z), west = lon(15.2, z), north = lat(8.1, z), east = lon(0.8, z))
        assertTrue(fiji.crossesAntimeridian)
        assertEquals(setOf(15 to 8, 0 to 8), cells(boundsLevel(fiji, z)))
    }

    @Test
    fun outlineFillsTheInsideAndLeavesOutTheBoundingBoxCorner() {
        // An L in tile units of level 5: the notch x 13..15, y 10..12 belongs to the box but not to the shape.
        val shape = ring(5, 10.5 to 10.5, 12.5 to 10.5, 12.5 to 13.5, 15.5 to 13.5, 15.5 to 15.5, 10.5 to 15.5)
        val expected = (10..12).flatMap { x -> (10..15).map { x to it } } + (13..15).flatMap { x -> (13..15).map { x to it } }
        assertEquals(expected.toSet(), cells(outlineLevel(listOf(shape), 5)))
    }

    @Test
    fun outlineKeepsAThinDiagonalAndAnEnclaveHole() {
        val sliver = ring(5, 2.2 to 2.2, 5.8 to 5.8, 5.7 to 5.8)
        val tiles = cells(outlineLevel(listOf(sliver), 5))
        assertTrue((2..5).all { (it to it) in tiles }, tiles.toString())
        val outer = ring(5, 10.5 to 10.5, 19.5 to 10.5, 19.5 to 19.5, 10.5 to 19.5)
        val hole = ring(5, 12.5 to 12.5, 17.5 to 12.5, 17.5 to 17.5, 12.5 to 17.5)
        val filled = cells(outlineLevel(listOf(outer, hole), 5))
        assertTrue((15 to 15) !in filled)
        assertTrue((11 to 15) in filled && (12 to 15) in filled && (18 to 18) in filled)
    }

    @Test
    fun levelsAreAddedWholeUntilTheLimit() {
        val area = GeoBounds(south = 46.0, west = 7.0, north = 47.0, east = 8.0)
        val small = assertNotNull(planLevels(10, 10) { boundsLevel(area, it) })
        val large = assertNotNull(planLevels(10, 100) { boundsLevel(area, it) })
        assertTrue(small.size <= 10 && large.size <= 100)
        assertTrue(small.maxZoom < large.maxZoom)
        assertEquals(OFFLINE_MIN_TILE_ZOOM, large.runs.first().z)
        assertEquals(cells(boundsLevel(area, small.maxZoom)), cells(small.runs.filter { it.z == small.maxZoom }))
        assertNull(planLevels(10, 63) { boundsLevel(GeoBounds.WORLD, it) })
        assertNull(planLevels(10, 100) { outlineLevel(emptyList(), it) })
    }
}
