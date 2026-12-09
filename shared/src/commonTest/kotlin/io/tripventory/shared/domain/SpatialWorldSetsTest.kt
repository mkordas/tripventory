package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SpatialWorldSetsTest {
    private fun sets(lat: Double, elevation: Int? = null) = SpatialWorldSets.memberships(lat, elevation).map { it.set }

    @Test
    fun arcticCircleIsStrictlyNorthOf6656() {
        assertEquals(listOf(SpatialWorldSet.ARCTIC_CIRCLE), sets(78.2232)) // Longyearbyen
        assertTrue(sets(66.56).isEmpty())
        assertTrue(sets(-78.0).isEmpty(), "Antarctic is not the Arctic Circle")
    }

    @Test
    fun equatorialBeltIsSymmetricAroundZero() {
        assertEquals(listOf(SpatialWorldSet.EQUATORIAL_BELT), sets(-0.6254)) // Galápagos
        assertEquals(listOf(SpatialWorldSet.EQUATORIAL_BELT), sets(10.0))
        assertEquals(listOf(SpatialWorldSet.EQUATORIAL_BELT), sets(-10.0))
        assertTrue(sets(10.01).isEmpty())
    }

    @Test
    fun highAltitudeNeedsAKnownElevationAbove3000() {
        assertEquals(listOf(SpatialWorldSet.HIGH_ALTITUDE), sets(27.9881, 8849))
        assertTrue(sets(45.0, 3000).isEmpty())
        assertTrue(sets(45.0, null).isEmpty(), "unknown elevation is never guessed")
    }

    @Test
    fun membershipsAreCombinedAndExplained() {
        val m = SpatialWorldSets.memberships(-0.15, 5199) // Mount Kenya
        assertEquals(setOf(SpatialWorldSet.EQUATORIAL_BELT, SpatialWorldSet.HIGH_ALTITUDE), m.map { it.set }.toSet())
        assertTrue(m.all { it.because.isNotBlank() })
    }

    @Test
    fun quadrantsFollowSignsAndBorderPointsCountForBothSides() {
        assertEquals(setOf(HemisphereQuadrant.NORTH_EAST), SpatialWorldSets.quadrants(41.89, 12.49))
        assertEquals(setOf(HemisphereQuadrant.SOUTH_WEST), SpatialWorldSets.quadrants(-13.16, -72.54))
        assertEquals(
            setOf(HemisphereQuadrant.NORTH_EAST, HemisphereQuadrant.NORTH_WEST),
            SpatialWorldSets.quadrants(51.4779, 0.0), // Greenwich
        )
        assertEquals(HemisphereQuadrant.entries.toSet(), SpatialWorldSets.quadrants(0.0, 0.0))
        val both = setOf(HemisphereQuadrant.NORTH_EAST, HemisphereQuadrant.NORTH_WEST)
        assertEquals(both, SpatialWorldSets.quadrants(10.0, 180.0))
        assertEquals(both, SpatialWorldSets.quadrants(10.0, -180.0))
    }

    @Test
    fun fourHemispheresCollectsAcrossVisitedPoints() {
        val visited = listOf(48.86 to 2.29, 40.69 to -74.04)
        assertEquals(setOf(HemisphereQuadrant.NORTH_EAST, HemisphereQuadrant.NORTH_WEST), SpatialWorldSets.collectedQuadrants(visited))
        assertEquals(emptySet(), SpatialWorldSets.collectedQuadrants(emptyList()))
    }

    @Test
    fun outOfRangeCoordinatesAreRejected() {
        assertFailsWith<IllegalArgumentException> { SpatialWorldSets.memberships(91.0, null) }
        assertFailsWith<IllegalArgumentException> { SpatialWorldSets.quadrants(0.0, 181.0) }
    }
}
