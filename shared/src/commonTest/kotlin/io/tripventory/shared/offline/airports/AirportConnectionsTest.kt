package io.tripventory.shared.offline.airports

import kotlin.test.Test
import kotlin.test.assertEquals

class AirportConnectionsTest {
    private fun f(status: String, o: String, d: String, actual: String? = null) = FlightEndpoints(status, o, d, actual)

    @Test fun separatesDirectionsAndRanksByFrequencyThenCode() {
        val flights = listOf(
            f("COMPLETED", "WAW", "LHR"), f("COMPLETED", "LHR", "WAW"), f("COMPLETED", "WAW", "LHR"),
            f("COMPLETED", "WAW", "AMS"), f("COMPLETED", "WAW", "ARN")
        )
        val result = AirportConnections.rank("id", "waw", flights)
        assertEquals(listOf("LHR", "AMS", "ARN"), result.neighbors.map { it.otherIataCode })
        assertEquals(2, result.neighbors[0].outboundCount)
        assertEquals(1, result.neighbors[0].inboundCount)
    }

    @Test fun ignoresPlannedCancelledAndCountsDiversionAtActualDestination() {
        val flights = listOf(
            f("PLANNED", "WAW", "LHR"), f("CANCELLED", "WAW", "LHR"),
            f("DIVERTED", "WAW", "LHR", actual = "MAN"), f("DIVERTED", "WAW", "LHR")
        )
        val result = AirportConnections.rank("id", "WAW", flights)
        assertEquals(listOf("MAN"), result.neighbors.map { it.otherIataCode })
        assertEquals(1, result.unknownEndpointFlights)
    }

    @Test fun capsAtFiveAndReportsRemainingDistinct() {
        val flights = listOf("A", "B", "C", "D", "E", "F", "G").map { f("COMPLETED", "WAW", "A$it") }
        val result = AirportConnections.rank("id", "WAW", flights)
        assertEquals(5, result.neighbors.size)
        assertEquals(2, result.remainingDistinct)
    }
}
