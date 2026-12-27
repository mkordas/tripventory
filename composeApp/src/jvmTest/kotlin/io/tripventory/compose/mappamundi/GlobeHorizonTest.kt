package io.tripventory.compose.mappamundi

import io.tripventory.compose.globe.GlobeVector
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobeHorizonTest {
    private fun ring(vararg coordinates: Pair<Double, Double>): FloatArray {
        val view = GlobeView(0f, 0f)
        return coordinates.flatMap { (lat, lon) ->
            val v = GlobeVector.of(lat, lon)
            listOf(view.x(v), view.y(v), view.z(v))
        }.toFloatArray()
    }

    private fun signedArea(points: FloatArray): Double {
        var area = 0.0
        var j = points.size - 2
        for (i in points.indices step 2) {
            area += points[j].toDouble() * points[i + 1] - points[i].toDouble() * points[j + 1]
            j = i
        }
        return area / 2
    }

    private fun windingAt(points: FloatArray, x: Double, y: Double): Double {
        var winding = 0.0
        var j = points.size - 2
        for (i in points.indices step 2) {
            val ax = points[j] - x
            val ay = points[j + 1] - y
            val bx = points[i] - x
            val by = points[i + 1] - y
            winding += atan2(ax * by - ay * bx, ax * bx + ay * by)
            j = i
        }
        return winding
    }

    private fun insideDisk(points: FloatArray): Boolean =
        (points.indices step 2).all { hypot(points[it].toDouble(), points[it + 1].toDouble()) <= 1.000001 }

    @Test
    fun visibleSliverCannotDisappearWhenAnIdenticalHiddenEdgeHasMoreVertices() {
        val coarse = ring(-20.0 to 80.0, -20.0 to 110.0, 20.0 to 110.0, 20.0 to 80.0)
        // Densify only the hidden B–C minor great-circle arc. The actual geographic
        // boundary stays identical and its visible vertices still number two.
        val dense = buildList {
            addAll(coarse.take(6))
            for (i in 1..80) {
                val t = i / 81.0
                val p = DoubleArray(3) { coarse[3 + it] + (coarse[6 + it] - coarse[3 + it]) * t }
                val length = sqrt(p.sumOf { it * it })
                addAll(p.map { (it / length).toFloat() })
            }
            addAll(coarse.drop(6))
        }.toFloatArray()
        val a = assertNotNull(clipGlobeRing(coarse, includeWalls = true))
        val b = assertNotNull(clipGlobeRing(dense, includeWalls = true))
        assertTrue(abs(signedArea(a.roof)) > 0.01)
        assertEquals(signedArea(a.roof), signedArea(b.roof), 0.0001)
        assertTrue(insideDisk(a.roof) && insideDisk(b.roof))
        assertEquals(12, a.wallEdges.size, "Only three real visible edges; no artificial limb walls")
        assertEquals(a.wallEdges.toList(), b.wallEdges.toList())
        // The first original edge is visible→hidden. Its first crossing lies
        // exactly on the normalized great-circle intersection, not hidden B's azimuth.
        val t = coarse[2].toDouble() / (coarse[2] - coarse[5])
        val x = coarse[0] + (coarse[3] - coarse[0]) * t
        val y = coarse[1] + (coarse[4] - coarse[1]) * t
        val length = hypot(x, y)
        assertEquals(x / length, a.wallEdges[2].toDouble(), 1e-6)
        assertEquals(y / length, a.wallEdges[3].toDouble(), 1e-6)
    }

    @Test
    fun fullyVisibleAndHiddenRingsAndPolarOrDatelineCrossingsStayHonest() {
        val hidden = ring(-10.0 to 150.0, 10.0 to 150.0, 10.0 to 170.0)
        assertNull(clipGlobeRing(hidden))
        val front = ring(-10.0 to -10.0, 10.0 to -10.0, 10.0 to 10.0, -10.0 to 10.0)
        val visible = assertNotNull(clipGlobeRing(front, includeWalls = true))
        assertEquals(listOf(front[0], front[1], front[3], front[4], front[6], front[7], front[9], front[10]), visible.roof.toList())
        assertEquals(16, visible.wallEdges.size)
        val polar = assertNotNull(clipGlobeRing(ring(-80.0 to -120.0, -80.0 to -30.0, -80.0 to 30.0, -80.0 to 120.0)))
        assertTrue(insideDisk(polar.roof))
        assertTrue(abs(signedArea(polar.roof)) > 1e-4)
        val datelineView = GlobeView(180f, 0f)
        val dateline = listOf(-10.0 to 170.0, 10.0 to 170.0, 10.0 to -170.0, -10.0 to -170.0)
            .flatMap { (lat, lon) ->
                val v = GlobeVector.of(lat, lon)
                listOf(datelineView.x(v), datelineView.y(v), datelineView.z(v))
            }.toFloatArray()
        val across = assertNotNull(clipGlobeRing(dateline))
        assertTrue(insideDisk(across.roof))
        assertTrue(abs(signedArea(across.roof)) in 0.01..0.2)
        assertTrue(across.wallEdges.isEmpty())
    }

    @Test
    fun partialRingContainingBackAntipodeDoesNotFillTheVisibleDisk() {
        val input = ring(-20.0 to -170.0, 0.0 to 80.0, 20.0 to -170.0)
        val clipped = assertNotNull(clipGlobeRing(input, includeWalls = true))
        assertTrue(insideDisk(clipped.roof))
        assertTrue(abs(windingAt(clipped.roof, 0.0, 0.0)) < PI, "The visible centre is outside this back-side country")
        assertTrue(abs(signedArea(clipped.roof)) < 0.02)
        assertEquals(8, clipped.wallEdges.size, "Only the two actual visible edges can have tower walls")
        val reversed = input.toList().chunked(3).reversed().flatten().toFloatArray()
        val opposite = assertNotNull(clipGlobeRing(reversed))
        assertEquals(signedArea(clipped.roof), -signedArea(opposite.roof), 1e-4)
    }

    @Test
    fun concaveRingWithTwoVisibleChainsDoesNotInventLandAcrossItsOpening() {
        val input = ring(-30.0 to 80.0, -30.0 to 110.0, 30.0 to 110.0, 30.0 to 80.0,
            20.0 to 80.0, 20.0 to 100.0, -20.0 to 100.0, -20.0 to 80.0)
        val clipped = assertNotNull(clipGlobeRing(input))
        val view = GlobeView(0f, 0f)
        fun winding(lat: Double): Double {
            val v = GlobeVector.of(lat, 85.0)
            return windingAt(clipped.roof, view.x(v).toDouble(), view.y(v).toDouble())
        }
        assertTrue(abs(winding(-25.0)) > PI)
        assertTrue(abs(winding(25.0)) > PI)
        assertTrue(abs(winding(0.0)) < PI, "The two visible chains must not be joined by invented land")
    }
}
