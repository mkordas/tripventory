package io.tripventory.shared.flight

import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.parseInstantMillis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlightPulseTest {
    private fun at(hour: Int, minute: Int) = (hour * 60L + minute) * 60_000
    private val flight = SavedFlightOption("example", "ZZ101", "MXP → ALC", "PLANNED",
        departureZone = "Europe/Rome", arrivalZone = "Europe/Madrid", aircraftTypeCode = "A21N",
        scheduledDepartureInstant = "2027-01-02T18:10:00Z", scheduledArrivalInstant = "2027-01-02T20:10:00Z")

    @Test fun marginsUseExpectedStandAndOppositeBounds() {
        val turn = PulseDuration(25..45, 35)
        fun margin(minute: Int) = standMargin(at(19, 30), PulseWindow.exact(at(18, minute)), turn)
        assertEquals(54L, margin(36).available)
        assertEquals(19L, margin(36).typical)
        assertEquals(-10L, margin(65).typical)
        assertEquals(-10L..10L, margin(55).range)
        assertEquals(0L, margin(55).typical)
        assertEquals(-1L, standMargin(at(19, 30), PulseWindow.exact(at(18, 55) + 1000), turn).typical)
        assertEquals(19L, standMargin(at(24, 30), PulseWindow.exact(at(23, 36)), turn).typical)
        val window = PulseWindow(at(18, 40), at(18, 43), at(18, 46))
        val scenario = standMargin(at(19, 10), window, PulseDuration(35..50, 40))
        assertEquals(-13L, scenario.typical)
        assertEquals(-26L..(-5L), scenario.range)
        assertNull(standMargin(at(19, 10), window, null).typical)
        assertEquals("9HWAS", registrationKey("9h- was"))
        assertNull(registrationKey("9H/WAS"))
    }

    @Test fun rotationAndSwap() {
        val inbound = InboundRotation("SYNTH", "MXP", PulseWindow.exact(at(18,43)), PulseDuration(35..50,40), at(19,5))
        fun predict(leg: InboundRotation, tail: String = "SYNTH", estimate: PulseWindow? = null) =
            predictRotation(at(18,45), tail, "MXP", leg, at(19,10), estimate, PulseDuration(110..120,115))
        val result = requireNotNull(predict(inbound))
        assertEquals(PulseWindow(at(19,18), at(19,23), at(19,33)), result.departure)
        assertEquals(at(21,18), result.arrival?.typical)
        assertEquals(at(20,5), predict(inbound.copy(atStand = PulseWindow.exact(at(19,25))))?.departure?.typical)
        assertNull(predict(inbound, "OTHER"))
        assertNull(predict(inbound, estimate = PulseWindow.exact(at(19,30))))
        assertNull(predict(inbound.copy(validUntil = at(18,45))))
    }

    @Test fun deadlinesAndTransfer() {
        val stand = PulseWindow.exact(at(22,35))
        val car = PulsePath(PulseDeadline.CAR, PulseWindow.exact(at(23,0)), 20..35)
        val gate = PulsePath(PulseDeadline.GATE, PulseWindow.exact(at(23,17)), 28..40)
        assertEquals(PulseMargin(PulseDeadline.GATE, 2L..14L, PulseRisk.TIGHT), limitingMargin(stand, listOf(gate)))
        assertEquals(PulseMargin(PulseDeadline.CAR, -10L..5L, PulseRisk.HIGH), limitingMargin(stand, listOf(car, gate)))
        assertNull(limitingMargin(stand, listOf(car.copy(closes = null))))
        val justLate = car.copy(totalMinutes = 25..25)
        assertEquals(PulseRisk.MISSED_LIKELY, limitingMargin(PulseWindow.exact(at(22,35) + 1_000), listOf(justLate))?.risk)
        val bag = car.copy(kind = PulseDeadline.BAG_DROP, totalMinutes = 26..30)
        assertEquals(PulseRisk.MISSED_LIKELY, limitingMargin(stand, listOf(gate, bag))?.risk)
    }

    @Test fun factsAndHistory() {
        val done = flight.copy(status = "COMPLETED", actualDepartureLocal = "2027-01-02T19:24",
            actualDepartureOffset = "+01:00", actualArrivalLocal = "2027-01-02T21:14:00", actualArrivalOffset = "+01:00")
        assertEquals(PulseOutcome(14,4), done.pulseOutcome())
        assertEquals(10L, done.pulseOutcome()?.recoveredMinutes)
        assertNull(done.copy(status = "DIVERTED").pulseOutcome())
        assertNull(done.copy(actualDepartureOffset = null).pulseOutcome())
        assertEquals("SYNTH", newFleetTail(emptyList(), "SYNTH"))
        val flown = done.copy(actualAircraftRegistration = "synth")
        assertNull(newFleetTail(listOf(flown, flown), "SYNTH"))
        assertNull(newFleetTail(listOf(flown.copy(aircraftTypeCode = null)), "SYNTH"))
        val now = requireNotNull(parseInstantMillis("2027-01-02T17:00:00Z"))
        assertEquals(flight, nextPulseFlight(listOf(done, flight.copy(id = "a", dateOnly = true), flight), now))
        assertNull(nextPulseFlight(listOf(flight), now + at(4,0)))
    }
}
