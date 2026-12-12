package io.tripventory.compose.motion.scenes

import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionScene
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MotionSceneRequirementsTest {
    private val f = MotionSceneFixtures.fact("a", MotionFactValue.Count(3))

    @Test
    fun `number format groups per locale and counts up exactly to the target`() {
        assertEquals("1,234,567", MotionNumberFormat.format(1234567, "en"))
        assertEquals("1.234.567", MotionNumberFormat.format(1234567, "de"))
        assertEquals("1234", MotionNumberFormat.format(1234, "pl"))
        assertEquals("12 345", MotionNumberFormat.format(12345, "pl"))
        assertEquals(0, MotionNumberFormat.countUp(100, 0))
        assertEquals(50, MotionNumberFormat.countUp(100, 500))
        assertEquals(100, MotionNumberFormat.countUp(100, 1000))
    }

    @Test
    fun `unknown is a dash never zero and approximate is marked`() {
        assertEquals("—", MotionNumberFormat.display(MotionSceneFixtures.fact("u", MotionFactValue.Unknown), "en", 1000))
        assertEquals("~10", MotionNumberFormat.display(MotionSceneFixtures.fact("p", MotionFactValue.Count(10), precision = MotionFactPrecision.APPROXIMATE), "en", 1000))
        assertEquals("3\u00A0/\u00A09", MotionNumberFormat.display(MotionSceneFixtures.fact("c", MotionFactValue.Count(3, 9)), "en", 1000))
    }

    @Test
    fun `duration and fact requirements are enforced`() {
        val shortHook = MotionScene.Hook("h", 10, headlineKey = "motion.fixture.hook")
        assertEquals(listOf(MotionSceneIssue.TOO_SHORT), MotionSceneRequirements.issues(shortHook))
        val noFact = MotionScene.Stat("s", 90, headlineKey = "motion.fixture.stat", factRefs = emptyList())
        assertEquals(listOf(MotionSceneIssue.MISSING_FACT), MotionSceneRequirements.issues(noFact))
        val three = MotionScene.Stat("s", 90, headlineKey = "motion.fixture.stat", factRefs = listOf(f.id, "x"))
        assertTrue(MotionSceneIssue.TOO_MANY_FACTS in MotionSceneRequirements.issues(three))
        val map = MotionScene.EndCard("e", 400, headlineKey = "motion.fixture.end")
        assertEquals(listOf(MotionSceneIssue.TOO_LONG), MotionSceneRequirements.issues(map))
        assertEquals(emptyList(), MotionSceneRequirements.issues(MotionScene.Stat("s", 90, headlineKey = "motion.fixture.stat", factRefs = listOf(f.id))))
        assertEquals("below the minimum frame count", MotionSceneRequirements.rejection(shortHook))
    }

    @Test
    fun `empty slots support nothing`() {
        assertEquals(emptySet(), MotionSceneSlots().registry().supportedKinds)
        assertEquals(MotionFrameRegistry.Empty.supportedKinds, MotionSceneSlots().registry().supportedKinds)
    }
}
