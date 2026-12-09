package io.tripventory.imports

import io.tripventory.imports.domain.CsvSchema
import io.tripventory.imports.domain.CsvSchemaDetector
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
    fun `detects the three layouts case-insensitively and ignores a byte order mark`() {
        assertEquals(CsvSchema.NATIVE, CsvSchemaDetector.detect(CsvSchemaDetector.nativeHeaders.map { it.uppercase() }))
        assertEquals(
            CsvSchema.MYFLIGHTRADAR24,
            CsvSchemaDetector.detect(listOf("﻿Date", "Flight number", "From", "To", "Dep time", "Arr time", "Duration", "Airline"))
        )
        assertEquals(CsvSchema.OPENFLIGHTS, CsvSchemaDetector.detect(listOf("Date", "From", "To", "Flight_Number", "Airline", "Distance")))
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
        val fields = OpenFlightsCsvAdapter.adapt(cols("date" to "2005-08-21", "from" to "SFO", "to" to "hkg", "flight_number" to ""))
        assertTrue(fields.problems.isEmpty())
        assertEquals("HKG", fields.destinationIata)
        assertNull(fields.flightNumber)
        assertNull(fields.departureTime)
        assertNull(fields.arrivalTime)
    }

    @Test
    fun `bad cells are reported with stable codes`() {
        val fields = OpenFlightsCsvAdapter.adapt(cols("date" to "21/08/2005", "from" to "San Francisco", "to" to "HKG", "flight_number" to "!!"))
        assertEquals(setOf("INVALID_DATE", "INVALID_ORIGIN", "INVALID_FLIGHT_NUMBER"), fields.problems.map { it.code }.toSet())
    }
}
