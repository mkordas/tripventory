package io.tripventory.compose.rarity

import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RarityFilterBarTest {
    @Test
    fun togglingAddsThenRemovesOneTierAndKeepsTheRest() {
        val afterFirst = emptySet<RarityTier>().toggled(RarityTier.RARE)
        assertEquals(setOf(RarityTier.RARE), afterFirst)

        val afterSecond = afterFirst.toggled(RarityTier.MYTHIC)
        assertEquals(setOf(RarityTier.RARE, RarityTier.MYTHIC), afterSecond)

        val afterThird = afterSecond.toggled(RarityTier.RARE)
        assertEquals(setOf(RarityTier.MYTHIC), afterThird)
        assertFalse(RarityTier.RARE in afterThird)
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
    fun everyCollectibleEmblemBuildsANamedVector() {
        assertEquals(11, CollectibleEmblem.entries.size)
        val names = CollectibleEmblem.entries.map { it.vector.name }
        assertEquals(names.size, names.toSet().size, "emblem names must be distinct")
        assertTrue(CollectibleEmblem.entries.all { it.vector.defaultWidth.value == 24f })
    }
}
