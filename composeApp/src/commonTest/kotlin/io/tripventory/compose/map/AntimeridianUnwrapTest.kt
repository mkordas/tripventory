package io.tripventory.compose.map

import io.tripventory.shared.domain.GeoCoordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AntimeridianUnwrapTest {
    private fun at(lat: Double, lon: Double) = GeoCoordinate(lat, lon)

    @Test
    fun routeOverTheAntimeridianBecomesOneContinuousLine() {
        val tokyoToLosAngeles = unwrapLongitudes(listOf(at(35.7, 139.7), at(34.0, -118.2)))
        val gap = kotlin.math.abs(tokyoToLosAngeles[1].longitude - tokyoToLosAngeles[0].longitude)
        assertTrue(gap <= 180.0, "legs must stay shorter than half the world, was $gap")
        val centre = tokyoToLosAngeles.map { it.longitude }.let { (it.min() + it.max()) / 2 }
        assertTrue(centre in -180.0..180.0, "the middle of the route must sit inside the map, was $centre")
        assertEquals(listOf(-1, 0), worldCopiesFor(tokyoToLosAngeles.minOf { it.longitude }, tokyoToLosAngeles.maxOf { it.longitude }))
    }

    @Test
    fun routeThatDoesNotCrossIsLeftAlone() {
        val result = unwrapLongitudes(listOf(at(52.5, 13.4), at(48.9, 2.3)))
        assertEquals(listOf(13.4, 2.3), result.map { it.longitude })
    }

    @Test
    fun fijiToSamoaStaysCompact() {
        val result = unwrapLongitudes(listOf(at(-17.7, 178.0), at(-13.8, -172.0), at(-21.1, -175.2)))
        assertTrue(result.map { it.longitude }.let { it.max() - it.min() } < 20.0)
    }

    @Test
    fun routeBackAndForthOverTheEdgeNeverJumps() {
        val result = unwrapLongitudes(listOf(at(0.0, 170.0), at(0.0, -170.0), at(0.0, 170.0), at(0.0, -170.0)))
        assertTrue(result.zipWithNext().all { (a, b) -> kotlin.math.abs(a.longitude - b.longitude) <= 180.0 })
    }

    @Test
    fun worldCopiesCoverOnlyWhatTheRouteTouches() {
        assertEquals(listOf(0), worldCopiesFor(-20.0, 40.0))
        assertEquals(listOf(0, 1), worldCopiesFor(170.0, 200.0))
        assertEquals(listOf(-1, 0), worldCopiesFor(-200.0, -170.0))
    }

    @Test
    fun emptyAndSinglePoint() {
        assertTrue(unwrapLongitudes(emptyList()).isEmpty())
        assertEquals(10.0, unwrapLongitudes(listOf(at(1.0, 10.0))).single().longitude)
    }

    @Test
    fun unwrappedProjectionContinuesPastTheEdge() {
        val edge = WorldMapProjection.projectUnwrapped(180.0, 0.0).first
        val past = WorldMapProjection.projectUnwrapped(190.0, 0.0).first
        assertTrue(past > edge)
        assertEquals(WorldMapProjection.project(200.0, 0.0).first, edge)
    }
}
