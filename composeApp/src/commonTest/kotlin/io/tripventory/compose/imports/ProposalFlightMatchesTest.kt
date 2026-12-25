package io.tripventory.compose.imports

import io.tripventory.shared.api.AirportOptionDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProposalFlightMatchesTest {
    @Test
    fun pickingAFutureDayRequiresBothClocks() {
        val today = "2026-03-10"
        assertFalse(validProposalTimes(false, "2026-03-11", today, "", ""))
        assertTrue(validProposalTimes(false, "2026-03-11", today, "23:00", "01:00"))
        assertFalse(validProposalTimes(true, null, today, "", ""))
        assertTrue(validProposalTimes(false, "2026-03-09", today, "", ""))
        assertFalse(validProposalTimes(false, "2026-03-09", today, "09:00", ""))
    }

    @Test
    fun broaderSearchRequiresAnotherAirportInTheSameCity() {
        val haneda = AirportOptionDto("h", "HND", "Haneda", "tokyo")
        val sydney = AirportOptionDto("s", "SYD", "Sydney", "sydney")
        val narita = AirportOptionDto("n", "NRT", "Narita", "tokyo")
        assertFalse(listOf(haneda).hasOtherAirport("h", country = false))
        assertFalse(listOf(sydney).hasOtherAirport("s", country = false))
        assertFalse(listOf(haneda, sydney).hasOtherAirport("h", country = true))
        assertTrue(listOf(haneda, narita).hasOtherAirport("h", country = true))
        assertTrue(listOf(haneda, narita).hasOtherAirport("h", country = false))
    }

    @Test
    fun choosingOnSameRouteCollapsesListAndAllowsAnotherSearch() = runTest {
        val departure = FlightTimeDto("2025-03-10T09:00", "Europe/Rome", "+01:00", "2025-03-10T08:00:00Z")
        val arrival = FlightTimeDto("2025-03-10T11:00", "Europe/Warsaw", "+01:00", "2025-03-10T10:00:00Z")
        val flight = FlightCandidateDto("TEST", "a", "XX123", null, null, "FCO", "KRK", departure, arrival, null, "TEST")
        val matches = ProposalFlightMatches()
        matches.load { listOf(flight) }
        var chosen: FlightCandidateDto? = null
        matches.pick(requireNotNull(matches.flights).single()) { chosen = it }
        assertEquals(flight, chosen)
        assertNull(matches.flights)
        assertFalse(matches.failed)
        matches.load { listOf(flight) }
        assertEquals(listOf(flight), matches.flights)
    }
}
