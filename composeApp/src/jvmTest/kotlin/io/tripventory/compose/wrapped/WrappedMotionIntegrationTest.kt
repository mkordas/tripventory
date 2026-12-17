package io.tripventory.compose.wrapped

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.motion.map.MotionWorldPreviewPaths
import io.tripventory.compose.motion.map.MotionMapColors
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.MotionValidator
import io.tripventory.shared.domain.motion.story.StoryDuration
import io.tripventory.shared.domain.wrapped.WrappedCountry
import io.tripventory.shared.domain.wrapped.WrappedCountryDefinition
import io.tripventory.shared.domain.wrapped.WrappedFlight
import io.tripventory.shared.domain.wrapped.WrappedInput
import io.tripventory.shared.domain.wrapped.WrappedMotionCoverage
import io.tripventory.shared.domain.wrapped.WrappedPlace
import io.tripventory.shared.domain.wrapped.WrappedReadCoverage
import io.tripventory.shared.domain.wrapped.WrappedSetProgress
import io.tripventory.shared.domain.wrapped.WrappedTrip
import kotlin.system.measureNanoTime
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class WrappedMotionIntegrationTest {
    private val density = Density(1f, 1f)
    private val env by lazy {
        MotionSceneEnvironment(
            MotionSceneText { key, _ -> key.substringAfterLast('.') },
            TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null,
        )
    }

    // Synthetic public atlas fixtures, not a user's location or a real map.
    private val atlas = listOf(
        WorldMapRing("POL", floatArrayOf(14f, 49f, 24f, 49f, 24f, 55f, 14f, 55f), 14f, 24f, 49f, 55f),
        WorldMapRing("FRA", floatArrayOf(-5f, 42f, 8f, 42f, 8f, 51f, -5f, 51f), -5f, 8f, 42f, 51f),
    )
    private val coverage = WrappedMotionCoverage(
        timedFlights = WrappedReadCoverage.CACHED, countries = WrappedReadCoverage.CACHED,
        countryDefinition = WrappedCountryDefinition(setOf("UN"), true, false, 360, false),
        places = WrappedReadCoverage.CACHED, trips = WrappedReadCoverage.CACHED,
    )
    private val rich = WrappedInput(
        flights = listOf(
            WrappedFlight(2024, 5, "KRK", "FRA", distanceKm = 800.0),
            WrappedFlight(2025, 6, "KRK", "FRA", distanceKm = 800.0),
            WrappedFlight(2025, 7, "FRA", "KRK", distanceKm = 800.0),
        ),
        countries = listOf(WrappedCountry("Poland", "2025-01-02", mapKey = "POL", flagEmoji = "🇵🇱"),
            WrappedCountry("France", "2024-01-02", mapKey = "FRA", flagEmoji = "🇫🇷")),
        countriesTotal = 195,
        places = listOf(WrappedPlace("a", "Private attraction", 2025)),
        trips = listOf(WrappedTrip("Private trip", "CAR", 2025)),
        setProgress = (1..5).map { WrappedSetProgress("family$it", "collection.title$it", it, 10, null) },
        trophies = 2,
        motionCoverage = coverage,
    )

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun allGeneratedPresetsPassRealRegistryPreflight() {
        for (input in listOf(WrappedInput(), rich.copy(flights = rich.flights.take(1)), rich)) {
            for (year in listOf(null, 2025)) for (duration in StoryDuration.entries) for (format in MotionFormat.entries) {
                for (geo in listOf(false, true)) {
                    val story = WrappedMotionAssembler.story(input, year, "en", duration, format,
                        showGeography = geo, atlasAvailable = true, atlasKeys = atlas.map { it.countryKey }.toSet())
                    val script = assertNotNull(story.script)
                    assertTrue(MotionFactValidator.validate(story.renderSnapshot).isEmpty())
                    assertTrue(MotionValidator.validate(script, story.renderSnapshot.factIds).isEmpty())
                    assertEquals(duration.totalFrames, story.timeline?.totalFrames)
                    val registry = wrappedPreviewRegistry(env, story, atlas)
                    for (motion in listOf(CollectorMotion.STANDARD, CollectorMotion.REDUCED)) {
                        assertNull(registry.firstUnsupported(script.scenes, script.format, motion, story.renderSnapshot),
                            "duration=$duration year=$year format=$format geography=$geo")
                    }
                }
            }
        }
    }

    @Test
    fun bundledAtlasHighlightsRealGeometryAndReportsCachedDrawTiming() {
        val rings = WorldMapData.visibleRings()
        val keys = rings.map { it.countryKey }.distinct().sorted().take(200)
        assertEquals(200, keys.size)
        val width = 220
        val height = 130
        val size = Size(width.toFloat(), height.toFloat())
        val bitmap = ImageBitmap(width, height)
        val canvas = Canvas(bitmap)
        val scope = CanvasDrawScope()
        val highlight = Color(0xFF00FF00)
        val colors = MotionMapColors(Color(0xFF335566), highlight, Color.White, Color.White)
        val paths = MotionWorldPreviewPaths.build(rings, size)
        fun draw(progress: Int) = scope.draw(density, LayoutDirection.Ltr, canvas, size) {
            drawRect(Color.Black)
            paths.draw(this, keys, progress, colors)
        }
        fun pixels() = IntArray(width * height).also { bitmap.readPixels(it) }
        draw(0)
        val before = pixels()
        draw(1000)
        val after = pixels()
        assertTrue(after.indices.count { before[it] != after[it] } > 500, "real atlas must reveal country geometry")
        assertTrue(after.any { it == 0xFF00FF00.toInt() }, "selected countries must use the highlight")
        // Diagnostic, not a hardware-independent performance gate. Includes drawing but not path construction.
        repeat(5) { draw(it * 250) }
        val times = (0 until 60).map { frame -> measureNanoTime { draw(frame * 1000 / 59) } }.sorted()
        println("Wrapped atlas cached draw (JVM, 200 territories, 220x130): median=${times[29] / 1e6}ms p95=${times[56] / 1e6}ms p99=${times[59] / 1e6}ms")
    }

    @Test
    fun productionFramesAreOpaqueAndDeterministicAcrossSeekOrder() {
        for (year in listOf(null, 2025)) for (format in MotionFormat.entries) {
            val story = WrappedMotionAssembler.story(rich, year, "en", StoryDuration.STANDARD_30S, format,
                showGeography = true, atlasAvailable = true, atlasKeys = atlas.map { it.countryKey }.toSet())
            val script = assertNotNull(story.script)
            assertTrue(script.scenes.any { it is MotionScene.MapSequence })
            assertTrue(script.scenes.any { it is MotionScene.FlagGrid })
            if (year != null) assertTrue(script.scenes.any { it is MotionScene.Comparison })
            val timeline = assertNotNull(story.timeline)
            val registry = wrappedPreviewRegistry(env, story, atlas)
            val factIndex = story.renderSnapshot.facts.associateBy { it.id }
            val w = 108
            val h = format.height / 10
            fun pixels(frame: Int, motion: CollectorMotion): IntArray {
                val bitmap = ImageBitmap(w, h)
                CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
                    drawWrappedMotionFrame(story, frame, registry, motion, factIndex)
                }
                return IntArray(w * h).also { bitmap.readPixels(it) }
            }
            val frames = timeline.scenes.flatMap { scene ->
                listOf(scene.startFrame, (scene.startFrame + scene.endFrame - 1) / 2, scene.endFrame - 1)
            }.distinct()
            for (motion in listOf(CollectorMotion.STANDARD, CollectorMotion.REDUCED)) {
                val first = frames.associateWith { pixels(it, motion) }
                for (frame in frames.reversed()) {
                    val rendered = pixels(frame, motion)
                    assertContentEquals(first.getValue(frame), rendered, "$format $year $motion $frame")
                    assertTrue(rendered.all { (it ushr 24) == 255 }, "transparent frame at $frame")
                    assertTrue(rendered.toSet().size > 8, "visually empty frame at $frame")
                }
            }
        }
    }
}
