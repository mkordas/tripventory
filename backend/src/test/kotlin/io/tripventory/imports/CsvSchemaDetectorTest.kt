package io.tripventory.imports

import io.tripventory.imports.domain.AppInTheAirCsvAdapter
import io.tripventory.imports.domain.CsvSchema
import io.tripventory.imports.domain.CsvSchemaDetector
import io.tripventory.imports.domain.FlightyCsvAdapter
import io.tripventory.imports.domain.Fr24CsvAdapter
import io.tripventory.imports.domain.OpenFlightsCsvAdapter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

class CsvSchemaDetectorTest {
    private fun cols(vararg pairs: Pair<String, String>): (String) -> String = pairs.toMap().let { map -> { key -> map[key].orEmpty() } }

    @Test
    fun `detects all five CSV layouts case-insensitively and ignores a byte order mark`() {
        assertEquals(CsvSchema.NATIVE, CsvSchemaDetector.detect(CsvSchemaDetector.nativeHeaders.map { it.uppercase() }))
        assertEquals(
            CsvSchema.MYFLIGHTRADAR24,
            CsvSchemaDetector.detect(listOf("﻿Date", "Flight number", "From", "To", "Dep time", "Arr time", "Duration", "Airline"))
        )
        assertEquals(CsvSchema.OPENFLIGHTS, CsvSchemaDetector.detect(listOf("Date", "From", "To", "Flight_Number", "Airline", "Distance")))
        assertEquals(
            CsvSchema.FLIGHTY,
            CsvSchemaDetector.detect(listOf("Date", "Airline", "Flight", "From", "To", "Canceled", "Gate Departure (Scheduled)", "Gate Arrival (Scheduled)"))
        )
        assertEquals(
            CsvSchema.APP_IN_THE_AIR,
            CsvSchemaDetector.detect(listOf("Airline", "Flight", "From", "To", "Departure", "Arrival", "Seat"))
        )
        assertEquals(
            CsvSchema.APP_IN_THE_AIR,
            CsvSchemaDetector.detect(listOf("Origin", "Destination", "Departure Date", "Departure Time", "Arrival Date", "Arrival Time", "Airline", "Flight Number"))
        )
        assertNull(CsvSchemaDetector.detect(listOf("when", "where")))
    }

    @Test
    fun `native layout wins when its columns are present`() {
        assertEquals(CsvSchema.NATIVE, CsvSchemaDetector.detect(CsvSchemaDetector.nativeHeaders + listOf("date", "from", "to")))
    }

    @Test
    fun `myflightradar24 row yields iata codes local times and duration`() {
        val fields = Fr24CsvAdapter.adapt(cols(
            "date" to "2019-07-14", "flight number" to "lo 281", "from" to "Warsaw / Chopin (WAW/EPWA)", "to" to "New York / John F. Kennedy (JFK/KJFK)",
            "dep time" to "10:35:00", "arr time" to "13:50:00", "duration" to "09:15:00"
        ))
        assertTrue(fields.problems.isEmpty())
        assertEquals("LO281", fields.flightNumber)
        assertEquals("WAW", fields.originIata)
        assertEquals("JFK", fields.destinationIata)
        assertEquals(LocalDate.of(2019, 7, 14), fields.departureDate)
        assertEquals(LocalTime.of(10, 35), fields.departureTime)
        assertEquals(LocalTime.of(13, 50), fields.arrivalTime)
        assertEquals(Duration.ofMinutes(9 * 60 + 15), fields.duration)
    }

    @Test
    fun `blank times and a zero duration stay unknown instead of becoming a made-up time`() {
        val fields = Fr24CsvAdapter.adapt(cols(
            "date" to "2012-03-01", "flight number" to "", "from" to "Gdansk (GDN/EPGD)", "to" to "London (LTN/EGGW)",
            "dep time" to "", "arr time" to "", "duration" to "00:00:00"
        ))
        assertTrue(fields.problems.isEmpty())
        assertNull(fields.flightNumber)
        assertNull(fields.departureTime)
        assertNull(fields.arrivalTime)
        assertNull(fields.duration)
    }

    @Test
    fun `openflights row has a date and iata codes but never a clock time`() {
        val fields = OpenFlightsCsvAdapter.adapt(cols("date" to "2005-08-21", "from" to "SFO", "to" to "HKG", "flight_number" to ""))
        assertTrue(fields.problems.isEmpty())
        assertEquals("HKG", fields.destinationIata)
        assertNull(fields.flightNumber)
        assertNull(fields.departureTime)
        assertNull(fields.arrivalTime)
    }

    @Test
    fun `flighty row combines airline and flight number preserves overnight arrival date and flags canceled flights`() {
        val overnight = FlightyCsvAdapter.adapt(cols(
            "date" to "2023-09-10", "airline" to "LH", "flight" to "401", "from" to "JFK", "to" to "FRA",
            "canceled" to "false",
            "gate departure (scheduled)" to "2023-09-10T16:15",
            "gate arrival (scheduled)" to "2023-09-11T05:55"
        ))
        assertTrue(overnight.problems.isEmpty())
        assertEquals("LH401", overnight.flightNumber)
        assertEquals("JFK", overnight.originIata)
        assertEquals("FRA", overnight.destinationIata)
        assertEquals(LocalDate.of(2023, 9, 10), overnight.departureDate)
        assertEquals(LocalTime.of(16, 15), overnight.departureTime)
        assertEquals(LocalDate.of(2023, 9, 11), overnight.arrivalDate)
        assertEquals(LocalTime.of(5, 55), overnight.arrivalTime)

        val canceled = FlightyCsvAdapter.adapt(cols(
            "date" to "2023-09-12", "airline" to "LO", "flight" to "3902", "from" to "KRK", "to" to "WAW",
            "canceled" to "true", "gate departure (scheduled)" to "", "gate arrival (scheduled)" to ""
        ))
        assertEquals(listOf("CANCELED_FLIGHT"), canceled.problems.map { it.code })
        assertNull(canceled.departureTime)
        assertNull(canceled.arrivalTime)
    }

    @Test
    fun `app in the air supports combined and split columns and keeps blank times date-only`() {
        val combined = AppInTheAirCsvAdapter.adapt(cols(
            "airline" to "BA", "flight" to "177", "from" to "LHR", "to" to "JFK",
            "departure" to "2022-04-05 13:10", "arrival" to "2022-04-05 16:05"
        ))
        assertTrue(combined.problems.isEmpty())
        assertEquals("BA177", combined.flightNumber)
        assertEquals(LocalDate.of(2022, 4, 5), combined.departureDate)
        assertEquals(LocalTime.of(13, 10), combined.departureTime)
        assertEquals(LocalDate.of(2022, 4, 5), combined.arrivalDate)
        assertEquals(LocalTime.of(16, 5), combined.arrivalTime)

        val splitDateOnly = AppInTheAirCsvAdapter.adapt(cols(
            "origin" to "KRK", "destination" to "FRA",
            "departure date" to "2018-06-01", "departure time" to "",
            "arrival date" to "2018-06-01", "arrival time" to "",
            "airline" to "", "flight number" to ""
        ))
        assertTrue(splitDateOnly.problems.isEmpty())
        assertNull(splitDateOnly.flightNumber)
        assertNull(splitDateOnly.departureTime)
        assertNull(splitDateOnly.arrivalTime)
        assertEquals(LocalDate.of(2018, 6, 1), splitDateOnly.departureDate)
    }

    @Test
    fun `bad cells are reported with stable codes`() {
        val fields = OpenFlightsCsvAdapter.adapt(cols("date" to "21/08/2005", "from" to "Rio", "to" to "HKG", "flight_number" to "!!"))
        assertEquals(setOf("INVALID_DATE", "INVALID_ORIGIN", "INVALID_FLIGHT_NUMBER"), fields.problems.map { it.code }.toSet())
    }
}
