package io.tripventory.compose.motion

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
import io.tripventory.compose.motion.composition.MotionCompositionPreparation
import io.tripventory.compose.motion.composition.MotionCompositionRegistry
import io.tripventory.compose.motion.composition.MotionCompositionRenderer
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.compose.wrapped.WrappedMotionAssembler
import io.tripventory.compose.wrapped.drawWrappedMotionFrame
import io.tripventory.compose.wrapped.wrappedPreviewRegistry
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.story.StoryDuration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * TV-541: Verifies representative v1 (30 fps) and v2 (60 fps) mobile vector playback scenes,
 * deterministic out-of-order seeking, reduced motion, semantic transcripts, and account isolation.
 */
@OptIn(InternalComposeUiApi::class)
class MobileVectorPlaybackTest {
    private val density = Density(1f, 1f)
    private val env by lazy {
        MotionSceneEnvironment(
            MotionSceneText { key, _ -> key.substringAfterLast('.') },
            TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr),
            density,
            null,
        )
    }

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun renderV2(renderer: MotionCompositionRenderer, frame: Int, reduced: Boolean = false): IntArray {
        val width = renderer.format.width / 10
        val height = renderer.format.height / 10
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat())) {
            renderer.draw(this, frame, reduced)
        }
        return IntArray(width * height).also { image.readPixels(it) }
    }

    @Test
    fun representativeV2ScenesSeekDeterministicallyAndExposeTranscript() {
        for (format in MotionFormat.entries) {
            val (doc, snapshot) = MobileVectorPlaybackFixtures.syntheticV2Composition(format = format, accountNamespace = "account-a")
            val prepared = assertIs<MotionCompositionPreparation.Ready>(
                MotionCompositionRegistry().prepare(doc, env, snapshot),
            )
            val renderer = prepared.renderer
            assertEquals(630, renderer.totalFrames)

            val forward = renderV2(renderer, 345)
            // Seek to end, back to 0, then back to 345 (fade overlap) -> identical pixels.
            renderV2(renderer, renderer.totalFrames - 1)
            renderV2(renderer, 0)
            val sought = renderV2(renderer, 345)
            assertContentEquals(forward, sought, "Out-of-order seek must be pixel-identical for $format")
            assertTrue(forward.any { it != 0 })

            // Reduced motion reveals final counter value at frame 0.
            val normalStart = renderer.transcriptAt(0, reducedMotion = false).joinToString(" ") { it.text }
            val reducedStart = renderer.transcriptAt(0, reducedMotion = true).joinToString(" ") { it.text }
            assertTrue(normalStart.contains("Account A vector recap"))
            assertTrue(reducedStart.contains("6400 km"), "Reduced motion must expose final value: $reducedStart")
            assertFalse(normalStart.contains("6400 km"), "Standard motion starts counter at 0: $normalStart")
        }
    }

    @Test
    fun representativeV1AndV2FixturesIsolateAccounts() {
        val storyA = WrappedMotionAssembler.story(
            MobileVectorPlaybackFixtures.syntheticV1Input("account-a"),
            year = 2025,
            locale = "en",
            duration = StoryDuration.SHORT_15S,
            format = MotionFormat.STORY_9_16,
            explorerRankEnabled = false,
            currentYear = 2026,
        )
        val storyB = WrappedMotionAssembler.story(
            MobileVectorPlaybackFixtures.syntheticV1Input("account-b"),
            year = 2025,
            locale = "en",
            duration = StoryDuration.SHORT_15S,
            format = MotionFormat.STORY_9_16,
            explorerRankEnabled = false,
            currentYear = 2026,
        )
        assertNotNull(storyA.timeline)
        assertNotNull(storyB.timeline)
        val imageA = ImageBitmap(108, 192)
        val imageB = ImageBitmap(108, 192)
        val regA = wrappedPreviewRegistry(env, storyA, emptyList())
        val regB = wrappedPreviewRegistry(env, storyB, emptyList())
        val factA = storyA.renderSnapshot.facts.associateBy { it.id }
        val factB = storyB.renderSnapshot.facts.associateBy { it.id }
        val statFrameA = MotionPreviewClock.presentationFrame(storyA.timeline!!, 1)
        val statFrameB = MotionPreviewClock.presentationFrame(storyB.timeline!!, 1)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(imageA), Size(108f, 192f)) {
            drawWrappedMotionFrame(storyA, statFrameA, regA, CollectorMotion.STANDARD, factA)
        }
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(imageB), Size(108f, 192f)) {
            drawWrappedMotionFrame(storyB, statFrameB, regB, CollectorMotion.STANDARD, factB)
        }
        val pixelsA = IntArray(108 * 192).also { imageA.readPixels(it) }
        val pixelsB = IntArray(108 * 192).also { imageB.readPixels(it) }
        assertFalse(pixelsA.contentEquals(pixelsB), "Different accounts must render distinct v1 frames")

        val (docA, snapA) = MobileVectorPlaybackFixtures.syntheticV2Composition(accountNamespace = "account-a")
        val (docB, snapB) = MobileVectorPlaybackFixtures.syntheticV2Composition(accountNamespace = "account-b")
        val rA = assertIs<MotionCompositionPreparation.Ready>(MotionCompositionRegistry().prepare(docA, env, snapA)).renderer
        val rB = assertIs<MotionCompositionPreparation.Ready>(MotionCompositionRegistry().prepare(docB, env, snapB)).renderer
        assertNotEquals(
            rA.transcriptAt(0, reducedMotion = true).joinToString { it.text },
            rB.transcriptAt(0, reducedMotion = true).joinToString { it.text },
        )
    }
}
