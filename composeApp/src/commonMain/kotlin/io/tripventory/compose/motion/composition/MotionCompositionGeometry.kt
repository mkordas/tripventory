package io.tripventory.compose.motion.composition

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.shared.domain.motion.MotionGeometry
import io.tripventory.shared.domain.motion.MotionPathCommand
import io.tripventory.shared.domain.motion.MotionPoint

/** Geometry and its length are reused across all seeks within a prepared renderer. */
internal class MotionCompositionGeometry(private val geometry: MotionGeometry, private val box: Rect) {
    private val vector = when (geometry) {
        is MotionGeometry.Polygon -> Path().apply {
            val start = point(geometry.points.first())
            moveTo(start.x, start.y)
            for (p in geometry.points.drop(1)) {
                val next = point(p)
                lineTo(next.x, next.y)
            }
            close()
        }
        is MotionGeometry.Path -> Path().apply {
            val start = point(geometry.start)
            moveTo(start.x, start.y)
            for (command in geometry.commands) {
                when (command) {
                    is MotionPathCommand.LineTo -> {
                        val to = point(command.to)
                        lineTo(to.x, to.y)
                    }
                    is MotionPathCommand.QuadTo -> {
                        val control = point(command.control)
                        val to = point(command.to)
                        quadraticTo(control.x, control.y, to.x, to.y)
                    }
                }
            }
            if (geometry.closed) close()
        }
        else -> null
    }
    private val measure = if (geometry is MotionGeometry.Path) PathMeasure().apply { setPath(vector, false) } else null
    private val segment = if (measure != null) Path() else null
    private val stroke = Stroke(width = 4f)

    fun draw(scope: DrawScope, color: Color, trace: Float?): Unit = with(scope) {
        when (geometry) {
            is MotionGeometry.Rect -> drawRoundRect(
                color, box.topLeft, box.size, CornerRadius(box.minDimension * geometry.radius / 1000f),
            )
            MotionGeometry.Ellipse -> drawOval(color, box.topLeft, box.size)
            is MotionGeometry.Line -> drawLine(color, point(geometry.from), point(geometry.to), stroke.width)
            is MotionGeometry.Polygon -> drawPath(checkNotNull(vector), color)
            is MotionGeometry.Path -> when {
                trace == null && geometry.closed -> drawPath(checkNotNull(vector), color)
                trace == null || trace >= 1f -> drawPath(checkNotNull(vector), color, style = stroke)
                trace > 0f -> {
                    val partial = checkNotNull(segment)
                    val pathMeasure = checkNotNull(measure)
                    partial.reset()
                    if (pathMeasure.getSegment(0f, trace * pathMeasure.length, partial)) {
                        drawPath(partial, color, style = stroke)
                    }
                }
                else -> Unit
            }
        }
    }

    private fun point(p: MotionPoint) = Offset(box.left + box.width * p.x / 1000f, box.top + box.height * p.y / 1000f)
}
