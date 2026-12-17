package io.tripventory.compose.motion.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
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

/** Fixed-world personal preview: project the public atlas once per size, then only animate country fill alpha. */
internal class MotionWorldPreviewPaths private constructor(
    private val byCountry: Map<String, Path>,
    private val tinyMarkers: Map<String, Offset>,
    private val base: Path,
    private val left: Float,
    private val top: Float,
    private val width: Float,
    private val height: Float,
) {
    fun draw(scope: DrawScope, keys: List<String>, progress: Int, colors: MotionMapColors) = with(scope) {
        clipRect(left, top, left + width, top + height) {
            drawPath(base, colors.land)
            val count = keys.size.coerceAtLeast(1)
            keys.forEachIndexed { index, key ->
                // Reveal all countries by 1000; large histories reveal several countries per frame.
                val start = index * 1000 / count
                val end = (index + 1) * 1000 / count
                val alpha = ((progress - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
                if (alpha > 0f) {
                    val color = colors.fill.copy(alpha = colors.fill.alpha * alpha)
                    byCountry[key]?.let { drawPath(it, color) }
                    tinyMarkers[key]?.let { drawCircle(color, (width * 0.006f).coerceAtLeast(1.5f), it) }
                }
            }
        }
    }

    companion object {
        fun build(rings: List<WorldMapRing>, size: Size): MotionWorldPreviewPaths {
            val width = minOf(size.width, size.height * WorldMapProjection.ASPECT_RATIO)
            val height = width / WorldMapProjection.ASPECT_RATIO
            val left = (size.width - width) / 2f
            val top = (size.height - height) / 2f
            val countries = LinkedHashMap<String, Path>()
            val base = Path()
            for (ring in rings) {
                val coords = ring.coordinates
                if (coords.size < 6) continue
                val path = countries.getOrPut(ring.countryKey) { Path() }
                for (copy in -1..1) {
                    val (x0, _) = WorldMapProjection.projectUnwrapped(ring.minLon.toDouble() + 360.0 * copy, 0.0)
                    val (x1, _) = WorldMapProjection.projectUnwrapped(ring.maxLon.toDouble() + 360.0 * copy, 0.0)
                    if (x1 < 0f || x0 > 1f) continue
                    var i = 0
                    while (i + 1 < coords.size) {
                        val (x, y) = WorldMapProjection.projectUnwrapped(coords[i].toDouble() + 360.0 * copy, coords[i + 1].toDouble())
                        if (i == 0) path.moveTo(left + x * width, top + y * height) else path.lineTo(left + x * width, top + y * height)
                        i += 2
                    }
                    path.close()
                }
            }
            countries.values.forEach { base.addPath(it) }
            val tinyMarkers = rings.groupBy { it.countryKey }.mapNotNull { (key, members) ->
                val largest = members.maxByOrNull { it.spanDegrees } ?: return@mapNotNull null
                if (largest.spanDegrees >= 0.8f) return@mapNotNull null
                val (x, y) = WorldMapProjection.project(
                    (largest.minLon.toDouble() + largest.maxLon) / 2.0,
                    (largest.minLat.toDouble() + largest.maxLat) / 2.0,
                )
                key to Offset(left + x * width, top + y * height)
            }.toMap()
            return MotionWorldPreviewPaths(countries, tinyMarkers, base, left, top, width, height)
        }
    }
}
