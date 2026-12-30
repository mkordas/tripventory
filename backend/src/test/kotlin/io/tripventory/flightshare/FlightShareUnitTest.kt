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
}
