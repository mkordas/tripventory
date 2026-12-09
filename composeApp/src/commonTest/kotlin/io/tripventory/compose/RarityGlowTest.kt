package io.tripventory.compose

import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RarityGlowTest {
    private val tiers = RarityTier.entries

    @Test
    fun rarerTiersGlowStrongerFasterAndDeeper() {
        val glows = tiers.map { it.glow() }
        assertTrue(glows.zipWithNext().all { (common, rarer) -> rarer.strength >= common.strength }, "strength must not drop with rarity")
        assertTrue(glows.zipWithNext().all { (common, rarer) -> rarer.breathMillis <= common.breathMillis }, "breath must not slow with rarity")
        assertTrue(glows.zipWithNext().all { (common, rarer) -> rarer.depth >= common.depth }, "depth must not drop with rarity")
    }

    @Test
    fun noTierDrawsLikeCommon() {
        assertEquals(RarityTier.COMMON.glow().strength, (null as RarityTier?).glow().strength)
        assertEquals(RarityTier.COMMON.glow().breathMillis, (null as RarityTier?).glow().breathMillis)
        assertEquals(RarityTier.COMMON.glow().depth, (null as RarityTier?).glow().depth)
    }
}
