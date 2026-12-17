package io.tripventory.compose.motion.scenes

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Size
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.MotionSupport
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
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
class MotionSceneBasicTest {
    private val density = Density(1f, 1f)
    private val registry by lazy {
        MotionSceneRegistry.basic(
            MotionSceneEnvironment(
                MotionSceneTestText, TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null,
            )
        )
    }
    private val a = MotionSceneFixtures.fact("a", MotionFactValue.Count(1234))
    private val b = MotionSceneFixtures.fact("b", MotionFactValue.Count(5, 9))
    private val unknown = MotionSceneFixtures.fact("u", MotionFactValue.Unknown)
    private val snapshot = MotionSceneFixtures.snapshot(a, b, unknown)

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun render(scene: MotionScene, frame: Int, format: MotionFormat = MotionFormat.STORY_9_16, motion: CollectorMotion = CollectorMotion.STANDARD): IntArray {
        val script = MotionSceneFixtures.script(listOf(scene, MotionScene.EndCard("pad", 300, headlineKey = "motion.fixture.end")), format)
        val timeline = MotionTimelineCompiler.compile(script)
        val input = MotionFrameInput.of(timeline.activeAt(frame).last(), format, "en", 7, snapshot, motion)
        val w = 108
        val h = format.height / 10
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) { registry.draw(this, input) }
        return IntArray(w * h).also { bitmap.readPixels(it) }
    }

    private val hook = MotionScene.Hook("hook", 60, headlineKey = "motion.fixture.hook")
    private val stat = MotionScene.Stat("stat", 90, headlineKey = "motion.fixture.stat", factRefs = listOf(a.id))
    private val compare = MotionScene.Stat("cmp", 90, headlineKey = "motion.fixture.stat", factRefs = listOf(b.id))
    private val end = MotionScene.EndCard("end", 90, headlineKey = "motion.fixture.end")

    @Test
    fun `only the basic scenes are supported`() {
        assertEquals(setOf(MotionSceneKind.HOOK, MotionSceneKind.STAT, MotionSceneKind.END_CARD), registry.supportedKinds)
        MotionFormat.entries.forEach { fmt ->
            assertEquals(MotionSupport.Supported, registry.support(hook, fmt, CollectorMotion.REDUCED))
        }
        val map = MotionScene.MapSequence("map", 60, factRefs = listOf(a.id))
        assertTrue(registry.support(map, MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(registry.support(MotionScene.Hook("h", 10, headlineKey = "motion.fixture.hook"), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
    }

    @Test
    fun `first middle and last frames are deterministic and differ while seeking`() {
        listOf(MotionFormat.STORY_9_16, MotionFormat.PORTRAIT_4_5).forEach { fmt ->
            listOf(hook, stat, compare, end).forEach { scene ->
                val first = render(scene, 0, fmt)
                val middle = render(scene, scene.frames / 2, fmt)
                val last = render(scene, scene.frames - 1, fmt)
                assertContentEquals(middle, render(scene, scene.frames / 2, fmt))
                assertNotEquals(first.toList(), last.toList(), "${scene.id} $fmt")
                assertNotEquals(middle.toList(), last.toList(), "${scene.id} $fmt")
            }
        }
    }

    @Test
    fun `reveal is complete before the scene ends so the final value is held`() {
        listOf(hook, stat, compare, end).forEach { scene ->
            assertContentEquals(render(scene, scene.frames - 1), render(scene, scene.frames * 3 / 4), scene.id)
        }
    }

    @Test
    fun `reduced motion shows the fully revealed frame from the first frame`() {
        listOf(hook, stat, end).forEach { scene ->
            val reducedFirst = render(scene, 0, motion = CollectorMotion.REDUCED)
            assertContentEquals(render(scene, scene.frames - 1, motion = CollectorMotion.REDUCED), reducedFirst)
            assertContentEquals(render(scene, scene.frames - 1), reducedFirst)
        }
    }

    @Test
    fun `unknown values and unresolved keys never paint a number or a raw key`() {
        val unknownStat = MotionScene.Stat("u", 90, headlineKey = "motion.fixture.stat", factRefs = listOf(unknown.id))
        val zero = MotionSceneFixtures.fact("z", MotionFactValue.Count(0))
        assertEquals("—", MotionNumberFormat.display(unknown, "en", 1000))
        assertNotEquals("—", MotionNumberFormat.display(zero, "en", 1000))
        // Missing headline key still renders without throwing and differs from the resolved-key frame.
        val noKey = render(MotionScene.Hook("h", 60, headlineKey = "motion.fixture.missing"), 59)
        assertNotEquals(render(hook, 59).toList(), noKey.toList())
        assertTrue(render(unknownStat, 89).any { it != 0 })
    }

    @Test
    fun `text stays inside the safe area in both formats`() {
        val long = MotionScene.Hook("h", 60, headlineKey = "motion.fixture.long")
        val longStat = MotionScene.Stat("s", 90, headlineKey = "motion.fixture.long", factRefs = listOf(a.id))
        MotionFormat.entries.forEach { fmt ->
            val w = 108
            val h = fmt.height / 10
            listOf(long, longStat, compare, end).forEach { scene ->
                val palette = MotionSceneStyle.paletteFor(MotionSceneKind.of(scene))
                val bitmap = ImageBitmap(w, h)
                CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
                    drawRect(Brush.verticalGradient(listOf(palette.top, palette.bottom)))
                }
                val background = IntArray(w * h).also { bitmap.readPixels(it) }
                val pixels = render(scene, scene.frames - 1, fmt)
                // Outside the safe area (left 8 %, right 15 %, bottom 22 %) the frame equals the text-free background.
                for (y in 0 until h) {
                    assertEquals(background[y * w], pixels[y * w], "${scene.id} $fmt left row $y")
                    assertEquals(background[y * w + w - 1], pixels[y * w + w - 1], "${scene.id} $fmt right row $y")
                }
                for (y in (h * 0.79f).toInt() until h) for (x in 0 until w) {
                    assertEquals(background[y * w + x], pixels[y * w + x], "${scene.id} $fmt bottom $x,$y")
                }
                assertNotEquals(background.toList(), pixels.toList())
            }
        }
    }
}
