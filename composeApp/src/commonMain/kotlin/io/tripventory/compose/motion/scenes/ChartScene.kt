package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.compose.motion.ShapeRole
import io.tripventory.compose.wrapped.WrappedRenderModel
import kotlin.math.abs

/**
 * The Wrapped bar chart with bars rising in turn at a fixed scale (the tallest bar is set by the full data, never by the
 * current frame). Value labels ride the bar top; axis labels fade in. A zero bar stays a hairline with no count.
 */
internal class ChartScene(private val env: MotionSceneEnvironment) {
    fun draw(scope: DrawScope, model: WrappedRenderModel, frame: WrappedMotionFrame) {
        val m = model.copy(tiles = emptyList(), rank = emptyList(), progress = null, bars = WrappedMotionMath.bars(model.bars))
        val p = WrappedScenePainter(scope, env, frame)
        val full = p.layout(m)
        val head = p.header(m)
        val bars = full.shapes.drop(head.shapes.size).filter { it.role == ShapeRole.BAR || it.role == ShapeRole.BAR_TOP }
        val bodyTexts = full.texts.drop(head.texts.size)
        val t0 = WrappedMotionMath.fade(frame.reveal, 0, 350)
        p.scene {
            p.chrome(m)
            p.layer(t0, p.slide(t0)) { p.shapes(m, full.shapes.take(head.shapes.size)); p.texts(full.texts.take(head.texts.size)) }
            val centres = bars.map { it.rect.center.x }
            val baseline = bars.maxOfOrNull { it.rect.bottom }
            bars.forEachIndexed { i, bar ->
                val t = WrappedMotionMath.rowProgress(frame.reveal, i, bars.size)
                val mine = bodyTexts.filter { nearest(centres, it.x + it.width / 2f) == i }
                val (axis, value) = mine.partition { baseline != null && it.y >= baseline }
                p.layer(t) { p.texts(axis) }
                p.layer(t) { p.shapes(m, listOf(bar), t) }
                p.layer(t, (1f - t) * bar.rect.height) { p.texts(value) }
            }
        }
    }

    private fun nearest(centres: List<Float>, x: Float): Int = centres.indices.minBy { abs(centres[it] - x) }
}
