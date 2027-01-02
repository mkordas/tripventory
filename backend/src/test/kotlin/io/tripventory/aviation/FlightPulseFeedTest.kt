package io.tripventory.aviation

import io.tripventory.aviation.pulse.*
import io.tripventory.shared.api.PulseRotationDto
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.ZoneOffset

class FlightPulseFeedTest {
    @Test
    fun rotationIsWithdrawnOnSwapOrOfficialUpdate() {
        val start = Instant.parse("2030-10-12T19:10:00Z")
        val end = start.plusSeconds(7200)
        val now = start.minusSeconds(3600)
        fun minutes(offset: Long) = start.plusSeconds(offset * 60).toEpochMilli()
        val previous = PulseRotationDto("ZZ123","KRK","MXP","SYNTH",minutes(-59),minutes(-30),minutes(-27),minutes(-24))
        val signal = PulseSignal("TEST",now.toEpochMilli(), gate = "A08", registration = "SYNTH",
            rotations = listOf(previous),turn = PulseMinutes(35,40,50),block = PulseMinutes(110,115,130))
        fun state(event: PulseSignal, prior: io.tripventory.shared.api.FlightDetailTimesDto? = null) =
            event.merge(prior,start,end,"MXP","ALC",ZoneOffset.UTC,ZoneOffset.UTC,now)
        val first = state(signal)
        val noTurn = state(signal.copy(turn = null))
        val numberRead = io.tripventory.shared.api.FlightDetailTimesDto(
            registration = "SYN-TH", providerDepartureUtc = start.toString())
        val history = numberRead.keepFeedHistory(noTurn, now.plusSeconds(301), 1)
        assertEquals(previous.number, history.radar?.legs?.single()?.number)
        assertEquals(false, history.radar?.inbound)
        assertNull(history.forecast)
        assertTrue(history.rotations.isEmpty())
        assertNull(numberRead.keepFeedHistory(history, now.plusSeconds(3600), 1).radar)
        assertNull(numberRead.copy(registration = "SYNTH2").keepFeedHistory(history, now.plusSeconds(302), 1).radar)
        assertNull(noTurn.forecast)
        val patch = PulseSignal("TEST", now.toEpochMilli(), terminal = "2")
        assertEquals(listOf(previous), state(patch, noTurn).rotations)
        for (seconds in listOf(299L, 300L)) {
            val at = now.plusSeconds(seconds)
            val gate = patch.copy(observed = at.toEpochMilli(), gate = "B09").merge(first, start, end,
                "MXP", "ALC", ZoneOffset.UTC, ZoneOffset.UTC, at, retentionHours = 1)
            assertEquals(first.assignedAt, gate.assignedAt)
            assertEquals(seconds == 299L, gate.forecast != null)
            assertEquals(seconds == 299L, gate.rotations.isNotEmpty())
            assertEquals(first.radar?.observed, gate.radar?.observed)
        }
        val later = now.plusSeconds(3600)
        val gateOnly = patch.copy(observed = later.toEpochMilli()).merge(first, start, end, "MXP", "ALC",
            ZoneOffset.UTC, ZoneOffset.UTC, later, retentionHours = 1)
        assertNull(gateOnly.registration)
        assertNull(gateOnly.radar)
        assertNull(gateOnly.forecast)
        assertTrue(state(patch.copy(clear = setOf("TAIL")), noTurn).rotations.isEmpty())
        assertNull(state(patch.copy(registration = "SYNTH2"), first).radar)
        assertNull(state(patch.copy(status = "DEPARTED"), first).forecast)
        assertEquals(minutes(13), first.forecast?.departure)
        assertEquals(minutes(128), first.forecast?.arrival)
        assertEquals(19L, first.forecast?.buffer)
        assertNull(state(signal.copy(departure = minutes(20))).forecast)
        assertNull(state(signal.copy(registration = "SYNTH2")).forecast)
        assertNull(state(signal.copy(status = "CANCELLED")).departure?.gate)
        assertEquals("A08", state(signal.copy(gate = null), first).departure?.gate)
        assertNull(state(signal.copy(clear = setOf("GATE")), first).departure?.gate)
    }
}
