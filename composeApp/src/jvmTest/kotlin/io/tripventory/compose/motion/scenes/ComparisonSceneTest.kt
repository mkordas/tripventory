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
class ComparisonSceneTest {
    private val density = Density(1f, 1f)
    private val left = MotionSceneFixtures.fact("l", MotionFactValue.Measure(80, "km"), labelKey = "motion.fixture.left")
    private val right = MotionSceneFixtures.fact("r", MotionFactValue.Measure(80, "km"), labelKey = "motion.fixture.right")
    private val miles = MotionSceneFixtures.fact("m", MotionFactValue.Measure(80, "mi"), labelKey = "motion.fixture.right")
    private val unknown = MotionSceneFixtures.fact("u", MotionFactValue.Unknown, labelKey = "motion.fixture.right")
    private val snapshot = MotionSceneFixtures.snapshot(left, right, miles, unknown)

    private fun registry(text: MotionSceneText = MotionSceneTestText) = MotionFrameRegistry.of(
        ComparisonScene(MotionSceneEnvironment(text, TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null)),
    )

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun scene(
        a: MotionFact = left, b: MotionFact = right, method: String = ComparisonPlanner.EQUALITY_METHOD,
        leftStart: Int = 0, leftDuration: Int = 0, rightStart: Int = 0, rightDuration: Int = 0, frames: Int = 90,
    ) = MotionScene.Comparison(
        "cmp", frames, headlineKey = "motion.fixture.stat", methodKey = method, factRefs = listOf(a.id, b.id),
        leftStart = leftStart, leftDuration = leftDuration, rightStart = rightStart, rightDuration = rightDuration,
    )

    private fun render(
        scene: MotionScene, frame: Int, format: MotionFormat = MotionFormat.STORY_9_16,
        motion: CollectorMotion = CollectorMotion.STANDARD, locale: String = "en", seed: Long = 7,
        text: MotionSceneText = MotionSceneTestText,
    ): IntArray {
        val script = MotionSceneFixtures.script(listOf(scene, MotionScene.EndCard("pad", 300, headlineKey = "motion.fixture.end")), format, locale)
        val input = MotionFrameInput.of(
            MotionTimelineCompiler.compile(script.copy(seed = seed)).activeAt(frame).last(), format, locale, seed, snapshot.copy(locale = locale), motion,
        )
        val w = 108
        val h = format.height / 10
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) { registry(text).draw(this, input) }
        return IntArray(w * h).also { bitmap.readPixels(it) }
    }

    @Test
    fun `only comparison is registered and two facts are required`() {
        val r = registry()
        assertEquals(setOf(MotionSceneKind.COMPARISON), r.supportedKinds)
        MotionFormat.entries.forEach { assertEquals(MotionSupport.Supported, r.support(scene(), it, CollectorMotion.REDUCED)) }
        assertTrue(r.support(MotionScene.Comparison("x", 10, methodKey = ComparisonPlanner.EQUALITY_METHOD, factRefs = listOf(left.id, right.id)), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(MotionScene.Comparison("x", 90, methodKey = ComparisonPlanner.EQUALITY_METHOD, factRefs = listOf(left.id)), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(scene(leftStart = Int.MAX_VALUE), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(scene(leftDuration = Int.MAX_VALUE), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
        assertTrue(r.support(scene(frames = 301), MotionFormat.STORY_9_16) is MotionSupport.Unsupported)
    }

    @Test
    fun `simultaneous staggered and unequal routes are independent and seek is exact`() {
        val together = scene()
        val staggered = scene(rightStart = 20, rightDuration = 30)
        val unequal = scene(leftDuration = 20, rightStart = 10, rightDuration = 50)
        val first = render(together, 0)
        val mid = render(together, 20)
        val last = render(together, 89)
        assertContentEquals(mid, render(together, 20))
        assertNotEquals(first.toList(), last.toList())
        assertContentEquals(last, render(together, 70))
        assertNotEquals(render(staggered, 10).toList(), render(together, 10).toList())
        assertNotEquals(render(unequal, 25).toList(), render(staggered, 25).toList())
        assertContentEquals(render(staggered, 89), render(together, 89))
        val seek = listOf(0, 3, 17, 44, 61, 89)
        seek.forEach { f -> assertContentEquals(render(unequal, f), render(unequal, f), "seek $f") }
    }

    @Test
    fun `reduced motion is the finished frame on both formats`() {
        MotionFormat.entries.forEach { fmt ->
            val s = scene(rightStart = 20, rightDuration = 40)
            val reduced = render(s, 0, fmt, CollectorMotion.REDUCED)
            assertContentEquals(render(s, 89, fmt, CollectorMotion.REDUCED), reduced)
            assertContentEquals(render(s, 89, fmt), reduced)
        }
    }

    @Test
    fun `tie unknown and unlike units never invent a winner`() {
        val tied = render(scene(), 89)
        val independent = render(scene(method = "motion.compare.independent"), 89)
        assertNotEquals(tied.toList(), independent.toList())
        val missing = render(scene(left, unknown), 89)
        assertNotEquals(tied.toList(), missing.toList())
        val unlike = render(scene(left, miles), 89)
        assertNotEquals(tied.toList(), unlike.toList())
        assertContentEquals(missing, render(scene(left, unknown), 89))
    }

    @Test
    fun `seven locales and long names stay inside the safe area in both formats`() {
        MotionLimits.locales.forEach { loc ->
            MotionFormat.entries.forEach { fmt ->
                val background = render(MotionScene.Comparison("c", 90, methodKey = "motion.compare.equality", factRefs = listOf(unknown.id, miles.id)), 89, fmt, locale = loc)
                val pixels = render(scene(left, right), 89, fmt, locale = loc, text = MotionSceneText { key, _ ->
                    if (key == "motion.fixture.left" || key == "motion.fixture.right") MotionSceneTestText.resolve("motion.fixture.longname", loc) else MotionSceneTestText.resolve(key, loc)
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
