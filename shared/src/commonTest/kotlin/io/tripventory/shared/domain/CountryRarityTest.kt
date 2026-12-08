package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CountryRarityTest {
    @Test
    fun tiersStartAtTheirInclusiveBound() {
        assertEquals(CountryRarity.MYTHIC, CountryRarity.of(0))
        assertEquals(CountryRarity.MYTHIC, CountryRarity.of(9_999))
        assertEquals(CountryRarity.LEGENDARY, CountryRarity.of(10_000))
        assertEquals(CountryRarity.LEGENDARY, CountryRarity.of(49_999))
        assertEquals(CountryRarity.EPIC, CountryRarity.of(50_000))
        assertEquals(CountryRarity.EPIC, CountryRarity.of(249_999))
        assertEquals(CountryRarity.RARE, CountryRarity.of(250_000))
        assertEquals(CountryRarity.UNCOMMON, CountryRarity.of(800_000))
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
        assertEquals(CompactCount.Scaled(1.4, "B"), CompactCount.scale(1_410_000_000))
        assertEquals(CompactCount.Scaled(1.0, "B"), CompactCount.scale(999_960_000))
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

class CountryStatusTest {
    @Test
    fun codesMapToStatusesInDisplayOrder() {
        assertEquals(listOf(CountryStatus.UN_MEMBER), CountryStatus.of(listOf("ISO_3166_1_ENTITY", "SOVEREIGN_STATE", "UN_MEMBER_STATE")))
        assertEquals(listOf(CountryStatus.UN_OBSERVER), CountryStatus.of(listOf("UN_OBSERVER_STATE", "SOVEREIGN_STATE")))
        assertEquals(listOf(CountryStatus.DE_FACTO, CountryStatus.DISPUTED), CountryStatus.of(listOf("DISPUTED_AREA", "DE_FACTO_KOSOVO")))
        assertEquals(listOf(CountryStatus.CROWN_DEPENDENCY, CountryStatus.DEPENDENT), CountryStatus.of(listOf("DEPENDENT_TERRITORY", "CROWN_DEPENDENCY")))
        assertEquals(listOf(CountryStatus.UK_CONSTITUENT), CountryStatus.of(listOf("UK_CONSTITUENT_COUNTRY")))
    }

    @Test
    fun unknownOrMissingCodesGiveNoStatus() {
        assertEquals(emptyList(), CountryStatus.of(emptyList()))
        assertEquals(emptyList(), CountryStatus.of(listOf("ISO_3166_1_ENTITY", "ISO_EXPANDED_BQ")))
    }
}

class TravelSafetyTest {
    @Test
    fun levelsMapToTiersAndUnknownLevelsToNull() {
        assertEquals(TravelSafety.SAFE_HAVEN, TravelSafety.of(1))
        assertEquals(TravelSafety.NO_GO_ZONE, TravelSafety.of(7))
        assertNull(TravelSafety.of(0))
        assertNull(TravelSafety.of(8))
        assertNull(TravelSafety.of(null))
        assertEquals((1..7).toList(), TravelSafety.entries.map { it.level })
    }
}
