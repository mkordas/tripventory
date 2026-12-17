package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightPresentationTest {
    @Test
    fun `milan and alicante share a zone and an offset`() {
        val change = TimeZoneChange.of("Europe/Rome", "+01:00", "Europe/Madrid", "+01:00")!!
        assertTrue(change.sameOffset)
        assertEquals(0, change.shiftMinutes)
        assertEquals("UTC+1", formatUtcOffset(change.arrivalOffsetMinutes))
    }

    @Test
    fun `warsaw to london moves the clock back one hour`() {
        val change = TimeZoneChange.of("Europe/Warsaw", "+01:00", "Europe/London", "+00:00")!!
        assertEquals(-60, change.shiftMinutes)
        assertEquals("UTC", formatUtcOffset(change.arrivalOffsetMinutes))
    }

    @Test
    fun `half hour offsets are formatted and bad input is rejected`() {
        assertEquals("UTC+5:30", formatUtcOffset(parseOffsetMinutes("+05:30")!!))
        assertEquals("UTC-3", formatUtcOffset(parseOffsetMinutes("-03:00")!!))
        assertNull(TimeZoneChange.of("A", "nope", "B", "+01:00"))
    }

    @Test
    fun `days until departure counts whole days both ways`() {
        val day = 86_400_000L
        assertEquals(3, daysUntil(3 * day + 5, 0))
        assertEquals(0, daysUntil(day - 1, 0))
        assertEquals(-1, daysUntil(-1, 0))
        assertEquals(-2, daysUntil(-day - 1, 0))
    }

    @Test
    fun `duration is shown in hours and minutes`() {
        assertEquals("2h 50m", formatDuration(170))
        assertEquals("3h", formatDuration(180))
        assertEquals("45m", formatDuration(45))
    }

    private val facts = FlightShareFacts(
        "11111111-2222", "DS1283", "BSL", "KRK", "Basel", "Krakow, Poland",
        "2026-11-30T17:20", "2026-11-30T19:10", "2026-11-30T16:20:00Z", "2026-11-30T18:10:00Z", "ABC123"
    )

    @Test
    fun `share text lists route times and booking`() {
        val text = FlightShareText.build(facts)
        assertTrue(text.contains("DS1283  BSL → KRK"))
        assertTrue(text.contains("Departs 2026-11-30 17:20 (local)"))
        assertTrue(text.contains("Booking ABC123"))
    }

    @Test
    fun `calendar file is valid ics in utc with escaped text`() {
        val ics = FlightCalendarFile.build(facts)!!
        assertTrue(ics.startsWith("BEGIN:VCALENDAR\r\n"))
        assertTrue(ics.contains("DTSTART:20261130T162000Z\r\n"))
        assertTrue(ics.contains("DTEND:20261130T181000Z\r\n"))
        assertTrue(ics.contains("UID:flight-11111111-2222@tripventory"))
        assertTrue(ics.contains("Krakow\\, Poland"))
        assertTrue(ics.endsWith("END:VCALENDAR\r\n"))
        ics.split("\r\n").forEach { assertTrue(it.length <= 75, "line too long: $it") }
    }

    @Test
    fun `calendar file is null when an instant is unreadable`() {
        assertNull(FlightCalendarFile.build(facts.copy(departureInstantUtc = "tomorrow")))
    }

    @Test
    fun `routes round trip and unknown paths open the overview`() {
        listOf(
            AppRoute.Overview,
            AppRoute.Flights,
            AppRoute.FlightImport,
            AppRoute.RoadTrips,
            AppRoute.Explore(),
            AppRoute.Explore("countries"),
            AppRoute.Explore("visits"),
            AppRoute.Explore("collections"),
            AppRoute.EntityCard("3f2c9a52-7b1e-4c1a-9d57-0d3a1f0c6a11"),
            AppRoute.Trash,
            AppRoute.SharedSnapshot("tvs_AbC-123_def456GHI789jkl"),
            AppRoute.FlightDetail("0a1b2c3d-4e5f"),
            AppRoute.RoadTripDetail("0a1b2c3d-4e5f")
        ).forEach { assertEquals(it, AppRoutes.parse(AppRoutes.toHash(it))) }
        assertEquals(AppRoute.Explore(), AppRoutes.parse("#/explore/something"))
        assertEquals(AppRoute.Overview, AppRoutes.parse(""))
        assertEquals(AppRoute.Overview, AppRoutes.parse("#/nonsense"))
        assertEquals(AppRoute.Overview, AppRoutes.parse("#/s/<script>"))
        assertEquals(AppRoute.Overview, AppRoutes.parse("#/s/short"))
        assertEquals(AppRoute.Overview, AppRoutes.parse("#/s/éééééééééééééééééé"))
        assertEquals(AppRoute.Flights, AppRoutes.parse("#/flights/<script>"))
        assertEquals(AppRoute.Flights, AppRoutes.parse("#/flights/"))
        assertEquals(AppRoute.RoadTrips, AppRoutes.parse("#/trips/<script>"))
        assertEquals(AppRoute.Explore(), AppRoutes.parse("#/explore/map"))
        assertEquals(AppRoute.Explore(), AppRoutes.parse("#/explore/unknown"))
        // Legacy #/places/... redirects
        assertEquals(AppRoute.Explore(), AppRoutes.parse("#/places"))
        assertEquals(AppRoute.Explore("countries"), AppRoutes.parse("#/places/countries"))
        assertEquals(AppRoute.Explore("visits"), AppRoutes.parse("#/places/visits"))
        assertEquals(AppRoute.Explore("collections"), AppRoutes.parse("#/places/collections"))
        assertEquals(AppRoute.Explore(), AppRoutes.parse("#/places/unknown"))
        assertEquals(AppRoute.FlightImport, AppRoutes.parse("#/places/import"))
    }
}
