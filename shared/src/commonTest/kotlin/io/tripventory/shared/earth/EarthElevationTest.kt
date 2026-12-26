package io.tripventory.shared.earth

import kotlin.test.Test
import kotlin.test.assertEquals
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
