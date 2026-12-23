package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.icons.CollectibleEmblems
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.CollectorPalette
import io.tripventory.compose.motion.CollectorTextMeasurer
import io.tripventory.compose.motion.CollectorTextTokens
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionSceneKind
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactValue

/** Shared look of the basic scenes (TV-503 tokens): palette, safe zone, fitted text. */
internal object MotionSceneStyle {
    val palette = CollectorPalette(Color(0xFF06222E), Color(0xFF0B4A55), Color(0xFF5EEAD4))
    // A coherent dark brand palette, with different accents per narrative phase.
    private val opening = CollectorPalette(Color(0xFF101A32), Color(0xFF243E62), Color(0xFFFFD597))
    private val collection = CollectorPalette(Color(0xFF202039), Color(0xFF3C3654), Color(0xFFFFD597))
    private val ranking = CollectorPalette(Color(0xFF14263D), Color(0xFF264D67), Color(0xFFA8DFFF))
    private val finale = CollectorPalette(Color(0xFF10283A), Color(0xFF144E49), Color(0xFF81E5BD))
    fun paletteFor(kind: MotionSceneKind): CollectorPalette = when (kind) {
        MotionSceneKind.HOOK -> opening
        MotionSceneKind.COLLECTION_REVEAL, MotionSceneKind.FLAG_GRID -> collection
        MotionSceneKind.COMPARISON, MotionSceneKind.RANKED_LIST -> ranking
        MotionSceneKind.END_CARD -> finale
        else -> palette
    }
    const val BRAND = "Tripventory"
    const val UNKNOWN = "—"
}

/** Decorative artwork uses the existing application vectors, not fabricated travel records. */
internal enum class MotionTravelArt { FLIGHT, GLOBE, SIGHT, COMPASS }

private object MotionTravelPaths {
    private fun paths(vector: ImageVector): List<Path> = buildList {
        fun walk(group: VectorGroup) {
            for (node in group) when (node) {
                is VectorPath -> add(node.pathData.toPath().also { it.fillType = node.pathFillType })
                is VectorGroup -> walk(node)
            }
        }
        walk(vector.root)
    }
    private val flight by lazy { paths(TripventoryIcons.Flight) }
    private val globe by lazy { paths(StatIcons.Public) }
    private val sight by lazy { paths(CollectibleEmblems.WorldIcons) }
    private val compass by lazy { paths(StatIcons.Explore) }
    fun of(art: MotionTravelArt) = when (art) {
        MotionTravelArt.FLIGHT -> flight
        MotionTravelArt.GLOBE -> globe
        MotionTravelArt.SIGHT -> sight
        MotionTravelArt.COMPASS -> compass
    }
}

/** Per-frame painter: one instance per draw call, nothing survives between frames. */
internal class MotionScenePainter(private val scope: DrawScope, private val env: MotionSceneEnvironment, val input: MotionFrameInput) {
    private val alpha = input.opacityPermille / 1000f
    val bounds: Rect = if (env.studioLayout) MotionSafeArea.REELS_V1.studioBounds(scope.size)
        else MotionSafeArea.REELS_V1.centeredBounds(scope.size)
    private val scale = MotionSafeArea.REELS_V1.bounds(scope.size).let { safe ->
        scope.size.width / 1080f * minOf(bounds.width / safe.width, bounds.height / safe.height)
    }
    private val measurer = CollectorTextMeasurer(env.measurer, env.density, env.direction, env.fonts, scale)
    private val reduced = input.motion == CollectorMotion.REDUCED

    /** Reveal finishes after 60 % of the scene so the final value is held on screen; reduced motion is fully revealed. */
    val revealPermille: Int get() = (input.progressPermille * 5 / 3).coerceAtMost(1000)
    val progress: Float get() = revealPermille / 1000f

    fun background() = with(scope) {
        val p = MotionSceneStyle.paletteFor(input.kind)
        drawRect(Brush.verticalGradient(listOf(p.top, p.bottom)), alpha = alpha)
    }

    /** Draws [value] top-down from [top] (design px), shrinking until it fits [maxLines]; returns the bottom y in px. */
    fun text(
        value: String, top: Float, startPx: Float, minPx: Float, weight: FontWeight, color: Color, maxLines: Int,
        reveal: Float = 1f, spacing: Float = 0f,
        left: Float = bounds.left, width: Float = bounds.width, align: TextAlign = TextAlign.Center,
        floor: Float = bounds.bottom,
    ): Float {
        if (floor <= top || width <= 0f) return top
        var px = startPx
        var placed = measurer.place(value, px, color, weight, maxLines, left, top, width, align, spacing)
        fun overflows() = placed.layout.hasVisualOverflow || top + placed.layout.size.height > floor
        while (overflows() && px > minPx) {
            px = (px * 0.88f).coerceAtLeast(minPx)
            placed = measurer.place(value, px, color, weight, maxLines, left, top, width, align, spacing)
        }
        val slide = if (reduced) 0f else ((1f - reveal) * 36f * scale).coerceAtMost((floor - top - placed.layout.size.height).coerceAtLeast(0f))
        with(scope) {
            clipRect(left, top, left + width, floor) {
                drawText(placed.layout, topLeft = Offset(placed.x, placed.y + slide), alpha = alpha * reveal)
            }
        }
        return (top + placed.layout.size.height).coerceAtMost(floor)
    }

    /** Quiet passport-like frame and orbit motif; decoration never represents a recorded route. */
    fun passportFrame() = with(scope) {
        val corner = px(38f)
        // The stroke is centered on its path. Keep even the thicker corner accents inside the safe area.
        val inset = px(4f)
        val frame = Rect(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
        if (frame.width <= 0f || frame.height <= 0f) return@with
        drawRoundRect(accent.copy(alpha = alpha * 0.30f), frame.topLeft,
            frame.size, CornerRadius(corner), style = Stroke(px(3f)))
        val length = px(68f)
        drawLine(accent.copy(alpha = alpha * 0.85f),
            Offset(frame.left + corner, frame.top), Offset(frame.left + corner + length, frame.top), px(5f))
        drawLine(accent.copy(alpha = alpha * 0.85f),
            Offset(frame.right - corner - length, frame.bottom), Offset(frame.right - corner, frame.bottom), px(5f))
    }

    fun orbit(center: Offset, radius: Float) = with(scope) {
        if (radius <= 0f) return@with
        val ink = accent.copy(alpha = alpha * 0.22f)
        // Warm light and sweeping editorial arcs, not a technical wireframe or a recorded route.
        drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = alpha * 0.16f), Color.Transparent),
            center, radius), radius, center)
        val top = Offset(center.x - radius, center.y - radius)
        val size = Size(radius * 2f, radius * 2f)
        drawArc(ink, 200f, 138f, false, top, size, style = Stroke(px(3f)))
        drawArc(ink, 18f, 118f, false, top, size, style = Stroke(px(2f)))
        val angle = -0.8f + progress * 0.6f
        val point = Offset(center.x + radius * kotlin.math.cos(angle), center.y + radius * kotlin.math.sin(angle))
        drawCircle(accent.copy(alpha = alpha), px(8f), point)
    }

    /** Common passport wordmark inside the safe area; no additional factual claim. */
    fun brand() {
        text(MotionSceneStyle.BRAND.uppercase(), bounds.top + bounds.height * 0.018f, 35f, 24f,
            FontWeight.Bold, accent, 1, spacing = 4f, floor = bounds.top + bounds.height * 0.10f)
    }

    /** Engraved travel motif, with a deterministic ornamental sweep and existing vector artwork. */
    fun travelArt(art: MotionTravelArt, center: Offset, radius: Float, strength: Float = 1f) = with(scope) {
        if (radius <= 0f) return@with
        clipRect(bounds.left, bounds.top, bounds.right, bounds.bottom) {
            val ink = accent.copy(alpha = alpha * 0.72f * strength)
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = alpha * 0.24f * strength), Color.Transparent),
                center, radius * 1.28f), radius * 1.28f, center)
            val top = Offset(center.x - radius, center.y - radius)
            val size = Size(radius * 2f, radius * 2f)
            drawCircle(accent.copy(alpha = alpha * 0.22f), radius, center, style = Stroke(px(2f)))
            drawCircle(accent.copy(alpha = alpha * 0.36f), radius * 0.88f, center,
                style = Stroke(px(2f), pathEffect = PathEffect.dashPathEffect(floatArrayOf(px(8f), px(6f)))))
            drawArc(ink, 210f, 145f, false, top, size, style = Stroke(px(4f)))
            val half = radius * 0.64f
            val angle = if (art == MotionTravelArt.FLIGHT) -32f + progress * 12f else -5f + progress * 5f
            withTransform({
                rotate(angle, center)
                translate(center.x - half, center.y - half)
                scale(half * 2f / 24f, half * 2f / 24f, Offset.Zero)
            }) {
                MotionTravelPaths.of(art).forEach { drawPath(it, ink) }
            }
            val theta = -0.8f + progress * 0.6f
            drawCircle(accent.copy(alpha = alpha * strength), px(7f),
                Offset(center.x + radius * kotlin.math.cos(theta), center.y + radius * kotlin.math.sin(theta)))
        }
    }

    fun rule(y: Float, fraction: Float = 0.22f) = with(scope) {
        val half = bounds.width * fraction / 2f
        drawLine(accent.copy(alpha = alpha * 0.8f), Offset(bounds.center.x - half, y),
            Offset(bounds.center.x + half, y), px(4f))
    }

    fun panel(rect: Rect, emphasis: Boolean = false) = with(scope) {
        val radius = CornerRadius(px(24f))
        val top = Offset(rect.left, rect.top)
        val size = Size(rect.width, rect.height)
        drawRoundRect(Color.White.copy(alpha = alpha * if (emphasis) 0.09f else 0.045f), top, size, radius)
        drawRoundRect(accent.copy(alpha = alpha * 0.23f), top, size, radius, style = Stroke(px(2f)))
    }

    fun muted() = CollectorTextTokens.Muted
    val accent: Color get() = MotionSceneStyle.paletteFor(input.kind).accent
    fun px(designPx: Float) = designPx * scale
    /** Canvas pixels back to the 1080-wide design space [text] expects. */
    fun design(canvasPx: Float) = if (scale == 0f) canvasPx else canvasPx / scale
}

/** Locale grouping for whole numbers; pure Kotlin so every platform and the JVM tests agree. */
internal object MotionNumberFormat {
    private fun separator(locale: String) = when (locale) {
        "en" -> ","
        "de", "es", "it", "pt" -> "."
        "fr" -> " "
        else -> " " // pl
    }

    fun format(n: Long, locale: String): String {
        val digits = n.toString().removePrefix("-")
        // es and pl do not group four-digit numbers.
        val group = !(digits.length == 4 && (locale == "es" || locale == "pl"))
        val sb = StringBuilder()
        digits.forEachIndexed { i, c ->
            if (group && i > 0 && (digits.length - i) % 3 == 0) sb.append(separator(locale))
            sb.append(c)
        }
        return (if (n < 0) "-" else "") + sb
    }

    /** Count-up value at [permille] of the way to [target]; never above the target, exact at 1000. */
    fun countUp(target: Long, permille: Int): Long = if (permille >= 1000) target else target * permille / 1000

    /** Honest display text for a fact value: unknown is a dash, never zero; approximate is prefixed. */
    fun display(fact: MotionFact, locale: String, permille: Int): String {
        val approx = if (fact.precision == MotionFactPrecision.APPROXIMATE) "~" else ""
        return when (val v = fact.value) {
            MotionFactValue.Unknown, MotionFactValue.Present -> MotionSceneStyle.UNKNOWN
            is MotionFactValue.Count ->
                approx + format(countUp(v.n, permille), locale) + (v.of?.let { "\u00A0/\u00A0" + format(it, locale) } ?: "")
            is MotionFactValue.Measure ->
                approx + format(countUp(v.amount, permille), locale) + (if (v.unit == "count") "" else if (v.unit == "pct") "\u00A0%" else "\u00A0${v.unit}")
        }
    }
}
