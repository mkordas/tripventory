package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.compose.accent
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRings

/** Colour of a ring with no rarest item (nothing collected yet, or no rarity known). */
private val NEUTRAL = Color(0xFF9FB3C8)

/**
 * Draws the Worldmark (TV-351): concentric rings, outermost first, in the fixed domain order. A known share is a faint track with a
 * clockwise arc from 12 o'clock in the colour of the rarest item; a known zero is the empty track; an unknown figure or denominator
 * is a dashed outline for unknown denominator or a dotted outline for unknown count, distinct from a known zero. [scale] is slide px per design px (1 for a small mark).
 */
internal fun DrawScope.drawWorldmark(
    rings: List<AtlasRing>, center: Offset, radius: Float, scale: Float, trackAlpha: Float = 0.28f
) {
    if (rings.isEmpty() || radius <= 0f) return
    val band = radius * 0.62f / rings.size
    val stroke = (band * 0.62f).coerceAtLeast(1.5f * scale)
    rings.forEachIndexed { i, ring ->
        drawWorldmarkRing(ring, i, rings.size, center, radius, stroke, scale, trackAlpha)
    }
    // A restrained compass mark makes the centre recognisable even at avatar size; it encodes no additional fact.
    val needle = radius * 0.13f
    val ink = rings.mapNotNull { it.tier }.maxOrNull()?.accent() ?: NEUTRAL
    drawLine(ink, center - Offset(0f, needle), center + Offset(0f, needle), strokeWidth = stroke * 0.45f, cap = StrokeCap.Round)
    drawLine(ink, center - Offset(needle * 0.65f, 0f), center + Offset(needle * 0.65f, 0f), strokeWidth = stroke * 0.3f, cap = StrokeCap.Round)
    drawCircle(ink, radius = stroke * 0.38f, center = center)
}

internal fun DrawScope.drawWorldmarkRing(
    ring: AtlasRing, i: Int, count: Int, center: Offset, radius: Float, stroke: Float, scale: Float, trackAlpha: Float
) {
    val r = radius * AtlasRings.radiusFraction(i, count) - stroke * 0.65f
    if (r <= 0f) return
    val topLeft = Offset(center.x - r, center.y - r)
    val box = Size(2f * r, 2f * r)
    val color = ring.tier?.accent() ?: NEUTRAL
    val fraction = ring.fraction
    if (fraction == null) {
        // An unknown count is dotted; a known count with no denominator is dashed.
        val outlineWidth = maxOf(2f * scale, stroke * 0.28f)
        val pattern = if (ring.collected == null) floatArrayOf(outlineWidth * 0.25f, outlineWidth * 2.2f)
            else floatArrayOf(outlineWidth * 2.7f, outlineWidth * 1.7f)
        drawCircle(color.copy(alpha = 0.85f), r, center, style = Stroke(outlineWidth,
            cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(pattern)))
    } else {
        drawCircle(NEUTRAL.copy(alpha = trackAlpha), r, center, style = Stroke(stroke))
        if (ring.sweepDegrees > 0f) {
            val cap = if (ring.sweepDegrees >= AtlasRing.FULL_TURN) StrokeCap.Butt else StrokeCap.Round
            drawArc(color.copy(alpha = 0.16f), -90f, ring.sweepDegrees, false, topLeft, box, style = Stroke(stroke * 1.3f, cap = cap))
            drawArc(color, -90f, ring.sweepDegrees, false, topLeft, box, style = Stroke(stroke, cap = cap))
        }
    }
}

/** A square avatar/emblem with untouched transparent pixels outside the rings. */
internal fun renderWorldmarkBitmap(rings: List<AtlasRing>): ImageBitmap {
    val size = 1080
    val bitmap = ImageBitmap(size, size, hasAlpha = true)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(size.toFloat(), size.toFloat())) {
        drawWorldmark(rings, center, size * 0.44f, 1f)
    }
    return bitmap
}
