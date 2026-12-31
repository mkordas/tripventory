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

    @Test
    fun `three-leg status tracks clock across planned connection, active layover, leg 2 flight, delay, overnight, and no-provider`() {
        val sessions = org.mockito.Mockito.mock(io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository::class.java)
        val liveTracks = org.mockito.Mockito.mock(io.tripventory.aviation.infrastructure.jdbc.JdbcLiveFlightTrackRepository::class.java)
        val hostId = java.util.UUID.randomUUID()
        val sessionId = java.util.UUID.randomUUID()
        val f1 = java.util.UUID.randomUUID()
        val f2 = java.util.UUID.randomUUID()
        val f3 = java.util.UUID.randomUUID()

        fun sLeg(
            id: java.util.UUID, order: Int, orig: String, dest: String, num: String,
            depUtc: String, arrUtc: String, depLocal: String, arrLocal: String,
            depZone: String, arrZone: String,
        ) = io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow(
            id = id, sessionId = sessionId, hostFlightId = id, legOrder = order,
            canonicalKey = "$orig-$dest-$num", flightNumber = num, airlineCode = "TK", operatingCarrierCode = "TK",
            originAirportId = null, destinationAirportId = null, originIata = orig, destinationIata = dest,
            originCity = orig, destinationCity = dest, scheduledDepLocal = depLocal, scheduledArrLocal = arrLocal,
            departureZone = depZone, arrivalZone = arrZone,
            scheduledDepAt = Instant.parse(depUtc), scheduledArrAt = Instant.parse(arrUtc),
            dateOnly = false, flightStatus = "PLANNED",
            originLat = null, originLon = null, destLat = null, destLon = null,
        )

        val l1 = sLeg(f1, 0, "KRK", "IST", "TK1272", "2027-08-01T08:00:00Z", "2027-08-01T10:30:00Z", "2027-08-01T10:00", "2027-08-01T13:30", "Europe/Warsaw", "Europe/Istanbul")
        val l2 = sLeg(f2, 1, "IST", "EBB", "TK606", "2027-08-01T13:00:00Z", "2027-08-01T19:30:00Z", "2027-08-01T16:00", "2027-08-01T22:30", "Europe/Istanbul", "Africa/Kampala")
        val l3 = sLeg(f3, 2, "EBB", "NBO", "KQ411", "2027-08-01T22:00:00Z", "2027-08-01T23:20:00Z", "2027-08-02T01:00", "2027-08-02T02:20", "Africa/Kampala", "Africa/Nairobi")
        val legs = listOf(l1, l2, l3)

        fun svcAt(iso: String) = io.tripventory.flightshare.application.FlightShareStatusService(
            sessions, liveTracks, java.time.Clock.fixed(Instant.parse(iso), java.time.ZoneOffset.UTC),
        )

        // 1. Before leg 1 departure -> planned connection (connectionInProgress = false), activeLegId = l1
        val before = svcAt("2027-08-01T06:00:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.CONNECTION, before.kind)
        assertFalse(before.connectionInProgress)
        assertEquals(f1.toString(), before.activeLegId)
        assertEquals("IST", before.connectionAirportIata)
        assertEquals(150, before.connectionWaitMinutes)

        // 2. Leg 1 personal arrival confirmed does NOT end 3-leg journey!
        org.mockito.Mockito.`when`(sessions.findPersonalArrival(f1, hostId)).thenReturn(Instant.parse("2027-08-01T10:35:00Z"))

        // 3. After leg 1 scheduled arrival (no provider): active connection IN PROGRESS (NEVER ends journey or fabricates aircraft landing!)
        val layover = svcAt("2027-08-01T11:30:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.CONNECTION, layover.kind)
        assertTrue(layover.connectionInProgress)
        assertEquals(f2.toString(), layover.activeLegId)
        assertNull(layover.aircraftLandedAtUtc)

        // 4. During leg 2 (no provider): active leg 2 with planned onward connection at EBB (not leg 1)
        val duringLeg2 = svcAt("2027-08-01T15:00:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.CONNECTION, duringLeg2.kind)
        assertFalse(duringLeg2.connectionInProgress)
        assertEquals(f2.toString(), duringLeg2.activeLegId)
        assertEquals("EBB", duringLeg2.connectionAirportIata)

        // 5. After leg 3 scheduled arrival (no provider): STALE_OR_UNKNOWN, never fabricates LANDED
        val afterAll = svcAt("2027-08-02T01:00:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.STALE_OR_UNKNOWN, afterAll.kind)
        assertEquals(f3.toString(), afterAll.activeLegId)
        assertNull(afterAll.aircraftLandedAtUtc)

        // 6. Leg-2-only observer sees only leg 2
        val leg2Only = svcAt("2027-08-01T11:30:00Z").statusForLegs(listOf(l2), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.SCHEDULED, leg2Only.kind)
        assertEquals(f2.toString(), leg2Only.activeLegId)

        // 7. Provider-confirmed leg 1 landing + leg 2 delayed updates wait minutes accurately
        val k1 = io.tripventory.aviation.application.LiveFlightKey("TK1272", java.time.LocalDate.of(2027, 8, 1), "KRK", "IST", l1.scheduledDepAt!!)
        val k2 = io.tripventory.aviation.application.LiveFlightKey("TK606", java.time.LocalDate.of(2027, 8, 1), "IST", "EBB", l2.scheduledDepAt!!)
        val t1Landed = io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack(
            id = java.util.UUID.randomUUID(), key = k1, providerCode = "TEST", operationalStatus = "LANDED", phase = "LANDED",
            latitude = null, longitude = null, altitudeMeters = null, groundSpeedKmh = null, headingDegrees = null, verticalSpeedMps = null,
            observedAt = Instant.parse("2027-08-01T10:45:00Z"), revisedDepartureAt = null, revisedArrivalAt = Instant.parse("2027-08-01T10:45:00Z"),
            runwayDepartureAt = null, runwayArrivalAt = Instant.parse("2027-08-01T10:45:00Z"), actualDestinationIata = null,
            aircraftRegistration = null, lastPolledAt = Instant.parse("2027-08-01T10:46:00Z"), nextPollAfter = null, trackingStopped = true,
        )
        val t2Delayed = io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack(
            id = java.util.UUID.randomUUID(), key = k2, providerCode = "TEST", operationalStatus = "DELAYED", phase = "SCHEDULED",
            latitude = null, longitude = null, altitudeMeters = null, groundSpeedKmh = null, headingDegrees = null, verticalSpeedMps = null,
            observedAt = Instant.parse("2027-08-01T11:25:00Z"), revisedDepartureAt = Instant.parse("2027-08-01T13:30:00Z"), revisedArrivalAt = null,
            runwayDepartureAt = null, runwayArrivalAt = null, actualDestinationIata = null,
            aircraftRegistration = null, lastPolledAt = Instant.parse("2027-08-01T11:25:00Z"), nextPollAfter = null, trackingStopped = false,
        )
        org.mockito.Mockito.`when`(liveTracks.findByKey(k1, false)).thenReturn(t1Landed)
        org.mockito.Mockito.`when`(liveTracks.findByKey(k2, false)).thenReturn(t2Delayed)
        val delayedConn = svcAt("2027-08-01T11:30:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.CONNECTION, delayedConn.kind)
        assertTrue(delayedConn.connectionInProgress)
        assertEquals(165, delayedConn.connectionWaitMinutes) // 10:45 -> 13:30 = 165 min
        assertEquals("2027-08-01T16:30", delayedConn.connectionNextDepartureLocal)

        assertEquals(120, delayedConn.connectionRemainingMinutes)
        val airborne = t1Landed.copy(
            phase = "AIRBORNE", operationalStatus = "IN_FLIGHT", runwayArrivalAt = null, revisedArrivalAt = null,
            lastPolledAt = Instant.parse("2027-08-01T11:29:00Z"),
        )
        org.mockito.Mockito.`when`(liveTracks.findByKey(k1, false)).thenReturn(airborne)
        val late = svcAt("2027-08-01T11:30:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.IN_FLIGHT, late.kind)
        assertEquals(f1.toString(), late.activeLegId)
        // A separate single-leg journey has no earlier confirmation from scenario 2.
        org.mockito.Mockito.`when`(sessions.findPersonalArrival(f1, hostId)).thenReturn(null)
        val revised = airborne.copy(revisedArrivalAt = Instant.parse("2027-08-01T21:25:00Z"))
        org.mockito.Mockito.`when`(liveTracks.findByKey(k1, false)).thenReturn(revised)
        assertEquals("2027-08-02T00:25", svcAt("2027-08-01T11:30:00Z")
            .statusForLegs(listOf(l1), hostId, "Marek").arrivalDisplayLocal)

        val touchdown = Instant.parse("2027-08-01T21:31:00Z")
        org.mockito.Mockito.`when`(liveTracks.findByKey(k1, false)).thenReturn(
            t1Landed.copy(runwayArrivalAt = touchdown, observedAt = touchdown, lastPolledAt = touchdown),
        )
        val landed = svcAt("2027-08-01T21:32:00Z").statusForLegs(listOf(l1), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.LANDED, landed.kind)
        assertEquals("2027-08-02T00:31", landed.arrivalDisplayLocal)
        org.mockito.Mockito.`when`(sessions.findPersonalArrival(f1, hostId)).thenReturn(Instant.parse("2027-08-01T21:46:00Z"))
        val confirmed = svcAt("2027-08-01T21:47:00Z").statusForLegs(listOf(l1), hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.PERSONALLY_CONFIRMED, confirmed.kind)
        assertEquals("2027-08-02T00:46", confirmed.arrivalDisplayLocal)

        // 8. Final leg personal confirmation completes journey
        org.mockito.Mockito.`when`(sessions.findPersonalArrival(f3, hostId)).thenReturn(Instant.parse("2027-08-02T00:05:00Z"))
        val done = svcAt("2027-08-02T00:10:00Z").statusForLegs(legs, hostId, "Marek")
        assertEquals(io.tripventory.shared.api.SharedFlightStatusKind.PERSONALLY_CONFIRMED, done.kind)
        assertEquals(f3.toString(), done.activeLegId)
    }
}
