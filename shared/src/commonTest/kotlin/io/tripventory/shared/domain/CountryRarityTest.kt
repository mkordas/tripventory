package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CountryRarityTest {
    @Test
    fun tiersStartAtTheirInclusiveBound() {
        assertEquals(CountryRarity.LEGENDARY, CountryRarity.of(0))
        assertEquals(CountryRarity.LEGENDARY, CountryRarity.of(24_999))
        assertEquals(CountryRarity.EPIC, CountryRarity.of(25_000))
        assertEquals(CountryRarity.RARE, CountryRarity.of(100_000))
        assertEquals(CountryRarity.UNCOMMON, CountryRarity.of(500_000))
        assertEquals(CountryRarity.COMMON, CountryRarity.of(3_000_000))
        assertEquals(CountryRarity.COMMON, CountryRarity.of(90_000_000))
    }

    @Test
    fun unknownOrInvalidFiguresHaveNoTier() {
        assertNull(CountryRarity.of(null))
        assertNull(CountryRarity.of(-1))
    }

    @Test
    fun tiersAreListedRarestFirst() {
        assertEquals(CountryRarity.entries.sortedBy { it.minVisitors }, CountryRarity.entries)
    }

    @Test
    fun sortingGoesRarestToMostCommonUnknownLastThenByName() {
        data class C(val name: String, val visitors: Long?)
        val sorted = CountryRarity.rarestFirst(
            listOf(C("France", 90_000_000), C("Nauru", 300), C("Atlantis", null), C("Tuvalu", 3_000), C("Andorra", 3_000)),
            { it.visitors }, { it.name }
        )
        assertEquals(listOf("Nauru", "Andorra", "Tuvalu", "France", "Atlantis"), sorted.map { it.name })
    }
}

class CompactCountTest {
    @Test
    fun smallCountsStayWhole() {
        assertEquals(CompactCount.Scaled(0.0, ""), CompactCount.scale(0))
        assertEquals(CompactCount.Scaled(999.0, ""), CompactCount.scale(999))
        assertEquals(CompactCount.Scaled(0.0, ""), CompactCount.scale(-5))
    }

    @Test
    fun thousandsAndMillionsGetOneDecimal() {
        assertEquals(CompactCount.Scaled(2.7, "k"), CompactCount.scale(2_700))
        assertEquals(CompactCount.Scaled(170.0, "k"), CompactCount.scale(170_000))
        assertEquals(CompactCount.Scaled(1.2, "M"), CompactCount.scale(1_240_000))
        assertEquals(CompactCount.Scaled(90.0, "M"), CompactCount.scale(90_000_000))
    }

    @Test
    fun roundingNeverProducesAThousandThousands() {
        assertEquals(CompactCount.Scaled(1.0, "M"), CompactCount.scale(999_960))
    }
}
