package io.tripventory.compose.motion

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import io.tripventory.compose.wrapped.drawWorldmark

/** Static cards and frame-index previews share the same geometry, paint and measured text. */
internal fun DrawScope.drawCollectorCard(
    palette: CollectorPalette,
    layout: CollectorLayout,
    frame: CollectorFrame = CollectorFrame.Still,
    drawTexts: Boolean = true
) {
    val s = layout.scale
    val margin = CollectorLayoutTokens.frameMargin(s)
    val accent = palette.accent
    val border = RoundRect(Rect(Offset(margin, margin), Size(size.width - 2 * margin, size.height - 2 * margin)), CornerRadius(56f * s))
    drawRect(Brush.verticalGradient(listOf(palette.top, palette.bottom)))
    clipPath(Path().apply { addRoundRect(border) }) {
        val center = Offset(size.width / 2f, size.height * 0.2f)
        // Soft glow and fine rings behind the header, plus a dashed flight path: all stay inside the frame.
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.32f), Color.Transparent), center = center, radius = size.width * 0.75f), radius = size.width * 0.75f, center = center)
        for (i in 1..4) drawCircle(Color.White.copy(alpha = 0.05f), radius = size.width * (0.18f + 0.16f * i), center = center, style = Stroke(2f * s))
        val path = Path().apply {
            moveTo(margin, size.height * 0.30f)
            quadraticTo(size.width / 2f, size.height * 0.04f, size.width - margin, size.height * 0.30f)
        }
        drawPath(path, accent.copy(alpha = 0.22f), style = Stroke(3f * s, pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f * s, 14f * s))))
    }
    drawRoundRect(Brush.verticalGradient(listOf(accent.copy(alpha = 0.9f), accent.copy(alpha = 0.25f))), Offset(margin, margin), Size(border.width, border.height), CornerRadius(56f * s), style = Stroke(5f * s))
    layout.shapes.forEach { shape ->
        if (shape.role == ShapeRole.FILL && frame != CollectorFrame.Still) {
            if (frame.fillPermille > 0) {
                val r = shape.rect
                clipRect(r.left, r.top, frame.fillRight(r), r.bottom) { drawCollectorShape(shape, accent, s) }
            }
        } else {
            drawCollectorShape(shape, accent, s)
        }
    }
    layout.emblem?.let { drawWorldmark(it.rings, Offset(it.centerX, it.centerY), it.radius, layout.scale) }
    layout.stamps.forEach { drawStamp(it) }
    if (drawTexts) layout.texts.forEach { drawText(it.layout, topLeft = Offset(it.x, it.y)) }
}

internal fun DrawScope.drawCollectorShape(shape: PlacedShape, accent: Color, s: Float) {
    val r = shape.rect
    val radius = CornerRadius(shape.radius)
    when (shape.role) {
        ShapeRole.CORNER_MARK -> {
            // The Worldmark in miniature: nested rings around a solid core, drawn without any travel data.
            val outer = minOf(r.width, r.height) / 2f
            listOf(1f to 0.45f, 0.68f to 0.7f, 0.38f to 0.95f).forEach { (size, alpha) ->
                drawCircle(accent.copy(alpha = alpha), outer * size, r.center, style = Stroke(3f * s))
            }
            drawCircle(accent, outer * 0.12f, r.center)
        }
        ShapeRole.LOGO -> drawRoundRect(Brush.linearGradient(listOf(Color.White, accent), r.topLeft, r.bottomRight), r.topLeft, r.size, radius)
        ShapeRole.PILL -> {
            drawRoundRect(accent.copy(alpha = 0.14f), r.topLeft, r.size, radius)
            drawRoundRect(accent.copy(alpha = 0.7f), r.topLeft, r.size, radius, style = Stroke(2f * s))
        }
        ShapeRole.RULE -> drawRoundRect(accent, r.topLeft, r.size, radius)
        ShapeRole.TILE -> {
            drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.13f), Color.White.copy(alpha = 0.05f)), startY = r.top, endY = r.bottom), r.topLeft, r.size, radius)
            drawRoundRect(accent.copy(alpha = 0.22f), r.topLeft, r.size, radius, style = Stroke(2f * s))
        }
        ShapeRole.TRACK -> drawRoundRect(Color.White.copy(alpha = 0.12f), r.topLeft, r.size, radius)
        ShapeRole.FILL -> drawRoundRect(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.65f), accent), startX = r.left, endX = r.right), r.topLeft, r.size, radius)
        ShapeRole.BADGE -> drawRoundRect(accent, r.topLeft, r.size, radius)
        ShapeRole.BAR -> drawRoundRect(accent.copy(alpha = 0.45f), r.topLeft, r.size, radius)
        ShapeRole.BAR_TOP -> drawRoundRect(Brush.verticalGradient(listOf(accent, accent.copy(alpha = 0.7f)), startY = r.top, endY = r.bottom), r.topLeft, r.size, radius)
        ShapeRole.FOOTER -> drawRoundRect(accent.copy(alpha = 0.4f), r.topLeft, r.size, radius)
    }
}
