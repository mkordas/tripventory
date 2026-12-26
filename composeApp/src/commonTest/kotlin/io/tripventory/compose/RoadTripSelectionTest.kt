package io.tripventory.compose

import io.tripventory.compose.timeline.WrapSelection
import io.tripventory.compose.timeline.wrapSpan
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.PlaceDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoadTripSelectionTest {
    @Test
    fun exactCodeAndSightsSurviveCrowdedCityResults() {
        val airport = AirportDirectoryItemDto("a", iataCode = "ABC", icaoCode = "XABC", name = "Example", lifecycleStatus = "ACTIVE")
        val cities = List(20) { PlaceDto("c$it", "CITY", "Abc $it", "ACTIVE") }
        val sight = PlaceDto("s", "ATTRACTION", "Abc tower", "ACTIVE")
        val groups = listOf(cities, listOf(sight, sight), listOf(PlaceDto("a", "AIRPORT", "Abc", "ACTIVE")))
        val matches = tripPlaceMatches("abc", groups, listOf(airport))
        assertEquals(listOf("a", "c0", "s"), matches.take(3).map { it.geoEntityId })
        assertEquals(12, matches.distinctBy { it.geoEntityId }.size)
    }

    @Test
    fun translatedCityKeepsItsServerRankAndExactAirportCodesWin() {
        val airport = AirportDirectoryItemDto("a", iataCode = "ABC", icaoCode = "XABC",
            name = "Paris Airport", lifecycleStatus = "ACTIVE")
        val city = PlaceDto("city", "CITY", "Paryż", "ACTIVE")
        val sight = PlaceDto("sight", "ATTRACTION", "Paris Museum", "ACTIVE")
        val groups = listOf(listOf(city), listOf(sight))
        assertEquals(listOf("city", "sight", "a"), tripPlaceMatches("Paris", groups, listOf(airport)).map { it.geoEntityId })
        assertEquals("a", tripPlaceMatches("xabc", groups, listOf(airport)).first().geoEntityId)
    }

    @Test
    fun wrapUsesWholeEntriesInEitherDirection() {
        val trip = LogbookEntryDto("1", "TRIP", "2024-01-03", "2024-01-06", "Trip")
        val earlier = trip.copy(activityId = "2", occurredOn = "2024-01-01", endsOn = "2024-01-01")
        val start = checkNotNull(trip.wrapSpan())
        val end = checkNotNull(earlier.wrapSpan())
        val range = checkNotNull(WrapSelection(start).select(end)).range
        assertEquals(range, WrapSelection(end).select(start)?.range)
        assertTrue(range.contains(start) && range.contains(end))
        assertNull(WrapSelection(start).select(start))
        assertNull(trip.copy(datePrecision = "YEAR").wrapSpan())
        assertNull(trip.copy(occurredOn = null).wrapSpan())
        assertNull(trip.copy(endsOn = null).wrapSpan())
        assertNull(trip.copy(kind = "VISIT", datePrecision = "DATE_RANGE", endsOn = null).wrapSpan())
        assertNull(trip.copy(kind = "FLIGHT", endsOn = null).wrapSpan())
        val crossing = trip.copy(kind = "FLIGHT", occurredOn = "2024-01-02", endsOn = "2024-01-01")
        assertEquals(end.start, crossing.wrapSpan()?.start)
        assertEquals("2024-01-02", crossing.wrapSpan()?.end.toString())
    }
}
