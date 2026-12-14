package io.tripventory.shared.domain

import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RarestFindRankingTest {
    private fun find(id: String, kind: RarestFindKind, tier: RarityTier, count: Long? = null, vaulted: Boolean = false) =
        RarestFindDto(id, kind, id, tier, vaulted = vaulted, annualVolume = count)

    @Test
    fun highestTierFirstAndVaultedOnlyBreaksEqualTierTies() {
        val input = listOf(
            find("historic", RarestFindKind.AIRPORT, RarityTier.LEGENDARY, vaulted = true),
            find("country", RarestFindKind.COUNTRY, RarityTier.MYTHIC, 100),
            find("sight", RarestFindKind.SIGHT, RarityTier.LEGENDARY),
            find("rare", RarestFindKind.COUNTRY, RarityTier.RARE)
        )
        assertEquals(listOf("country", "historic", "sight"), RarestFindRanking.top(input).map { it.geoEntityId })
    }

    @Test
    fun tiesUseDomainDiversityAndStableCanonicalIdentity() {
        val input = listOf(
            find("c2", RarestFindKind.COUNTRY, RarityTier.MYTHIC, 900),
            find("c1", RarestFindKind.COUNTRY, RarityTier.MYTHIC, 100),
            find("airport", RarestFindKind.AIRPORT, RarityTier.MYTHIC, 1),
            find("sight", RarestFindKind.SIGHT, RarityTier.MYTHIC, 900),
            find("sight", RarestFindKind.SIGHT, RarityTier.MYTHIC, 900),
            find("other", RarestFindKind.SIGHT, RarityTier.MYTHIC, 1000)
        )
        val expected = listOf("c1", "airport", "sight")
        assertEquals(expected, RarestFindRanking.top(input).map { it.geoEntityId })
        assertEquals(expected, RarestFindRanking.top(input.reversed()).map { it.geoEntityId })
    }

    @Test
    fun noCommonOrRareFindsExceptVaultedAndNoPlaceholder() {
        val input = listOf(find("ordinary", RarestFindKind.AIRPORT, RarityTier.RARE),
            find("historic", RarestFindKind.AIRPORT, RarityTier.RARE, vaulted = true))
        assertEquals(listOf("historic"), RarestFindRanking.top(input).map { it.geoEntityId })
        assertTrue(RarestFindRanking.top(emptyList()).isEmpty())
    }

    @Test
    fun oneDomainCanFillAllThreePositions() {
        val input = (1..5).map { find("a$it", RarestFindKind.AIRPORT, RarityTier.MYTHIC, it.toLong()) }
        assertEquals(listOf("a1", "a2", "a3"), RarestFindRanking.top(input).map { it.geoEntityId })
    }
}
