package io.tripventory.compose.rarity

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class RarityFilterBarTest {
    @Test
    fun allTiersFitInResponsiveRowsWithoutHorizontalScrolling() {
        assertEquals(1, rarityFilterColumns(180f))
        assertEquals(2, rarityFilterColumns(280f))
        assertEquals(3, rarityFilterColumns(350f))
        assertEquals(3, rarityFilterColumns(600f))
        assertEquals(6, rarityFilterColumns(976f))
    }

    @Test
    fun tiersAreShownRarestFirst() {
        assertEquals(RarityTier.MYTHIC, RarityTierOrder.first())
        assertEquals(RarityTier.COMMON, RarityTierOrder.last())
        assertEquals(RarityTier.entries.size, RarityTierOrder.size)
    }

    @Test
    fun togglingAddsThenRemovesOneTierAndKeepsTheRest() {
        val afterFirst = emptySet<RarityTier>().toggled(RarityTier.EPIC)
        assertEquals(setOf(RarityTier.EPIC), afterFirst)

        val afterSecond = afterFirst.toggled(RarityTier.COMMON)
        assertEquals(setOf(RarityTier.EPIC, RarityTier.COMMON), afterSecond)

        val afterThird = afterSecond.toggled(RarityTier.EPIC)
        assertEquals(setOf(RarityTier.COMMON), afterThird)
        assertFalse(RarityTier.EPIC in afterThird)
    }

    @Test
    fun fractionIsCollectedShareWithinBounds() {
        assertEquals(0.5f, RarityTally(collected = 1, total = 2).fraction())
        assertEquals(1f, RarityTally(collected = 3, total = 3).fraction())
        assertEquals(0f, RarityTally(collected = 0, total = 9).fraction())
    }

    @Test
    fun emptyOrOverfullTalliesNeverDivideByZeroOrExceedOne() {
        assertEquals(0f, RarityTally(collected = 0, total = 0).fraction())
        assertEquals(0f, RarityTally(collected = 2, total = -1).fraction())
        assertEquals(1f, RarityTally(collected = 5, total = 4).fraction())
    }

    @Test
    fun everyCollectibleCategoryHasItsOwnEmblem() {
        val emblems = CollectibleCategory.entries.map { CollectibleEmblems.of(it) }
        assertEquals(22, emblems.size)
        assertEquals(emblems.size, emblems.map { it.name }.toSet().size)
        assertNotEquals(CollectibleEmblems.of(CollectibleCategory.CAVE), CollectibleEmblems.of(CollectibleCategory.DESERT))
    }
}
