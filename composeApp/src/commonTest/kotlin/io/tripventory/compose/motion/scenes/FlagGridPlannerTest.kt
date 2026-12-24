package io.tripventory.compose.motion.scenes

import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionLimits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlagGridPlannerTest {
    private fun facts(n: Int) = (1..n).map { MotionSceneFixtures.fact("t$it", MotionFactValue.Present, labelKey = "motion.fixture.label") }

    @Test
    fun `grid wraps 1 to 12 with a stable column count`() {
        assertEquals(1, FlagGridPlanner.columns(1))
        assertEquals(2, FlagGridPlanner.columns(2))
        assertEquals(2, FlagGridPlanner.columns(4))
        assertEquals(2, FlagGridPlanner.columns(5))
        assertEquals(2, FlagGridPlanner.columns(6))
        assertEquals(3, FlagGridPlanner.columns(7))
        assertEquals(3, FlagGridPlanner.columns(9))
        assertEquals(4, FlagGridPlanner.columns(10))
        assertEquals(4, FlagGridPlanner.columns(12))
        assertEquals(12, MotionLimits.MAX_FLAG_GRID)
        assertEquals(12, FlagGridPlanner.plan(facts(20), MotionFlagMetaSource.None) { it.labelKey }.size)
    }

    @Test
    fun `missing flag keeps the localized name and redaction drops identifying artwork`() {
        val fact = facts(1).single()
        val none = FlagGridPlanner.plan(listOf(fact), MotionFlagMetaSource.None) { "Poland" }.single()
        assertFalse(none.showFlag)
        assertEquals("Poland", none.name)
        val polish = FlagGridPlanner.plan(listOf(fact), { MotionFlagMeta(mapKey = "POL", flagEmoji = "🇵🇱") }) { "Poland" }.single()
        assertTrue(polish.showFlag)
        assertEquals("POL", polish.customKey)
        assertNull(polish.emoji)
        val emoji = FlagGridPlanner.plan(listOf(fact), { MotionFlagMeta(mapKey = "FRA", flagEmoji = "🇫🇷") }) { "France" }.single()
        assertTrue(emoji.showFlag)
        assertEquals("🇫🇷", emoji.emoji)
        assertNull(emoji.customKey)
        val redacted = FlagGridPlanner.plan(listOf(fact), { MotionFlagMeta(mapKey = "POL", flagEmoji = "🇵🇱", redacted = true) }) { "Poland" }.single()
        assertFalse(redacted.showFlag)
        assertNull(redacted.emoji)
        assertNull(redacted.customKey)
        assertEquals("Poland", redacted.name)
        val custom = FlagGridPlanner.plan(listOf(fact), { MotionFlagMeta(mapKey = "KOSOVO") }) { "Kosovo" }.single()
        assertEquals("KOSOVO", custom.customKey)
        assertTrue(custom.showFlag)
        val ensign = FlagGridPlanner.plan(listOf(fact), { MotionFlagMeta(mapKey = "ASCENSION_ISLAND", flagAssetKey = "SAINT_HELENA") }) { "Ascension" }.single()
        assertEquals("ASCENSION_ISLAND", ensign.customKey)
        val sharedAsset = FlagGridPlanner.plan(listOf(fact), { MotionFlagMeta(mapKey = "SABA", flagAssetKey = "BONAIRE") }) { "Saba" }.single()
        assertEquals("BONAIRE", sharedAsset.customKey)
    }
}
