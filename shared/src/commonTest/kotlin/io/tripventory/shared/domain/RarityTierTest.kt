package io.tripventory.shared.domain

import io.tripventory.shared.offline.airports.AirportRarity
import kotlin.test.Test
import kotlin.test.assertEquals

class RarityTierTest {
    @Test
    fun tpWeightsAreFixedPerTier() {
        assertEquals(listOf(10, 25), RarityTier.COMMON.let { listOf(it.entityTp, it.trophyBonusTp) })
        assertEquals(listOf(25, 50), RarityTier.UNCOMMON.let { listOf(it.entityTp, it.trophyBonusTp) })
        assertEquals(listOf(60, 125), RarityTier.RARE.let { listOf(it.entityTp, it.trophyBonusTp) })
        assertEquals(listOf(150, 300), RarityTier.EPIC.let { listOf(it.entityTp, it.trophyBonusTp) })
        assertEquals(listOf(400, 750), RarityTier.LEGENDARY.let { listOf(it.entityTp, it.trophyBonusTp) })
        assertEquals(listOf(1000, 2000), RarityTier.MYTHIC.let { listOf(it.entityTp, it.trophyBonusTp) })
    }

    @Test
    fun tiersAreListedFromMostCommonAndWeightsRiseWithRarity() {
        assertEquals(RarityTier.entries.sortedBy { it.entityTp }, RarityTier.entries)
        assertEquals(RarityTier.entries.sortedBy { it.trophyBonusTp }, RarityTier.entries)
    }

    @Test
    fun countryTiersMapOneToOneOntoTheSharedScale() {
        assertEquals(CountryRarity.entries.map { it.name }, CountryRarity.entries.map { it.tier.name })
        assertEquals(RarityTier.MYTHIC, CountryRarity.of(0)?.tier)
        assertEquals(RarityTier.COMMON, CountryRarity.of(90_000_000)?.tier)
        assertEquals(null, CountryRarity.of(null)?.tier)
    }

    @Test
    fun airportTiersMapOneToOneOntoTheSharedScale() {
        assertEquals(AirportRarity.entries.map { it.name }, AirportRarity.entries.map { it.tier.name })
        assertEquals(RarityTier.RARE, AirportRarity.of(250_000)?.tier)
        assertEquals(null, AirportRarity.of(null)?.tier)
    }
}
