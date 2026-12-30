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

    @Test
    fun accessibilityBoundaries() {
        fun t(km: Double? = null, m: Int? = null) = PlaceRarity.of(PlaceRarityInputs(nearestHubKm = km, elevationMeters = m)).tier
        assertEquals(RarityTier.COMMON, t(km = 49.9))
        assertEquals(RarityTier.UNCOMMON, t(km = 50.0))
        assertEquals(RarityTier.UNCOMMON, t(km = 149.9))
        assertEquals(RarityTier.RARE, t(km = 150.0))
        assertEquals(RarityTier.RARE, t(km = 399.9))
        assertEquals(RarityTier.EPIC, t(km = 400.0))
        assertEquals(RarityTier.COMMON, t(m = 3_000))
        assertEquals(RarityTier.UNCOMMON, t(m = 3_001))
    }

    @Test
    fun invalidHubDistanceIsUnknown() {
        val r = PlaceRarity.of(PlaceRarityInputs(nearestHubKm = -5.0))
        assertEquals("no visitor figure or accessibility data", r.because)
        assertEquals("no visitor figure or accessibility data", PlaceRarity.of(PlaceRarityInputs(nearestHubKm = Double.NaN)).because)
    }

    @Test
    fun accessibilityReasonsReadAsPlainSentences() {
        val high = PlaceRarity.of(PlaceRarityInputs(elevationMeters = 4478))
        assertEquals("it lies at high altitude (above 3,000 m)", high.because)
        val remote = PlaceRarity.of(PlaceRarityInputs(nearestHubKm = 520.0, elevationMeters = 4478, isRoadlessIsland = true))
        assertEquals(
            "it is about 520 km from the nearest major airport, it lies at high altitude (above 3,000 m) and it is an island with no road access",
            remote.because
        )
    }

    @Test
    fun citedVisitorsAreRoundedForReading() {
        val r = PlaceRarity.of(PlaceRarityInputs(annualVisitors = 1_250_000, visitorsSource = "park service"))
        assertEquals("1.3 million visitors a year (park service)", r.because)
    }
}

class TransboundaryCountryRarityTest {
    @Test
    fun theMostAccessibleCountryDecidesAndAnUnknownSideKeepsItUnknown() {
        assertEquals(RarityTier.COMMON, CountryRarity.mostAccessible(listOf(RarityTier.RARE, RarityTier.COMMON)))
        assertNull(CountryRarity.mostAccessible(listOf(RarityTier.COMMON, null)))
        assertNull(CountryRarity.mostAccessible(emptyList()))
    }
}
