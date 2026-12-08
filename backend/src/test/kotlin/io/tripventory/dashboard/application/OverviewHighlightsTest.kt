package io.tripventory.dashboard.application

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverviewHighlightsTest {
    private val utc = ZoneOffset.UTC
    private fun flight(departure: String, from: String, to: String, km: Double, carrier: String? = "LO") =
        FlownFlight(Instant.parse(departure), Instant.parse(departure).plusSeconds(3600), UUID.randomUUID(), UUID.randomUUID(), from, to, km, carrier)

    private val flights = listOf(
        flight("2024-01-10T08:00:00Z", "WAW", "LHR", 1450.0),
        flight("2024-01-20T08:00:00Z", "LHR", "WAW", 1450.0),
        flight("2025-01-05T08:00:00Z", "WAW", "SIN", 9000.0, "SQ"),
        flight("2025-03-05T08:00:00Z", "WAW", "GDN", 280.0)
    )

    @Test
    fun monthlyAlwaysHasTwelveMonthsAndSumsTheSameMonthOfEveryYear() {
        val months = OverviewHighlights.monthly(flights, utc)
        assertEquals((1..12).toList(), months.map { it.month })
        assertEquals(3, months[0].flights)
        assertEquals(1450.0 * 2 + 9000.0, months[0].distanceKm)
        assertEquals(1, months[2].flights)
        assertEquals(0, months[5].flights)
    }

    @Test
    fun monthFollowsTheCallersTimeZone() {
        val late = flight("2025-01-31T23:30:00Z", "WAW", "LHR", 1450.0)
        assertEquals(1, OverviewHighlights.monthly(listOf(late), utc)[0].flights)
        assertEquals(1, OverviewHighlights.monthly(listOf(late), ZoneId.of("Europe/Warsaw"))[1].flights)
    }

    @Test
    fun longestAndShortestIgnoreFlightsWithoutADistance() {
        val unknown = flight("2025-04-01T08:00:00Z", "AAA", "BBB", 0.0)
        val all = flights + unknown
        assertEquals("WAW", OverviewHighlights.longest(all, utc)?.originIata)
        assertEquals("SIN", OverviewHighlights.longest(all, utc)?.destinationIata)
        assertEquals("2025-01-05", OverviewHighlights.longest(all, utc)?.date)
        assertEquals("GDN", OverviewHighlights.shortest(all, utc)?.destinationIata)
        assertNull(OverviewHighlights.longest(listOf(unknown), utc))
    }

    @Test
    fun favouritesCountEitherEndAndBreakTiesAlphabetically() {
        assertEquals(OverviewTop("WAW", 4), OverviewHighlights.topAirport(flights))
        assertEquals(OverviewTop("LHR–WAW", 2), OverviewHighlights.topRoute(flights))
        assertEquals(OverviewTop("LO", 3), OverviewHighlights.topAirline(flights))
        val tie = listOf(flight("2025-01-01T00:00:00Z", "BBB", "AAA", 10.0), flight("2025-01-02T00:00:00Z", "CCC", "AAA", 10.0, null))
        assertEquals("AAA", OverviewHighlights.topAirport(tie)?.label)
        assertEquals("AAA–BBB", OverviewHighlights.topRoute(tie)?.label)
    }

    @Test
    fun noFlightsGivesNoHighlights() {
        assertEquals(12, OverviewHighlights.monthly(emptyList(), utc).size)
        assertNull(OverviewHighlights.topAirport(emptyList()))
        assertNull(OverviewHighlights.topAirline(emptyList()))
    }
}
