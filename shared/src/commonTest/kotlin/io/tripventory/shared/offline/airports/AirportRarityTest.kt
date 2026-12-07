package io.tripventory.shared.offline.airports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirportRarityTest {
    @Test
    fun bandsAreInclusiveAtTheirLowerBound() {
        assertEquals(AirportRarity.COMMON, AirportRarityTiers.of(5_000_000L))
        assertEquals(AirportRarity.UNCOMMON, AirportRarityTiers.of(4_999_999L))
        assertEquals(AirportRarity.UNCOMMON, AirportRarityTiers.of(1_000_000L))
        assertEquals(AirportRarity.RARE, AirportRarityTiers.of(999_999L))
        assertEquals(AirportRarity.RARE, AirportRarityTiers.of(200_000L))
        assertEquals(AirportRarity.ELITE, AirportRarityTiers.of(199_999L))
        assertEquals(AirportRarity.ELITE, AirportRarityTiers.of(20_000L))
        assertEquals(AirportRarity.MYTHIC, AirportRarityTiers.of(19_999L))
        assertEquals(AirportRarity.MYTHIC, AirportRarityTiers.of(1L))
    }

    @Test
    fun noFigureMeansNoTierNeverAGuess() {
        assertNull(AirportRarityTiers.of(null as Long?))
        assertNull(AirportRarityTiers.of(0L))
        assertNull(AirportRarityTiers.of(airport("ZZZ")))
    }

    @Test
    fun closedAirportsAreHistoricAndGetNoTier() {
        assertNull(AirportRarityTiers.of(airport("THF", status = "CLOSED", passengers = 3_000)))
    }

    @Test
    fun rarityGrowsAsTrafficFalls() {
        val tiers = listOf(80_000_000L, 3_000_000L, 400_000L, 50_000L, 900L).map { AirportRarityTiers.of(it)!! }
        assertEquals(AirportRarity.entries, tiers)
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
