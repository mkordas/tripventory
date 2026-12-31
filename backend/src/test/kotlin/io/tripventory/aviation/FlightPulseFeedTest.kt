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
        assertNull(noTurn.forecast)
        val patch = PulseSignal("TEST", now.toEpochMilli(), terminal = "2")
        assertEquals(listOf(previous), state(patch, noTurn).rotations)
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
