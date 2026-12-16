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
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.MotionSupport
import io.tripventory.shared.domain.motion.MotionFact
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
class FlagGridSceneTest {
    private val density = Density(1f, 1f)
    private val items: List<MotionFact> = (1..12).map { MotionSceneFixtures.fact("g$it", MotionFactValue.Present, labelKey = "motion.fixture.label") }
    private val snapshot = MotionSceneFixtures.snapshot(*items.toTypedArray())

    private fun meta() = MotionFlagMetaSource { id ->
        val i = items.indexOfFirst { it.id == id }
        when (i) {
            0 -> MotionFlagMeta(mapKey = "KOSOVO")
            1 -> MotionFlagMeta(mapKey = "POL", flagEmoji = "🇵🇱")
            2 -> MotionFlagMeta(redacted = true, mapKey = "BEL", flagEmoji = "🇧🇪")
            else -> MotionFlagMeta(mapKey = "SABA")
        }
    }

    private fun registry(source: MotionFlagMetaSource = meta(), text: MotionSceneText = MotionSceneTestText) = MotionFrameRegistry.of(
        FlagGridScene(MotionSceneEnvironment(text, TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null), source),
    )

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun scene(n: Int, credit: String? = "motion.fixture.credit") =
        MotionScene.FlagGrid("flags", 90, factRefs = items.take(n).map { it.id }, creditKey = credit)

    private fun render(
        scene: MotionScene, frame: Int, format: MotionFormat = MotionFormat.STORY_9_16,
        motion: CollectorMotion = CollectorMotion.STANDARD, locale: String = "en", seed: Long = 7,
        source: MotionFlagMetaSource = meta(), text: MotionSceneText = MotionSceneTestText,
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

    @Test
    fun `only flag grid is registered and 1 to 12 facts are required`() {
        val r = registry()
        assertEquals(setOf(MotionSceneKind.FLAG_GRID), r.supportedKinds)
        MotionFormat.entries.forEach { assertEquals(MotionSupport.Supported, r.support(scene(1), it, CollectorMotion.REDUCED)) }
        assertEquals(MotionSupport.Supported, r.support(scene(12), MotionFormat.PORTRAIT_4_5))
        assertTrue(r.support(MotionScene.FlagGrid("x", 10, factRefs = listOf(items[0].id)), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(MotionScene.FlagGrid("x", 90, factRefs = emptyList()), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(MotionScene.FlagGrid("x", 90, factRefs = (1..13).map { "f$it" }), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(MotionScene.FlagGrid("x", 301, factRefs = listOf(items[0].id)), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
    }

    @Test
    fun `one twelve and missing flags wrap and stay deterministic`() {
        val one = scene(1)
        val twelve = scene(12)
        MotionFormat.entries.forEach { fmt ->
            val first = render(one, 0, fmt)
            val last = render(one, 89, fmt)
            assertContentEquals(render(one, 20, fmt), render(one, 20, fmt))
            assertNotEquals(first.toList(), last.toList())
            assertContentEquals(last, render(one, 70, fmt))
            assertNotEquals(render(twelve, 89, fmt).toList(), last.toList())
            assertNotEquals(render(scene(3), 89, fmt).toList(), render(scene(4), 89, fmt).toList())
        }
        val noArt = render(scene(1), 89, source = MotionFlagMetaSource.None)
        assertNotEquals(render(scene(1), 89).toList(), noArt.toList())
        val redacted = render(scene(1), 89, source = MotionFlagMetaSource { MotionFlagMeta(mapKey = "KOSOVO", redacted = true) })
        assertContentEquals(noArt, redacted)
    }

    @Test
    fun `reduced motion equals the last frame and credits stay in the safe area`() {
        val s = scene(6)
        assertContentEquals(render(s, 0, motion = CollectorMotion.REDUCED), render(s, 89, motion = CollectorMotion.REDUCED))
        assertContentEquals(render(s, 89), render(s, 0, motion = CollectorMotion.REDUCED))
        val credited = render(s, 89)
        val bare = render(scene(6, credit = null), 89)
        assertNotEquals(credited.toList(), bare.toList())
    }

    @Test
    fun `seven locales and long names stay inside the safe area in both formats`() {
        MotionLimits.locales.forEach { loc ->
            MotionFormat.entries.forEach { fmt ->
                val background = render(scene(1, credit = null), 89, fmt, locale = loc, source = MotionFlagMetaSource.None, text = MotionSceneText { _, _ -> null })
                val pixels = render(scene(12), 89, fmt, locale = loc, text = MotionSceneText { key, _ ->
                    if (key == "motion.fixture.label") MotionSceneTestText.resolve("motion.fixture.longname", loc) else MotionSceneTestText.resolve(key, loc)
                })
                val w = 108
                val h = fmt.height / 10
                for (y in 0 until h) {
                    assertEquals(background[y * w], pixels[y * w], "$loc $fmt left $y")
                    assertEquals(background[y * w + w - 1], pixels[y * w + w - 1], "$loc $fmt right $y")
                }
                for (y in (h * 0.79f).toInt() until h) for (x in 0 until w) {
                    assertEquals(background[y * w + x], pixels[y * w + x], "$loc $fmt bottom $x,$y")
                }
                assertNotEquals(background.toList(), pixels.toList())
            }
        }
    }
}
