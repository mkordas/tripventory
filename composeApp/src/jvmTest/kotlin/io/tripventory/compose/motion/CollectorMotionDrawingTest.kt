package io.tripventory.compose.motion

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Rect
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
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.wrapped.renderWorldmarkBitmap
import io.tripventory.compose.wrapped.toRenderModel
import io.tripventory.shared.domain.wrapped.WrappedSlide
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedStamp
import io.tripventory.shared.domain.wrapped.WrappedLine
import io.tripventory.shared.domain.wrapped.WrappedLineKind
import io.tripventory.shared.domain.wrapped.WrappedValue
import io.tripventory.compose.wrapped.WrappedRenderModel
import io.tripventory.compose.wrapped.WrappedTile
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.compose.wrapped.layoutWrappedSlide
import io.tripventory.compose.wrapped.renderWrappedBitmap
import io.tripventory.shared.domain.wrapped.WrappedFormat
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class CollectorMotionDrawingTest {
    private val width = 216
    private val height = 270
    private val palette = CollectorPalette(Color(0xFF06222E), Color(0xFF0B4A55), Color(0xFF5EEAD4))
    private val track = Rect(36f, 160f, 180f, 176f)
    private val layout = CollectorLayout(
        texts = emptyList(),
        shapes = listOf(PlacedShape(ShapeRole.TRACK, track, 8f), PlacedShape(ShapeRole.FILL, track, 8f)),
        scale = CollectorLayoutTokens.scale(width.toFloat())
    )

    @BeforeTest
    fun registerDrawingBackend() = registerSkikoComposeImplementation()

    @AfterTest
    fun clearDrawingBackend() = clearSkikoComposeImplementation()

    @Test
    fun `preview paints the first middle and last frame from the same layout`() {
        val still = render()
        val end = render(CollectorFrame.at(10, 11, CollectorMotion.STANDARD))
        val first = render(CollectorFrame.at(0, 11, CollectorMotion.STANDARD))
        val middle = render(CollectorFrame.at(5, 11, CollectorMotion.STANDARD))
        val reduced = render(CollectorFrame.at(0, 11, CollectorMotion.REDUCED))

        assertContentEquals(still, end)
        assertContentEquals(still, reduced)
        val left = 168 * width + 60
        val right = 168 * width + 150
        assertNotEquals(first[left], middle[left])
        assertEquals(still[left], middle[left])
        assertEquals(first[right], middle[right])
        assertNotEquals(first[right], still[right])
        assertContentEquals(first, render(CollectorFrame.at(0, 11, CollectorMotion.STANDARD)))
    }

    @Test
    fun `a completed frame matches the Wrapped export including text in both formats`() {
        val density = Density(1f, 1f)
        val direction = LayoutDirection.Ltr
        val measurer = TextMeasurer(createFontFamilyResolver(), density, direction)
        val model = WrappedRenderModel(
            kicker = "World Heritage",
            title = "Historic Centre of Kraków",
            titleDetail = null,
            heroValue = "7 / 15",
            heroLabel = "Sites visited",
            tiles = emptyList(),
            progress = 7f / 15f,
            palette = palette,
            badge = null,
            brand = "Tripventory"
        )
        for (format in WrappedFormat.entries) {
            val width = format.widthPx
            val height = format.heightPx
            val size = Size(width.toFloat(), height.toFloat())
            val layout = layoutWrappedSlide(model, measurer, size.width, size.height, density, direction, fonts = null)
            val animated = ImageBitmap(width, height)
            CanvasDrawScope().draw(density, direction, Canvas(animated), size) {
                drawCollectorCard(model.palette, layout, CollectorFrame.at(10, 11, CollectorMotion.STANDARD))
            }
            assertContentEquals(
                renderWrappedBitmap(model, format, measurer, fonts = null).pixels(),
                animated.pixels(),
                format.name
            )
        }
    }

    @Test
    fun `Atlas Cover keeps all three statistics and the scope in both formats`() {
        val density = Density(1f, 1f)
        val direction = LayoutDirection.Ltr
        val measurer = TextMeasurer(createFontFamilyResolver(), density, direction)
        val labels = listOf("Odwiedzone kraje", "Odwiedzone lotniska", "Ukończone kolekcje", "Zakres")
        val model = WrappedRenderModel(
            kicker = "Okładka atlasu", title = "Aleksandra Katarzyna Podróżniczka", titleDetail = null,
            heroValue = null, heroLabel = null,
            tiles = labels.mapIndexed { i, label -> WrappedTile(label, if (i == 3) "Cały okres" else "123", wide = i == 3) },
            palette = palette, badge = null, brand = "Tripventory",
            rings = AtlasRingDomain.entries.map { AtlasRing(it, 5, 10, null) }
        )
        for (format in WrappedFormat.entries) {
            val result = layoutWrappedSlide(model, measurer, format.widthPx.toFloat(), format.heightPx.toFloat(), density, direction, null)
            assertNotNull(result.emblem, format.name)
            assertTrue(labels.all { label -> result.texts.any { it.text == label } }, format.name)
            assertTrue(result.texts.all { it.y + it.layout.size.height <= format.heightPx }, format.name)
        }
    }

    @Test
    fun `Worldmark is transparent and all seven languages keep the emblem and cover totals in both formats`() {
        val rings = AtlasRingDomain.entries.mapIndexed { i, d -> AtlasRing(d, i + 10, 30, null) }
        val pixels = renderWorldmarkBitmap(rings).pixels()
        assertEquals(0, pixels.first() ushr 24)
        assertTrue(pixels.any { (it ushr 24) > 0 })
        val density = Density(1f, 1f)
        val direction = LayoutDirection.Ltr
        val measurer = TextMeasurer(createFontFamilyResolver(), density, direction)
        val cover = WrappedSlide(WrappedSlideKind.ATLAS_COVER, lines = listOf(
            WrappedLine("wrapped.line.lens", WrappedValue.TextKey("wrapped.lifetime"), WrappedLineKind.FIGURE)
        ), rings = rings)
        val worldmark = cover.copy(kind = WrappedSlideKind.WORLDMARK)
        for (language in UiLanguages.supported) {
            val strings = UiStrings(language)
            for (format in WrappedFormat.entries) {
                for (slide in listOf(cover, worldmark)) {
                    val model = slide.toRenderModel(strings, "Aleksandra Katarzyna Podróżniczka", AtlasRingDomain.entries.take(3).toSet())
                    val result = layoutWrappedSlide(model, measurer, format.widthPx.toFloat(), format.heightPx.toFloat(), density, direction, null)
                    val context = "${language.code} ${format.name} ${slide.kind}"
                    assertNotNull(result.emblem, context)
                    assertTrue(model.tiles.all { tile -> result.texts.any { it.text == tile.label } }, context)
                    assertTrue(result.texts.all { it.y + it.layout.size.height <= format.heightPx }, context)
                }
            }
        }
    }

    @Test
    fun `Wrapped atlas retains all facts and stamp captions in both formats at double text scale`() {
        val density = Density(1f, 2f)
        val direction = LayoutDirection.Ltr
        val measurer = TextMeasurer(createFontFamilyResolver(), density, direction)
        val date = WrappedLine("wrapped.line.year", WrappedValue.Year(2024), WrappedLineKind.DATE)
        val counts = listOf("wrapped.line.places_visited", "wrapped.line.new_ink", "explore.ledger_kpi_fulfilled",
            "wrapped.line.unplaced", "wrapped.line.unplaced_dreams").map {
            WrappedLine(it, WrappedValue.Count(123), WrappedLineKind.FIGURE)
        }
        val name = WrappedLine("explore.ledger_rarest", WrappedValue.Text("Test Mountain"), WrappedLineKind.NAME)
        val facts = WrappedSlide(WrappedSlideKind.EXPLORE, subject = date, lines = counts + name)
        val sheet = WrappedSlide(WrappedSlideKind.STAMP_SHEET, subject = date, lines = emptyList(),
            stamps = List(6) { WrappedStamp("Test $it", null, "LANDMARK", null, null) })
        for (locale in UiLanguages.supported) {
            val strings = UiStrings(locale)
            for (format in WrappedFormat.entries) {
                for (widthPx in listOf(264f, 320f, 1080f)) {
                    val heightPx = widthPx * format.heightPx / format.widthPx
                    fun layout(card: WrappedSlide) = layoutWrappedSlide(
                        card.toRenderModel(strings), measurer, widthPx, heightPx, density, direction, null,
                    )
                    val summary = layout(facts)
                    assertTrue(facts.lines.all { row -> summary.texts.any { it.text == strings.text(row.labelKey) } })
                    val page = layout(sheet)
                    assertEquals(6, page.stamps.size)
                    assertTrue(page.stamps.all { it.rect.width > 0 && it.rect.bottom < heightPx })
                    assertTrue(sheet.stamps.all { stamp -> page.texts.any { it.text == stamp.name } })
                    assertTrue((page.texts + summary.texts).all { it.y >= 0 && it.y + it.layout.size.height <= heightPx })
                }
            }
        }
    }

    private fun render(frame: CollectorFrame = CollectorFrame.Still): IntArray {
        val bitmap = ImageBitmap(width, height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(width.toFloat(), height.toFloat())) {
            drawCollectorCard(palette, layout, frame, drawTexts = false)
        }
        return bitmap.pixels()
    }

    private fun ImageBitmap.pixels(): IntArray = IntArray(width * height).also { readPixels(it) }
}
