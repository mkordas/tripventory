package io.tripventory.compose.rarity

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class RarityFilterBarTest {
    @Test
    fun tiersAreShownRarestFirst() {
        assertEquals(RarityTier.MYTHIC, RarityTierOrder.first())
        assertEquals(RarityTier.COMMON, RarityTierOrder.last())
        assertEquals(RarityTier.entries.size, RarityTierOrder.size)
    }

    @Test
    fun collectedFractionIsClampedAndEmptyTiersReadAsZero() {
        assertEquals(0f, collectedFraction(collected = 0, total = 0))
        assertEquals(0f, collectedFraction(collected = 3, total = -1))
        assertEquals(0.5f, collectedFraction(collected = 2, total = 4))
        assertEquals(1f, collectedFraction(collected = 9, total = 4))
        assertEquals(0f, collectedFraction(collected = -2, total = 4))
    }

    @Test
    fun togglingSwitchesOneTierAndKeepsTheRest() {
        val none = emptySet<RarityTier>()
        val one = none.toggled(RarityTier.EPIC)
        assertEquals(setOf(RarityTier.EPIC), one)
        val two = one.toggled(RarityTier.COMMON)
        assertEquals(setOf(RarityTier.EPIC, RarityTier.COMMON), two)
        assertEquals(setOf(RarityTier.COMMON), two.toggled(RarityTier.EPIC))
        assertEquals(none, one.toggled(RarityTier.EPIC))
    }

    @Test
    fun everyCollectibleCategoryHasItsOwnEmblem() {
        val emblems = CollectibleCategory.entries.map { CollectibleEmblems.of(it) }
        assertEquals(11, emblems.size)
        assertEquals(emblems.size, emblems.map { it.name }.toSet().size)
        assertNotEquals(CollectibleEmblems.of(CollectibleCategory.CAVE), CollectibleEmblems.of(CollectibleCategory.DESERT))
    }
}
