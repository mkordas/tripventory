package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class AirportLocalTimeTest {
    @Test
    fun daylightSavingChangesTheAirportTimeAndOffset() {
        assertEquals(AirportLocalTimeReading("01:59", "UTC+01:00"),
            airportLocalTime(Instant.parse("2026-03-29T00:59:00Z"), "Europe/Warsaw"))
        assertEquals(AirportLocalTimeReading("03:00", "UTC+02:00"),
            airportLocalTime(Instant.parse("2026-03-29T01:00:00Z"), "Europe/Warsaw"))
    }

    @Test
    fun dayBoundariesFractionalOffsetsAndUnknownZones() {
        val instant = Instant.parse("2026-01-05T23:15:00Z")
        assertEquals(AirportLocalTimeReading("05:00", "UTC+05:45"), airportLocalTime(instant, "Asia/Kathmandu"))
        assertEquals(AirportLocalTimeReading("23:15", "UTC"), airportLocalTime(instant, "UTC"))
        assertNull(airportLocalTime(instant, null))
        assertNull(airportLocalTime(instant, "Unknown/Airport"))
    }
}
