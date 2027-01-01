package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathData
import androidx.compose.ui.unit.dp

/** Thin 24 dp line icons drawn for the place hero. */
private fun lineIcon(name: String, data: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        PathData { addPath(data) }, stroke = SolidColor(Color.Black), strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
    ).build()

private fun androidx.compose.ui.graphics.vector.PathBuilder.addPath(data: String) {
    androidx.compose.ui.graphics.vector.PathParser().parsePathString(data).toNodes().forEach { node ->
        when (node) {
            is androidx.compose.ui.graphics.vector.PathNode.MoveTo -> moveTo(node.x, node.y)
            is androidx.compose.ui.graphics.vector.PathNode.LineTo -> lineTo(node.x, node.y)
            is androidx.compose.ui.graphics.vector.PathNode.CurveTo -> curveTo(node.x1, node.y1, node.x2, node.y2, node.x3, node.y3)
            is androidx.compose.ui.graphics.vector.PathNode.Close -> close()
            else -> error("Icon paths use absolute M, L, C and Z only")
        }
    }
}

/** A passport stamp with a tick: logging a visit. */
internal val StampIcon: ImageVector by lazy {
    lineIcon("stamp", "M9 4 C9 2 15 2 15 4 C15 6 13.5 7 13.5 9 L13.5 12 L18 12 L19 16 L5 16 L6 12 L10.5 12 L10.5 9 C10.5 7 9 6 9 4 Z M5 20 L19 20")
}

/** A folded map with a route: opening the point elsewhere. */
internal val FoldedMapIcon: ImageVector by lazy {
    lineIcon("folded-map", "M3 6 L9 4 L15 6 L21 4 L21 18 L15 20 L9 18 L3 20 Z M9 4 L9 18 M15 6 L15 20")
}

/** Eight-point compass rose with a brass-bright north needle. */
@Composable
internal fun CompassRose(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val north = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(46.dp)) {
        val r = size.minDimension / 2
        drawCircle(Color(0xFF0E1726).copy(alpha = 0.72f), r)
        drawCircle(ink.copy(alpha = 0.22f), r - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
        repeat(24) { tick ->
            rotate(tick * 15f) {
                drawLine(ink.copy(alpha = 0.3f), Offset(center.x, 3.dp.toPx()), Offset(center.x, (if (tick % 6 == 0) 6 else 5).dp.toPx()), 1.dp.toPx())
            }
        }
        repeat(4) { i -> rotate(45f + i * 90f) { needle(r * 0.42f, r * 0.09f, ink.copy(alpha = 0.3f)) } }
        repeat(4) { i -> rotate(i * 90f) { needle(r * 0.68f, r * 0.14f, if (i == 0) north else ink.copy(alpha = 0.7f)) } }
        drawCircle(Color(0xFF0E1726), r * 0.08f)
    }
}

private fun DrawScope.needle(length: Float, half: Float, color: Color) {
    val path = Path().apply {
        moveTo(center.x, center.y - length); lineTo(center.x + half, center.y); lineTo(center.x - half, center.y); close()
    }
    drawPath(path, color)
}

/** An imagined town in one fine line; decoration only, never a claim about the real skyline. */
@Composable
internal fun SkylineArt(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val u = size.height / 40f
        // Pairs of x/y on a 160×40 drawing, anchored to the right edge.
        val points = listOf(
            0, 40, 14, 40, 14, 30, 24, 30, 24, 40, 30, 40, 30, 22, 36, 16, 42, 22, 42, 40,
            48, 40, 48, 27, 62, 27, 62, 40, 68, 40, 68, 12, 71, 8, 71, 2, 71, 8, 74, 12, 74, 40,
            80, 40, 80, 24, 90, 18, 100, 24, 100, 40, 106, 40, 106, 20, 118, 20, 118, 40,
            124, 40, 124, 31, 128, 26, 134, 26, 138, 31, 138, 40, 146, 40, 146, 28, 154, 28, 154, 40, 160, 40,
        )
        val left = size.width - 160 * u
        val path = Path()
        points.chunked(2).forEachIndexed { i, (x, y) ->
            if (i == 0) path.moveTo(left + x * u, y * u) else path.lineTo(left + x * u, y * u)
        }
        drawPath(path, ink.copy(alpha = 0.28f), style = Stroke(1.dp.toPx(), join = StrokeJoin.Round))
    }
}

/** An empty passport stamp waiting for the first visit. */
@Composable
internal fun EmptyStampArt(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(44.dp)) {
        val r = size.minDimension / 2
        rotate(-12f) {
            drawCircle(ink.copy(alpha = 0.55f), r - 1.dp.toPx(), style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))))
            drawCircle(ink.copy(alpha = 0.3f), r * 0.72f, style = Stroke(1.dp.toPx()))
            val plane = Path().apply {
                val s = r / 24f
                val p = listOf(0, -12, 2, -9, 2, -3, 12, 3, 12, 6, 2, 3, 2, 8, 5, 10, 5, 12, 0, 11, -5, 12, -5, 10, -2, 8, -2, 3, -12, 6, -12, 3, -2, -3, -2, -9)
                p.chunked(2).forEachIndexed { i, (x, y) ->
                    if (i == 0) moveTo(center.x + x * s, center.y + y * s) else lineTo(center.x + x * s, center.y + y * s)
                }
                close()
            }
            drawPath(plane, ink.copy(alpha = 0.75f))
            drawRect(ink.copy(alpha = 0.3f), Offset(center.x - r * 0.3f, center.y + r * 0.52f), Size(r * 0.6f, 1.dp.toPx()))
        }
    }
}
