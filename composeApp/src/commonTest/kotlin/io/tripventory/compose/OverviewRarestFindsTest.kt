package io.tripventory.compose

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.SightCatalogItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OverviewRarestFindsTest {
    private fun country(id: String, visitors: Long?, visited: Boolean = true) =
        CountryItemDto(id, id, mapKey = id, visited = visited, annualVisitors = visitors)

    private fun airport(id: String, tier: String?, vaulted: Boolean = false) =
        AirportSnapshotEntryDto(id, id, name = id, lifecycleStatus = if (vaulted) "CLOSED" else "ACTIVE",
            rarityTier = tier, isVaulted = vaulted, rarityExplanation = if (vaulted) "VAULTED_HISTORIC" else "PASSENGER_BASE")

    private fun sight(id: String, tier: String?, visited: Boolean = true) =
        SightCatalogItemDto(id, id, 1, "CULTURAL", id, visited = visited, rarityTier = tier)

    @Test
    fun onlyCollectedKnownHighRarityEntitiesAreShown() {
        val countries = listOf(country("country", 50_000), country("common", 5_000_000), country("unknown", null), country("unvisited", 100, false))
        val airports = listOf(airport("historic", "MYTHIC", true), airport("unvisited-airport", "MYTHIC"), airport("unknown-airport", null))
        val sights = listOf(sight("landmark", "LEGENDARY"), sight("unvisited-sight", "MYTHIC", false), sight("unknown-sight", null))
        assertEquals(listOf("historic", "landmark", "country"),
            rarestFinds(countries, airports, setOf("historic", "unknown-airport"), sights).map { it.id })
    }

    @Test
    fun deduplicatesOverlappingSetsAndLimitsToThreeWithStableDomainTies() {
        val countries = listOf(country("c2", 900), country("c1", 100))
        val airports = listOf(airport("a1", "MYTHIC"))
        val sights = listOf(sight("s1", "MYTHIC"), sight("s1", "MYTHIC"), sight("s2", "MYTHIC"))
        val expected = listOf("c1", "a1", "s1")
        assertEquals(expected, rarestFinds(countries, airports, setOf("a1"), sights).map { it.id })
        assertEquals(expected, rarestFinds(countries.reversed(), airports, setOf("a1"), sights.reversed()).map { it.id })
    }

    @Test
    fun explicitlyVaultedAirportRetainsHistoricTierBelowEpic() {
        val airports = listOf(airport("historic", "RARE", true), airport("ordinary", "RARE"))
        assertEquals(listOf("historic"), rarestFinds(emptyList(), airports, setOf("historic", "ordinary"), emptyList()).map { it.id })
    }

    @Test
    fun emptyCollectionHasNoPlaceholder() {
        assertTrue(rarestFinds(emptyList(), emptyList(), emptySet(), emptyList()).isEmpty())
    }
}
