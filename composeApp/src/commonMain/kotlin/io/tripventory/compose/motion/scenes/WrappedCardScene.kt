package io.tripventory.compose.motion.scenes

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.drawText
import io.tripventory.compose.motion.CollectorLayout
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.PlacedShape
import io.tripventory.compose.motion.PlacedText
import io.tripventory.compose.motion.ShapeRole
import io.tripventory.compose.motion.drawCollectorCard
import io.tripventory.compose.motion.drawCollectorShape
import io.tripventory.compose.wrapped.BarRow
import io.tripventory.compose.wrapped.RankRow
import io.tripventory.compose.wrapped.WrappedRenderModel
import io.tripventory.compose.wrapped.layoutWrappedSlide

/** Per-frame timing of a Wrapped scene. Reduced motion is fully revealed from the first frame. */
internal class WrappedMotionFrame(val progressPermille: Int, val opacityPermille: Int, val motion: CollectorMotion) {
    init {
        require(progressPermille in 0..1000) { "progress out of range" }
        require(opacityPermille in 0..1000) { "opacity out of range" }
    }

    /** Reveal finishes after 60 % of the scene so the final frame is held. */
    val reveal: Int get() = if (motion == CollectorMotion.REDUCED) 1000 else (progressPermille * 5 / 3).coerceAtMost(1000)
    val alpha: Float get() = opacityPermille / 1000f
    val reduced: Boolean get() = motion == CollectorMotion.REDUCED

    companion object {
        fun of(input: MotionFrameInput) = WrappedMotionFrame(input.progressPermille, input.opacityPermille, input.motion)
    }
}

/** Pure timing and data clean-up shared by the Wrapped scenes; no canvas, no clock. */
internal object WrappedMotionMath {
    const val MAX_RANK_ROWS = 8
    const val MAX_BARS = 24
    private const val ROW_SPAN = 400
    private const val ROWS_START = 150
    private const val ROWS_WINDOW = 450

    private fun easeOut(t: Float): Float { val u = 1f - t.coerceIn(0f, 1f); return 1f - u * u * u }

    /** Eased 0..1 between two reveal permille values. */
    fun fade(reveal: Int, start: Int, end: Int): Float {
        require(end > start) { "empty window" }
        return easeOut((reveal - start).toFloat() / (end - start))
    }

    /** Staggered progress of item [index] of [count]; the last item finishes exactly at full reveal. */
    fun rowProgress(reveal: Int, index: Int, count: Int): Float {
        require(count > 0 && index in 0 until count) { "index outside rows" }
        val start = ROWS_START + if (count > 1) index * ROWS_WINDOW / (count - 1) else 0
        return fade(reveal, start, start + ROW_SPAN)
    }

    /** At most eight rows in the model's own order (ties keep that order); fractions are finite and within 0..1. */
    fun rankRows(rows: List<RankRow>): List<RankRow> =
        rows.take(MAX_RANK_ROWS).map { it.copy(fraction = if (it.fraction.isFinite()) it.fraction.coerceIn(0f, 1f) else 0f) }

    /** At most 24 bars (the first ones); the scenes show a window of the series, never a rescaled one. Negative counts are not drawn as bars; an empty or all-zero series stays honest and has no tall bar. */
    fun bars(rows: List<BarRow>): List<BarRow> = rows.take(MAX_BARS).map { it.copy(value = it.value.coerceAtLeast(0L)) }
}

/** Layout and layered painting helpers shared by the Wrapped scenes. */
internal class WrappedScenePainter(private val scope: DrawScope, private val env: MotionSceneEnvironment, val frame: WrappedMotionFrame) {
    val width = scope.size.width
    val height = scope.size.height
    private val scale = width / 1080f

    fun layout(model: WrappedRenderModel): CollectorLayout =
        layoutWrappedSlide(model, env.measurer, width, height, env.density, env.direction, env.fonts)

    /** Title block only: the same prefix as the full layout, since the body is placed after it. */
    fun header(model: WrappedRenderModel): CollectorLayout =
        layout(model.copy(tiles = emptyList(), rank = emptyList(), bars = emptyList(), progress = null))

    fun chrome(model: WrappedRenderModel) =
        scope.drawCollectorCard(model.palette, CollectorLayout(emptyList(), emptyList(), scale))

    /** Draws [block] with [alpha] and a rising slide; reduced motion never slides. */
    fun layer(alpha: Float, dy: Float = 0f, block: DrawScope.() -> Unit) {
        if (alpha <= 0f) return
        with(scope) {
            val slide = if (frame.reduced) 0f else dy
            if (alpha >= 0.999f && slide == 0f) return block()
            withTransform({ translate(0f, slide) }) {
                drawIntoCanvas { canvas ->
                    canvas.saveLayer(Rect(-width, -height, 2 * width, 2 * height), Paint().apply { this.alpha = alpha })
                    block()
                    canvas.restore()
                }
            }
        }
    }

    fun slide(t: Float) = (1f - t) * 36f * scale

    /** Whole scene opacity (cross-fade with the neighbour scene). */
    fun scene(block: () -> Unit) = layer(frame.alpha, 0f) { block() }

    fun shapes(model: WrappedRenderModel, list: List<PlacedShape>, grow: Float = 1f) = with(scope) {
        list.forEach { drawCollectorShape(scaled(it, grow), model.palette.accent, scale) }
    }

    fun texts(list: List<PlacedText>) = with(scope) { list.forEach { drawText(it.layout, topLeft = Offset(it.x, it.y)) } }

    /** Bars and progress fills grow with [t]; at 1 the shape is the static one. */
    private fun scaled(s: PlacedShape, t: Float): PlacedShape = when {
        t >= 1f -> s
        s.role == ShapeRole.FILL -> PlacedShape(s.role, Rect(s.rect.left, s.rect.top, s.rect.left + s.rect.width * t, s.rect.bottom), s.radius)
        s.role == ShapeRole.BAR || s.role == ShapeRole.BAR_TOP ->
            PlacedShape(s.role, Rect(s.rect.left, s.rect.bottom - s.rect.height * t, s.rect.right, s.rect.bottom), s.radius)
        else -> s
    }
}

/**
 * The whole Wrapped slide (title, tiles, progress, ranking, chart) as one motion card: the title block fades in,
 * then the body fades in while bars and progress fills grow. The last frame is the static Wrapped slide for up to 8 ranking rows and 24 bars (more are cut, in order).
 */
internal class WrappedCardScene(private val env: MotionSceneEnvironment) {
    fun draw(scope: DrawScope, rawModel: WrappedRenderModel, frame: WrappedMotionFrame) {
        val model = rawModel.copy(rank = WrappedMotionMath.rankRows(rawModel.rank), bars = WrappedMotionMath.bars(rawModel.bars))
        val p = WrappedScenePainter(scope, env, frame)
        val full = p.layout(model)
        val head = p.header(model)
        val headShapes = head.shapes.size
        val headTexts = head.texts.size
        val t0 = WrappedMotionMath.fade(frame.reveal, 0, 350)
        val t1 = WrappedMotionMath.fade(frame.reveal, 200, 700)
        p.scene {
            p.chrome(model)
            p.layer(t0, p.slide(t0)) { p.shapes(model, full.shapes.take(headShapes)); p.texts(full.texts.take(headTexts)) }
            p.layer(t1, p.slide(t1)) { p.shapes(model, full.shapes.drop(headShapes), t1); p.texts(full.texts.drop(headTexts)) }
        }
    }
}
