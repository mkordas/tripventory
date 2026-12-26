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
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.wrapped.MiniaturePreview
import io.tripventory.shared.art.PlaceArtSvgSubset
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionPrivacyPolicy
import io.tripventory.shared.domain.motion.MotionPurpose
import io.tripventory.shared.domain.motion.MotionValidator
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.PlaceEvidence
import kotlinx.datetime.LocalDate
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class MiniatureMotionTest {
    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun timeMachineIncludesOnlyDefinitePermittedVisitsUntilTheVeryLastFrame() {
        val start = LocalDate(2021, 12, 31)
        val end = LocalDate(2022, 1, 1)
        val rows = listOf(
            PlaceEvidence("span", "a", EvidencePrecision.DATE_RANGE, start, end),
            PlaceEvidence("unknown", "b", EvidencePrecision.UNKNOWN),
            PlaceEvidence("deleted", "c", EvidencePrecision.EXACT_DAY, start, start, active = false),
            PlaceEvidence("private", "d", EvidencePrecision.EXACT_DAY, start, start),
            PlaceEvidence("known", "e", EvidencePrecision.EXACT_DAY, start, start),
            PlaceEvidence("repeat", "e", EvidencePrecision.UNKNOWN),
        )
        val state = ExploreState(footprintBeenIds = setOf("f"), evidencesByPlace = rows.groupBy { it.placeId })
        val allowed = mapOf("a" to "A", "b" to "B", "c" to "C", "e" to "E", "f" to "F")
        val timeline = AtlasInkTimeline.project(state, listOf(2022, 2021, 2022), allowed)
        for (frame in 0..99) {
            val expected = if (frame < 50) AtlasInkFrame(2021, listOf("E")) else AtlasInkFrame(2022, listOf("E", "A"))
            assertEquals(expected, timeline.at(frame, 101, reduced = false))
        }
        val close = AtlasInkFrame(null, listOf("E", "A", "B", "F"))
        assertEquals(close, timeline.at(100, 101, false))
        assertEquals(close, timeline.at(0, 101, true))
        val undated = AtlasInkTimeline.project(state, emptyList(), mapOf("b" to "B"))
        assertTrue(undated.at(98, 100, false).keys.isEmpty())
        assertEquals(listOf("B"), undated.at(99, 100, false).keys)
    }

    @Test
    fun studioFramesAreSeekExactAndReducedUsesEachFinalPlate() {
        val root = listOf(File("."), File("..")).first { File(it, "catalogue-art/places/production").isDirectory }
        val key = MiniaturePreview.ART_KEY
        val art = PlaceArtSvgSubset.parse(key, File(root, "catalogue-art/places/production/$key.svg").readText())
        assertTrue(art.withParallax(0f) === art)
        assertFalse(art.withParallax(1f) == art)
        assertEquals(art.pathCount, art.withParallax(1f).pathCount)
        val rings = listOf("BRA", "IND", "CAN", "AUS", "DZA").mapIndexed { index, code ->
            val x = -140f + index * 60f
            WorldMapRing(code, floatArrayOf(x, 0f, x + 20f, 0f, x + 20f, 25f, x, 25f), x, x + 20f, 0f, 25f)
        }
        for (format in MotionFormat.entries) {
            val density = Density(1f, 2f)
            val direction = LayoutDirection.Ltr
            val env = MotionSceneEnvironment(
                MotionSceneText { label, _ -> if (label == "motion.mini.place") "Eiffelturm" else "Atlas im Lauf der Jahre" },
                TextMeasurer(createFontFamilyResolver(), density, direction), density, null,
                studioLayout = format == MotionFormat.STORY_9_16,
            )
            val sample = MiniaturePreview(art, rings, "de", format)
            val story = sample.story
            val script = requireNotNull(story.script)
            val timeline = requireNotNull(story.timeline)
            val facts = story.renderSnapshot
            assertNull(story.plannerScript)
            assertEquals(emptyList(), MotionFactValidator.validate(facts))
            assertEquals(emptyList(), MotionValidator.validate(script, facts.factIds))
            val registry = MotionSceneRegistry.miniatures(env, sample.placeFact, art, sample.atlasFact, sample.atlas, rings)
            assertEquals(setOf(MotionSceneKind.COLLECTION_REVEAL, MotionSceneKind.MAP_SEQUENCE), registry.supportedKinds)
            assertNull(registry.firstUnsupported(script.scenes, format, CollectorMotion.REDUCED, facts))
            fun pixels(at: Int, motion: CollectorMotion = CollectorMotion.STANDARD, snapshot: MotionFactSnapshot = facts): IntArray {
                val input = MotionFrameInput.of(timeline.activeAt(at).single(), format, "de", script.seed, snapshot, motion)
                val height = if (format == MotionFormat.STORY_9_16) 384 else 270
                val bitmap = ImageBitmap(216, height)
                CanvasDrawScope().draw(density, direction, Canvas(bitmap), Size(216f, height.toFloat())) { registry.draw(this, input) }
                return IntArray(216 * height).also { bitmap.readPixels(it) }
            }
            val frames = listOf(0, 61, 122, 149, 150, 195, 240, 285, 328, 329)
            val rendered = frames.associateWith { pixels(it) }
            for (at in frames.reversed()) assertContentEquals(rendered.getValue(at), pixels(at))
            for ((a, b) in frames.zipWithNext()) {
                if (a == 285) assertContentEquals(rendered.getValue(a), rendered.getValue(b))
                else assertFalse(rendered.getValue(a).contentEquals(rendered.getValue(b)), "unchanged $a to $b")
            }
            for (at in frames) {
                val end = if (at < 150) 149 else 329
                assertContentEquals(rendered.getValue(end), pixels(at, CollectorMotion.REDUCED))
            }
            for (at in listOf(149, 329)) {
                for (redacted in listOf(
                    facts.copy(privacy = MotionPrivacyPolicy()),
                    facts.copy(purpose = MotionPurpose.PERSONAL_PRIVATE),
                    facts.copy(facts = facts.facts.map { it.copy(value = MotionFactValue.Unknown) }),
                )) assertTrue(pixels(at, snapshot = redacted).all { it == 0 })
            }
        }
    }
}
