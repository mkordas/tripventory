package io.tripventory.shared.offline.airports

import io.tripventory.shared.domain.CountryRarity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirportRarityTest {
    @Test
    fun bandsAreInclusiveAtTheirLowerBound() {
        assertEquals(AirportRarity.COMMON, AirportRarity.of(5_000_000L))
        assertEquals(AirportRarity.UNCOMMON, AirportRarity.of(4_999_999L))
        assertEquals(AirportRarity.UNCOMMON, AirportRarity.of(1_000_000L))
        assertEquals(AirportRarity.RARE, AirportRarity.of(999_999L))
        assertEquals(AirportRarity.RARE, AirportRarity.of(250_000L))
        assertEquals(AirportRarity.EPIC, AirportRarity.of(249_999L))
        assertEquals(AirportRarity.EPIC, AirportRarity.of(50_000L))
        assertEquals(AirportRarity.LEGENDARY, AirportRarity.of(49_999L))
        assertEquals(AirportRarity.LEGENDARY, AirportRarity.of(10_000L))
        assertEquals(AirportRarity.MYTHIC, AirportRarity.of(9_999L))
        assertEquals(AirportRarity.MYTHIC, AirportRarity.of(1L))
    }

    @Test
    fun usesTheSameTierNamesAsCountryRarityInTheSameOrder() {
        assertEquals(CountryRarity.entries.map { it.name }, AirportRarity.entries.map { it.name })
    }

    @Test
    fun noFigureMeansNoTierNeverAGuess() {
        assertNull(AirportRarity.of(null as Long?))
        assertNull(AirportRarity.of(0L))
        assertNull(AirportRarity.of(airport("ZZZ")))
    }

    @Test
    fun closedAirportsAreHistoricAndGetNoTier() {
        assertNull(AirportRarity.of(airport("THF", status = "CLOSED", passengers = 3_000)))
    }

    @Test
    fun boundsAscendFromTheRarestTier() {
        assertEquals(AirportRarity.entries.map { it.minPassengers }.sorted(), AirportRarity.entries.map { it.minPassengers })
        assertEquals(AirportRarity.entries, listOf(900L, 20_000L, 80_000L, 400_000L, 3_000_000L, 80_000_000L).map { AirportRarity.of(it)!! })
    }

    @Test
    fun rarestVisitedListsOnlyVisitedRatedAirportsRarestFirst() {
        val atl = airport("ATL", passengers = 100_000_000)
        val lkl = airport("LKL", passengers = 8_000)
        val gib = airport("GIB", passengers = 500_000)
        val nodata = airport("ZZZ")
        val closed = airport("THF", status = "CLOSED", passengers = 100)
        val notVisited = airport("BRA", passengers = 1_000)
        val all = listOf(atl, lkl, gib, nodata, closed, notVisited)
        val visited = listOf(atl, lkl, gib, nodata, closed).map { it.geoEntityId }.toSet()
        assertEquals(listOf("LKL", "GIB", "ATL"), RarestVisitedAirports.top(all, visited).map { it.iataCode })
        assertEquals(listOf("LKL"), RarestVisitedAirports.top(all, visited, limit = 1).map { it.iataCode })
    }
}
