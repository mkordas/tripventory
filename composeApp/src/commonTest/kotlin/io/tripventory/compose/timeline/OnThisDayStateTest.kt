package io.tripventory.compose.timeline

import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnThisDayStateTest {
    private fun e(id: String, years: Int = 2) = OnThisDayEntryDto(id, "VISIT", "2020-01-01", years, id)

    @Test
    fun `empty page hides the section`() {
        assertFalse(OnThisDayState().withPage(OnThisDayPageDto("2025-01-01"), append = false).visible)
    }

    @Test
    fun `highlights show first and expanding reveals the paged list without duplicates`() {
        val all = listOf(e("a"), e("b"), e("c"), e("d"))
        val s = OnThisDayState().withPage(OnThisDayPageDto("2025-01-01", all.take(3), all, "n"), append = false)
        assertEquals(3, s.shown.size)
        assertTrue(s.canExpand)
        val open = s.expand()
        assertEquals(4, open.shown.size)
        assertTrue(open.canLoadMore)
        val more = open.withPage(OnThisDayPageDto("2025-01-01", entries = listOf(e("d"), e("z")), nextCursor = null), append = true)
        assertEquals(listOf("a", "b", "c", "d", "z"), more.shown.map { it.activityId })
        assertEquals(3, more.highlights.size)
        assertFalse(more.canLoadMore)
    }

    @Test
    fun `memory navigation uses correct record identifiers`() {
        assertEquals(io.tripventory.shared.domain.AppRoute.FlightDetail("f"), memoryRoute(e("f").copy(kind = "FLIGHT")))
        assertEquals(io.tripventory.shared.domain.AppRoute.RoadTripDetail("trip"), memoryRoute(e("t").copy(kind = "TRIP", targetId = "trip")))
        assertEquals(io.tripventory.shared.domain.AppRoute.EntityCard("place"), memoryRoute(e("v").copy(geoEntityId = "place")))
        assertEquals(null, memoryRoute(e("t").copy(kind = "TRIP")))
    }

    @Test
    fun `memory detail back returns to logbook only for the originating detail`() {
        val nav = LogbookMemoryNavigation()
        val flight = io.tripventory.shared.domain.AppRoute.FlightDetail("f")
        val trips = io.tripventory.shared.domain.AppRoute.RoadTrips
        val logbook = io.tripventory.shared.domain.AppRoute.Logbook
        nav.navigating(logbook, flight)
        assertEquals(logbook, nav.backFrom(flight, trips))
        nav.navigating(flight, trips)
        assertEquals(trips, nav.backFrom(flight, trips))
    }

    @Test
    fun `place opened from a logbook detail still returns to the logbook`() {
        val nav = LogbookMemoryNavigation()
        val flight = io.tripventory.shared.domain.AppRoute.FlightDetail("f")
        val place = io.tripventory.shared.domain.AppRoute.EntityCard("g")
        val explore = io.tripventory.shared.domain.AppRoute.Explore()
        nav.navigating(io.tripventory.shared.domain.AppRoute.Logbook, flight)
        nav.navigating(flight, place)
        assertEquals(io.tripventory.shared.domain.AppRoute.Logbook, nav.backFrom(place, explore))
    }

    @Test
    fun `years ago picks singular, few and many forms`() {
        assertEquals(UiTextWorld.LOGBOOK_TODAY_YEARS_ONE, yearsAgoKey(1))
        assertEquals(UiTextWorld.LOGBOOK_TODAY_YEARS_FEW, yearsAgoKey(3))
        assertEquals(UiTextWorld.LOGBOOK_TODAY_YEARS_MANY, yearsAgoKey(12))
        assertEquals(UiTextWorld.LOGBOOK_TODAY_YEARS_MANY, yearsAgoKey(11))
        assertEquals(UiTextWorld.LOGBOOK_TODAY_YEARS_FEW, yearsAgoKey(22))
    }
}
