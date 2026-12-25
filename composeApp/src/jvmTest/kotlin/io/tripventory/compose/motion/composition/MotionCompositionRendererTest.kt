package io.tripventory.compose.motion.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneStyle
import io.tripventory.shared.domain.motion.MotionAnchor
import io.tripventory.shared.domain.motion.MotionAspect
import io.tripventory.shared.domain.motion.MotionAssetKind
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionColor
import io.tripventory.shared.domain.motion.MotionComposition
import io.tripventory.shared.domain.motion.MotionCompositionBindings
import io.tripventory.shared.domain.motion.MotionCompositionScene
import io.tripventory.shared.domain.motion.MotionCounterValue
import io.tripventory.shared.domain.motion.MotionDocumentResult
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactKind
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactProvenance
import io.tripventory.shared.domain.motion.MotionFactScope
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactSnapshot
import io.tripventory.shared.domain.motion.MotionFactSource
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionGeometry
import io.tripventory.shared.domain.motion.MotionKeyframe
import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.MotionNode
import io.tripventory.shared.domain.motion.MotionNodeContent
import io.tripventory.shared.domain.motion.MotionPlacement
import io.tripventory.shared.domain.motion.MotionPoint
import io.tripventory.shared.domain.motion.MotionScriptDecoder
import io.tripventory.shared.domain.motion.MotionTextSpan
import io.tripventory.shared.domain.motion.MotionTrack
import io.tripventory.shared.domain.motion.MotionTrackProperty
import io.tripventory.shared.domain.motion.MotionTrackValue
import io.tripventory.shared.domain.motion.MotionTransition
import java.awt.image.BufferedImage
import java.io.File
import java.util.Properties
import javax.imageio.ImageIO
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ImageInfo

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class MotionCompositionRendererTest {
    private val density = Density(1f)
    private val direction = LayoutDirection.Ltr
    private val fixtureText = mapOf(
        "motion.fixture.title" to "Scenic route",
    )
    private val localeStrings by lazy {
        MotionLimits.locales.associateWith { locale ->
            val file = File("src/commonMain/composeResources/files/i18n/$locale.properties")
            Properties().apply { file.reader(Charsets.UTF_8).use { load(it) } }
        }
    }
    private val env by lazy {
        MotionSceneEnvironment(
            { key, locale -> if (key.startsWith("motion.fixture.")) fixtureText[key] else localeStrings[locale]?.getProperty(key) },
            TextMeasurer(createFontFamilyResolver(), density, direction), density, null,
        )
    }

    @Test
    fun `aircraft tangent uses degrees in screen coordinates`() {
        assertEquals(0f, motionAircraftHeading(Offset.Zero, Offset(1f, 0f)), 0.001f)
        assertEquals(90f, motionAircraftHeading(Offset.Zero, Offset(0f, 1f)), 0.001f)
        assertEquals(-90f, motionAircraftHeading(Offset.Zero, Offset(0f, -1f)), 0.001f)
        assertEquals(180f, motionAircraftHeading(Offset.Zero, Offset(-1f, 0f)), 0.001f)
    }

    @Test
    fun `counter displays intermediate values and reduced motion displays final value`() {
        val value = MotionCounterValue(120, 10, 4, "km")
        assertEquals("0 km", formatMotionCount(value, 9, false))
        assertEquals("60 km", formatMotionCount(value, 12, false))
        assertEquals("120 km", formatMotionCount(value, 14, false))
        assertEquals("120 km", formatMotionCount(value, 0, true))
        assertEquals("1000000", formatMotionCount(MotionCounterValue(1_000_000, 0, 2700), 2700, false))
    }

    @Test
    fun `comparison text reveals its equality label only when both counters finish`() {
        val value = MotionNodeContent.Comparison(
            MotionCounterValue(120, 0, 10, "km"), MotionCounterValue(120, 5, 10, "km"),
        )
        assertEquals("120 km / 60 km", formatMotionComparison(value, 10, false, "Equal"))
        assertEquals("120 km / 120 km · Equal", formatMotionComparison(value, 15, false, "Equal"))
        assertEquals("120 km / 120 km · Equal", formatMotionComparison(value, 0, true, "Equal"))
    }

    @Test
    fun `comparison bars encode the shared numeric scale`() {
        val value = MotionNodeContent.Comparison(
            MotionCounterValue(20, 0, 10, "km"), MotionCounterValue(80, 0, 10, "km"),
        )
        assertEquals(0.125f to 0.5f, comparisonBarFractions(value, 5, false))
        assertEquals(0.25f to 1f, comparisonBarFractions(value, 10, false))
        assertEquals(0.25f to 1f, comparisonBarFractions(value, 0, true))
    }

    @Test
    fun `editorial example reflows in every supported locale and output format`() {
        for (format in MotionFormat.entries) {
            for (locale in MotionLimits.locales) {
                val localized = source.copy(format = format, locale = locale)
                val renderer = prepare(localized)
                val bitmap = draw(renderer, 2699)
                assertTrue(bitmap.pixels().any { it != 0 }, "Expected rendered content for $locale")
            }
        }
    }

    @Test
    fun `typed travel components animate together and reduced motion reveals the final frame`() {
        val nodes = listOf(
            MotionNode("badge", MotionNodeContent.RankBadge(1), placement = MotionPlacement(120, 120, x = 40, y = 40)),
            MotionNode(
                "stat", MotionNodeContent.StatCard("Asteria to Borealia", 9452, "km", "great-circle"),
                placement = MotionPlacement(500, 140, x = 200, y = 220),
            ),
            MotionNode(
                "counter", MotionNodeContent.Counter(MotionCounterValue(9452, 60, 180, "km")),
                placement = MotionPlacement(500, 100, x = 200, y = 380),
            ),
            MotionNode(
                "comparison",
                MotionNodeContent.Comparison(
                    MotionCounterValue(9452, 60, 180, "km"),
                    MotionCounterValue(9452, 120, 180, "km"),
                    "motion.compare.equality",
                ),
                placement = MotionPlacement(700, 220, x = 150, y = 530),
            ),
            MotionNode(
                "flag", MotionNodeContent.FlagLabel("flag", "Asteria"),
                placement = MotionPlacement(500, 120, x = 250, y = 780),
            ),
        )
        val script = source.copy(
            scenes = listOf(MotionCompositionScene("components", 600, background = MotionColor.SURFACE, nodes = nodes)),
        )
        val registry = MotionCompositionRegistry(
            mapOf("flag" to MotionVectorAsset(MotionAssetKind.FLAG) { box -> drawRect(Color.White, box.topLeft, box.size) }),
        )
        val renderer = assertIs<MotionCompositionPreparation.Ready>(registry.prepare(decode(script, MotionCompositionBindings(assets = registry.assetBindings)), env, snapshot(script))).renderer
        val start = draw(renderer, 0).pixels()
        val end = draw(renderer, renderer.totalFrames - 1).pixels()
        val reduced = draw(renderer, 0, reduced = true).pixels()

        assertTrue(start.any { it != 0 })
        assertTrue(end.any { it != 0 })
        assertFalse(start.contentEquals(end), "Typed components should animate")
        assertContentEquals(end, reduced)
        assertTrue(CompositionNodeKind.FLAG_LABEL in registry.supportedNodes)
    }
    private val source by lazy {
        assertIs<MotionDocumentResult.Composition>(
            MotionScriptDecoder.decodeVersioned(File("../docs/api/motion/editorial.motion.json").readText()),
        ).script
    }

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    @Test
    fun `editorial example seeks in either format and matches the local rasterizer`() {
        for (format in MotionFormat.entries) {
            val renderer = prepare(source.copy(format = format))
            val frames = listOf(0, 60, 150, 450, 890, 914, 930, 1800, 2699)
            val width = format.width / 10
            val height = format.height / 10
            val selected = mutableIntStateOf(0)
            val preview = ImageComposeScene(width, height, density = density) {
                MotionCompositionCanvas(renderer, selected.intValue, false, Modifier.fillMaxSize())
            }
            val live = try {
                Bitmap().use { pixels ->
                    check(pixels.allocPixels(ImageInfo.makeN32Premul(width, height)))
                    frames.associateWith { frame ->
                        selected.intValue = frame
                        preview.render(frame * 1_000_000_000L / 60).use { image ->
                            check(image.readPixels(pixels))
                            IntArray(width * height) { index -> pixels.getColor(index % width, index / width) }
                        }
                    }
                }
            } finally {
                preview.close()
            }
            val raster = MotionCompositionRasterizer(prepare(source.copy(format = format)))
            for (frame in frames.shuffled(Random(527))) {
                assertContentEquals(live.getValue(frame), raster.render(frame, width = width, height = height).pixels())
            }
            assertFalse(live.getValue(60).contentEquals(live.getValue(150)), "Routes should move")
            assertEquals("Two routes, one question.", renderer.transcriptAt(45).first().text)
            assertEquals("Tripventory · synthetic demonstration", renderer.transcriptAt(2699).last().text)
            assertContentEquals(draw(renderer, 2699).pixels(), draw(renderer, 2699, reduced = true).pixels())
        }
    }

    @Test
    fun `publish exact demo frames for direct visual review in both formats`() {
        val samples = linkedMapOf(
            "opening" to 45,
            "first-route-and-count-in-progress" to 90,
            "comparison-in-progress" to 1170,
            "tie-complete" to 1290,
            "finale" to 2699,
        )
        data class Target(val name: String, val format: MotionFormat, val width: Int, val height: Int)
        val native = MotionFormat.entries.map {
            Target(it.name.lowercase(), it, it.width / 2, it.height / 2)
        }
        // No native 16:9 export profile exists. Exercise a genuine 16:9 raster target with
        // the production aspect-fit path, preserving the complete 4:5 composition.
        val widescreen = Target("landscape-16-9-letterboxed-preview", MotionFormat.PORTRAIT_4_5, 960, 540)
        for ((name, format, width, height) in native + widescreen) {
            val renderer = prepare(source.copy(format = format))
            assertEquals(2700, renderer.totalFrames)
            assertEquals("405 km", renderer.transcriptAt(90).single { it.nodeId == "counter_10" }.text)
            assertEquals("Quillon to Rivane · 811 km · great-circle", renderer.transcriptAt(90).single { it.nodeId == "stat_10" }.text)
            assertEquals("5671 km / 1890 km", renderer.transcriptAt(1170).single { it.nodeId == "comparison" }.text)
            assertEquals("9452 km / 9452 km · Tie", renderer.transcriptAt(1290).single { it.nodeId == "comparison" }.text)
            assertEquals("Tripventory · synthetic demonstration", renderer.transcriptAt(2699).last().text)
            val raster = MotionCompositionRasterizer(renderer)
            val output = File("build/reports/tests/motion-editorial/$name").apply { mkdirs() }
            val frames = samples.mapValues { (label, frame) ->
                val bitmap = raster.render(frame, width = width, height = height)
                val pixels = bitmap.pixels()
                if (name == widescreen.name) {
                    assertEquals(0, pixels[height / 2 * width], "aspect fit keeps side bars outside the artwork")
                    assertTrue(pixels[height / 2 * width + width / 2] != 0, "composition is visible in the 16:9 frame")
                }
                val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
                image.setRGB(0, 0, width, height, pixels, 0, width)
                check(ImageIO.write(image, "png", output.resolve("${frame}_$label.png")))
                pixels
            }
            assertFalse(
                frames.getValue("opening").contentEquals(frames.getValue("first-route-and-count-in-progress")),
                "Opening and progress should not render identically in $format",
            )
            assertFalse(
                frames.getValue("comparison-in-progress").contentEquals(frames.getValue("tie-complete")),
                "Intermediate and completed comparison should not render identically in $format",
            )
        }
    }

    @Test
    fun `pixel goldens pin group clip, layer order, square reflow and a true fade`() {
        for (format in MotionFormat.entries) {
            val group = MotionNode(
                "frame", MotionNodeContent.Group(clip = true), placement = MotionPlacement(600, 600, anchor = MotionAnchor.CENTER),
            )
            val square = MotionNode(
                "square", MotionNodeContent.Shape(MotionGeometry.Rect(), MotionColor.INK),
                parentId = group.id, placement = MotionPlacement(1000, 1000, anchor = MotionAnchor.CENTER, aspect = MotionAspect.SQUARE),
                z = 2,
            )
            val ellipse = MotionNode(
                "ellipse", MotionNodeContent.Shape(MotionGeometry.Ellipse, MotionColor.ACCENT),
                parentId = group.id, placement = MotionPlacement(1000, 1000, x = 500),
            )
            val nodes = listOf(group, square, ellipse)
            val opening = MotionCompositionScene("opening", 360, background = MotionColor.SURFACE, nodes = nodes)
            val outro = opening.copy(
                id = "outro", background = MotionColor.INK, nodes = listOf(group, square),
                transition = MotionTransition.FADE, transitionFrames = 30,
            )
            val renderer = prepare(source.copy(format = format, scenes = listOf(opening, outro)))
            val w = format.width / 10
            val h = format.height / 10
            val pixels = draw(renderer, 0).pixels()
            fun pixel(x: Int, y: Int) = pixels[y * w + x]

            assertEquals(Color.White.toArgb(), pixel(w / 2, h / 2))
            assertEquals(Color.White.toArgb(), pixel(w / 2, h / 2 + 30))
            assertEquals(MotionSceneStyle.palette.top.toArgb(), pixel(w / 2, h / 2 + 34))
            assertEquals(MotionSceneStyle.palette.top.toArgb(), pixel(90, h / 2))
            val fade = draw(renderer, 344).pixels()
            val mixedEdge = Color(fade[0])
            assertEquals(1f, mixedEdge.alpha, 0.001f)
            assertTrue(mixedEdge.red in 0.47f..0.54f)
            assertEquals(MotionSceneStyle.palette.top.toArgb(), draw(renderer, 344, true).pixels()[0])
            assertEquals(Color.White.toArgb(), draw(renderer, 345, true).pixels()[0])
        }
    }

    @Test
    fun `text safe area remains fixed under parent transforms`() {
        val group = MotionNode("group", MotionNodeContent.Group(), placement = MotionPlacement(1000, 1000))
        val text = MotionNode(
            "title", MotionNodeContent.Text(listOf(MotionTextSpan.Key("motion.fixture.title"))),
            placement = MotionPlacement(650, 200, anchor = MotionAnchor.CENTER), parentId = group.id,
        )
        val translate = MotionTrack(
            "group", MotionTrackProperty.TRANSLATION,
            listOf(MotionKeyframe(0, MotionTrackValue.Point(MotionPoint(-350, 0)))),
        )
        val scene = MotionCompositionScene("title", 600, nodes = listOf(group, text), tracks = listOf(translate))
        for (format in MotionFormat.entries) {
            val renderer = prepare(source.copy(format = format, scenes = listOf(scene)))
            val bitmap = draw(renderer, 0)
            val firstSafePixel = (bitmap.width * 0.08f).toInt()
            val pixels = bitmap.pixels()
            assertTrue(pixels.any { it != 0 })
            assertTrue(pixels.withIndex().none { (i, pixel) -> i % bitmap.width < firstSafePixel && pixel != 0 })
            assertEquals(listOf("Scenic route"), renderer.transcriptAt(0).map { it.text })
        }
    }

    @Test
    fun `a group mask clips both children and opacity is applied after layering`() {
        val group = MotionNode("card", MotionNodeContent.Group(), placement = MotionPlacement(600, 400))
        val base = MotionNode(
            "base", MotionNodeContent.Shape(MotionGeometry.Rect(), MotionColor.ACCENT),
            parentId = group.id, placement = MotionPlacement(1000, 1000),
        )
        val top = base.copy(id = "top", content = MotionNodeContent.Shape(MotionGeometry.Rect(), MotionColor.INK))
        val tracks = listOf(MotionTrackProperty.REVEAL, MotionTrackProperty.OPACITY).map {
            MotionTrack(group.id, it, listOf(MotionKeyframe(0, MotionTrackValue.Scalar(500))))
        }
        val scene = MotionCompositionScene("card", 600, nodes = listOf(group, base, top), tracks = tracks)
        val bitmap = draw(prepare(source.copy(scenes = listOf(scene))), 0)
        val pixels = bitmap.pixels()
        val visible = Color(pixels[20 * bitmap.width + 10])
        assertEquals(0.5f, visible.alpha, 0.01f)
        assertEquals(1f, visible.red, 0.01f)
        assertEquals(Color.Transparent.toArgb(), pixels[20 * bitmap.width + 40])
    }

    @Test
    fun `registry rejects missing bindings and reports approved vector assets explicitly`() {
        val asset = MotionNode("local", MotionNodeContent.Asset(MotionAssetKind.ICON, "plane"), placement = MotionPlacement(500, 500))
        val script = source.copy(scenes = listOf(MotionCompositionScene("show", 600, nodes = listOf(asset))))
        val document = decode(script, MotionCompositionBindings(assets = mapOf("plane" to MotionAssetKind.ICON)))
        val empty = MotionCompositionRegistry()
        assertFalse(CompositionNodeKind.ASSET in empty.supportedNodes)
        assertIs<MotionCompositionPreparation.Unsupported>(empty.prepare(document, env, snapshot(script)))

        val registry = MotionCompositionRegistry(mapOf("plane" to MotionVectorAsset(MotionAssetKind.ICON) { box ->
            drawRect(Color.White, box.topLeft, box.size)
        }))
        assertEquals(setOf(MotionTransition.CUT, MotionTransition.FADE), registry.supportedTransitions)
        assertEquals(MotionTrackProperty.entries.toSet(), registry.supportedTracks)
        assertTrue(CompositionNodeKind.ASSET in registry.supportedNodes)
        val ready = assertIs<MotionCompositionPreparation.Ready>(registry.prepare(document, env, snapshot(script)))
        assertEquals(Color.White.toArgb(), draw(ready.renderer, 0).pixels().first())
    }

    @Test
    fun `progress animation stops at the typed fact and has a stable reduced-motion value`() {
        val fact = MotionFact(
            id = "f0123456789abcdef0123", kind = MotionFactKind.SET_PROGRESS,
            scope = MotionFactScope(MotionFactScopeKind.LIFETIME), precision = MotionFactPrecision.EXACT,
            value = MotionFactValue.Count(4, 8), methodKey = "motion.fixture.progress",
            provenance = MotionFactProvenance(MotionFactSource.SYNTHETIC, "synthetic-1"),
        )
        val progress = MotionNode(
            "bar", MotionNodeContent.Progress(fact.id), placement = MotionPlacement(1000, 100),
        )
        val track = MotionTrack("bar", MotionTrackProperty.PROGRESS, listOf(
            MotionKeyframe(0, MotionTrackValue.Scalar(0)),
            MotionKeyframe(60, MotionTrackValue.Scalar(1000)),
        ))
        val script = source.copy(scenes = listOf(MotionCompositionScene("progress", 600, nodes = listOf(progress), tracks = listOf(track))))
        val document = decode(script, MotionCompositionBindings(facts = mapOf(fact.id to fact.kind)))
        val registry = MotionCompositionRegistry()
        assertIs<MotionCompositionPreparation.Unsupported>(registry.prepare(document, env, snapshot(script)))
        val renderer = assertIs<MotionCompositionPreparation.Ready>(
            registry.prepare(document, env, snapshot(script).copy(facts = listOf(fact))),
        ).renderer
        val start = draw(renderer, 0).pixels()
        val end = draw(renderer, 60).pixels()
        val row = renderer.format.width / 10 * 9
        assertEquals(start[row + 60], end[row + 60])
        assertEquals(MotionSceneStyle.palette.accent.toArgb(), end[row + 40])
        assertContentEquals(end, draw(renderer, 0, true).pixels())
        assertEquals("4\u00a0/\u00a08", renderer.transcriptAt(0).single().text)
    }

    private fun snapshot(script: MotionComposition) = MotionFactSnapshot(
        purpose = script.purpose, locale = script.locale, privacy = script.privacy, facts = emptyList(),
    )

    private fun decode(script: MotionComposition, bindings: MotionCompositionBindings = MotionCompositionBindings()) =
        assertIs<MotionDocumentResult.Composition>(
            MotionScriptDecoder.decodeVersioned(MotionCanonical.toCanonicalJson(script), bindings = bindings),
        )

    private fun prepare(script: MotionComposition) =
        MotionCompositionRegistry().prepare(decode(script), env, snapshot(script)).let {
            assertIs<MotionCompositionPreparation.Ready>(it, "${script.format}/${script.locale}: $it").renderer
        }

    private fun draw(renderer: MotionCompositionRenderer, frame: Int, reduced: Boolean = false): ImageBitmap {
        val w = renderer.format.width / 10
        val h = renderer.format.height / 10
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, direction, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) {
            renderer.draw(this, frame, reduced)
        }
        return bitmap
    }

    private fun ImageBitmap.pixels() = IntArray(width * height).also { readPixels(it) }
}
