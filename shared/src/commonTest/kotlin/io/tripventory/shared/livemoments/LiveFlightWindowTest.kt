package io.tripventory.shared.livemoments

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class LiveFlightWindowTest {
    private val dep = Instant.parse("2026-12-24T08:00:00Z")
    private val shortArr = Instant.parse("2026-12-24T10:00:00Z")
    private val longHaulArr = Instant.parse("2026-12-24T22:00:00Z") // 14-hour flight

    @Test
    fun `timed departed window covers scheduled departure minus 1h through plus 6h inclusive`() {
        val flight = LiveFlightWindowInput("PLANNED", "EXACT_INSTANT", dep, shortArr)
        assertFalse(LiveFlightWindow.isDepartedAllowed(flight, dep - 1.hours - 1.seconds))
        assertTrue(LiveFlightWindow.isDepartedAllowed(flight, dep - 1.hours))
        assertTrue(LiveFlightWindow.isDepartedAllowed(flight, dep))
        assertTrue(LiveFlightWindow.isDepartedAllowed(flight, dep + 6.hours))
        assertFalse(LiveFlightWindow.isDepartedAllowed(flight, dep + 6.hours + 1.seconds))
    }

    @Test
    fun `timed landed window covers scheduled arrival minus 1h through plus 6h inclusive`() {
        val flight = LiveFlightWindowInput("PLANNED", "EXACT_INSTANT", dep, shortArr)
        assertFalse(LiveFlightWindow.isLandedAllowed(flight, shortArr - 1.hours - 1.seconds))
        assertTrue(LiveFlightWindow.isLandedAllowed(flight, shortArr - 1.hours))
        assertTrue(LiveFlightWindow.isLandedAllowed(flight, shortArr))
        assertTrue(LiveFlightWindow.isLandedAllowed(flight, shortArr + 6.hours))
        assertFalse(LiveFlightWindow.isLandedAllowed(flight, shortArr + 6.hours + 1.seconds))
    }

    @Test
    fun `14-hour long-haul flight accepts LANDED at arrival plus 2h and rejects DEPARTED there`() {
        val longHaul = LiveFlightWindowInput("PLANNED", "EXACT_INSTANT", dep, longHaulArr)
        val arrivalPlus2h = longHaulArr + 2.hours
        assertTrue(LiveFlightWindow.isLandedAllowed(longHaul, arrivalPlus2h))
        assertFalse(LiveFlightWindow.isDepartedAllowed(longHaul, arrivalPlus2h))
        assertTrue(LiveFlightWindow.isDepartedAllowed(longHaul, dep + 30.minutes))
        assertFalse(LiveFlightWindow.isLandedAllowed(longHaul, dep + 30.minutes))
    }

    @Test
    fun `only PLANNED and COMPLETED segments are eligible`() {
        for (status in listOf("PLANNED", "COMPLETED")) {
            val flight = LiveFlightWindowInput(status, "EXACT_INSTANT", dep, shortArr)
            assertTrue(LiveFlightWindow.isStatusEligible(status))
            assertTrue(LiveFlightWindow.isDepartedAllowed(flight, dep))
            assertTrue(LiveFlightWindow.isLandedAllowed(flight, shortArr))
        }
        for (status in listOf("CANCELLED", "DIVERTED", "UNCONFIRMED")) {
            val flight = LiveFlightWindowInput(status, "EXACT_INSTANT", dep, shortArr)
            assertFalse(LiveFlightWindow.isStatusEligible(status))
            assertFalse(LiveFlightWindow.isDepartedAllowed(flight, dep))
            assertFalse(LiveFlightWindow.isLandedAllowed(flight, shortArr))
        }
    }

    @Test
    fun `date-only segment accepts both states only on its local departure date and the next day`() {
        val dateOnly = LiveFlightWindowInput(
            status = "COMPLETED",
            timePrecision = "DATE_ONLY",
            scheduledDepartureDate = LocalDate(2026, 12, 24),
            departureTimeZoneId = "Asia/Tokyo",
        )
        // 2026-12-23T14:59:59Z is 2026-12-23 23:59:59 in Asia/Tokyo (day before).
        assertFalse(LiveFlightWindow.isDepartedAllowed(dateOnly, Instant.parse("2026-12-23T14:59:59Z")))
        // 2026-12-23T15:00:00Z is 2026-12-24 00:00:00 in Asia/Tokyo (departure date).
        assertTrue(LiveFlightWindow.isDepartedAllowed(dateOnly, Instant.parse("2026-12-23T15:00:00Z")))
        assertTrue(LiveFlightWindow.isLandedAllowed(dateOnly, Instant.parse("2026-12-24T20:00:00Z")))
        // 2026-12-25T14:59:59Z is 2026-12-25 23:59:59 in Asia/Tokyo (next day).
        assertTrue(LiveFlightWindow.isLandedAllowed(dateOnly, Instant.parse("2026-12-25T14:59:59Z")))
        // 2026-12-25T15:00:00Z is 2026-12-26 00:00:00 in Asia/Tokyo (two days after).
        assertFalse(LiveFlightWindow.isLandedAllowed(dateOnly, Instant.parse("2026-12-25T15:00:00Z")))
        // The persisted DATE_ONLY precision invariant permits no PLANNED segment.
        val impossiblePlanned = dateOnly.copy(status = "PLANNED")
        assertFalse(LiveFlightWindow.isDepartedAllowed(impossiblePlanned, Instant.parse("2026-12-24T20:00:00Z")))
        assertFalse(LiveFlightWindow.isLandedAllowed(impossiblePlanned, Instant.parse("2026-12-24T20:00:00Z")))
    }

    @Test
    fun `coarse MONTH and YEAR segments never allow live states`() {
        val month = LiveFlightWindowInput("COMPLETED", "MONTH", scheduledDepartureDate = LocalDate(2026, 12, 24))
        val year = LiveFlightWindowInput("COMPLETED", "YEAR", scheduledDepartureDate = LocalDate(2026, 12, 24))
        assertFalse(LiveFlightWindow.isLandedAllowed(month, dep))
        assertFalse(LiveFlightWindow.isDepartedAllowed(year, dep))
    }
}
