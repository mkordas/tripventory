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
    fun `nearest planned departure leads across local month boundaries and moves to history on departure`() {
        val early = dto("early", "2027-02-01").toSavedOption().copy(
            dateOnly = false, timePrecision = "EXACT_INSTANT", status = "PLANNED",
            scheduledDepartureLocal = "2027-02-01T01:00", scheduledDepartureInstant = "2027-01-31T12:00:00Z",
        )
        val late = early.copy(id = "late", scheduledDepartureLocal = "2027-01-31T10:00",
            scheduledDepartureInstant = "2027-01-31T20:00:00Z")
        val past = late.copy(id = "past", actualDepartureLocal = "2027-01-31T09:00", actualDepartureOffset = "+01:00")
        val flights = listOf(late, past, early, dto("date", "2020-01-01").toSavedOption())
        fun at(time: String) = projectFlightHistory(
            flights, SavedFlightFilter(), kotlin.time.Instant.parse(time).toEpochMilliseconds(),
        ) { null }

        val before = at("2027-01-31T11:59:59Z")
        assertEquals(listOf("early", "late"), before.upcoming.map { it.id })
        assertEquals(listOf("past", "date"), before.monthGroups.flatMap { it.value }.map { it.id })
        val after = at("2027-01-31T12:00:00Z")
        assertEquals(listOf("late"), after.upcoming.map { it.id })
        assertEquals("early", after.monthGroups.first().value.single().id)
        assertEquals(4, after.matchingCount)
    }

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

    @Test
    fun `month and year flights render without synthetic days and sort by documented span key`() {
        val monthDto = DateOnlyFlightDto(
            id = "m-2024-03", timePrecision = "MONTH", originIata = "KRK", destinationIata = "FRA",
            departureDate = null, arrivalDate = null, departureSpanStart = "2024-03-01", departureSpanEnd = "2024-03-31"
        )
        val yearDto = DateOnlyFlightDto(
            id = "y-2024", timePrecision = "YEAR", originIata = "KRK", destinationIata = "CDG",
            departureDate = null, arrivalDate = null, departureSpanStart = "2024-01-01", departureSpanEnd = "2024-12-31"
        )
        val merged = mergeSavedFlights(emptyList(), listOf(yearDto, monthDto))
        assertEquals(listOf("m-2024-03", "y-2024"), merged.map { it.id })
        assertEquals("2024-03", flightHistoryMonth(merged[0]))
        assertEquals("2024", flightHistoryMonth(merged[1]))
        assertNull(merged[0].scheduledDepartureLocal)
        assertNull(merged[1].scheduledDepartureLocal)

        val en = UiStrings(UiLanguages.fromTag("en"))
        val monthHeader = flightDateHeader(en, merged[0].scheduledDepartureLocal, merged[0].timePrecision, merged[0].departureSpanStart)
        val yearHeader = flightDateHeader(en, merged[1].scheduledDepartureLocal, merged[1].timePrecision, merged[1].departureSpanStart)
        assertTrue(monthHeader.contains("2024") && !monthHeader.contains("01") && !monthHeader.contains("1,"))
        assertEquals("2024", yearHeader)
    }
}
