package io.tripventory.shared.domain

import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.FlightTimelineEntryDto
import io.tripventory.shared.api.FlightTimelinePageDto
import io.tripventory.shared.api.FlightTimelineProvenanceDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightTimelineTest {
    @Test
    fun `grouper groups flights by effective local departure date without inventing trips`() {
        val f1 = entry(id = "f1", dateLocal = "2026-08-10", flightNumber = "LO381")
        val f2 = entry(id = "f2", dateLocal = "2026-08-10", flightNumber = "LH134")
        val f3 = entry(id = "f3", dateLocal = "2026-08-05", flightNumber = "BA847")

        val groups = FlightTimelineGrouper.groupByEffectiveDepartureDate(listOf(f1, f2, f3))

        assertEquals(listOf("2026-08-10", "2026-08-05"), groups.map { it.dateIso })
        assertEquals(listOf("f1", "f2"), groups[0].flights.map { it.id })
        assertEquals(listOf("f3"), groups[1].flights.map { it.id })
    }

    @Test
    fun `mergePages deduplicates overlapping page boundaries while preserving order`() {
        val page0 = listOf(entry("f3", "2026-08-10"), entry("f2", "2026-08-09"))
        val page1 = listOf(entry("f2", "2026-08-09"), entry("f1", "2026-08-01"))

        val merged = FlightTimelineGrouper.mergePages(page0, page1)

        assertEquals(listOf("f3", "f2", "f1"), merged.map { it.id })
    }

    @Test
    fun `reducer handles pagination, filter normalization, errors, and account reset`() {
        val initial = FlightTimelineUiState(loading = true)
        val page0 = FlightTimelinePageDto(
            items = listOf(entry("f2", "2026-08-10"), entry("f1", "2026-08-05")),
            page = 0,
            pageSize = 2,
            totalCount = 3,
            hasNext = true,
            timeZoneId = "Europe/Warsaw",
            availableYears = listOf(2026, 2025),
            availableAirlines = listOf("LH", "LO"),
            availableAirports = listOf("FRA", "KRK", "WAW")
        )
        val afterFirst = FlightTimelineReducer.reduce(initial, FlightTimelineEvent.PageLoaded(page0, append = false))
        assertFalse(afterFirst.loading)
        assertTrue(afterFirst.hasNext)
        assertEquals(2, afterFirst.groups.size)
        assertEquals(3L, afterFirst.totalCount)

        val loadingMore = FlightTimelineReducer.reduce(afterFirst, FlightTimelineEvent.LoadMoreStarted)
        assertTrue(loadingMore.loadingMore)

        val page1 = page0.copy(
            items = listOf(entry("f0", "2025-12-31")),
            page = 1,
            hasNext = false
        )
        val afterSecond = FlightTimelineReducer.reduce(loadingMore, FlightTimelineEvent.PageLoaded(page1, append = true))
        assertFalse(afterSecond.loadingMore)
        assertFalse(afterSecond.hasNext)
        assertEquals(listOf("f2", "f1", "f0"), afterSecond.items.map { it.id })

        val filtered = FlightTimelineReducer.reduce(
            afterSecond,
            FlightTimelineEvent.FilterChanged(
                FlightTimelineFilter(year = 2026, airline = " lo ", airport = " krk ", status = FlightLifecycleStatus.COMPLETED)
            )
        )
        assertEquals(0, filtered.page)
        assertEquals("LO", filtered.filter.airline)
        assertEquals("KRK", filtered.filter.airport)
        assertTrue(filtered.filter.hasActiveFilters)

        val cleared = FlightTimelineReducer.reduce(filtered, FlightTimelineEvent.FiltersCleared)
        assertFalse(cleared.filter.hasActiveFilters)
        assertNull(cleared.filter.year)

        val failed = FlightTimelineReducer.reduce(cleared, FlightTimelineEvent.LoadFailed("Network error", append = false))
        assertEquals("Network error", failed.errorMessage)
        assertFalse(failed.loading)

        val reset = FlightTimelineReducer.reduce(failed, FlightTimelineEvent.AccountReset)
        assertTrue(reset.loading)
        assertTrue(reset.items.isEmpty())
    }

    private fun entry(
        id: String,
        dateLocal: String,
        flightNumber: String = "TV100"
    ) = FlightTimelineEntryDto(
        id = id,
        status = "COMPLETED",
        flightNumber = flightNumber,
        marketingCarrierCode = flightNumber.take(2),
        operatingCarrierCode = flightNumber.take(2),
        originIata = "KRK",
        destinationIata = "FRA",
        scheduledDeparture = FlightTimeDto("${dateLocal}T08:00:00", "Europe/Warsaw", "+02:00", "${dateLocal}T06:00:00Z"),
        scheduledArrival = FlightTimeDto("${dateLocal}T09:45:00", "Europe/Berlin", "+02:00", "${dateLocal}T07:45:00Z"),
        effectiveDepartureDateLocal = dateLocal,
        provenance = FlightTimelineProvenanceDto(
            scheduleSource = "DEMO",
            dataQualityLabel = "PERSISTED_SCHEDULE_CANDIDATE",
            actualDepartureSource = "MANUAL_USER"
        ),
        createdAt = "${dateLocal}T05:00:00Z",
        rowVersion = 1L
    )
}
