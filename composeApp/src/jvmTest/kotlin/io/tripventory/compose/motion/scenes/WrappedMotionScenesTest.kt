package io.tripventory.compose.motion.scenes

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.compose.wrapped.BarRow
import io.tripventory.compose.wrapped.RankRow
import io.tripventory.compose.wrapped.WrappedRenderModel
import io.tripventory.compose.wrapped.layoutWrappedSlide
import io.tripventory.compose.motion.drawCollectorCard
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class WrappedMotionScenesTest {
    private val density = Density(1f, 1f)
    private val dens get() = density
    private val env by lazy { MotionSceneEnvironment(MotionSceneTestText, TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), density, null) }
    private val palette = CollectorPalette(Color(0xFF06222E), Color(0xFF0B4A55), Color(0xFF5EEAD4))

    @BeforeTest fun backend() = registerSkikoComposeImplementation()
    @AfterTest fun clear() = clearSkikoComposeImplementation()

    private fun model(rank: List<RankRow> = emptyList(), bars: List<BarRow> = emptyList(), title: String? = "Top airports") = WrappedRenderModel(
        kicker = "Flights", title = title, titleDetail = null, heroValue = null, heroLabel = null, tiles = emptyList(),
        rank = rank, bars = bars, progress = null, palette = palette, badge = null, brand = "Tripventory",
    )

    private val ranking = (1..10).map { RankRow(it, "Airport $it with a rather long name", "detail", "${100 - it}", (100 - it) / 100f) }
    private val series = (1..12).map { BarRow("M$it", (it * it).toLong()) }

    private fun render(w: Int, h: Int, reveal: Int, motion: CollectorMotion = CollectorMotion.STANDARD, draw: DrawScope.(WrappedMotionFrame) -> Unit): IntArray {
        // progress p gives reveal min(1000, p*5/3); pick p so reveal is the requested value.
        val frame = WrappedMotionFrame(if (reveal >= 1000) 600 else (reveal * 3 / 5), 1000, motion)
        val bitmap = ImageBitmap(w, h)
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(w.toFloat(), h.toFloat())) { draw(frame) }
        return IntArray(w * h).also { bitmap.readPixels(it) }
    }

    private val sizes = listOf(108 to 192, 108 to 135)

    private fun check(name: String, scene: (DrawScope, WrappedMotionFrame) -> Unit) {
        sizes.forEach { (w, h) ->
            val first = render(w, h, 0) { scene(this, it) }
            val middle = render(w, h, 400) { scene(this, it) }
            val end = render(w, h, 1000) { scene(this, it) }
            assertNotEquals(first.toList(), middle.toList(), "$name $w x $h first vs middle")
            assertNotEquals(middle.toList(), end.toList(), "$name $w x $h middle vs end")
            assertContentEquals(end, render(w, h, 1000) { scene(this, it) }, "$name deterministic")
            assertContentEquals(middle, render(w, h, 400) { scene(this, it) }, "$name seek deterministic")
            val reduced = render(w, h, 0, CollectorMotion.REDUCED) { scene(this, it) }
            assertContentEquals(end, reduced, "$name reduced motion is the final frame")
        }
    }

    @Test fun `card scene frames`() = check("card") { s, f -> WrappedCardScene(env).draw(s, model(ranking, series), f) }

    @Test fun `ranked list scene frames`() = check("ranked") { s, f -> RankedListScene(env).draw(s, model(rank = ranking), f) }

    @Test fun `chart scene frames`() = check("chart") { s, f -> ChartScene(env).draw(s, model(bars = series), f) }

    @Test
    fun `empty and degenerate data draws safely`() {
        val nan = listOf(RankRow(1, null, null, "0", Float.NaN))
        val zeros = listOf(BarRow(null, 0), BarRow("b", 0))
        sizes.forEach { (w, h) ->
            listOf(0, 500, 1000).forEach { r ->
                render(w, h, r) { RankedListScene(env).draw(this, model(), it) }
                render(w, h, r) { RankedListScene(env).draw(this, model(rank = nan, title = null), it) }
                render(w, h, r) { ChartScene(env).draw(this, model(), it) }
                render(w, h, r) { ChartScene(env).draw(this, model(bars = zeros), it) }
                render(w, h, r) { WrappedCardScene(env).draw(this, model(title = null), it) }
            }
        }
    }

    @Test
    fun `card scene final frame equals the static slide and header is a layout prefix`() {
        val m = model(rank = ranking.take(5), bars = series)
        val staticSlide = render(108, 192, 1000) {
            val layout = layoutWrappedSlide(m.copy(rank = WrappedMotionMath.rankRows(m.rank)), env.measurer, 108f, 192f, dens, LayoutDirection.Ltr, null)
            drawCollectorCard(palette, layout)
        }
        assertContentEquals(staticSlide, render(108, 192, 1000) { WrappedCardScene(env).draw(this, m, it) })
        val full = layoutWrappedSlide(m, env.measurer, 108f, 192f, density, LayoutDirection.Ltr, null)
        val head = layoutWrappedSlide(m.copy(tiles = emptyList(), rank = emptyList(), bars = emptyList(), progress = null), env.measurer, 108f, 192f, density, LayoutDirection.Ltr, null)
        head.shapes.forEachIndexed { i, sh -> assertTrue(sh.role == full.shapes[i].role && sh.rect == full.shapes[i].rect) }
        head.texts.forEachIndexed { i, t -> assertTrue(t.text == full.texts[i].text && t.y == full.texts[i].y) }
    }

    @Test
    fun `scene opacity dims the frame`() {
        val m = model(rank = ranking)
        fun at(opacity: Int): IntArray {
            val bitmap = ImageBitmap(108, 192)
            CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(bitmap), Size(108f, 192f)) {
                WrappedCardScene(env).draw(this, m, WrappedMotionFrame(600, opacity, CollectorMotion.STANDARD))
            }
            return IntArray(108 * 192).also { bitmap.readPixels(it) }
        }
        assertNotEquals(at(1000).toList(), at(400).toList())
        assertTrue(at(0).all { it == 0 })
    }
}
