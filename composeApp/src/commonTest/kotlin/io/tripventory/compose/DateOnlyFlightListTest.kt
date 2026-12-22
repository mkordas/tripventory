package io.tripventory.compose

import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.domain.SavedFlightFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DateOnlyFlightListTest {
    private fun dto(id: String, dep: String, number: String? = null) = DateOnlyFlightDto(
        id = id, flightNumber = number, originIata = "KRK", destinationIata = "FRA", departureDate = dep, arrivalDate = dep
    )

    @Test
    fun `a date-only flight keeps plain dates and invents no time, zone or instant`() {
        val option = dto("a", "2019-08-14").toSavedOption()
        assertTrue(option.dateOnly)
        assertEquals("", option.flightNumber, "unknown number stays blank, the UI shows an unknown label")
        assertEquals("2019-08-14", option.scheduledDepartureLocal)
        assertEquals("", timeOf(option.scheduledDepartureLocal), "no clock time is derived from a date")
        assertNull(option.scheduledDepartureInstant)
        assertNull(option.scheduledDepartureOffset)
        assertEquals("", option.departureZone)
        assertEquals("COMPLETED", option.status)
    }

    @Test
    fun `without date-only flights the timed order is untouched`() {
        assertTrue(mergeSavedFlights(emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `date-only flights sort among timed ones by their date`() {
        val merged = mergeSavedFlights(emptyList(), listOf(dto("old", "2018-05-02"), dto("new", "2019-08-14", "LH1")))
        assertEquals(listOf("new", "old"), merged.map { it.id })
        assertEquals("LH1", merged.first().flightNumber)
    }
    @Test
    fun `history groups date only flights and actual local departure months without inventing dates`() {
        val flight = dto("a", "2020-12-31").toSavedOption()
        assertEquals("2020-12", flightHistoryMonth(flight))
        assertEquals("2021-01", flightHistoryMonth(flight.copy(actualDepartureLocal = "2021-01-01T00:05")))
        assertNull(flightHistoryMonth(flight.copy(scheduledDepartureLocal = null)))
        assertNull(flightHistoryMonth(flight.copy(scheduledDepartureLocal = "2020-13-01")))
    }

    @Test
    fun `history projection preserves filter matches and month ordering`() {
        val early = dto("early", "2020-12-31").toSavedOption()
        val late = dto("late", "2020-12-31").toSavedOption()
            .copy(actualDepartureLocal = "2021-01-01T00:05")
        val undated = late.copy(id = "undated", actualDepartureLocal = null, scheduledDepartureLocal = null)
        val flights = listOf(early, undated, late)
        val projection = projectFlightHistory(flights, SavedFlightFilter(country = "Poland")) {
            if (it == "KRK") "Poland" else null
        }
        assertEquals(3, projection.matchingCount)
        assertEquals(listOf("2021-01", "2020-12", null), projection.monthGroups.map { it.key })
        assertEquals(listOf("late", "early", "undated"), projection.monthGroups.flatMap { it.value }.map { it.id })
        val noMatches = projectFlightHistory(flights, SavedFlightFilter(country = "Poland")) { null }
        assertEquals(0, noMatches.matchingCount)
        assertTrue(noMatches.monthGroups.isEmpty())
    }

    @Test
    fun `history controls stack at large text or narrow content widths`() {
        assertTrue(flightHistoryControlsInline(350f, 1f))
        assertTrue(!flightHistoryControlsInline(350f, 2f))
        assertTrue(!flightHistoryControlsInline(240f, 1f))
        assertTrue(flightHistoryControlsInline(900f, 2f))
    }
}
