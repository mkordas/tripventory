package io.tripventory.compose.motion

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.inter_bold
import io.tripventory.compose.resources.inter_extrabold
import io.tripventory.compose.resources.inter_medium
import org.jetbrains.compose.resources.Font

/** The card typeface (Inter, subset to the languages of the app, bundled under `composeResources/font`). */
@Composable
internal fun collectorFontFamily(): FontFamily = FontFamily(
    Font(Res.font.inter_medium, FontWeight.Medium),
    Font(Res.font.inter_bold, FontWeight.Bold),
    Font(Res.font.inter_extrabold, FontWeight.ExtraBold)
)

internal object CollectorTextTokens {
    val Muted = Color(0xFFB9C4D6)
    val Closed = Color(0xFFFFC857)
    val Ink = Color(0xFF0B1220)
    val Overflow = TextOverflow.Ellipsis
}

/** Fits the shared card typeface in a pixel budget and ellipsizes anything that still exceeds it. */
internal class CollectorTextMeasurer(
    private val measurer: TextMeasurer,
    private val density: Density,
    private val direction: LayoutDirection,
    private val fonts: FontFamily?,
    private val scale: Float
) {
    fun place(
        value: String, px: Float, color: Color, weight: FontWeight, maxLines: Int, x: Float, y: Float, w: Float,
        align: TextAlign = TextAlign.Center, spacing: Float = 0f, fit: Boolean = false
    ): PlacedText {
        val style = with(density) {
            TextStyle(color = color, fontSize = (px * scale).toSp(), fontWeight = weight, textAlign = align, letterSpacing = (spacing * scale).toSp(), fontFamily = fonts)
        }
        val maxW = w.toInt().coerceAtLeast(1)
        val layout = measurer.measure(
            value, style, overflow = CollectorTextTokens.Overflow, maxLines = maxLines, layoutDirection = direction, density = density,
            constraints = Constraints(maxWidth = maxW, minWidth = if (!fit) maxW else 0)
        )
        return PlacedText(layout, x, y, value, style, if (fit) layout.size.width.toFloat() else w, maxLines)
    }

    /** Single-line font size in design pixels, bounded below by [minFactor] of [px]. */
    fun fitPx(value: String, px: Float, w: Float, weight: FontWeight, minFactor: Float = 0.5f): Float {
        if (value.isEmpty() || w <= 0f) return px
        val style = with(density) { TextStyle(fontSize = (px * scale).toSp(), fontWeight = weight, fontFamily = fonts) }
        val natural = measurer.measure(value, style, softWrap = false, maxLines = 1, layoutDirection = direction, density = density).size.width
        return if (natural <= w) px else (px * w / natural * 0.97f).coerceAtLeast(px * minFactor)
    }
}
