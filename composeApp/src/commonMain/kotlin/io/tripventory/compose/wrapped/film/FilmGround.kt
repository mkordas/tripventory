package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.tripventory.compose.wrapped.YearMapPalette

/**
 * What every film on the flat map shares: the quiet world with its relief and light, and the paper with figures cut out of
 * it. "My year on the map" and the film of a Google Timeline stand on the same ground, so they look like one studio.
 */
internal object FilmGround {
    const val W = 1080f
    const val H = 1920f
    val PICTURE = Size(W, H)
    private const val LIGHT = 820f
    private val P = YearMapPalette

    /** The part of the map that the picture shows, with a little around it. */
    fun visible(matrix: Matrix): Rect = Matrix(matrix.values.copyOf()).apply { invert() }.map(Rect(-20f, -20f, W + 20f, H + 20f))

    /** 0 on the whole world, 1 close to a region. */
    fun closeness(scale: Double, world: Double): Float = ((scale - world) / 900).coerceIn(0.0, 1.0).toFloat()

    /** Sea, graticule, land and light. [cover] is 1 where the map is seen through the figures of the opening. */
    fun DrawScope.drawGround(geometry: YearMapGeometry, scale: Double, matrix: Matrix, view: Rect, close: Float, cover: Float, lit: Offset, panes: FilmPanes? = null) {
        pane(panes, "sea", cover, Rect(Offset.Zero, PICTURE)) {
            drawRect(Brush.verticalGradient(listOf(lerp(P.inkLight, P.windowTop, cover), lerp(P.ocean, P.windowTop, cover), lerp(P.ink, P.windowBottom, cover)), 0f, H), size = PICTURE)
        }
        val pixel = (1 / scale).toFloat()
        val world = geometry.world(scale, view)
        withTransform({ transform(matrix) }) {
            drawPath(geometry.graticule, P.graticule.copy(alpha = 0.10f), style = Stroke(1.6f * pixel))
            // Relief: a shadow away from the light, a lit coast towards it.
            translate((2.5f + 7 * close) * pixel, (3.5f + 10 * close) * pixel) { for (tile in world) drawPath(tile.path, Color.Black.copy(alpha = 0.34f)) }
            for (tile in world) drawPath(tile.outline, P.coast.copy(alpha = 0.75f), style = Stroke((1.4f + 3.2f * close) * pixel, join = StrokeJoin.Round))
            for (tile in world) drawPath(tile.path, lerp(P.land, P.windowLand, cover))
            for (tile in world) drawPath(tile.outline, P.ink.copy(alpha = 0.42f + 0.15f * close), style = Stroke((0.7f + 0.7f * close) * pixel, join = StrokeJoin.Round))
        }
        // It falls on the land and the sea alike, so a coast does not drown where the picture is brightest. Only its own circle is painted.
        val glow = Rect(lit, LIGHT).intersect(Rect(Offset.Zero, PICTURE))
        if (!glow.isEmpty) pane(panes, "glow", lit, glow) { drawRect(Brush.radialGradient(0f to P.light.copy(alpha = 0.31f), 0.35f to P.light.copy(alpha = 0.155f), 1f to Color.Transparent, center = lit, radius = LIGHT), glow.topLeft, glow.size) }
    }

    /** Paper with [cut] out of it. The point inside the widest stroke stays in place while everything around it leaves the picture. */
    fun DrawScope.drawCutPaper(cut: YearMapDigits.Cut, paper: Path, opened: Float, alpha: Float) {
        withTransform({ scale(opened, opened, cut.pivot) }) {
            val near = (1 - (opened - 1) / 2.5f).coerceIn(0f, 1f)
            if (near > 0f) clipPath(cut.path) {
                // The thickness of the paper: a soft shadow along the edge that faces the light.
                for (i in 1..7) translate(1.6f * i, 2.2f * i) { drawPath(paper, Color.Black.copy(alpha = 0.085f * near * alpha)) }
            }
            drawPath(paper, Brush.verticalGradient(listOf(P.inkLight, P.ink, P.ink), 0f, H), alpha)
            if (near > 0f) drawPath(cut.path, P.returningEdge.copy(alpha = 0.34f * near * alpha), style = Stroke(2f))
        }
    }

    /** Quiet ground for the words, top and bottom; the map stays clean between them. */
    fun DrawScope.drawWordShade(open: Float, deep: Float, reach: Float, bottom: Float, panes: FilmPanes? = null) {
        pane(panes, "top", open to reach, Rect(0f, 0f, W, reach)) { drawRect(Brush.verticalGradient(0f to P.ink.copy(alpha = 0.94f * open), deep to P.ink.copy(alpha = 0.74f * open), 1f to Color.Transparent, startY = 0f, endY = reach), size = Size(W, reach)) }
        pane(panes, "bottom", open to bottom, Rect(0f, bottom, W, H)) { drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.19f to P.ink.copy(alpha = 0.74f * open), 1f to P.ink.copy(alpha = 0.97f * open), startY = bottom, endY = H), Offset(0f, bottom), Size(W, H - bottom)) }
    }
}

/** Type of the films, measured once per text in units of a picture 1080 wide. */
internal class FilmType(private val measurer: TextMeasurer, private val fonts: TravelFilmFonts) {
    private val texts = HashMap<String, TextLayoutResult>()

    fun text(value: String, size: Float, weight: FontWeight, color: Color, width: Float): TextLayoutResult = texts.getOrPut("$value|$size|${weight.weight}|${color.value}") {
        measurer.measure(value, TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = fonts.text, letterSpacing = (-0.01f).em),
            TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = width.toInt()), density = UNIT)
    }

    /** Figures of one width, so a running number does not shake. */
    fun figure(value: String, size: Float, color: Color): TextLayoutResult = texts.getOrPut("#$value|$size|${color.value}") {
        measurer.measure(value, TextStyle(color = color, fontSize = size.sp, fontWeight = FontWeight.Black, fontFamily = fonts.display, letterSpacing = (-0.03f).em,
            fontFeatureSettings = "tnum"), softWrap = false, maxLines = 1, density = UNIT)
    }

    /** The largest listed size at which the whole [value] fits on one line; long names become smaller, never cut. */
    fun fitted(value: String, sizes: List<Float>, width: Float): TextLayoutResult = texts.getOrPut("~$value|$width|${sizes.first()}") {
        fun at(size: Float) = measurer.measure(value, TextStyle(color = YearMapPalette.type, fontSize = size.sp, fontWeight = FontWeight.ExtraBold, fontFamily = fonts.text, letterSpacing = (-0.03f).em),
            softWrap = false, maxLines = 1, density = UNIT)
        sizes.map(::at).firstOrNull { it.size.width <= width } ?: at(sizes.last()).let { at(sizes.last() * width / it.size.width * 0.99f) }
    }

    fun DrawScope.center(text: TextLayoutResult, y: Float, alpha: Float, x: Float = 540f) = put(text, x - text.size.width / 2f, y, alpha)

    /** [y] is the baseline. */
    fun DrawScope.put(text: TextLayoutResult, x: Float, y: Float, alpha: Float) {
        if (alpha > 0f) drawText(text, topLeft = Offset(x, y - text.firstBaseline), alpha = alpha.coerceAtMost(1f))
    }

    /** Long names take two lines instead of shrinking until nobody can read them. */
    fun DrawScope.name(value: String, alpha: Float, width: Float = WIDTH) {
        val one = fitted(value, NAME_SIZES, width)
        if (one.layoutInput.style.fontSize.value >= NAME_SIZES.last() * 0.9f || ' ' !in value) { center(one, 436f, alpha); return }
        val cuts = value.indices.filter { value[it] == ' ' }
        val cut = cuts.minBy { kotlin.math.abs(it - value.length / 2) }
        center(fitted(value.substring(0, cut), listOf(64f, 56f, 48f), width), 388f, alpha)
        center(fitted(value.substring(cut + 1), listOf(64f, 56f, 48f), width), 452f, alpha)
    }

    /** The mark and the word Tripventory under the last picture. */
    fun DrawScope.signature(mark: ImageBitmap?, alpha: Float, baseline: Float = 1486f) {
        val name = texts.getOrPut("sign") { measurer.measure(TravelFilmPainter.WORDMARK, TextStyle(color = YearMapPalette.type, fontSize = 44.sp, fontWeight = FontWeight.Black, fontFamily = fonts.display, letterSpacing = (-0.03f).em), softWrap = false, density = UNIT) }
        val start = 540f - (62f + 16f + name.size.width) / 2
        mark?.let { drawImage(it, dstOffset = IntOffset(start.toInt(), (baseline - 46).toInt()), dstSize = IntSize(62, 59), alpha = alpha, filterQuality = FilterQuality.High) }
        put(name, start + 78f, baseline, alpha)
    }

    companion object {
        const val WIDTH = 832f
        private val UNIT = Density(1f, 1f)
        private val NAME_SIZES = listOf(128f, 110f, 94f, 78f)
    }
}
