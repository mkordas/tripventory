package io.tripventory.compose.motion

import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.shared.domain.motion.MotionCamera
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactIds
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import io.tripventory.shared.domain.motion.StoryContext
import io.tripventory.shared.domain.motion.StoryContextKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** Records what it was asked to draw; touches no canvas, clock, random or network. */
private class FakeContribution(
    override val kind: MotionSceneKind,
    override val capabilities: Set<MotionCapability>,
    private val rejection: String? = null,
) : MotionSceneContribution {
    val calls = mutableListOf<Triple<Int, Int, Int>>()
    override fun reject(scene: MotionScene) = rejection
    override fun draw(scope: DrawScope, input: MotionFrameInput) {
        calls += Triple(input.sceneIndex, input.localFrame, input.progressPermille)
    }
}

class MotionFrameContractTest {
    private val factId = MotionFactIds.derive("t", "be")
    private val snapshot = MotionFactSnapshot(
        purpose = MotionPurpose.EDITORIAL_PUBLIC, locale = "en", privacy = MotionPrivacyPolicy(),
        facts = listOf(
            MotionFact(
                factId, MotionFactKind.COUNT, MotionFactScope(MotionFactScopeKind.LIFETIME), MotionFactPrecision.EXACT,
                MotionFactValue.Count(3), "motion.method.catalogue", MotionFactProvenance(MotionFactSource.SYNTHETIC, "synthetic-1"),
            )
        ),
    )
    private val hook = MotionScene.Hook("hook", 60, headlineKey = "motion.a.b")
    private val stat = MotionScene.Stat("stat", 60, headlineKey = "motion.a.c", factRefs = listOf(factId))
    private val world = MotionScene.MapSequence("map", 60, factRefs = listOf(factId), camera = MotionCamera.WORLD)
    private val script = MotionScript(
        1, MotionPurpose.EDITORIAL_PUBLIC, MotionFormat.STORY_9_16, "en", seed = 9,
        context = StoryContext(StoryContextKind.EDITORIAL_TOPIC, ref = "t"),
        privacy = MotionPrivacyPolicy(), scenes = listOf(hook, stat, world),
    )
    private val timeline = MotionTimelineCompiler.compile(script)
    private val all = setOf(MotionCapability.FORMAT_STORY_9_16, MotionCapability.REDUCED_MOTION)

    private fun input(frame: Int, motion: CollectorMotion = CollectorMotion.STANDARD) =
        MotionFrameInput.of(timeline.activeAt(frame).last(), script.format, script.locale, script.seed, snapshot, motion)

    @Test
    fun `seeking in any order gives identical frame input and draw calls`() {
        val hookFake = FakeContribution(MotionSceneKind.HOOK, all)
        val registry = MotionFrameRegistry.of(hookFake)
        val order = listOf(50, 0, 30, 30, 0, 50)
        order.forEach { registry.draw(NoScope, input(it)) }
        assertEquals(hookFake.calls[0], hookFake.calls[5])
        assertEquals(hookFake.calls[1], hookFake.calls[4])
        assertEquals(hookFake.calls[2], hookFake.calls[3])
        // Fixed expectations: hook is scene 0, 60 frames, ease-in-out cubic over frames 0..59.
        assertEquals(0, input(0).progressPermille)
        assertEquals(1000, input(59).progressPermille)
        assertEquals(1000, input(59).opacityPermille)
        assertEquals(input(30).progressPermille, hookFake.calls[2].third)
    }

    @Test
    fun `frame input carries only referenced facts and reports missing ones`() {
        assertTrue(input(10).facts.isEmpty())
        val withFact = input(70)
        assertEquals(listOf(factId), withFact.facts.map { it.id })
        val other = MotionFrameInput.of(timeline.activeAt(70).last(), script.format, "en", 9, snapshot.copy(facts = emptyList()))
        assertEquals(listOf(factId), other.missingFactRefs)
    }

    @Test
    fun `reduced motion input is fully revealed`() {
        assertEquals(1000, input(1, CollectorMotion.REDUCED).progressPermille)
    }

    @Test
    fun `frame input is bounded`() {
        val active = timeline.activeAt(10).last()
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(active, script.format, "xx", 9, snapshot) }
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(active, script.format, "en", -1, snapshot) }
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(active.copy(localFrame = 60), script.format, "en", 9, snapshot) }
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(active.copy(progressPermille = 1001), script.format, "en", 9, snapshot) }
        val tooMany = MotionScene.Stat("s", 60, headlineKey = "motion.a.b", factRefs = List(101) { "f$it" })
        val a = active.copy(timelineScene = active.timelineScene.copy(scene = tooMany))
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(a, script.format, "en", 9, snapshot) }
    }

    @Test
    fun `unimplemented scenes are never claimed supported`() {
        val registry = MotionFrameRegistry.of(FakeContribution(MotionSceneKind.HOOK, all))
        assertEquals(setOf(MotionSceneKind.HOOK), registry.supportedKinds)
        assertEquals(MotionSupport.Supported, registry.support(hook, script.format))
        val stats = registry.support(stat, script.format)
        assertEquals(MotionUnsupportedReason.NO_CONTRIBUTION, assertIs<MotionSupport.Unsupported>(stats).reason)
        assertEquals("stat", registry.firstUnsupported(script.scenes, script.format, CollectorMotion.STANDARD, snapshot)?.first)
        assertEquals(MotionUnsupportedReason.NO_CONTRIBUTION, assertIs<MotionSupport.Unsupported>(MotionFrameRegistry.Empty.support(hook, script.format)).reason)
        assertFailsWith<IllegalStateException> { registry.draw(NoScope, input(70)) }
    }

    @Test
    fun `preflight reports missing facts before any draw`() {
        val registry = MotionFrameRegistry.of(
            FakeContribution(MotionSceneKind.HOOK, all), FakeContribution(MotionSceneKind.STAT, all),
        )
        assertEquals(null, registry.firstUnsupported(listOf(hook, stat), script.format, CollectorMotion.STANDARD, snapshot))
        val (id, why) = registry.firstUnsupported(listOf(hook, stat), script.format, CollectorMotion.STANDARD, snapshot.copy(facts = emptyList()))!!
        assertEquals("stat", id)
        assertEquals(MotionUnsupportedReason.MISSING_FACTS, why.reason)
    }

    @Test
    fun `locale must match snapshot and duplicate facts are rejected`() {
        val active = timeline.activeAt(70).last()
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(active, script.format, "pl", 9, snapshot) }
        val dup = snapshot.copy(facts = snapshot.facts + snapshot.facts)
        assertFailsWith<IllegalArgumentException> { MotionFrameInput.of(active, script.format, "en", 9, dup) }
    }

    @Test
    fun `duplicate refs collapse and scene seeds differ per scene`() {
        val twice = MotionScene.Stat("s", 60, headlineKey = "motion.a.b", factRefs = listOf(factId, factId))
        val a = timeline.activeAt(70).last().let { it.copy(timelineScene = it.timelineScene.copy(scene = twice)) }
        assertEquals(1, MotionFrameInput.of(a, script.format, "en", 9, snapshot).facts.size)
        val seeds = (0 until 20).map { MotionFrameInput.mixSeed(9, it) }
        assertEquals(20, seeds.toSet().size)
        assertTrue(seeds.all { it in 0..io.tripventory.shared.domain.motion.MotionLimits.MAX_SEED })
    }

    @Test
    fun `portrait format needs its own capability`() {
        val only45 = MotionFrameRegistry.of(FakeContribution(MotionSceneKind.HOOK, setOf(MotionCapability.FORMAT_PORTRAIT_4_5)))
        assertEquals(MotionSupport.Supported, only45.support(hook, MotionFormat.PORTRAIT_4_5))
        assertIs<MotionSupport.Unsupported>(only45.support(hook, MotionFormat.STORY_9_16))
    }

    @Test
    fun `capabilities gate format reduced motion and camera`() {
        val noReduced = MotionFrameRegistry.of(FakeContribution(MotionSceneKind.HOOK, setOf(MotionCapability.FORMAT_STORY_9_16)))
        assertEquals(MotionUnsupportedReason.MISSING_CAPABILITY, assertIs<MotionSupport.Unsupported>(noReduced.support(hook, script.format, CollectorMotion.REDUCED)).reason)
        assertEquals(MotionUnsupportedReason.MISSING_CAPABILITY, assertIs<MotionSupport.Unsupported>(noReduced.support(hook, MotionFormat.PORTRAIT_4_5)).reason)
        val map = MotionFrameRegistry.of(FakeContribution(MotionSceneKind.MAP_SEQUENCE, all))
        assertEquals(MotionUnsupportedReason.MISSING_CAPABILITY, assertIs<MotionSupport.Unsupported>(map.support(world, script.format)).reason)
    }

    @Test
    fun `contribution can reject a scene and registry refuses unresolved facts`() {
        val rejecting = MotionFrameRegistry.of(FakeContribution(MotionSceneKind.HOOK, all, rejection = "too long"))
        assertEquals(MotionUnsupportedReason.REJECTED_BY_CONTRIBUTION, assertIs<MotionSupport.Unsupported>(rejecting.support(hook, script.format)).reason)
        val statFake = FakeContribution(MotionSceneKind.STAT, all)
        val missing = MotionFrameInput.of(timeline.activeAt(70).last(), script.format, "en", 9, snapshot.copy(facts = emptyList()))
        assertFailsWith<IllegalStateException> { MotionFrameRegistry.of(statFake).draw(NoScope, missing) }
        assertTrue(statFake.calls.isEmpty())
    }

    @Test
    fun `registries are isolated and reject duplicate kinds`() {
        val a = FakeContribution(MotionSceneKind.HOOK, all)
        val first = MotionFrameRegistry.of(a)
        val second = MotionFrameRegistry.of(FakeContribution(MotionSceneKind.STAT, all))
        assertTrue(MotionSceneKind.HOOK !in second.supportedKinds)
        assertTrue(MotionSceneKind.STAT !in first.supportedKinds)
        assertFailsWith<IllegalArgumentException> { MotionFrameRegistry.of(a, FakeContribution(MotionSceneKind.HOOK, all)) }
        assertTrue(MotionFrameRegistry.Empty.supportedKinds.isEmpty())
    }

    @Test
    fun `every scene subtype maps to a distinct kind`() {
        val scenes = listOf(
            hook, stat, world, MotionScene.CollectionReveal("c", 60, factRefs = emptyList()),
            MotionScene.RankedList("r", 60, headlineKey = "motion.a.b", factRefs = emptyList()),
            MotionScene.FlagGrid("g", 60, factRefs = emptyList()),
            MotionScene.Comparison("p", 60, methodKey = "motion.a.b", factRefs = emptyList()),
            MotionScene.EndCard("e", 60, headlineKey = "motion.a.b"),
        )
        assertEquals(MotionSceneKind.entries.toSet(), scenes.map { MotionSceneKind.of(it) }.toSet())
    }
}

/** The fakes never draw, so a scope is only a placeholder for the contract under test. */
private val NoScope: DrawScope = CanvasDrawScope()
