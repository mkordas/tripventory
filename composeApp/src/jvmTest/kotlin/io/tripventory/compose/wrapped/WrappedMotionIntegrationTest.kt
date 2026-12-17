package io.tripventory.compose.wrapped

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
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
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.MotionPreviewClock
import io.tripventory.compose.motion.scenes.MotionSceneStyle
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
        videoFlightCountsByYear = mapOf(2024 to 1L, 2025 to 2L),
        videoFlightDistancesByYear = mapOf(2024 to 800.0, 2025 to 1600.0),
    )

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun allGeneratedPresetsPassRealRegistryPreflight() {
        for (input in listOf(WrappedInput(), rich.copy(flights = rich.flights.take(1), videoFlightCountsByYear = mapOf(2024 to 1L), videoFlightDistancesByYear = mapOf(2024 to 800.0)), rich)) {
            for (year in listOf(null, 2025)) for (duration in StoryDuration.entries) for (format in MotionFormat.entries) {
                for (geo in listOf(false, true)) {
                    val story = WrappedMotionAssembler.story(input, year, "en", duration, format,
                        showGeography = geo, atlasAvailable = true, atlasKeys = atlas.map { it.countryKey }.toSet(), currentYear = 2026)
                    val script = assertNotNull(story.script)
                    assertTrue(MotionFactValidator.validate(story.renderSnapshot).isEmpty())
                    assertTrue(MotionValidator.validate(script, story.renderSnapshot.factIds).isEmpty())
                    val timeline = assertNotNull(story.timeline)
                    assertEquals(duration.totalFrames, timeline.totalFrames)
                    for (scene in timeline.scenes) {
                        val frame = MotionPreviewClock.presentationFrame(timeline, scene.index)
                        val active = timeline.activeAt(frame).single()
                        assertEquals(scene.scene.id, active.timelineScene.scene.id)
                        assertEquals(1000, active.opacityPermille)
                        assertTrue(active.progressPermille >= 600, "presentation must finish revealing ${scene.scene.id}")
                    }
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
    fun countryStampPaintsOnlyAvailableCanonicalGeometry() {
        val paths = MotionWorldPreviewPaths.build(atlas, Size(320f, 160f))
        assertTrue(paths.hasStamp("FRA"))
        assertTrue(!paths.hasStamp("UNKNOWN"))
        val bitmap = ImageBitmap(160, 160)
        fun render(key: String): IntArray {
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(160f, 160f)) {
                drawRect(Color.Black)
                paths.drawStamp(this, key, androidx.compose.ui.geometry.Rect(20f, 20f, 140f, 140f), Color.White)
            }
            return IntArray(160 * 160).also { bitmap.readPixels(it) }
        }
        assertTrue(render("UNKNOWN").all { it == 0xFF000000.toInt() })
        val france = render("FRA")
        assertTrue(france.count { it == 0xFFFFFFFF.toInt() } > 500)
        assertTrue(france.indices.filter { it / 160 !in 20 until 140 || it % 160 !in 20 until 140 }
            .all { france[it] == 0xFF000000.toInt() })
    }

    @Test
    fun stampFitsDatelineArchipelagoAndTinyCountryWithoutWorldScaleGaps() {
        fun ring(key: String, west: Float, east: Float, south: Float, north: Float) =
            WorldMapRing(key, floatArrayOf(west, south, east, south, east, north, west, north),
                west, east, south, north)
        val paths = MotionWorldPreviewPaths.build(listOf(
            ring("FJI", 178f, 179f, -18f, -17f),
            ring("FJI", -179f, -178f, -18f, -17f),
            ring("MCO", 7.41f, 7.43f, 43.72f, 43.74f)
        ), Size(320f, 160f))
        val bitmap = ImageBitmap(160, 160)
        fun filled(key: String): Int {
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(160f, 160f)) {
                drawRect(Color.Black)
                paths.drawStamp(this, key, androidx.compose.ui.geometry.Rect(20f, 20f, 140f, 140f), Color.White)
            }
            val pixels = IntArray(160 * 160).also { bitmap.readPixels(it) }
            assertTrue(pixels.indices.filter { it / 160 !in 20 until 140 || it % 160 !in 20 until 140 }
                .all { pixels[it] == 0xFF000000.toInt() })
            return pixels.count { it == 0xFFFFFFFF.toInt() }
        }
        assertTrue(filled("FJI") > 500, "Both islands must fit at regional scale")
        assertTrue(filled("MCO") > 500, "A tiny country must be fitted independently of the world map")
    }

    @Test
    fun regionalDetailRetainsWorldContextAndOnlyHighlightsSelectedGeometry() {
        val focus = assertNotNull(MotionWorldPreviewPaths.detailFocus(atlas, listOf("FRA")))
        assertNull(MotionWorldPreviewPaths.detailFocus(atlas, listOf("UNKNOWN")))
        val (x, y) = WorldMapProjection.project(2.0, 46.0)
        assertTrue(focus.contains(androidx.compose.ui.geometry.Offset(x, y)))
        val distant = WorldMapRing("NZL", floatArrayOf(166f, -47f, 179f, -47f, 179f, -34f, 166f, -34f),
            166f, 179f, -47f, -34f)
        assertNull(MotionWorldPreviewPaths.detailFocus(atlas + distant, listOf("FRA", "NZL")))
        val size = Size(320f, 340f)
        val paths = MotionWorldPreviewPaths.build(atlas, Size(320f, 160f))
        val colors = MotionMapColors(Color(0xFF335566), Color(0xFF00FF00), Color.White, Color.White)
        val target = androidx.compose.ui.geometry.Rect(0f, 170f, 320f, 340f)
        val bitmap = ImageBitmap(320, 340)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), size) {
            drawRect(Color.Black)
            paths.draw(this, listOf("FRA"), 1000, colors)
            paths.drawDetail(this, listOf("FRA"), 1000, colors, target, focus)
        }
        val pixels = IntArray(320 * 340).also { bitmap.readPixels(it) }
        val highlight = 0xFF00FF00.toInt()
        val overviewCount = pixels.take(320 * 160).count { it == highlight }
        val detailCount = pixels.drop(320 * 170).count { it == highlight }
        assertTrue(overviewCount > 0)
        assertTrue(detailCount > overviewCount, "regional detail must improve the visibility of the selected country")
        assertTrue(pixels.slice(320 * 160 until 320 * 170).all { it == 0xFF000000.toInt() })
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
    fun unvisitedPriorityEnclaveDoesNotInheritParentHighlight() {
        // Deliberately overlapping synthetic geometry: existing atlas priority rules decide the winner.
        val rings = listOf(
            WorldMapRing("ITA", floatArrayOf(0f, -20f, 40f, -20f, 40f, 20f, 0f, 20f), 0f, 40f, -20f, 20f),
            WorldMapRing("SMR", floatArrayOf(10f, -5f, 20f, -5f, 20f, 5f, 10f, 5f), 10f, 20f, -5f, 5f),
        )
        val width = 394
        val height = 200
        val size = Size(width.toFloat(), height.toFloat())
        val bitmap = ImageBitmap(width, height)
        val paths = MotionWorldPreviewPaths.build(rings, size)
        val colors = MotionMapColors(Color.Blue, Color.Green, Color.White, Color.White)
        fun pixel(lon: Double, lat: Double): Int {
            val (nx, ny) = WorldMapProjection.project(lon, lat)
            val mapWidth = minOf(width.toFloat(), height * WorldMapProjection.ASPECT_RATIO)
            val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
            val x = ((width - mapWidth) / 2f + nx * mapWidth).toInt()
            val y = ((height - mapHeight) / 2f + ny * mapHeight).toInt()
            val pixels = IntArray(width * height).also { bitmap.readPixels(it) }
            return pixels[y * width + x]
        }
        fun draw(keys: List<String>) = CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), size) {
            drawRect(Color.Black)
            paths.draw(this, keys, 1000, colors)
        }
        draw(listOf("ITA"))
        assertEquals(0xFF00FF00.toInt(), pixel(30.0, 0.0))
        assertEquals(0xFF0000FF.toInt(), pixel(15.0, 0.0))
        draw(listOf("SMR"))
        assertEquals(0xFF0000FF.toInt(), pixel(30.0, 0.0))
        assertEquals(0xFF00FF00.toInt(), pixel(15.0, 0.0))
        draw(listOf("ITA", "SMR"))
        assertEquals(0xFF00FF00.toInt(), pixel(15.0, 0.0))
        // Reusing the prepared map must not retain an obsolete selection or reveal order.
        draw(emptyList())
        assertEquals(0xFF0000FF.toInt(), pixel(30.0, 0.0))
        assertEquals(0xFF0000FF.toInt(), pixel(15.0, 0.0))
        draw(listOf("SMR"))
        assertEquals(0xFF0000FF.toInt(), pixel(30.0, 0.0))
        assertEquals(0xFF00FF00.toInt(), pixel(15.0, 0.0))
    }

    @Test
    fun realDisputedOverlayRespectsAtlasVisibilityAndSelection() {
        // Use the canonical hit-test fixture from WorldMapDataTest, not a guessed coordinate.
        val lon = 41.02
        val lat = 43.00
        assertEquals("ABKHAZIA", WorldMapData.countryAt(lon, lat, includeDisputedOverlays = true))
        assertEquals("GEO", WorldMapData.countryAt(lon, lat, includeDisputedOverlays = false))
        val width = 2160
        val height = 1100
        val size = Size(width.toFloat(), height.toFloat())
        val colors = MotionMapColors(Color.Blue, Color.Green, Color.White, Color.White)
        val mapWidth = minOf(size.width, size.height * WorldMapProjection.ASPECT_RATIO)
        val mapHeight = mapWidth / WorldMapProjection.ASPECT_RATIO
        val (nx, ny) = WorldMapProjection.project(lon, lat)
        val x = ((size.width - mapWidth) / 2f + nx * mapWidth).toInt()
        val y = ((size.height - mapHeight) / 2f + ny * mapHeight).toInt()
        fun sample(showDisputed: Boolean, keys: List<String>): Int {
            val rings = WorldMapData.visibleRings(includeDisputedOverlays = showDisputed)
                .filter { it.countryKey == "GEO" || it.countryKey == "ABKHAZIA" }
            val paths = MotionWorldPreviewPaths.build(rings, size)
            val bitmap = ImageBitmap(width, height)
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), size) {
                drawRect(Color.Black)
                paths.draw(this, keys, 1000, colors)
            }
            val pixels = IntArray(width * height).also { bitmap.readPixels(it) }
            return pixels[y * width + x]
        }
        // The same coordinate represents the separately selected overlay when visible;
        // it must not inherit the surrounding state's highlight.
        assertEquals(0xFF00FF00.toInt(), sample(false, listOf("GEO")))
        assertEquals(0xFF0000FF.toInt(), sample(true, listOf("GEO")))
        assertEquals(0xFF00FF00.toInt(), sample(true, listOf("ABKHAZIA")))
    }

    @Test
    fun tripModeRankingActuallyDrawsTotalAcrossFormats() {
        val input = WrappedInput(
            trips = listOf("CAR", "CAR", "TRAIN", "BUS", "FERRY").map { WrappedTrip(null, it, 2025) },
            motionCoverage = WrappedMotionCoverage(trips = WrappedReadCoverage.CACHED),
        )
        for (format in MotionFormat.entries) {
            val story = WrappedMotionAssembler.story(input, 2025, "en", StoryDuration.SHORT_15S, format, currentYear = 2026)
            val timeline = assertNotNull(story.timeline)
            val rank = timeline.scenes.single { it.scene is MotionScene.RankedList }
            val frame = MotionPreviewClock.presentationFrame(timeline, rank.index)
            val registry = wrappedPreviewRegistry(env, story, emptyList())
            val factIndex = story.renderSnapshot.facts.associateBy { it.id }
            val total = factIndex.getValue(rank.scene.factRefList.first())
            assertEquals("motion.method.completedTrips", total.methodKey)
            val changedTotal = total.copy(value = io.tripventory.shared.domain.motion.MotionFactValue.Count(98))
            val changed = story.copy(renderSnapshot = story.renderSnapshot.copy(facts =
                story.renderSnapshot.facts.map { if (it.id == total.id) changedTotal else it }))
            val w = 432
            val h = format.height * 2 / 5
            fun pixels(subject: WrappedMotionStory): IntArray {
                val bitmap = ImageBitmap(w, h)
                CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
                    drawWrappedMotionFrame(subject, frame, registry, CollectorMotion.REDUCED, subject.renderSnapshot.facts.associateBy { it.id })
                }
                return IntArray(w * h).also { bitmap.readPixels(it) }
            }
            val before = pixels(story)
            val after = pixels(changed)
            assertTrue(before.indices.any { before[it] != after[it] }, "Changing only the total must change the actual rendered frame: $format")
        }
    }

    @Test
    fun productionFramesAreOpaqueAndDeterministicAcrossSeekOrder() {
        for (year in listOf(null, 2025)) for (format in MotionFormat.entries) {
            val story = WrappedMotionAssembler.story(rich, year, "en", StoryDuration.STANDARD_30S, format,
                showGeography = true, atlasAvailable = true, atlasKeys = atlas.map { it.countryKey }.toSet(), currentYear = 2026)
            val script = assertNotNull(story.script)
            assertTrue(script.scenes.any { it is MotionScene.MapSequence })
            assertTrue(script.scenes.any { it is MotionScene.FlagGrid })
            if (year != null) assertTrue(script.scenes.any { it is MotionScene.Comparison })
            val timeline = assertNotNull(story.timeline)
            val registry = wrappedPreviewRegistry(env, story, atlas)
            val factIndex = story.renderSnapshot.facts.associateBy { it.id }
            val w = 216
            val h = format.height / 5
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
                for (ts in timeline.scenes) {
                    val next = timeline.scenes.getOrNull(ts.index + 1)
                    val settled = minOf(ts.endFrame - 1, (next?.startFrame ?: ts.endFrame) - 1)
                    val palette = MotionSceneStyle.paletteFor(MotionSceneKind.of(ts.scene))
                    val background = ImageBitmap(w, h)
                    CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(background), Size(w.toFloat(), h.toFloat())) {
                        drawRect(Brush.verticalGradient(listOf(palette.top, palette.bottom)))
                    }
                    val bg = IntArray(w * h).also { background.readPixels(it) }
                    val actual = pixels(settled, motion)
                    assertTrue(actual.indices.count { actual[it] != bg[it] } > w * h / 200,
                        "scene ${ts.scene.id} must draw visible content over its own gradient")
                }
                val first = frames.associateWith { pixels(it, motion) }
                for (frame in frames.reversed()) {
                    val rendered = pixels(frame, motion)
                    assertContentEquals(first.getValue(frame), rendered, "$format $year $motion $frame")
                    assertTrue(rendered.all { (it ushr 24) == 255 }, "transparent frame at $frame")
                    // Determinism alone cannot distinguish a valid scene from an empty gradient.
                    // Check each fully revealed scene against its own exact background below.
                }
            }
        }
    }
}
