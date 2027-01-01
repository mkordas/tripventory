package io.tripventory.aviation

import io.tripventory.aviation.infrastructure.aerodatabox.rotation
import io.tripventory.shared.api.RadarLegDto
import java.time.Instant
import io.tripventory.aviation.infrastructure.aerodatabox.radarPosition
import kotlin.test.*
import io.tripventory.aviation.pulse.*
import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.api.RadarPositionDto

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

    @Test fun sparseChecksDoNotRefreshHistoryOrAStaleFix() {
        val departure = Instant.parse("2030-03-31T01:30:00Z")
        val arrival = departure.plusSeconds(7200)
        var at = departure.minusSeconds(21600)
        val stamp = at.toEpochMilli()
        val leg = RadarLegDto("ZZ123", "BIO", "MXP", stamp - 3600000, scheduledArrival = stamp + 600000,
            stand = stamp + 600000, status = "DEPARTED", updated = stamp,
            position = RadarPositionDto(44.0, 3.0, stamp - 300000))
        val decision = rotation(listOf(leg), "MXP", departure, stamp)
        val data = FlightDetailTimesDto(registration = "SYN-TH", assignedAt = stamp,
            aircraftModel = "A320", confirmedOperator = "ZZ")
        val turn = RadarTurn().apply {
            airport = "MXP"
            operatorCode = "ZZ"
            model = "A320"
            source = "synthetic"
            sample = 30
            validUntil = departure
            low = 30
            typical = 35
            high = 40
        }
        val value = data.withRotation(decision, departure, "MXP", at, listOf(turn))
        assertTrue(value.rotations.isEmpty())
        val noFix = decision.copy(legs = listOf(leg.copy(position = null)))
        assertTrue(data.withRotation(noFix, departure, "MXP", at, listOf(turn)).rotations.isNotEmpty())
        turn.sample = 29
        assertTrue(data.withRotation(noFix, departure, "MXP", at, listOf(turn)).rotations.isEmpty())
        while (at <= departure.plusSeconds(1800)) {
            val history = requireNotNull(value.project(at.toEpochMilli(), 7, false))
            assertEquals(stamp, history.radar?.observed)
            assertNull(history.forecast)
            assertFalse(history.radar!!.inbound)
            at = requireNotNull(nextPulseCheck(at, departure, arrival, null, 0))
        }
        assertNull(value.project(stamp + 7 * 3600000, 7, false))
    }

    @Test fun correctionsAndContinuityBeforeTruncation() {
        val start = Instant.parse("2030-10-27T01:30:00Z")
        val fetched = start.minusSeconds(1800).toEpochMilli()
        val chain = listOf("MXP", "WAW", "MXP", "BIO", "MXP").zipWithNext().mapIndexed { i, (from, to) ->
            val at = fetched - (4 - i) * 7200000L
            RadarLegDto("ZZ101", from, to, at, stand = at + 5400000, status = "ARRIVED", updated = fetched)
        }
        val newer = chain.last().copy(stand = fetched - 1000)
        val decision = rotation(chain.dropLast(1) + chain.last().copy(updated = fetched - 500) + newer, "MXP", start, fetched)
        assertTrue(decision.inbound)
        assertEquals(chain.dropLast(1) + newer, decision.legs)
        assertFalse(rotation(chain + newer.copy(number = "ZZ102"), "MXP", start, fetched).inbound)
        assertFalse(rotation(chain.dropLast(1) + newer.copy(from = "WAW"), "MXP", start, fetched).inbound)
        assertTrue(rotation(chain.dropLast(1) + newer.copy(status = "DEPARTED", stand = start.plusSeconds(600).toEpochMilli()),
            "MXP", start, fetched).inbound)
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
        assertFalse(rows.inbound)
        assertEquals("CONFLICT", rows.reason)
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
