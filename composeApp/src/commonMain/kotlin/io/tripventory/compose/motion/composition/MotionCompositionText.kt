package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import io.tripventory.compose.motion.CollectorTextTokens
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.shared.domain.motion.MotionTextStyle

/** Layout uses the bundled collector fonts at design size and stays fixed as tracks animate. */
internal class MotionCompositionText(
    spans: List<ResolvedMotionSpan>,
    private val box: Rect,
    env: MotionSceneEnvironment,
    ink: Color,
    accent: Color,
    fontHeightRatio: Float = 0.53f,
) {
    private val highlighted = spans.any { it.style == MotionTextStyle.HIGHLIGHT }
    private val normal: TextLayoutResult
    private val accentLayout: TextLayoutResult?

    init {
        val constraints = Constraints(
            minWidth = box.width.toInt(), maxWidth = box.width.toInt(), maxHeight = box.height.toInt(),
        )
        fun measure(px: Float, color: Color): TextLayoutResult {
            val text = buildAnnotatedString {
                for (span in spans) {
                    val weight = if (span.style == MotionTextStyle.BODY) FontWeight.Medium else FontWeight.Bold
                    withStyle(SpanStyle(color = if (span.style == MotionTextStyle.HIGHLIGHT) color else ink, fontWeight = weight)) {
                        append(span.text)
                    }
                }
            }
            return env.measurer.measure(
                text,
                TextStyle(
                    fontSize = with(env.density) { px.toSp() },
                    fontFamily = env.fonts, textAlign = TextAlign.Center,
                ),
                overflow = CollectorTextTokens.Overflow,
                constraints = constraints, density = env.density, layoutDirection = env.direction,
            )
        }
        var px = (box.height * fontHeightRatio).coerceIn(12f, 84f)
        var candidate = measure(px, ink)
        repeat(5) {
            if (candidate.hasVisualOverflow && px > 12f) {
                px = (px * 0.75f).coerceAtLeast(12f)
                candidate = measure(px, ink)
            }
        }
        normal = candidate
        accentLayout = if (highlighted) measure(px, accent) else null
    }

    fun draw(scope: DrawScope, highlight: Float) = with(scope) {
        val origin = Offset(box.left, box.top + (box.height - normal.size.height) / 2f)
        val accent = accentLayout
        when {
            accent == null || highlight <= 0f -> drawText(normal, topLeft = origin)
            highlight >= 1f -> drawText(accent, topLeft = origin)
            else -> {
                val boundary = box.left + box.width * highlight
                clipRect(box.left, box.top, boundary, box.bottom) { drawText(accent, topLeft = origin) }
                clipRect(boundary, box.top, box.right, box.bottom) { drawText(normal, topLeft = origin) }
            }
        }
    }

    val width: Int get() = normal.size.width
    val height: Int get() = normal.size.height
    val hasVisualOverflow: Boolean get() = normal.hasVisualOverflow
}
