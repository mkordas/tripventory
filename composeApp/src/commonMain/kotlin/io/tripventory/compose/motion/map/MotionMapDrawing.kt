package io.tripventory.compose.motion.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.WorldMapRing

internal data class MotionMapColors(val land: Color, val fill: Color, val route: Color, val pin: Color)

/**
 * Paints [frame] from the pinned atlas [rings] only: no tiles, no network. Land outlines are drawn in three world
 * copies (-360, 0, +360 degrees) so a camera fitted across the antimeridian shows continuous land. Label text is
 * placed by [MotionMapFrame.labels] and painted by the scene with the collector typography.
 */
internal fun DrawScope.drawMotionMap(frame: MotionMapFrame, rings: List<WorldMapRing>, colors: MotionMapColors) {
    val w = size.width
    val baseH = w / WorldMapProjection.ASPECT_RATIO
    val v = frame.viewport
    fun toScreen(nx: Float, ny: Float) = Offset(nx * w * v.zoom + v.translateX, ny * baseH * v.zoom + v.translateY)

    fun ringPath(ring: WorldMapRing, copy: Int): Path? {
        val c = ring.coordinates
        if (c.size < 6) return null
        val path = Path()
        var i = 0
        while (i + 1 < c.size) {
            val (nx, ny) = WorldMapProjection.projectUnwrapped(c[i].toDouble() + 360.0 * copy, c[i + 1].toDouble())
            val o = toScreen(nx, ny)
            if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            i += 2
        }
        path.close()
        return path
    }

    fun visible(ring: WorldMapRing, copy: Int): Boolean {
        val (x0, _) = WorldMapProjection.projectUnwrapped(ring.minLon.toDouble() + 360.0 * copy, 0.0)
        val (x1, _) = WorldMapProjection.projectUnwrapped(ring.maxLon.toDouble() + 360.0 * copy, 0.0)
        return toScreen(x1, 0f).x >= 0f && toScreen(x0, 0f).x <= size.width
    }

    // coordinates are stored as (longitude, latitude) pairs.
    for (ring in rings) for (copy in -1..1) if (visible(ring, copy)) ringPath(ring, copy)?.let { drawPath(it, colors.land) }
    for (f in frame.fills) for (idx in f.ringIndices) for (copy in -1..1) {
        val ring = rings[idx]
        if (visible(ring, copy)) ringPath(ring, copy)?.let { drawPath(it, colors.fill.copy(alpha = colors.fill.alpha * f.alphaPermille / 1000f)) }
    }
    for (fb in frame.fallbacks) fb.point?.let { drawCircle(colors.fill.copy(alpha = colors.fill.alpha * fb.alphaPermille / 1000f), 6f, toScreen(it.first, it.second)) }
    for (t in frame.traces) for (stroke in t.strokes) {
        if (stroke.size < 2) continue
        val path = Path()
        stroke.forEachIndexed { i, (nx, ny) -> val o = toScreen(nx, ny); if (i == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y) }
        drawPath(path, colors.route, style = Stroke(width = 3f))
    }
    for ((_, p) in frame.pins) drawCircle(colors.pin, 5f, toScreen(p.first, p.second))
}
