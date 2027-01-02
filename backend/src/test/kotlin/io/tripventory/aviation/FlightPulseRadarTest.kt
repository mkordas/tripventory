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

    @Test fun historyLimitCannotRemoveMeasuredLegOrInventConnection() {
        val now = 2000000L
        val legs = (0..6).map { i ->
            RadarLegDto("ZZ10$i", "BIO", "MXP", now + (i-1)*60000L, updated = now,
                status = if (i == 0) "DEPARTED" else "SCHEDULED")
        }
        val result = rotation(legs, "MXP", Instant.ofEpochMilli(now + 600000), now)
        assertEquals("ZZ100", result.legs[requireNotNull(result.active)].number)
        assertFalse(result.inbound)
    }

    @Test fun measuredChainSurvivesCancellationButNotAGap() {
        val now = 2000000L
        val cutoff = Instant.ofEpochMilli(now + 600000)
        val fix = RadarPositionDto(44.0,3.0,now)
        val airports = listOf("BIO","MXP","FRA","WAW","MAD","LIS","CDG","KRK")
        val legs = airports.zipWithNext().mapIndexed { i,(from,to) ->
            RadarLegDto("ZZ10$i",from,to,now+(i-1)*60000L,updated=now,
                status=if(i==0) "DEPARTED" else "SCHEDULED",position=fix.takeIf { i==0 })
        } + RadarLegDto("ZZ999","BRU","BER",now+30000,status="CANCELLED")
        val result = rotation(legs,"KRK",cutoff,now)
        assertEquals(fix,result.legs[requireNotNull(result.active)].position)
        assertEquals("ZZ106",result.legs[requireNotNull(result.predecessor)].number)
        assertTrue(result.inbound)
        val gap = rotation(legs.map { if(it.number=="ZZ103") it.copy(from="VIE") else it },"KRK",cutoff,now)
        assertEquals(fix,gap.legs[requireNotNull(gap.active)].position)
        assertFalse(gap.inbound)
        assertNull(gap.predecessor)
        assertEquals("GAP",gap.reason)
        val old = FlightDetailTimesDto(registration="SYN",assignedAt=now,radar=result.copy(reason="HISTORY",decisionVersion=0))
        val history = requireNotNull(old.project(now,2,true)?.radar)
        assertNull(history.active)
        assertNull(history.predecessor)
        assertFalse(history.inbound)
        assertTrue(history.legs.none { it.position != null })
    }

    @Test fun sparseChecksDoNotRefreshHistoryOrAStaleFix() {
        val departure = Instant.parse("2030-03-31T01:30:00Z")
        val arrival = departure.plusSeconds(7200)
        var at = departure.minusSeconds(21600)
        val stamp = at.toEpochMilli()
        val leg = RadarLegDto("ZZ123", "BIO", "MXP", stamp - 3600000, scheduledArrival = stamp + 600000,
            stand = departure.toEpochMilli() + 600000, status = "DEPARTED", updated = stamp,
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
        assertTrue(value.rotations.isNotEmpty())
        assertNotNull(value.project(stamp + 299000, 7, true)?.forecast)
        assertNull(value.project(stamp + 300000, 7, true)?.forecast)
        val gateOnly = value.copy(assignedAt = stamp - 300000)
        assertNull(gateOnly.project(stamp, 7, true)?.forecast)
        assertTrue(gateOnly.project(stamp, 7, true)!!.rotations.isEmpty())
        assertNotNull(value.copy(assignedAt = stamp - 299999).project(stamp, 7, true)?.forecast)
        val stale = leg.copy(updated = stamp - 300000, position = leg.position?.copy(reportedAt = stamp))
        assertNull(data.withRotation(decision.copy(legs = listOf(stale)), departure, "MXP", at, listOf(turn)).forecast)
        assertNull(data.withRotation(decision.copy(predecessor = null), departure, "MXP", at, listOf(turn)).forecast)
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

    @Test fun projectionAndHistoryReuseExpireAtOldestLegOrEarlierExplicitDeadline() {
        val stamp = Instant.parse("2030-10-27T01:30:00Z").toEpochMilli()
        val oldest = stamp - 1800000L
        val leg = RadarLegDto("ZZ123", "BIO", "MXP", stamp - 3600000L, fetchedAt = oldest)
        val radar = io.tripventory.shared.api.AircraftRadarDto("ADB", stamp, listOf(leg))
        val value = FlightDetailTimesDto(registration = "SYN-TH", assignedAt = stamp, radar = radar)
        val next = FlightDetailTimesDto(registration = "SYN-TH", providerDepartureUtc = Instant.ofEpochMilli(stamp).toString())
        val deadline = oldest + 3600000L
        assertEquals(deadline, value.project(deadline - 1, 1, true)?.radar?.historyUntil)
        assertNull(value.project(deadline, 1, true)?.radar)
        assertNull(value.project(deadline, 1, false))
        assertEquals("HISTORY", next.keepFeedHistory(value, Instant.ofEpochMilli(deadline - 1), 1).radar?.reason)
        assertNull(next.keepFeedHistory(value, Instant.ofEpochMilli(deadline), 1).radar)
        val earlier = deadline - 600000L
        val explicit = value.copy(radar = radar.copy(historyUntil = earlier))
        assertEquals(earlier, explicit.project(earlier - 1, 2, true)?.radar?.historyUntil)
        assertNull(explicit.project(earlier, 2, true)?.radar)
        assertNull(next.keepFeedHistory(explicit, Instant.ofEpochMilli(earlier), 2).radar)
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
        val date = java.time.LocalDate.parse("2030-10-27")
        val zone = java.time.ZoneId.of("Europe/Rome")
        val early = date.atTime(6, 10).atZone(zone).toInstant()
        val check = early.minusSeconds(7200)
        assertTrue(radar().needsPreviousDate(date, zone, check))
        assertFalse(radar().needsPreviousDate(date, zone, early))
        assertFalse(radar(leg(1)).needsPreviousDate(date, zone, check))
        val arrival = date.minusDays(1).atTime(23, 55).atZone(zone).toInstant().toEpochMilli()
        val previous = leg(2).copy(departure = arrival - 3600000, stand = arrival, status = "ARRIVED",
            updated = arrival, fetchedAt = check.toEpochMilli() - 500)
        val crossing = leg(1).copy(departure = arrival - 120000, stand = arrival + 3600000, status = "ARRIVED",
            updated = check.toEpochMilli(), fetchedAt = check.toEpochMilli())
        val both = rotation(listOf(crossing, crossing), "MXP", early, check.toEpochMilli())
        assertFalse(both.needsPreviousDate(date, zone, check))
        assertEquals(listOf(crossing), both.legs)
        val overnight = rotation(listOf(previous), "MXP", early, check.toEpochMilli())
        assertEquals(previous.fetchedAt, overnight.observed)
        assertTrue(overnight.inbound)
        assertEquals("EMPTY", radar(leg(0), leg(-1), leg(25)).reason)
        assertEquals(1, radar(leg(1), leg(1)).legs.size)
        val current = leg(2).copy(to = "FRA", stand = start.minusSeconds(600).toEpochMilli())
        val onward = leg(1).copy(from = "FRA", status = "SCHEDULED")
        val delayed = radar(current, onward)
        assertEquals("UNCERTAIN", delayed.reason)
        assertEquals(0, delayed.active)
        assertEquals("UNCERTAIN", radar(current.copy(takeoff = fetched - 1000), onward).reason)
        assertNull(delayed.predecessor)
        assertEquals("CONFLICT", radar(current.copy(status = "ARRIVED", stand = fetched - 1),
            onward.copy(takeoff = fetched - 1000, status = "DEPARTED")).reason)
        val overlap = radar(current.copy(status = "ARRIVED", runway = fetched - 100, stand = fetched + 900000),
            onward.copy(takeoff = fetched - 1000, status = "DEPARTED"))
        assertEquals("CONFLICT", overlap.reason)
        assertNull(overlap.active)
        assertNull(overlap.predecessor)
        val parked = radar(leg(2).copy(status = "ARRIVED", stand = fetched - 600000),
            onward.copy(status = "CANCELLED"))
        assertEquals(0, parked.predecessor)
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
