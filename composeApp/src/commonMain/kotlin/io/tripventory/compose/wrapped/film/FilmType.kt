package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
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

/** The type, the figures and the signature that every film of the studio shares. Each text is measured once, in units of a picture 1080 wide. */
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
        /** Every film is drawn in units of this picture. */
        const val W = 1080f
        const val H = 1920f
        const val WIDTH = 832f
        private val UNIT = Density(1f, 1f)
        private val NAME_SIZES = listOf(128f, 110f, 94f, 78f)
    }
}
