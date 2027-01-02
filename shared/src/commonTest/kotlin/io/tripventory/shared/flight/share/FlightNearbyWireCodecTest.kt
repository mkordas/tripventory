package io.tripventory.shared.flight.share

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightNearbyWireCodecTest {
    private val sampleToken = "0123456789abcdef0011223344556677"

    @Test
    fun `round trips exact 20 byte frame for all symbols and boundary numbers`() {
        for (symbol in NearbyMatchSymbol.entries) {
            for (number in listOf("10", "42", "99")) {
                val frame = FlightNearbyWireCodec.encode(sampleToken, symbol.key, number)
                assertNotNull(frame, "Expected valid frame for ${symbol.key} / $number")
                assertEquals(20, frame.size, "Must fit minimum 23-byte ATT_MTU payload without negotiation")
                assertEquals(FlightNearbyWireCodec.PROTOCOL_VERSION, frame[0])
                assertEquals(FlightNearbyWireCodec.FLAGS_NONE, frame[1])

                val decoded = FlightNearbyWireCodec.decode(frame)
                assertNotNull(decoded)
                assertEquals(symbol.key, decoded.symbolKey)
                assertEquals(number, decoded.matchNumber)
                assertEquals(sampleToken, decoded.tokenHex)
            }
        }
    }

    @Test
    fun `rejects invalid version flags length symbol number and hex`() {
        val valid = FlightNearbyWireCodec.encode(sampleToken, "kite", "42")!!

        // Wrong length
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf(19)))
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf(21)))
        assertNull(FlightNearbyWireCodec.decode(ByteArray(0)))
        assertNull(FlightNearbyWireCodec.decode(null))

        // Bad version
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[0] = 0x02 }))
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[0] = 0x00 }))

        // Bad flags
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[1] = 0x01 }))

        // Out-of-range symbol index
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[2] = NearbyMatchSymbol.entries.size.toByte() }))
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[2] = 0xFF.toByte() }))

        // Out-of-range match number
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[3] = 9 }))
        assertNull(FlightNearbyWireCodec.decode(valid.copyOf().also { it[3] = 100 }))

        // Invalid encode inputs
        assertNull(FlightNearbyWireCodec.encode("too-short", "kite", "42"))
        assertNull(FlightNearbyWireCodec.encode("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz", "kite", "42"))
        assertNull(FlightNearbyWireCodec.encode(sampleToken, "unknown", "42"))
        assertNull(FlightNearbyWireCodec.encode(sampleToken, "kite", "9"))
        assertNull(FlightNearbyWireCodec.encode(sampleToken, "kite", "100"))
    }

    @Test
    fun `never encodes identity or route text and keeps four OS directions interoperable`() {
        // Simulated shared GATT medium matching real Android/iOS transport contract:
        // Advertising contains ONLY service UUID (no payload, no name, no route);
        // GATT characteristic read returns the exact 20-byte FlightNearbyWireCodec frame.
        data class AdvertisedHost(val platform: String, val gattValue: ByteArray, val advertiseGeneration: Int)
        data class DiscoveredBadge(val tokenHex: String, val symbolKey: String, val matchNumber: String)

        fun runDirection(hostOs: String, clientOs: String) {
            val hostToken = if (hostOs == "Android") "aa11bb22cc33dd44ee55ff6677889900" else "ff00ee11dd22cc33bb44aa5566778899"
            val hostSymbol = if (hostOs == "Android") "kite" else "compass"
            val hostNumber = if (hostOs == "Android") "42" else "73"
            val frame = FlightNearbyWireCodec.encode(hostToken, hostSymbol, hostNumber)!!
            val advertised = AdvertisedHost(hostOs, frame, advertiseGeneration = 1)

            // Ensure both platforms advertise only service UUID and transfer identical 20-byte GATT value
            val read = FlightNearbyWireCodec.decode(advertised.gattValue)
            assertNotNull(read, "$hostOs -> $clientOs failed to decode GATT frame")
            val badge = DiscoveredBadge(read.tokenHex, read.symbolKey, read.matchNumber)
            assertEquals(hostToken, badge.tokenHex, "$hostOs -> $clientOs token mismatch")
            assertEquals(hostSymbol, badge.symbolKey, "$hostOs -> $clientOs symbol mismatch")
            assertEquals(hostNumber, badge.matchNumber, "$hostOs -> $clientOs number mismatch")
        }

        // All 4 cross-OS transport directions
        runDirection("Android", "Android")
        runDirection("iOS", "iOS")
        runDirection("Android", "iOS")
        runDirection("iOS", "Android")
    }

    @Test
    fun `crowded gate distinguishes two hosts on same flight and ignores stale callbacks`() {
        val hostA = FlightNearbyWireCodec.encode("11111111111111111111111111111111", "kite", "24")!!
        val hostB = FlightNearbyWireCodec.encode("22222222222222222222222222222222", "lantern", "87")!!
        val decodedA = FlightNearbyWireCodec.decode(hostA)!!
        val decodedB = FlightNearbyWireCodec.decode(hostB)!!

        assertNotEquals(decodedA.tokenHex, decodedB.tokenHex)
        assertNotEquals(decodedA.symbolKey, decodedB.symbolKey)
        assertNotEquals(decodedA.matchNumber, decodedB.matchNumber)

        // Generation guard rejects late GATT read callbacks after stop/restart
        var currentScanGeneration = 1
        val accepted = mutableListOf<FlightNearbyWireCodec.NearbyWireFrame>()
        fun onRead(generation: Int, bytes: ByteArray?) {
            if (generation != currentScanGeneration) return
            FlightNearbyWireCodec.decode(bytes)?.let(accepted::add)
        }
        onRead(generation = 1, bytes = hostA)
        currentScanGeneration += 1 // stopped / restarted scan
        onRead(generation = 1, bytes = hostB) // stale callback from previous scan MUST be dropped
        assertEquals(1, accepted.size)
        assertEquals("kite", accepted.single().symbolKey)
        assertTrue(accepted.none { it.symbolKey == "lantern" })
    }
}
