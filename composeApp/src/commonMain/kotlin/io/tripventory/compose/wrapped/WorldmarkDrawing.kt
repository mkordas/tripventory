package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.compose.TripventoryDarkColors
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.compose.accent
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRings

internal fun AtlasRingDomain.orbitColor() = when (this) {
    AtlasRingDomain.COUNTRIES -> TripventoryDarkColors.tertiary
    AtlasRingDomain.AIRPORTS -> TripventoryDarkColors.primary
    AtlasRingDomain.PLACES -> TripventorySemanticColors.success
    AtlasRingDomain.AIRCRAFT -> TripventoryDarkColors.secondary
    AtlasRingDomain.SETS -> TripventoryDarkColors.onSurfaceVariant
}

/** Colour of a ring with no rarest item (nothing collected yet, or no rarity known). */
private val NEUTRAL = Color(0xFF9FB3C8)

/** Compact emblem. A slim continuous rail denotes a pending value, a full-width rail a known zero. */
internal fun DrawScope.drawWorldmark(
    rings: List<AtlasRing>, center: Offset, radius: Float, scale: Float, trackAlpha: Float = 0.28f, useDomainColors: Boolean = false
) {
    if (rings.isEmpty() || radius <= 0f) return
    val band = radius * 0.62f / rings.size
    val stroke = (band * 0.62f).coerceAtLeast(1.5f * scale)
    rings.forEachIndexed { i, ring ->
        val r = radius * AtlasRings.radiusFraction(i, rings.size) - stroke * 0.65f
        drawWorldmarkRing(ring, center, r, stroke, scale, trackAlpha,
            color = if (useDomainColors) ring.domain.orbitColor() else ring.tier?.accent() ?: NEUTRAL)
    }
    // A restrained compass mark makes the centre recognisable even at avatar size; it encodes no additional fact.
    val needle = radius * 0.13f
    val ink = if (useDomainColors) TripventoryDarkColors.tertiary else rings.mapNotNull { it.tier }.maxOrNull()?.accent() ?: NEUTRAL
    drawLine(ink, center - Offset(0f, needle), center + Offset(0f, needle), strokeWidth = stroke * 0.45f, cap = StrokeCap.Round)
    drawLine(ink, center - Offset(needle * 0.65f, 0f), center + Offset(needle * 0.65f, 0f), strokeWidth = stroke * 0.3f, cap = StrokeCap.Round)
    drawCircle(ink, radius = stroke * 0.38f, center = center)
}

internal fun DrawScope.drawWorldmarkRing(
    ring: AtlasRing, center: Offset, r: Float, stroke: Float, scale: Float, trackAlpha: Float, color: Color
) {
    if (r <= 0f) return
    val topLeft = Offset(center.x - r, center.y - r)
    val box = Size(2f * r, 2f * r)
    val fraction = ring.fraction
    if (fraction == null) {
        drawCircle(color.copy(alpha = 0.34f), r, center, style = Stroke(maxOf(scale, stroke * 0.32f)))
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
