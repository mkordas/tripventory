package io.tripventory.shared.earth

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class EarthElevationTest {
    @Test
    fun samplesFlatOceanAtZeroMetres() {
        assertEquals(0.0, grid(listOf(0.0, 0.0, 0.0, 0.0)).heightMetersAt(0.5 / 3600, 0.5 / 3600))
    }

    @Test
    fun bilinearlySamplesRamp() {
        val ramp = grid(listOf(0.0, 10.0, 20.0, 30.0))
        assertEquals(15.0, ramp.heightMetersAt(0.5 / 3600, 0.5 / 3600))
    }

    @Test
    fun preservesNegativeHeights() {
        val belowSeaLevel = grid(listOf(-20.0, -10.0, 0.0, 10.0))
        assertEquals(-5.0, belowSeaLevel.heightMetersAt(0.5 / 3600, 0.5 / 3600))
    }

    @Test
    fun refusesToInterpolateThroughVoidCorner() {
        val withVoid = grid(listOf(0.0, 10.0, 20.0, 30.0), listOf(true, false, false, false))
        assertNull(withVoid.heightMetersAt(0.5 / 3600, 0.5 / 3600))
        assertEquals(10.0, withVoid.heightMetersAt(1.0 / 3600, 1.0 / 3600))
    }

    @Test
    fun samplesSharedTileEdgeFromEitherSide() {
        val westTile = grid(listOf(4.0, 8.0, 5.0, 9.0), west = 0.0)
        val eastTile = grid(listOf(8.0, 12.0, 9.0, 13.0), west = 1.0 / 3600)

        assertEquals(8.0, westTile.heightMetersAt(1.0 / 3600, 1.0 / 3600))
        assertEquals(8.0, eastTile.heightMetersAt(1.0 / 3600, 1.0 / 3600))
    }

    @Test
    fun rejectsUnknownAndUnsupportedDatumConversions() {
        val known = grid(listOf(1.0, 1.0, 1.0, 1.0))
        assertNull(known.heightMetersAt(0.5 / 3600, 0.5 / 3600, EarthElevationVerticalDatum.WGS84_ELLIPSOID))

        val unknown = grid(listOf(1.0, 1.0, 1.0, 1.0), datum = EarthElevationVerticalDatum.UNKNOWN)
        assertNull(unknown.heightMetersAt(0.5 / 3600, 0.5 / 3600))
    }

    @Test
    fun exactNonzeroSourcePointDoesNotInterpolateThroughNeighbourVoids() {
        val west = 179.0
        val north = 45.0
        val spacing = 1.0 / 3600.0
        val grid = EarthElevationGrid(3, 3, west, north, 1.0, 1.0,
            EarthElevationVerticalDatum.EGM2008,
            List(9) { if (it == 4) 42.0 else Double.NaN },
            List(9) { it != 4 })
        val latitude = north - spacing
        val longitude = west + spacing
        assertEquals(42.0, grid.heightMetersAt(latitude, longitude))
        // A genuinely off-grid point still has a positively weighted void neighbour.
        assertNull(grid.heightMetersAt(latitude, longitude + 1e-9))
        assertNull(grid.heightMetersAt(latitude + 1e-9, longitude))
        assertNull(grid.heightMetersAt(latitude, west - 1e-9))
    }

    @Test
    fun samplesSharedEdgeAtRealNonzeroOriginWithDistinctAxisSpacings() {
        val west = 179.0
        val north = -20.0
        val dx = 3.0 / 3600.0
        val dy = 1.5 / 3600.0
        val a = EarthElevationGrid(2, 2, west, north, 3.0, 1.5,
            EarthElevationVerticalDatum.EGM2008, listOf(4.0, 8.0, 5.0, 9.0), List(4) { false })
        val b = EarthElevationGrid(2, 2, west + dx, north, 3.0, 1.5,
            EarthElevationVerticalDatum.EGM2008, listOf(8.0, 12.0, 9.0, 13.0), List(4) { false })
        assertEquals(8.0, a.heightMetersAt(north, west + dx))
        assertEquals(8.0, b.heightMetersAt(north, west + dx))
        assertEquals(9.0, a.heightMetersAt(north - dy, west + dx))
        assertEquals(9.0, b.heightMetersAt(north - dy, west + dx))
        assertEquals(6.5, requireNotNull(a.heightMetersAt(north - dy / 2, west + dx / 2)), 1e-8)
        assertNull(a.heightMetersAt(north, west + dx + 1e-9))
        assertNull(b.heightMetersAt(north, west + dx - 1e-9))
        assertNull(a.heightMetersAt(north - dy - 1e-9, west))
    }

    @Test
    fun permitsNonfiniteVoidSentinelButRejectsUnmaskedNonfiniteValues() {
        val void = grid(listOf(Double.NaN, 10.0, 20.0, 30.0), listOf(true, false, false, false))
        assertEquals(10.0, void.heightMetersAt(1.0 / 3600, 1.0 / 3600))
        assertNull(void.heightMetersAt(0.5 / 3600, 0.5 / 3600))
        assertFailsWith<IllegalArgumentException> { grid(listOf(Double.NaN, 10.0, 20.0, 30.0)) }
        assertFailsWith<IllegalArgumentException> { grid(listOf(Double.POSITIVE_INFINITY, 10.0, 20.0, 30.0)) }
    }

    @Test
    fun singleRowAndColumnKeepPointCoverageAndValidHeights() {
        val row = EarthElevationGrid(2, 1, 0.0, 0.0, 1.0, 1.0,
            EarthElevationVerticalDatum.EGM2008, listOf(-10.0, 10.0), listOf(false, false))
        assertEquals(0.0, row.heightMetersAt(0.0, 0.5 / 3600.0))
        assertNull(row.heightMetersAt(1e-9, 0.5 / 3600.0))
        val column = EarthElevationGrid(1, 2, 0.0, 0.0, 1.0, 1.0,
            EarthElevationVerticalDatum.WGS84_ELLIPSOID, listOf(-8.0, -4.0), listOf(false, false))
        assertEquals(-6.0, column.heightMetersAt(-0.5 / 3600.0, 0.0))
        assertNull(column.heightMetersAt(-0.5 / 3600.0, 1e-9))
        assertNull(column.heightMetersAt(-0.5 / 3600.0, 0.0, EarthElevationVerticalDatum.EGM2008))
        assertNull(column.heightMetersAt(Double.NaN, 0.0))
    }

    @Test
    fun rejectsMalformedDimensionsAndUnrepresentableOrOutOfRangeGeometry() {
        fun malformed(width: Int = 2, height: Int = 2, west: Double = 0.0, north: Double = 0.0,
                      dx: Double = 1.0, dy: Double = 1.0, samples: List<Double> = List(4) { 0.0 },
                      mask: List<Boolean> = List(4) { false }) =
            EarthElevationGrid(width, height, west, north, dx, dy, EarthElevationVerticalDatum.EGM2008, samples, mask)
        assertFailsWith<IllegalArgumentException> { malformed(width = 0) }
        assertFailsWith<IllegalArgumentException> { malformed(width = Int.MAX_VALUE, height = Int.MAX_VALUE) }
        assertFailsWith<IllegalArgumentException> { malformed(mask = listOf(false)) }
        assertFailsWith<IllegalArgumentException> { malformed(dx = Double.MIN_VALUE) }
        assertFailsWith<IllegalArgumentException> { malformed(west = 179.0, dx = 1e-300) }
        assertFailsWith<IllegalArgumentException> { malformed(dx = Double.POSITIVE_INFINITY) }
        assertFailsWith<IllegalArgumentException> { malformed(west = 180.0) }
        assertFailsWith<IllegalArgumentException> { malformed(north = -90.0) }
    }

    @Test
    fun rejectsInteriorCoordinateCollapseDespiteDistinctEndpoints() {
        val tiny = 5.218225851422176e-11
        val samples = listOf(1.0, 2.0, 3.0)
        val mask = List(3) { false }
        assertFailsWith<IllegalArgumentException> {
            EarthElevationGrid(3, 1, 179.0, 0.0, tiny, 1.0,
                EarthElevationVerticalDatum.EGM2008, samples, mask)
        }
        assertFailsWith<IllegalArgumentException> {
            EarthElevationGrid(1, 3, 0.0, -89.5, 1.0, tiny / 2,
                EarthElevationVerticalDatum.EGM2008, samples, mask)
        }
    }

    private fun grid(
        samples: List<Double>,
        voidMask: List<Boolean> = List(samples.size) { false },
        west: Double = 0.0,
        datum: EarthElevationVerticalDatum = EarthElevationVerticalDatum.EGM2008,
    ) = EarthElevationGrid(
        width = 2,
        height = 2,
        westLongitude = west,
        northLatitude = 1.0 / 3600,
        longitudeSpacingArcSeconds = 1.0,
        latitudeSpacingArcSeconds = 1.0,
        verticalDatum = datum,
        samplesMeters = samples,
        voidMask = voidMask,
    )
}
