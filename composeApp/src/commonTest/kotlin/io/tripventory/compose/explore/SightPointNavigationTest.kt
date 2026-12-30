package io.tripventory.compose.explore

import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.explore.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SightPointNavigationTest {
    private val far = GeoPoint(47.0, 15.0)
    private val near = GeoPoint(46.0, 6.0)

    @Test
    fun serialPlacesNavigateToTheirComponentsNotTheStandInPoint() {
        val geometry = EntityGeometryDto(
            points = listOf(GeoPointDto(46.5, 10.0)), outlines = emptyList(),
            components = listOf(GeoPointDto(far.lat, far.lon), GeoPointDto(near.lat, near.lon)),
        )

        assertEquals(listOf(far, near), sightNavigationPoints(geometry))
    }

    @Test
    fun locatingOrdersNearestFirstAndSteppingWraps() {
        val state = SightNavigationState(listOf(far, near))
        assertNull(state.selectedPoint, "Nothing is chosen for the person before they pick or share a location")

        state.located(GeoPoint(46.1, 6.1))

        assertEquals(near, state.selectedPoint)
        state.step(1)
        assertEquals(far, state.selectedPoint)
        state.step(1)
        assertEquals(near, state.selectedPoint)
    }

    @Test
    fun aFailedReadingKeepsTheChoice() {
        val state = SightNavigationState(listOf(far, near))
        state.step(-1)

        state.located(null)

        assertEquals(near, state.selectedPoint)
        assertTrue(state.locateFailed)
    }

    @Test
    fun aRefusedRefreshNeverDisplaysThePreviousPositionOrReordersTheSelectedDestination() {
        val state = SightNavigationState(listOf(far, near))
        state.beginLocate()
        state.located(GeoPoint(46.1, 6.1))
        assertEquals(near, state.selectedPoint)
        assertEquals(near, state.points.first())
        state.beginLocate()
        assertNull(state.origin)
        assertEquals(listOf(far, near), state.points)
        assertEquals(near, state.selectedPoint)
        state.located(null)
        assertNull(state.origin)
        assertEquals(near, state.selectedPoint)
        assertTrue(state.locateFailed)
    }

    @Test
    fun explicitChoiceWhileLocationIsPendingSurvivesTheNearestSort() {
        val state = SightNavigationState(listOf(far, near))
        state.beginLocate()
        state.step(1)
        assertEquals(far, state.selectedPoint)
        state.located(GeoPoint(46.1, 6.1))
        assertEquals(listOf(near, far), state.points)
        assertEquals(far, state.selectedPoint)
        assertEquals(1, state.selected)
    }
}
