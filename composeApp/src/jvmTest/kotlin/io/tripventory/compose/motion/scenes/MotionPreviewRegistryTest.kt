package io.tripventory.compose.motion.scenes

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Canvas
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
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionTimelineCompiler
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class MotionPreviewRegistryTest {
    private val density = Density(1f, 1f)
    private val env by lazy {
        MotionSceneEnvironment(
            MotionSceneTestText, TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null,
        )
    }
    private val registry by lazy { MotionSceneRegistry.preview(env) }

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun previewAssemblesEveryV1LeafAndLeavesNothingElseSupported() {
        assertEquals(
            setOf(
                MotionSceneKind.HOOK, MotionSceneKind.STAT, MotionSceneKind.MAP_SEQUENCE, MotionSceneKind.COLLECTION_REVEAL,
                MotionSceneKind.RANKED_LIST, MotionSceneKind.FLAG_GRID, MotionSceneKind.COMPARISON, MotionSceneKind.END_CARD,
            ),
            registry.supportedKinds,
        )
        assertTrue(MotionSceneRegistry.basic(env).supportedKinds.none { it == MotionSceneKind.FLAG_GRID })
    }

    @Test
    fun rankedListAndFlagGridDrawDeterministically() {
        val a = MotionSceneFixtures.fact("a", MotionFactValue.Count(12))
        val b = MotionSceneFixtures.fact("b", MotionFactValue.Count(4))
        val snapshot = MotionSceneFixtures.snapshot(a, b)
        val ranked = MotionScene.RankedList("rank", 90, headlineKey = "motion.fixture.stat", factRefs = listOf(a.id, b.id))
        val flags = MotionScene.FlagGrid("flags", 90, factRefs = listOf(a.id, b.id), creditKey = "motion.fixture.credit")
        fun pixels(scene: MotionScene, frame: Int, motion: CollectorMotion = CollectorMotion.STANDARD): IntArray {
            val script = MotionSceneFixtures.script(listOf(scene, MotionScene.EndCard("pad", 300, headlineKey = "motion.fixture.end")))
            val input = MotionFrameInput.of(
                MotionTimelineCompiler.compile(script).activeAt(frame).last(), MotionFormat.STORY_9_16, "en", 7, snapshot, motion,
            )
            val bitmap = ImageBitmap(108, 192)
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(108f, 192f)) { registry.draw(this, input) }
            return IntArray(108 * 192).also { bitmap.readPixels(it) }
        }
        val start = pixels(ranked, 0)
        val mid = pixels(ranked, 40)
        val end = pixels(ranked, 89)
        assertTrue(start.contentEquals(pixels(ranked, 0)))
        assertTrue(!start.contentEquals(mid) || !mid.contentEquals(end))
        assertTrue(end.contentEquals(pixels(ranked, 89, CollectorMotion.REDUCED)))
        assertNull(registry.firstUnsupported(listOf(ranked, flags), MotionFormat.STORY_9_16, CollectorMotion.STANDARD, snapshot))
    }
}
