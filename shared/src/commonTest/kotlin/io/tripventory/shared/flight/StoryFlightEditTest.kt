package io.tripventory.shared.flight

import io.tripventory.shared.api.StoryFlightDraftDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryFlightEditTest {
    private val planned = StoryFlightDraftDto(
        clientKey = "sf-1", originAirportId = "a", originIata = "BGY", destinationAirportId = "b", destinationIata = "ALC",
        departureDate = "2026-12-31", timePrecision = "DATE_ONLY", status = "PLANNED"
    )

    private fun edit(number: String = "", date: String? = "2026-12-31", departs: String = "", arrives: String = "") =
        StoryFlightEdit(number, "a", "BGY", "b", "ALC", date, departs, arrives)

    @Test
    fun `placeholders are not flight numbers`() {
        listOf(null, "", "UNKNOWN", "unknown", "N/A", "-").forEach { assertNull(storyFlightNumber(it), "$it") }
        assertEquals("FR1234", storyFlightNumber("fr 1234"))
    }

    @Test
    fun `planned flight needs both times until they are given`() {
        assertTrue(planned.needsTimes)
        assertTrue(planned.applyEdit(edit(departs = "10:00"), "2026-12-29").needsTimes)
        val timed = planned.applyEdit(edit(departs = "10:00", arrives = "12:05"), "2026-12-29")
        assertFalse(timed.needsTimes)
        assertEquals("EXACT_INSTANT", timed.timePrecision)
        assertEquals("2026-12-31", timed.arrivalDate)
        assertNull(timed.flightNumber)
    }

    @Test
    fun `overnight arrival is the next day`() {
        val timed = planned.applyEdit(edit(departs = "23:30", arrives = "01:10"), "2026-12-29")
        assertEquals("2027-01-01", timed.arrivalDate)
    }

    @Test
    fun `moving the date to the past completes the flight without times`() {
        val past = planned.applyEdit(edit(number = "fr 12", date = "2026-12-28"), "2026-12-29")
        assertEquals("COMPLETED", past.status)
        assertEquals("FR12", past.flightNumber)
        assertFalse(past.needsTimes)
    }

    @Test
    fun `coarse date stays when no day was picked`() {
        val coarse = planned.copy(timePrecision = "YEAR", status = "COMPLETED", knownYear = 2019, departureDate = null)
        val edited = coarse.applyEdit(edit(number = "LO1", date = null), "2026-12-29")
        assertEquals(coarse.copy(flightNumber = "LO1"), edited)
    }
}
