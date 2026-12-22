package io.tripventory.aviation.infrastructure.opensky

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AirlineIcaoLookupTest {
    private val lookup = AirlineIcaoLookup.fromClasspath()

    @Test
    fun `maps known IATA flight numbers from airlines tsv to ICAO callsigns`() {
        val lot = lookup.candidateCallsigns("LO3004")
        assertTrue("LOT3004" in lot, "Expected LOT3004 in $lot")
        assertTrue("LO3004" in lot, "Expected raw LO3004 fallback in $lot")

        val lufthansa = lookup.candidateCallsigns("LH 0400")
        assertTrue("DLH0400" in lufthansa, "Expected DLH0400 in $lufthansa")
        assertTrue("DLH400" in lufthansa, "Expected leading-zero stripped DLH400 in $lufthansa")

        val finnair = lookup.candidateCallsigns("AY1654")
        assertTrue("FIN1654" in finnair, "Expected FIN1654 in $finnair")
    }

    @Test
    fun `falls back to normalized raw flight number for unknown carriers`() {
        assertEquals(setOf("ZZ999"), lookup.candidateCallsigns(" zz-999 "))
        assertEquals(setOf("LOT3004"), lookup.candidateCallsigns("LOT3004"))
        assertEquals(emptySet(), lookup.candidateCallsigns("   "))
    }

    @Test
    fun `orders active airline ahead of historical reused IATA code`() {
        val tsv = """
            # Comment line
            icao	iata	name	country	active_from	active_to	source
            OLD	XX	Old Carrier	US	1970	1999	synth
            NEW	XX	New Carrier	US	2005		synth
        """.trimIndent()
        val parsed = AirlineIcaoLookup.fromStream(tsv.byteInputStream())
        assertEquals(listOf("NEW012", "NEW12", "OLD012", "OLD12", "XX012"), parsed.candidateCallsigns("XX012").toList())
    }
}
