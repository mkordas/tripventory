package io.tripventory.compose.motion.scenes

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RevealPlannerTest {
    private fun set(key: String, n: Long, of: Long, precision: MotionFactPrecision = MotionFactPrecision.EXACT, scope: MotionFactScope = MotionFactScope(MotionFactScopeKind.LIFETIME)) =
        MotionSceneFixtures.fact(key, MotionFactValue.Count(n, of), precision = precision).copy(kind = MotionFactKind.SET_PROGRESS, scope = scope)

    private fun plan(vararg f: io.tripventory.shared.domain.motion.MotionFact, metas: Map<String, MotionRevealMeta> = emptyMap()) =
        RevealPlanner.plan(f.toList()) { metas[it] }

    @Test
    fun `partial set is progress and complete exact set is completion`() {
        val a = set("a", 3, 10)
        val b = set("b", 10, 10)
        val items = plan(a, b)
        assertEquals(listOf(RevealState.PROGRESS, RevealState.COMPLETE), items.map { it.state })
        assertEquals(0.3f, items[0].fraction)
        assertEquals(1f, items[1].fraction)
        assertTrue(!items[0].celebrates && items[1].celebrates)
    }

    @Test
    fun `approximate full set is not a confirmed completion`() {
        val s = set("a", 10, 10, MotionFactPrecision.APPROXIMATE)
        val item = plan(s).single()
        assertEquals(RevealState.PROGRESS, item.state)
        assertTrue(!item.celebrates)
    }

    @Test
    fun `earned in period needs evidence and a year scope`() {
        val year = set("y", 5, 5, scope = MotionFactScope(MotionFactScopeKind.YEAR, 2026))
        val life = set("l", 5, 5)
        val ev = MotionRevealMeta(earnedEvidence = true)
        assertEquals(RevealState.EARNED, plan(year, metas = mapOf(year.id to ev)).single().state)
        assertEquals(RevealState.COMPLETE, plan(year).single().state)
        assertEquals(RevealState.COMPLETE, plan(life, metas = mapOf(life.id to ev)).single().state)
    }

    @Test
    fun `unknown and revoked items are skipped and missing meta is neutral`() {
        val unknown = MotionSceneFixtures.fact("u", MotionFactValue.Unknown)
        val revoked = set("r", 10, 10)
        val plain = set("p", 1, 4)
        val items = plan(unknown, revoked, plain, metas = mapOf(revoked.id to MotionRevealMeta(revoked = true)))
        assertEquals(listOf(plain.id), items.map { it.fact.id })
        assertNull(items.single().tier)
    }

    @Test
    fun `vaulted is independent of tier`() {
        val v = set("v", 10, 10)
        val item = plan(v, metas = mapOf(v.id to MotionRevealMeta(tier = RarityTier.RARE, vaulted = true, category = CollectibleCategory.UNESCO))).single()
        assertEquals(RarityTier.RARE, item.tier)
        assertTrue(item.vaulted)
    }

    @Test
    fun `only set progress facts get a ring and inconsistent figures are skipped`() {
        val record = MotionSceneFixtures.fact("r", MotionFactValue.Measure(12345, "km"))
        val stat = MotionSceneFixtures.fact("s", MotionFactValue.Count(5, 5)).copy(kind = MotionFactKind.COUNT)
        val over = set("o", 11, 10)
        val items = plan(record, stat, over)
        assertEquals(listOf(RevealState.RECORD, RevealState.RECORD), items.map { it.state })
        assertTrue(items.none { it.celebrates })
    }
}
