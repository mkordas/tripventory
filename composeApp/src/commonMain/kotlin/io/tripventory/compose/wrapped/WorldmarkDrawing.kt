package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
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
 * is a dashed outline, so "nothing yet" and "not known" never look alike. [scale] is slide px per design px (1 for a small mark).
 */
internal fun DrawScope.drawWorldmark(rings: List<AtlasRing>, center: Offset, radius: Float, scale: Float) {
    if (rings.isEmpty() || radius <= 0f) return
    val band = radius * 0.62f / rings.size
    val stroke = (band * 0.62f).coerceAtLeast(1.5f * scale)
    rings.forEachIndexed { i, ring ->
        val r = radius * AtlasRings.radiusFraction(i, rings.size) - stroke / 2f
        if (r <= 0f) return@forEachIndexed
        val topLeft = Offset(center.x - r, center.y - r)
        val box = Size(2f * r, 2f * r)
        val color = ring.tier?.accent() ?: NEUTRAL
        val fraction = ring.fraction
        if (fraction == null) {
            drawCircle(color.copy(alpha = 0.7f), r, center, style = Stroke(maxOf(2f * scale, stroke * 0.22f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f * scale, 8f * scale))))
        } else {
            drawCircle(Color.White.copy(alpha = 0.14f), r, center, style = Stroke(stroke))
            if (ring.sweepDegrees > 0f) drawArc(color, -90f, ring.sweepDegrees, false, topLeft, box, style = Stroke(stroke, cap = if (ring.sweepDegrees >= AtlasRing.FULL_TURN) StrokeCap.Butt else StrokeCap.Round))
        }
    }
}
