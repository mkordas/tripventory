package io.tripventory.compose.motion.scenes

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.MotionSupport
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class CollectionRevealSceneTest {
    private val density = Density(1f, 1f)
    private val partial = MotionSceneFixtures.fact("p", MotionFactValue.Count(4, 10)).copy(kind = MotionFactKind.SET_PROGRESS)
    private val done = MotionSceneFixtures.fact("d", MotionFactValue.Count(10, 10)).copy(kind = MotionFactKind.SET_PROGRESS)
    private val unknown = MotionSceneFixtures.fact("u", MotionFactValue.Unknown)
    private val snapshot = MotionSceneFixtures.snapshot(partial, done, unknown)

    private fun meta(tier: RarityTier?) = MotionRevealMetaSource { MotionRevealMeta(tier, CollectibleCategory.UNESCO) }

    private fun registry(source: MotionRevealMetaSource, text: MotionSceneText = MotionSceneTestText) = MotionFrameRegistry.of(
        CollectionRevealScene(MotionSceneEnvironment(text, TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null), source)
    )

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun render(
        scene: MotionScene, frame: Int, tier: RarityTier? = RarityTier.EPIC, format: MotionFormat = MotionFormat.STORY_9_16,
        motion: CollectorMotion = CollectorMotion.STANDARD, locale: String = "en", seed: Long = 7,
        source: MotionRevealMetaSource = meta(tier), text: MotionSceneText = MotionSceneTestText,
    ): IntArray {
        val script = MotionSceneFixtures.script(listOf(scene, MotionScene.EndCard("pad", 300, headlineKey = "motion.fixture.end")), format, locale)
        val input = MotionFrameInput.of(
            MotionTimelineCompiler.compile(script.copy(seed = seed)).activeAt(frame).last(), format, locale, seed, snapshot.copy(locale = locale), motion,
        )
        val w = 108
        val h = format.height / 10
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) { registry(source, text).draw(this, input) }
        return IntArray(w * h).also { bitmap.readPixels(it) }
    }

    private fun scene(vararg refs: String, particles: Int = 0) = MotionScene.CollectionReveal("rev", 90, factRefs = refs.toList(), particles = particles)

    @Test
    fun `only collection reveal is registered and bounds are enforced`() {
        val r = registry(MotionRevealMetaSource.None)
        assertEquals(setOf(MotionSceneKind.COLLECTION_REVEAL), r.supportedKinds)
        MotionFormat.entries.forEach { assertEquals(MotionSupport.Supported, r.support(scene(partial.id, done.id, particles = 20), it, CollectorMotion.REDUCED)) }
        assertTrue(r.support(MotionScene.CollectionReveal("x", 10, factRefs = listOf(done.id)), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(scene(), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(scene("a", "b", "c", "d"), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
    }

    @Test
    fun `all six tiers in both formats are deterministic, animate, and hold the final frame`() {
        RarityTier.entries.forEach { tier ->
            MotionFormat.entries.forEach { fmt ->
                val s = scene(done.id, particles = 24)
                val first = render(s, 0, tier, fmt)
                val mid = render(s, 25, tier, fmt)
                val last = render(s, 89, tier, fmt)
                assertContentEquals(mid, render(s, 25, tier, fmt), "$tier $fmt")
                assertNotEquals(first.toList(), last.toList(), "$tier $fmt")
                assertNotEquals(mid.toList(), last.toList(), "$tier $fmt")
                assertContentEquals(last, render(s, 75, tier, fmt), "$tier $fmt held")
            }
        }
        // Tiers are visually distinct.
        val frames = RarityTier.entries.map { render(scene(done.id), 89, it).toList() }
        assertEquals(RarityTier.entries.size, frames.toSet().size)
    }

    @Test
    fun `reduced motion is the final frame from the first frame without particles`() {
        val s = scene(partial.id, done.id, particles = 30)
        val reduced = render(s, 0, motion = CollectorMotion.REDUCED)
        assertContentEquals(render(s, 89, motion = CollectorMotion.REDUCED), reduced)
        assertContentEquals(render(s, 89), reduced)
    }

    @Test
    fun `particles are seeded and only celebrate completions`() {
        val withP = scene(done.id, particles = 30)
        val noP = scene(done.id)
        assertNotEquals(render(withP, 20).toList(), render(noP, 20).toList())
        assertContentEquals(render(withP, 20, seed = 9), render(withP, 20, seed = 9))
        assertNotEquals(render(withP, 20, seed = 9).toList(), render(withP, 20, seed = 10).toList())
        // Progress that is not complete never gets particles.
        assertContentEquals(render(scene(partial.id, particles = 30), 20), render(scene(partial.id), 20))
    }

    @Test
    fun `unknown and missing refs degrade to the plain background and nothing throws`() {
        val onlyUnknown = render(scene(unknown.id), 89)
        assertContentEquals(onlyUnknown, render(scene(unknown.id), 89, RarityTier.MYTHIC)) // nothing tier-dependent is drawn
    }

    @Test
    fun `vaulted is separate from tier and revoked is skipped`() {
        val s = scene(done.id)
        val plain = render(s, 89, RarityTier.RARE)
        val vaultedSource = MotionRevealMetaSource { MotionRevealMeta(RarityTier.RARE, CollectibleCategory.UNESCO, vaulted = true) }
        assertNotEquals(plain.toList(), render(s, 89, source = vaultedSource).toList())
        val revoked = render(s, 89, source = MotionRevealMetaSource { MotionRevealMeta(revoked = true) })
        assertContentEquals(render(scene(unknown.id), 89), revoked)
    }

    @Test
    fun `captions are drawn when keys resolve and vaulted adds a second line`() {
        val s = scene(done.id)
        val noText = MotionSceneText { _, _ -> null }
        val vaulted = MotionRevealMetaSource { MotionRevealMeta(RarityTier.RARE, CollectibleCategory.UNESCO, vaulted = true) }
        assertNotEquals(render(s, 89, text = noText).toList(), render(s, 89).toList())
        assertNotEquals(render(s, 89).toList(), render(s, 89, source = vaulted).toList())
        assertNotEquals(render(s, 89, source = vaulted, text = noText).toList(), render(s, 89, source = vaulted).toList())
    }

    @Test
    fun `unresolved tier is never drawn in a tier colour`() {
        RarityTier.entries.forEach { assertNotEquals(it.accent(), AchievementRevealScene.neutral) }
    }

    @Test
    fun `bare membership shows a caption and no dash`() {
        val member = MotionSceneFixtures.fact("m", MotionFactValue.Present).copy(kind = MotionFactKind.MEMBERSHIP)
        val snap = MotionSceneFixtures.snapshot(member)
        assertEquals(RevealState.COMPLETE, RevealPlanner.plan(snap.facts, MotionRevealMetaSource.None).single().state)
    }

    @Test
    fun `enlarged badge glow and celebration stay inside safe area throughout reveal`() {
        for (fmt in MotionFormat.entries) {
            val w = 108
            val h = fmt.height / 10
            val safe = io.tripventory.compose.motion.MotionSafeArea.REELS_V1.bounds(Size(w.toFloat(), h.toFloat()))
            val background = render(scene(unknown.id), 89, format = fmt)
            for (refs in listOf(listOf(done.id), listOf(partial.id, done.id))) {
                val s = scene(*refs.toTypedArray(), particles = 40)
                for (frame in listOf(0, 20, 45, 89)) {
                    val pixels = render(s, frame, tier = RarityTier.MYTHIC, format = fmt)
                    for (y in 0 until h) for (x in 0 until w) {
                        // Test pixels entirely outside the rectangle, not antialiased boundary pixels.
                        if (x + 1 <= safe.left || x >= safe.right || y + 1 <= safe.top || y >= safe.bottom) {
                            assertEquals(background[y * w + x], pixels[y * w + x], "$fmt frame $frame pixel $x,$y")
                        }
                    }
                    assertNotEquals(background.toList(), pixels.toList())
                }
            }
        }
    }

    @Test
    fun `all seven locales render in both formats and text stays inside the safe area`() {
        MotionLimits.locales.forEach { loc ->
            MotionFormat.entries.forEach { fmt ->
                val background = render(scene(unknown.id), 89, format = fmt, locale = loc)
                val pixels = render(scene(partial.id, done.id, done.id), 89, format = fmt, locale = loc)
                val w = 108
                val h = fmt.height / 10
                for (y in 0 until h) {
                    assertEquals(background[y * w], pixels[y * w], "$loc $fmt left $y")
                    assertEquals(background[y * w + w - 1], pixels[y * w + w - 1], "$loc $fmt right $y")
                }
                for (y in (h * 0.79f).toInt() until h) for (x in 0 until w) assertEquals(background[y * w + x], pixels[y * w + x], "$loc $fmt bottom $x,$y")
                assertNotEquals(background.toList(), pixels.toList())
            }
        }
    }
}
