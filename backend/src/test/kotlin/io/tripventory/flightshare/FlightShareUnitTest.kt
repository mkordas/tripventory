package io.tripventory.flightshare

import io.tripventory.flightshare.domain.FlightCanonicalMatcher
import io.tripventory.flightshare.domain.FlightShareCodes
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Instant

class FlightShareUnitTest {
    @Test
    fun `share tokens and guest tokens are distinct, high entropy, and validated`() {
        val t1 = FlightShareCodes.generateShareToken()
        val t2 = FlightShareCodes.generateShareToken()
        assertNotEquals(t1, t2)
        assertTrue(FlightShareCodes.isSyntacticallyValidShareToken(t1))
        assertFalse(FlightShareCodes.isSyntacticallyValidShareToken("short"))
        assertFalse(FlightShareCodes.isSyntacticallyValidShareToken("tvg_12345678901234567890"))

        val g1 = FlightShareCodes.generateGuestToken()
        assertTrue(FlightShareCodes.isSyntacticallyValidGuestToken(g1))
        assertFalse(FlightShareCodes.isSyntacticallyValidGuestToken(t1))
    }

    @Test
    fun `short codes exclude ambiguous characters and normalize case and hyphens`() {
        repeat(40) {
            val code = FlightShareCodes.generateShortCode()
            assertEquals(7, code.length)
            assertEquals('-', code[3])
            assertFalse(code.any { it in setOf('0', 'O', '1', 'I') })
            assertEquals(code, FlightShareCodes.normalizeShortCode(code.lowercase().replace("-", "")))
        }
        assertNull(FlightShareCodes.normalizeShortCode("12"))
    }

    @Test
    fun `pairing codes use TV-XXXX-XXXX format and reject short inputs`() {
        val code = FlightShareCodes.generatePairingCode()
        assertTrue(code.startsWith("TV-"))
        assertEquals(12, code.length)
        assertEquals(code, FlightShareCodes.normalizePairingCode(code.lowercase()))
        assertNull(FlightShareCodes.normalizePairingCode("TV-12"))
    }

    @Test
    fun `nearby discovery token is 16 opaque bytes hex and badge uses non-identifying phrase`() {
        val hex = FlightShareCodes.generateNearbyDiscoveryTokenHex()
        assertEquals(32, hex.length)
        assertTrue(FlightShareCodes.isValidNearbyTokenHex(hex))
        assertFalse(FlightShareCodes.isValidNearbyTokenHex("not-a-token"))

        val badge = FlightShareCodes.generateNearbyBadge()
        assertNotNull(badge.symbolKey)
        assertTrue(badge.number.toInt() in 10..99)
    }

    @Test
    fun `canonical matcher links codeshares on same route date and departure window`() {
        val lot = FlightCanonicalMatcher.LegSignature(
            originIata = "KRK", destinationIata = "FRA", serviceDate = "2027-04-10",
            flightNumber = "LO390", operatingCarrierCode = "LH",
            scheduledDepartureAt = Instant.parse("2027-04-10T07:00:00Z"), dateOnly = false,
        )
        val lufthansaCodeshare = FlightCanonicalMatcher.LegSignature(
            originIata = "KRK", destinationIata = "FRA", serviceDate = "2027-04-10",
            flightNumber = "LH1363", operatingCarrierCode = "LH",
            scheduledDepartureAt = Instant.parse("2027-04-10T07:05:00Z"), dateOnly = false,
        )
        val differentDay = lufthansaCodeshare.copy(serviceDate = "2027-04-11", scheduledDepartureAt = Instant.parse("2027-04-11T07:05:00Z"))
        val differentRoute = lufthansaCodeshare.copy(destinationIata = "MUC")
        val eveningFlight = lufthansaCodeshare.copy(
            flightNumber = "LH1369",
            scheduledDepartureAt = Instant.parse("2027-04-10T18:30:00Z"),
        )

        assertTrue(FlightCanonicalMatcher.isSamePhysicalFlight(lot, lufthansaCodeshare))
        assertFalse(FlightCanonicalMatcher.isSamePhysicalFlight(lot, differentDay))
        assertFalse(FlightCanonicalMatcher.isSamePhysicalFlight(lot, differentRoute))
        assertFalse(FlightCanonicalMatcher.isSamePhysicalFlight(lot, eveningFlight))
    }

    @Test
    fun `statusForLegs covers all SharedFlightStatusKind values honestly`() {
        val sessions = org.mockito.Mockito.mock(io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository::class.java)
        val liveTracks = org.mockito.Mockito.mock(io.tripventory.aviation.infrastructure.jdbc.JdbcLiveFlightTrackRepository::class.java)
        val now = Instant.parse("2027-07-10T10:00:00Z")
        val service = io.tripventory.flightshare.application.FlightShareStatusService(
            sessions = sessions,
            liveTracks = liveTracks,
            clock = java.time.Clock.fixed(now, java.time.ZoneOffset.UTC),
        )
        val hostId = java.util.UUID.randomUUID()
        val flightId = java.util.UUID.randomUUID()
        val sessionId = java.util.UUID.randomUUID()

        fun leg(
            origin: String = "KRK",
            dest: String = "FRA",
            num: String = "LO3901",
            depUtc: Instant = Instant.parse("2027-07-10T09:00:00Z"),
            arrUtc: Instant = Instant.parse("2027-07-10T11:00:00Z"),
            depLocal: String = "2027-07-10T11:00",
            arrLocal: String = "2027-07-10T13:00",
            status: String = "PLANNED",
            order: Int = 0,
            hostFlightId: java.util.UUID? = flightId,
        ) = io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow(
            id = java.util.UUID.randomUUID(),
            sessionId = sessionId,
            hostFlightId = hostFlightId,
            legOrder = order,
            canonicalKey = "$origin-$dest-2027-07-10-$num",
            flightNumber = num,
            airlineCode = "LO",
            operatingCarrierCode = "LO",
            originAirportId = null,
            destinationAirportId = null,
            originIata = origin,
            destinationIata = dest,
            originCity = origin,
            destinationCity = dest,
            scheduledDepLocal = depLocal,
            scheduledArrLocal = arrLocal,
            departureZone = "Europe/Warsaw",
            arrivalZone = "Europe/Berlin",
            scheduledDepAt = depUtc,
            scheduledArrAt = arrUtc,
            dateOnly = false,
            flightStatus = status,
            originLat = null,
            originLon = null,
            destLat = null,
            destLon = null,
        )

        fun track(
            l: io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow,
            phase: String = "SCHEDULED",
            opStatus: String? = null,
            lastPolledAt: Instant = now.minusSeconds(120),
            revisedDep: Instant? = null,
            revisedArr: Instant? = null,
            runwayArr: Instant? = null,
            actualDest: String? = null,
            lat: Double? = null,
            lon: Double? = null,
        ) = io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack(
            id = java.util.UUID.randomUUID(),
            key = io.tripventory.aviation.application.LiveFlightKey(
                flightNumber = l.flightNumber,
                departureDateUtc = l.scheduledDepAt!!.atZone(java.time.ZoneOffset.UTC).toLocalDate(),
                originIata = l.originIata,
                destinationIata = l.destinationIata,
                scheduledDepartureAt = l.scheduledDepAt!!,
            ),
            providerCode = "TEST_PROVIDER",
            operationalStatus = opStatus,
            phase = phase,
            latitude = lat,
            longitude = lon,
            altitudeMeters = null,
            groundSpeedKmh = null,
            headingDegrees = null,
            verticalSpeedMps = null,
            observedAt = lastPolledAt,
            revisedDepartureAt = revisedDep,
            revisedArrivalAt = revisedArr,
            runwayDepartureAt = null,
            runwayArrivalAt = runwayArr,
            actualDestinationIata = actualDest,
            aircraftRegistration = null,
            lastPolledAt = lastPolledAt,
            nextPollAfter = null,
            trackingStopped = false,
        )

        val primary = leg()
        val key = io.tripventory.aviation.application.LiveFlightKey(
            flightNumber = primary.flightNumber,
            departureDateUtc = primary.scheduledDepAt!!.atZone(java.time.ZoneOffset.UTC).toLocalDate(),
            originIata = primary.originIata,
            destinationIata = primary.destinationIata,
            scheduledDepartureAt = primary.scheduledDepAt!!,
        )

        // 1. REVOKED_OR_EXPIRED
        assertEquals(
            io.tripventory.shared.api.SharedFlightStatusKind.REVOKED_OR_EXPIRED,
            service.statusForLegs(listOf(primary), hostId, "Marek", revokedOrExpired = true).kind,
        )

        // 2. SCHEDULED (no live track)
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false)).thenReturn(null)
        assertEquals(
            io.tripventory.shared.api.SharedFlightStatusKind.SCHEDULED,
            service.statusForLegs(listOf(primary), hostId, "Marek").kind,
        )

        // 3. CONNECTION (two legs with layover wait minutes)
        val onward = leg(
            origin = "FRA", dest = "CDG", num = "LH1032",
            depUtc = Instant.parse("2027-07-10T12:30:00Z"),
            arrUtc = Instant.parse("2027-07-10T13:45:00Z"),
            depLocal = "2027-07-10T14:30",
            arrLocal = "2027-07-10T15:45",
            order = 1,
            hostFlightId = java.util.UUID.randomUUID(),
        )
        val conn = service.statusForLegs(listOf(primary, onward), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.CONNECTION, conn.kind)
        assertEquals("FRA", conn.connectionAirportIata)
        assertEquals(90, conn.connectionWaitMinutes)

        // 4. STALE_OR_UNKNOWN (>45 min old poll)
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false))
            .thenReturn(track(primary, phase = "IN_FLIGHT", lastPolledAt = now.minusSeconds(60 * 50L)))
        assertEquals(
            io.tripventory.shared.api.SharedFlightStatusKind.STALE_OR_UNKNOWN,
            service.statusForLegs(listOf(primary), hostId, "Marek").kind,
        )

        // 5. DELAYED (>=15 min departure delay)
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false))
            .thenReturn(track(primary, phase = "SCHEDULED", revisedDep = primary.scheduledDepAt!!.plusSeconds(25 * 60L)))
        val delayed = service.statusForLegs(listOf(primary), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.DELAYED, delayed.kind)
        assertEquals(primary.scheduledDepLocal, delayed.originalTimeLocal)
        assertNotNull(delayed.primaryTimeLocal)

        // 6. IN_FLIGHT
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false))
            .thenReturn(track(primary, phase = "IN_FLIGHT", revisedArr = now.plusSeconds(42 * 60L), lat = 50.1, lon = 12.2))
        val inFlight = service.statusForLegs(listOf(primary), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.IN_FLIGHT, inFlight.kind)
        assertEquals(42, inFlight.remainingMinutes)
        assertFalse(inFlight.illustrativeProgress)

        // 7. DIVERTED
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false))
            .thenReturn(track(primary, phase = "DIVERTED", actualDest = "MUC"))
        val diverted = service.statusForLegs(listOf(primary), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.DIVERTED, diverted.kind)
        assertEquals("MUC", diverted.actualDestinationIata)

        // 8. CANCELLED (both live track and user-marked flight status)
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false))
            .thenReturn(track(primary, phase = "CANCELLED", opStatus = "CANCELLED"))
        assertEquals(
            io.tripventory.shared.api.SharedFlightStatusKind.CANCELLED,
            service.statusForLegs(listOf(primary), hostId, "Marek").kind,
        )
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false)).thenReturn(null)
        assertEquals(
            io.tripventory.shared.api.SharedFlightStatusKind.CANCELLED,
            service.statusForLegs(listOf(leg(status = "CANCELLED")), hostId, "Marek").kind,
        )

        // 9. LANDED (aircraft only, not personal confirmation)
        org.mockito.Mockito.`when`(liveTracks.findByKey(key, false))
            .thenReturn(track(primary, phase = "LANDED", runwayArr = now.minusSeconds(300)))
        val landed = service.statusForLegs(listOf(primary), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.LANDED, landed.kind)
        assertNull(landed.personalConfirmedAtUtc)

        // 10. PERSONALLY_CONFIRMED takes precedence over aircraft landing
        org.mockito.Mockito.`when`(sessions.findPersonalArrival(flightId, hostId)).thenReturn(now.minusSeconds(60))
        val personal = service.statusForLegs(listOf(primary), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.PERSONALLY_CONFIRMED, personal.kind)
        assertEquals("Marek", personal.personalConfirmedByName)
    }
}
