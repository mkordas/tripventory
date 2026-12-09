package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AircraftRarityTest {
    @Test
    fun bandsAreInclusiveAtTheirLowerBound() {
        val expected = listOf(
            1 to AircraftRarity.MYTHIC, 9 to AircraftRarity.MYTHIC,
            10 to AircraftRarity.LEGENDARY, 49 to AircraftRarity.LEGENDARY,
            50 to AircraftRarity.EPIC, 149 to AircraftRarity.EPIC,
            150 to AircraftRarity.RARE, 499 to AircraftRarity.RARE,
            500 to AircraftRarity.UNCOMMON, 1_999 to AircraftRarity.UNCOMMON,
            2_000 to AircraftRarity.COMMON, 16_000 to AircraftRarity.COMMON
        )
        expected.forEach { (produced, tier) -> assertEquals(tier, AircraftRarity.of(produced), "produced=$produced") }
    }

    @Test
    fun unknownOrInvalidProductionHasNoTier() {
        assertNull(AircraftRarity.of(null))
        assertNull(AircraftRarity.of(-1))
        assertNull(AircraftRarity.of(0))
    }

    @Test
    fun retiredClassicsUnderTheThresholdAreMythic() {
        assertEquals(AircraftRarity.MYTHIC, AircraftRarity.of(20, retiredClassic = true)) // Concorde
        assertEquals(AircraftRarity.MYTHIC, AircraftRarity.of(49, retiredClassic = true))
        assertEquals(AircraftRarity.EPIC, AircraftRarity.of(50, retiredClassic = true))
        assertEquals(AircraftRarity.LEGENDARY, AircraftRarity.of(20, retiredClassic = false))
    }

    @Test
    fun classicFlagNeverLowersARarerTierOrRaisesACommonOne() {
        assertEquals(AircraftRarity.MYTHIC, AircraftRarity.of(1, retiredClassic = true))
        assertEquals(AircraftRarity.COMMON, AircraftRarity.of(16_000, retiredClassic = true))
    }

    @Test
    fun mapsOneToOneOntoTheSharedScale() {
        assertEquals(AircraftRarity.entries.map { it.name }, AircraftRarity.entries.map { it.tier.name })
        assertEquals(RarityTier.entries.size, AircraftRarity.entries.size)
    }
}
