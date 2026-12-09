package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaceRarityTest {
    @Test
    fun citedVisitorsDecideTheTier() {
        fun tier(v: Long) = PlaceRarity.of(PlaceRarityInputs(annualVisitors = v, visitorsSource = "Park authority 2024")).tier
        assertEquals(RarityTier.MYTHIC, tier(4_999))
        assertEquals(RarityTier.LEGENDARY, tier(5_000))
        assertEquals(RarityTier.EPIC, tier(25_000))
        assertEquals(RarityTier.RARE, tier(100_000))
        assertEquals(RarityTier.UNCOMMON, tier(500_000))
        assertEquals(RarityTier.COMMON, tier(2_000_000))
    }

    @Test
    fun visitorsWithoutSourceAreIgnored() {
        val result = PlaceRarity.of(PlaceRarityInputs(annualVisitors = 10, visitorsSource = "  "))
        assertEquals(PlaceRarityBasis.ACCESSIBILITY, result.basis)
        assertEquals(RarityTier.COMMON, result.tier)
    }

    @Test
    fun accessibilityCombinesCountryHubAndExtremity() {
        val result = PlaceRarity.of(
            PlaceRarityInputs(countryRarity = RarityTier.RARE, nearestHubKm = 500.0, elevationMeters = 3_500, isRoadlessIsland = true)
        )
        assertEquals(PlaceRarityBasis.ACCESSIBILITY, result.basis)
        assertEquals(RarityTier.LEGENDARY, result.tier) // 1 + 3 + 2 = 6, capped
    }

    @Test
    fun derivedTierNeverReachesMythic() {
        val r = PlaceRarity.of(PlaceRarityInputs(countryRarity = RarityTier.MYTHIC, nearestHubKm = 900.0, isRoadlessIsland = true))
        assertEquals(RarityTier.LEGENDARY, r.tier)
    }

    @Test
    fun unknownsStayCommonAndSayWhy() {
        val r = PlaceRarity.of(PlaceRarityInputs())
        assertEquals(RarityTier.COMMON, r.tier)
        assertEquals("no visitor figure or accessibility data", r.because)
    }

    @Test
    fun cityRarityOnlyForCapitalsAndTop250() {
        val inputs = PlaceRarityInputs(annualVisitors = 1_000_000, visitorsSource = "City tourism board")
        assertNull(CityRarity.of(false, false, inputs))
        assertEquals(RarityTier.UNCOMMON, CityRarity.of(true, false, inputs)?.tier)
        assertEquals(RarityTier.UNCOMMON, CityRarity.of(false, true, inputs)?.tier)
    }
}
