package io.tripventory.aviation

import io.tripventory.aviation.domain.FlightTime
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FlightTimeTest {
    @Test
    fun `resolves local airport time to the correct instant`() {
        val time = FlightTime.resolve(LocalDateTime.parse("2027-06-15T06:30:00"), ZoneId.of("Europe/Warsaw"))
        assertEquals(ZoneOffset.ofHours(2), time.offset)
        assertEquals("2027-06-15T04:30:00Z", time.instant.toString())
    }

    @Test
    fun `rejects local times inside a daylight saving gap`() {
        assertFailsWith<IllegalArgumentException> {
            FlightTime.resolve(LocalDateTime.parse("2027-03-28T02:30:00"), ZoneId.of("Europe/Warsaw"))
        }
    }

    @Test
    fun `ambiguous daylight saving time requires an explicit offset`() {
        val local = LocalDateTime.parse("2027-10-31T02:30:00")
        assertFailsWith<IllegalArgumentException> { FlightTime.resolve(local, ZoneId.of("Europe/Warsaw")) }
        val summerOffset = FlightTime.resolve(local, ZoneId.of("Europe/Warsaw"), ZoneOffset.ofHours(2))
        val winterOffset = FlightTime.resolve(local, ZoneId.of("Europe/Warsaw"), ZoneOffset.ofHours(1))
        assertEquals(3_600L, winterOffset.instant.epochSecond - summerOffset.instant.epochSecond)
    }
}
