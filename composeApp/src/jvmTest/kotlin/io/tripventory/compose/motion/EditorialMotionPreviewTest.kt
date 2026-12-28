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
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.motion.composition.MotionCompositionRenderer
import io.tripventory.compose.motion.editorial.EditorialFixturePreset
import io.tripventory.compose.motion.editorial.EditorialMotionPreviewBuilder
import io.tripventory.compose.motion.editorial.EditorialMotionScriptBuilder
import io.tripventory.compose.motion.editorial.EditorialPreviewPreparation
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.shared.domain.motion.MotionFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * TV-517: Proves local vector playback for both sourced public fixtures (`set:benelux` and
 * `airport:ZUDC`/`airport:SLLP`) in both portrait formats, independent of any video codec,
 * with deterministic seek-order-independent pixels and accessible transcripts.
 */
@OptIn(InternalComposeUiApi::class)
class EditorialMotionPreviewTest {
    private val density = Density(1f, 1f)
    private val en = UiStrings(UiLanguages.fromTag("en"))
    private val env by lazy {
        MotionSceneEnvironment(
            MotionSceneText { key, _ -> en.text(key).takeUnless { it == key } },
            TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr),
            density,
            null,
            LayoutDirection.Ltr,
            studioLayout = true,
        )
    }

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun renderFrame(renderer: MotionCompositionRenderer, frame: Int): IntArray {
        val width = renderer.format.width / 10
        val height = renderer.format.height / 10
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat())) {
            renderer.draw(this, frame, reducedMotion = false)
        }
        return IntArray(width * height).also { image.readPixels(it) }
    }

    @Test
    fun `both sourced public fixtures render deterministically in local vector playback across both formats`() {
        for (preset in EditorialFixturePreset.entries) {
            val snapshot = fakeEditorialSnapshot(preset.subjects, "en")
            val attrs = fakeEditorialAttributions(preset.subjects)
            val (headline, subtitle, closing) = EditorialMotionScriptBuilder.defaultCopy(preset, en)

            for (format in listOf(MotionFormat.STORY_9_16, MotionFormat.PORTRAIT_4_5)) {
                val script = EditorialMotionScriptBuilder.buildCanonicalJson(
                    topicRef = preset.topicRef,
                    format = format,
                    locale = "en",
                    headline = headline,
                    subtitle = subtitle,
                    closing = closing,
                    snapshot = snapshot,
                    attributions = attrs,
                )
                val ready = assertIs<EditorialPreviewPreparation.Ready>(
                    EditorialMotionPreviewBuilder.prepare(script, snapshot, env),
                )
                val renderer = ready.preparation.renderer
                assertTrue(renderer.totalFrames >= 400, "Expected multi-scene editorial reel for ${preset.name}")

                // Seek-order-independent pixel determinism
                val midFrame = renderer.totalFrames / 2
                val first = renderFrame(renderer, midFrame)
                renderFrame(renderer, renderer.totalFrames - 1)
                renderFrame(renderer, 0)
                val second = renderFrame(renderer, midFrame)
                assertContentEquals(first, second, "Out-of-order seek changed rendered pixels for ${preset.name} $format")

                // Accessible transcript carries opening headline, fact content, and source credit
                val hookTranscript = renderer.transcriptAt(30).joinToString(" ") { it.text }
                val factTranscript = renderer.transcriptAt(210).joinToString(" ") { it.text }
                val endTranscript = renderer.transcriptAt(renderer.totalFrames - 30).joinToString(" ") { it.text }
                assertTrue(hookTranscript.contains(headline), "Missing headline in hook transcript: $hookTranscript")
                assertTrue(factTranscript.isNotBlank(), "Empty fact transcript for ${preset.name}")
                assertTrue(endTranscript.contains(attrs.first().credit), "Missing source credit in closing transcript: $endTranscript")
            }
        }
    }

    @Test
    fun `imported pack example and v1 editorial preset preview without a loaded fact snapshot`() {
        val example = File("../docs/api/motion/editorial.motion.json").readText()
        val ready = assertIs<EditorialPreviewPreparation.Ready>(
            EditorialMotionPreviewBuilder.prepare(example, snapshot = null, env),
        )
        assertTrue(ready.preparation.renderer.totalFrames >= 600, "Pack example must keep its authored duration")
        val renderer = ready.preparation.renderer
        assertTrue(renderer.needsWorldMap)
        kotlinx.coroutines.runBlocking { io.tripventory.compose.map.WorldMapData.ensureLoaded() }
        val first = renderFrame(renderer, 0)
        val middle = renderFrame(renderer, renderer.totalFrames / 2)
        assertTrue(first.toSet().size > 4, "The map must be visible even before the first route starts")
        assertTrue(!middle.contentEquals(first), "Seeking must reveal the ranked routes and labels")
        val v1 = """
            {"schemaVersion":1,"purpose":"EDITORIAL_PUBLIC","format":"STORY_9_16","locale":"en",
            "theme":"TRIPVENTORY","fps":30,"seed":1,"context":{"kind":"EDITORIAL_TOPIC","ref":"benelux"},
            "privacy":{"preset":"AGGREGATE","showNames":false,"showDates":false,"showIdentifiers":false},
            "scenes":[{"type":"HOOK","id":"a","frames":300,"headlineKey":"motion.travel.demo.hook"},
            {"type":"END_CARD","id":"b","frames":300,"headlineKey":"motion.travel.demo.end"}]}
        """.trimIndent()
        val legacy = assertIs<EditorialPreviewPreparation.LegacyReady>(
            EditorialMotionPreviewBuilder.prepare(v1, snapshot = null, env),
        )
        assertTrue(legacy.timeline.totalFrames >= 600)
    }
}
