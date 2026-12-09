package io.tripventory.imports

import io.tripventory.imports.domain.IcsFlightExtractor
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class IcsFlightExtractorTest {
    @Test
    fun `extracts utc flight event with folded lines ignores nested valarm and skips non-flight events`() {
        val ics = listOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//Tripventory//Flight//EN",
            "BEGIN:VEVENT",
            "UID:dentist-1",
            "DTSTART:20250617T100000Z",
            "DTEND:20250617T110000Z",
            "SUMMARY:Dentist appointment",
            "END:VEVENT",
            "BEGIN:VEVENT",
            "UID:flight-1@tripventory",
            "DTSTART:20250618T060000Z",
            "DTEND:20250618T074000Z",
            "SUMMARY:LO3902 KRK →",
            "  FRA",
            "ATTENDEE;CN=\"Anna Kowalska\":mailto:anna@example.com",
            "BEGIN:VALARM",
            "ACTION:DISPLAY",
            "DESCRIPTION:Check in now",
            "END:VALARM",
            "DESCRIPTION:Krakow to Frankfurt\\nBooking ABC123",
            "END:VEVENT",
            "END:VCALENDAR"
        ).joinToString("\r\n")

        val flights = IcsFlightExtractor.extract(ics)
        assertEquals(1, flights.size)
        val f = flights.single()
        assertTrue(f.problems.isEmpty())
        assertEquals(1, f.eventNumber)
        assertEquals("LO3902", f.flightNumber)
        assertEquals("KRK", f.originIata)
        assertEquals("FRA", f.destinationIata)
        assertEquals(Instant.parse("2025-06-18T06:00:00Z"), f.departureInstant)
        assertEquals(Instant.parse("2025-06-18T07:40:00Z"), f.arrivalInstant)
        assertFalse(f.dateOnly)
        assertEquals("Anna Kowalska", f.passengerHint)
    }

    @Test
    fun `extracts tzid flight event and passenger hint from description`() {
        val ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:lh-401
            DTSTART;TZID=America/New_York:20240910T161500
            DTEND;TZID=Europe/Berlin:20240911T055500
            SUMMARY:Flight LH 401 New York (JFK) to Frankfurt (FRA)
            DESCRIPTION:Passenger: Jan Nowak\nSeat 14A
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        val f = IcsFlightExtractor.extract(ics).single()
        assertTrue(f.problems.isEmpty())
        assertEquals("LH401", f.flightNumber)
        assertEquals("JFK", f.originIata)
        assertEquals("FRA", f.destinationIata)
        assertEquals(ZoneId.of("America/New_York"), f.departureZoneId)
        assertEquals(ZoneId.of("Europe/Berlin"), f.arrivalZoneId)
        assertEquals("Jan Nowak", f.passengerHint)
    }

    @Test
    fun `all-day vevent stays date-only with exclusive dtend adjusted and never invents a flight number`() {
        val ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:old-flight
            DTSTART;VALUE=DATE:20170512
            DTEND;VALUE=DATE:20170513
            SUMMARY:Flight WAW -> LHR
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        val f = IcsFlightExtractor.extract(ics).single()
        assertTrue(f.problems.isEmpty())
        assertTrue(f.dateOnly)
        assertNull(f.flightNumber)
        assertEquals("WAW", f.originIata)
        assertEquals("LHR", f.destinationIata)
        assertEquals(LocalDate.of(2017, 5, 12), f.departureDate)
        assertEquals(LocalDate.of(2017, 5, 12), f.arrivalDate)
        assertNull(f.departureInstant)
    }

    @Test
    fun `cancelled calendar flight is flagged with CANCELED_FLIGHT`() {
        val ics = """
            BEGIN:VCALENDAR
            VERSION:2.0
            BEGIN:VEVENT
            UID:cancelled-1
            STATUS:CANCELLED
            DTSTART:20240501T080000Z
            DTEND:20240501T100000Z
            SUMMARY:BA177 LHR -> JFK
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()

        val f = IcsFlightExtractor.extract(ics).single()
        assertEquals(listOf("CANCELED_FLIGHT"), f.problems.map { it.code })
    }
}
