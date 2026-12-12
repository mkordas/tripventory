package io.tripventory.compose.motion.scenes

import androidx.compose.ui.graphics.drawscope.DrawScope
import io.tripventory.compose.motion.ShapeRole
import io.tripventory.compose.wrapped.WrappedRenderModel
import kotlin.math.abs

/**
 * The Wrapped ranking with its rows entering one after another (at most eight, in the model's order) and their bars
 * filling. No row is invented: an empty ranking draws the title block only.
 */
internal class RankedListScene(private val env: MotionSceneEnvironment) {
    fun draw(scope: DrawScope, model: WrappedRenderModel, frame: WrappedMotionFrame) {
        val m = model.copy(tiles = emptyList(), bars = emptyList(), progress = null, rank = WrappedMotionMath.rankRows(model.rank))
        val p = WrappedScenePainter(scope, env, frame)
        val full = p.layout(m)
        val head = p.header(m)
        val body = full.shapes.drop(head.shapes.size)
        val bodyTexts = full.texts.drop(head.texts.size)
        val t0 = WrappedMotionMath.fade(frame.reveal, 0, 350)
        p.scene {
            p.chrome(m)
            p.layer(t0, p.slide(t0)) { p.shapes(m, full.shapes.take(head.shapes.size)); p.texts(full.texts.take(head.texts.size)) }
            val centres = body.filter { it.role == ShapeRole.BADGE }.map { it.rect.center.y }
            centres.forEachIndexed { i, _ ->
                val t = WrappedMotionMath.rowProgress(frame.reveal, i, centres.size)
                val rowShapes = body.filter { nearest(centres, it.rect.center.y) == i }
                val rowTexts = bodyTexts.filter { nearest(centres, it.y + it.layout.size.height / 2f) == i }
                p.layer(t, p.slide(t)) { p.shapes(m, rowShapes, t); p.texts(rowTexts) }
            }
        }
    }

    private fun nearest(centres: List<Float>, y: Float): Int = centres.indices.minBy { abs(centres[it] - y) }
}
