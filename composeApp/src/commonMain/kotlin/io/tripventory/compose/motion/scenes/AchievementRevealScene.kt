package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.graphics.vector.toPath
import io.tripventory.compose.accent
import io.tripventory.compose.glow
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.domain.RarityTier
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Paints one reveal badge: progress ring, controlled static glow, category emblem and, for confirmed completions only,
 * a few seeded particles that fade out before the reveal ends. No flash, no sound, no breathing: the fully revealed
 * frame is identical to the reduced-motion frame.
 */
internal object AchievementRevealScene {
    const val MAX_PARTICLES = 40
    private const val RING_FRACTION = 0.14f

    /** Neutral colour for an item whose tier is not resolved; deliberately not any tier accent, so unrated never reads as Common. */
    val neutral = Color(0xFFD7E3EA)

    fun accentOf(tier: RarityTier?): Color = tier?.accent() ?: neutral

    fun drawBadge(
        scope: DrawScope, item: RevealItem, center: Offset, radius: Float, reveal: Float, alpha: Float,
        sceneSeed: Long, itemIndex: Int, particles: Int, animate: Boolean,
    ) = with(scope) {
        val accent = accentOf(item.tier)
        val a = alpha * reveal
        val stroke = radius * RING_FRACTION
        // Glow: strength from the shared tier table, capped well below a flash.
        val strength = (item.tier.glow().strength * 0.32f).coerceAtMost(0.32f)
        if (item.tier != null) {
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = strength * a), Color.Transparent), center, radius * 1.9f), radius * 1.9f, center)
        }
        val ringR = radius - stroke / 2f
        val topLeft = Offset(center.x - ringR, center.y - ringR)
        val arcSize = Size(ringR * 2, ringR * 2)
        // The track of a vaulted item is dashed; this is separate from, and never changes, its tier colour.
        val trackEffect = if (item.vaulted) PathEffect.dashPathEffect(floatArrayOf(stroke * 1.4f, stroke * 1.1f)) else null
        // A plain record has no total, so it gets no ring at all rather than a misleading empty one.
        val ring = item.state != RevealState.RECORD
        if (ring) drawCircle(Color.White.copy(alpha = 0.14f * a), ringR, center, style = Stroke(stroke, pathEffect = trackEffect))
        val sweep = 360f * item.fraction * reveal
        if (ring && sweep > 0f) {
            drawArc(accent.copy(alpha = a), -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Butt))
        }
        drawEmblem(item, center, radius * 0.5f, accent.copy(alpha = a))
        if (animate && particles > 0 && item.celebrates) drawParticles(item, center, radius, reveal, alpha, accent, sceneSeed, itemIndex, particles)
    }

    private fun DrawScope.drawEmblem(item: RevealItem, center: Offset, half: Float, tint: Color) {
        val vector = item.category?.let { CollectibleEmblems.of(it) } ?: return
        withTransform({
            translate(center.x - half, center.y - half)
            scale(half * 2f / vector.viewportWidth, half * 2f / vector.viewportHeight, Offset.Zero)
        }) { vector.paths().forEach { drawPath(it, tint) } }
    }

    /** Assumes the emblems' single filled path (true for every [CollectibleEmblems] entry); group transforms and strokes are not applied. */
    private fun ImageVector.paths(): List<Path> {
        val out = ArrayList<Path>()
        fun walk(g: VectorGroup) {
            for (n in g) when (n) {
                is VectorPath -> out += n.pathData.toPath().also { it.fillType = n.pathFillType }
                is VectorGroup -> walk(n)
            }
        }
        walk(root)
        return out
    }

    /** Deterministic from (scene seed, item index) only; fades to nothing by the end of the reveal so the held frame is static. */
    private fun DrawScope.drawParticles(
        item: RevealItem, center: Offset, radius: Float, reveal: Float, alpha: Float, accent: Color, sceneSeed: Long, itemIndex: Int, count: Int,
    ) {
        val fade = (1f - reveal) * (reveal * 4f).coerceAtMost(1f)
        if (fade <= 0f) return
        val rnd = Random(sceneSeed xor (itemIndex + 1L) * 0x9E3779B1L)
        repeat(count.coerceAtMost(MAX_PARTICLES)) {
            val angle = rnd.nextFloat() * 2f * PI.toFloat()
            val reach = 1.15f + rnd.nextFloat() * 0.75f
            val size = radius * (0.03f + rnd.nextFloat() * 0.04f)
            val d = radius * (1f + (reach - 1f) * reveal)
            drawCircle(accent.copy(alpha = 0.6f * fade * alpha), size, Offset(center.x + cos(angle) * d, center.y + sin(angle) * d))
        }
    }
}
