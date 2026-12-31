package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineReadCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightConnectionNoticeTest {
    private val airports = listOf("KRK", "FRA", "CDG").associateWith {
        AirportSnapshotEntryDto(it, it, name = it, countryName = it, lifecycleStatus = "ACTIVE")
    }
    private val inbound = SavedFlightOption(
        "a", "LH1363", "KRK → FRA", "PLANNED", departureZone = "UTC", arrivalZone = "UTC",
        originIata = "KRK", destinationIata = "FRA",
        scheduledDepartureInstant = "2028-05-01T08:00:00Z", scheduledArrivalInstant = "2028-05-01T09:40:00Z",
    )
    private val outbound = inbound.copy(
        id = "b", flightNumber = "LH1028", originIata = "FRA", destinationIata = "CDG",
        scheduledDepartureInstant = "2028-05-01T10:50:00Z", scheduledArrivalInstant = "2028-05-01T12:00:00Z",
    )

    @Test
    fun onlyPlannedTimedPairsAttachToInboundRegardlessOfListOrder() {
        val notes = flightConnections(listOf(outbound, inbound), airports)
        assertEquals(setOf("a"), notes.keys)
        assertEquals(70L, notes.getValue("a").minutes)
        assertEquals("LH1028", notes.getValue("a").onward)
        val unnumbered = flightConnections(listOf(inbound, outbound.copy(flightNumber = "")), airports)
        assertEquals("FRA → CDG", unnumbered.getValue("a").onward)
        assertTrue(flightConnections(listOf(inbound, outbound.copy(status = "COMPLETED")), airports).isEmpty())
        assertTrue(flightConnections(listOf(inbound, outbound.copy(dateOnly = true)), airports).isEmpty())
    }

    @Test
    fun acceptanceIsSpecificToAccountPairAndEffectiveTimesAndCanBeUndone() {
        val storage = MapSettings()
        val cache = OfflineReadCache(storage, "account-a")
        fun key(next: SavedFlightOption) = flightConnections(listOf(inbound, next), airports).getValue("a").key
        val accepted = key(outbound)
        val otherInbound = inbound.copy(
            id = "d", scheduledDepartureInstant = "2028-05-03T08:00:00Z", scheduledArrivalInstant = "2028-05-03T09:40:00Z",
        )
        val otherOutbound = outbound.copy(
            id = "e", scheduledDepartureInstant = "2028-05-03T10:50:00Z", scheduledArrivalInstant = "2028-05-03T12:00:00Z",
        )
        val otherAccepted = flightConnections(listOf(otherInbound, otherOutbound), airports).getValue("d").key
        assertTrue(cache.setAccepted(accepted, true))
        assertTrue(cache.setAccepted(otherAccepted, true))
        assertEquals(listOf(otherAccepted, accepted), OfflineReadCache(storage, "account-a").acceptances())
        assertTrue(OfflineReadCache(storage, "account-b").acceptances().isEmpty())
        assertFalse(key(outbound.copy(id = "c")) in cache.acceptances())
        assertFalse(key(outbound.copy(actualDepartureLocal = "2028-05-01T11:40", actualDepartureOffset = "+01:00")) in cache.acceptances())
        val delayedInbound = inbound.copy(actualArrivalLocal = "2028-05-01T10:50", actualArrivalOffset = "+01:00")
        val delayedConnection = flightConnections(listOf(delayedInbound, outbound), airports).getValue("a")
        assertEquals(60L, delayedConnection.minutes)
        assertFalse(delayedConnection.key in cache.acceptances())
        assertTrue(otherAccepted in cache.acceptances())
        assertTrue(cache.setAccepted(accepted, false))
        assertEquals(listOf(otherAccepted), cache.acceptances())
        assertTrue(cache.setAccepted(accepted, true))
        cache.clearAll()
        assertTrue(cache.acceptances().isEmpty())
    }

    @Test
    fun aFreshEstimateChangesOnlyTheInboundGap() {
        val session = FlightPulseSession()
        val flights = listOf(inbound, outbound)
        val data = io.tripventory.shared.api.FlightDetailTimesDto(
            receivedAtUtc = "2028-05-01T08:30:00Z", revisedArrivalUtc = "2028-05-01T10:08:00Z",
            departure = io.tripventory.shared.api.FlightStationDto("KRK", gate = "A24"),
        )
        session.record(inbound, data)
        session.record(inbound, data.copy(receivedAtUtc = "2028-05-01T08:20:00Z", departure = null))
        assertEquals("A24", session[inbound]?.gate)
        val now = requireNotNull(session[inbound]).received
        val notices = flightConnections(flights, airports, session.arrivals(flights, now))
        assertEquals(42L, notices.getValue("a").minutes)
        assertTrue(notices.getValue("a").estimated)
        assertTrue(session.arrivals(flights, now + 300_000).isEmpty())
        assertEquals(null, session[inbound.copy(rowVersion = 2)])
        assertEquals(null, FlightPulseSession()[inbound])
        val changed = data.copy(departure = data.departure?.copy(gate = "A08"), receivedAtUtc = "2028-05-01T08:36:00Z")
        session.record(inbound, changed)
        val current = requireNotNull(session[inbound])
        assertTrue(current.accepts(changed))
        assertFalse(current.accepts(changed.copy(departure = data.departure)))
        session.record(inbound, changed)
        assertEquals("A24 → A08", session[inbound]?.alert(now + 360_000)?.description)
        session.record(inbound, changed.copy(receivedAtUtc = "2028-05-01T08:42:00Z"))
        assertEquals(null, session[inbound]?.alert(now + 720_000))
        session.record(inbound, data.copy(receivedAtUtc = "2028-05-01T08:48:00Z"))
        assertEquals("A08 → A24", session[inbound]?.alert(now + 1_080_000)?.description)
        assertEquals(2, session[inbound]?.changes?.size)
        session.record(inbound, null)
        assertEquals(null, session[inbound])
    }

    @Test
    fun deadlineDoesNotGuessAnOffsetDuringClockChanges() {
        assertEquals(null, pulseDeadlineInstant("2027-03-28", "02:30", "Europe/Warsaw"))
        assertEquals(null, pulseDeadlineInstant("2027-10-31", "02:30", "Europe/Warsaw"))
        assertEquals(null, pulseDeadlineInstant("2027-10-31", "", "Europe/Warsaw"))
        assertEquals(io.tripventory.shared.domain.parseInstantMillis("2027-10-31T22:00:00Z"),
            pulseDeadlineInstant("2027-10-31", "23:00", "Europe/Warsaw"))
    }
}
