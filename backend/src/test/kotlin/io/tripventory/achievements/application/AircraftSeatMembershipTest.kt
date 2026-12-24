package io.tripventory.achievements.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class AircraftSeatMembershipTest {
    private fun flight(code: String?, id: String? = "flight") =
        CompletedFlightFact(UUID(0, 1), UUID(0, 2), code, id)

    @Test
    fun `each boundary is strict and smaller cabins also satisfy wider boundaries`() {
        for (limit in AircraftSeatMembership.LIMITS) {
            val membership = AircraftSeatMembership(mapOf("BELOW" to limit - 1, "EXACT" to limit, "ABOVE" to limit + 1))
            val key = AircraftSeatMembership.setId(limit)
            assertEquals(setOf("flight"), membership.resolve(listOf(flight(" below "))).getValue(key))
            assertTrue(membership.resolve(listOf(flight("EXACT"))).getValue(key).isEmpty())
            assertTrue(membership.resolve(listOf(flight("ABOVE"))).getValue(key).isEmpty())
        }
        val tiny = AircraftSeatMembership(mapOf("TINY" to 4))
        assertTrue(tiny.resolve(listOf(flight("TINY"))).values.all { it == setOf("flight") })
        assertTrue(tiny.resolve(emptyList()).values.all { it.isEmpty() })
    }

    @Test
    fun `unknown missing and conflicting type evidence cannot unlock and duplicate flights count once`() {
        val membership = AircraftSeatMembership(mapOf("TINY" to 4))
        val event = flight("TINY")
        assertTrue(membership.resolve(listOf(flight(null), flight("TINY", null), flight("UNKNOWN", "unknown"))).values.all { it.isEmpty() })
        assertTrue(membership.resolve(listOf(event, flight("UNKNOWN"))).values.all { it.isEmpty() })
        assertEquals(membership.resolve(listOf(event)), membership.resolve(listOf(event, event)))
    }

    @Test
    fun `reference configurations and non-passenger types never unlock awards`() {
        val text = "icao\tseats\tbasis\tsource\n" +
            "EXAMPLE\t4\tREFERENCE_LAYOUT\thttps://example.com\n" +
            "CARGO\t\tNON_PASSENGER\thttps://example.com\n" +
            "UNKNOWN\t\tUNKNOWN\thttps://example.com"
        val bounds = AircraftSeatMembership.parse(text, setOf("EXAMPLE", "CARGO", "UNKNOWN"))
        assertTrue(bounds.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            AircraftSeatMembership.parse(text, setOf("EXAMPLE", "CARGO", "UNKNOWN", "MISSING"))
        }
    }

    @Test
    fun `table rejects unverified or malformed rows`() {
        val header = "icao\tseats\tbasis\tsource\n"
        val valid = "TINY\t4\tMAX_OCCUPANTS\thttps://example.com"
        assertEquals(mapOf("TINY" to 4), AircraftSeatMembership.parse(header + valid, setOf("TINY")))
        for (row in listOf(valid.replace("\t4\t", "\t0\t"), valid.replace("https://", "http://"),
            valid.replace("MAX_OCCUPANTS", "TYPICAL"), valid + "\n" + valid)) {
            assertThrows(IllegalArgumentException::class.java) {
                AircraftSeatMembership.parse(header + row, setOf("TINY"))
            }
        }
    }
}
