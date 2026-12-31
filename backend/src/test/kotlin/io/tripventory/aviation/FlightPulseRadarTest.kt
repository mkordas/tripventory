package io.tripventory.aviation

import io.tripventory.aviation.infrastructure.aerodatabox.rotation
import io.tripventory.shared.api.RadarLegDto
import java.time.Instant
import io.tripventory.aviation.infrastructure.aerodatabox.radarPosition
import kotlin.test.*

class FlightPulseRadarTest {
    @Test
    fun onlyMeasuredCoordinatesWithAnExplicitClockAreUsable() {
        val json = tools.jackson.databind.json.JsonMapper.builder().build()
        fun fix(raw: String) = json.readTree(raw).radarPosition()
        val at = "2030-10-27T01:30:00Z"
        assertNull(fix("""{"lat":42,"lon":11,"lastUpdatedUtc":"$at"}"""))
        assertNull(fix("""{"lat":91,"lon":11,"reportedAtUtc":"$at"}"""))
        assertNull(fix("""{"lat":44,"reportedAtUtc":"$at"}"""))
        assertNull(fix("""{"lat":44,"lon":181,"reportedAtUtc":"$at"}"""))
        assertEquals(123.0, fix("""{"lat":42,"lon":11,"track":{"deg":123},"reportedAtUtc":"$at"}""")?.heading)
        assertEquals(0.0, fix("""{"lat":0,"lon":11,"reportedAtUtc":"$at"}""")?.latitude)
    }

    @Test
    fun observationsSurviveGapsAndExcludeOwnAndFutureFlights() {
        val start = Instant.parse("2030-10-27T01:30:00Z")
        val fetched = start.minusSeconds(1800).toEpochMilli()
        fun leg(index: Int) = RadarLegDto("ZZ10$index", "BIO", "MXP",
            start.minusSeconds(index * 7200L).toEpochMilli(), status = "DEPARTED", updated = fetched)
        fun radar(vararg rows: RadarLegDto) = rotation(rows.toList(), "MXP", start, fetched)
        assertEquals("EMPTY", radar().reason)
        assertEquals("EMPTY", radar(leg(0), leg(-1), leg(25)).reason)
        assertEquals(1, radar(leg(1), leg(1)).legs.size)
        val rows = radar(*(1..8).map(::leg).toTypedArray())
        assertEquals((5 downTo 1).map(::leg), rows.legs)
        assertTrue(rows.inbound)
        assertNull(rows.legs.last().stand)
        assertEquals("CONFLICT", radar(leg(1), leg(1).copy(number = "ZZ999")).reason)
        val gap = radar(leg(2), leg(1).copy(to = "FRA"))
        assertEquals(2, gap.legs.size)
        assertFalse(gap.inbound)
        assertEquals("STALE", radar(leg(1).copy(updated = fetched - 300000)).reason)
        for (status in listOf("CANCELLED", "DIVERTED", "RETURNED", null)) {
            assertFalse(radar(leg(1).copy(status = status)).inbound)
        }
    }
}
