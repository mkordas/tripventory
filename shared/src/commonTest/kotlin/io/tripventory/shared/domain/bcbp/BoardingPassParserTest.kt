package io.tripventory.shared.domain.bcbp

import kotlin.random.Random
import kotlin.test.*

class BoardingPassParserTest {
    // Invented version/count and length-prefixed day bytes. No airline format.
    private val parser = object : BoardingPassParser() {
        override fun header(input: Cursor) = if (input.read() == 42) Header(input.read()) else null
        override fun leg(input: Cursor): PassFields {
            val size = input.read()
            require(size in 1..input.remaining)
            val day = input.read()
            repeat(size - 1) { require(input.read() == 0) }
            return PassFields(ordinal = day)
        }
    }
    private val two = byteArrayOf(42, 2, 1, 31, 1, 1)

    @Test fun atomicAndOrdered() {
        val pass = assertIs<PassResult.Parsed>(parser.parse(two))
        assertEquals(listOf(31, 1), pass.legs.map { it.ordinal })
        assertEquals(PassengerHint.UNKNOWN, pass.passenger)
        for (end in two.indices) assertIs<PassResult.Rejected>(parser.parse(two.copyOf(end)))
        for (bad in listOf(two + 0.toByte(), byteArrayOf(0, -1, -2), "SYNTHETIC_GARBAGE".encodeToByteArray(),
            two.copyOf().apply { this[0]++ }, two.copyOf().apply { this[4]++ }, two.copyOf().apply { this[5] = 0 },
            byteArrayOf(42, 0), byteArrayOf(42, 9))) assertIs<PassResult.Rejected>(parser.parse(bad))
    }

    @Test fun boundsAndSeededMutations() {
        val random = Random(708)
        for (size in 8191..8193) {
            val result = assertIs<PassResult.Rejected>(parser.parse(ByteArray(size)))
            assertEquals(if (size > 8192) PassFailure.LIMIT else PassFailure.UNSUPPORTED, result.reason)
        }
        val maximum = byteArrayOf(42, 8) + ByteArray(16) { 1 }
        assertEquals(8, assertIs<PassResult.Parsed>(parser.parse(maximum)).legs.size)
        val throwing = object : BoardingPassParser() {
            override fun header(input: Cursor): Header = error("SYNTH_SECRET")
            override fun leg(input: Cursor) = error("unreachable")
        }
        assertEquals(PassFailure.INVALID, assertIs<PassResult.Rejected>(throwing.parse(two)).reason)
        repeat(1000) {
            val input = if (it % 2 == 0) random.nextBytes(random.nextInt(8194))
            else two.copyOf().apply { this[random.nextInt(size)] = random.nextInt().toByte() }
            val result = parser.parse(input)
            if (result is PassResult.Parsed) assertTrue(result.legs.size in 1..8)
        }
    }

    @Test fun explicitIndependentYearsAndAllowlist() {
        fun day(n: Int, y: Int) = PassFields(ordinal = n).resolve(y)?.toString()
        assertNull(PassFields(origin = "AAA").resolve(2024))
        assertNull(day(366, 1900))
        assertEquals("2000-12-31", day(366, 2000))
        assertEquals("2023-12-31", day(365, 2023))
        assertEquals("2024-01-01", day(1, 2024))
        assertEquals("2024-02-29", day(60, 2024))
        for (raw in listOf("SYNTH", "AAA\n", "áAA", "aaA", "A-A", "%41", "ＡAA")) {
            assertFailsWith<IllegalArgumentException> { PassFields(origin = raw) }
            assertFailsWith<IllegalArgumentException> { PassFields(flight = raw) }
        }
        assertFalse("AA12" in PassFields(flight = "AA12").toString())
    }
}
