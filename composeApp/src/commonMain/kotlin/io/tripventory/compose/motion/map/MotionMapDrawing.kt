package io.tripventory.compose.motion.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing

internal data class MotionMapColors(val land: Color, val fill: Color, val route: Color, val pin: Color)

/**
 * Paints [frame] from the pinned atlas [rings] only: no tiles, no network. Land outlines are drawn in three world
 * copies (-360, 0, +360 degrees) so a camera fitted across the antimeridian shows continuous land. Label text is
 * placed by [MotionMapFrame.labels] and painted by the scene with the collector typography.
 */
internal fun DrawScope.drawMotionMap(
    frame: MotionMapFrame,
    rings: List<WorldMapRing>,
    colors: MotionMapColors,
    viewportWidth: Float = size.width,
) {
    val w = viewportWidth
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
        return toScreen(x1, 0f).x >= 0f && toScreen(x0, 0f).x <= w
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
    private val higherPriorityMasks: Map<String, Path>,
    private val base: Path,
    private val left: Float,
    private val top: Float,
    private val width: Float,
    private val height: Float,
    private val rings: List<WorldMapRing>,
) {
    // A prepared atlas serves many frames. Retain the reveal order and shared mask groups until
    // the selected key sequence changes, including when a caller supplies a new equal list.
    private var groupedKeys: List<String> = emptyList()
    private var groupsByMask: Map<Path?, List<IndexedValue<String>>> = emptyMap()

    fun draw(scope: DrawScope, keys: List<String>, progress: Int, colors: MotionMapColors) = with(scope) {
        clipRect(left, top, left + width, top + height) {
            drawPath(base, colors.land)
            val count = keys.size.coerceAtLeast(1)
            // Group by shared mask: at most two difference clips for the entire frame.
            // Retain original reveal order even when painting different priority bands.
            if (groupedKeys != keys) {
                groupedKeys = keys.toList()
                groupsByMask = groupedKeys.withIndex().groupBy { higherPriorityMasks[it.value] }
            }
            fun DrawScope.drawGroup(items: List<IndexedValue<String>>) {
                items.forEach { (index, key) ->
                    val start = index * 1000 / count
                    val end = (index + 1) * 1000 / count
                    val alpha = ((progress - start).toFloat() / (end - start).coerceAtLeast(1)).coerceIn(0f, 1f)
                    if (alpha <= 0f) return@forEach
                    val path = byCountry[key] ?: return@forEach
                    val color = colors.fill.copy(alpha = colors.fill.alpha * alpha)
                    drawPath(path, color)
                    tinyMarkers[key]?.let { drawCircle(color, (width * 0.006f).coerceAtLeast(1.5f), it) }
                }
            }
            groupsByMask.forEach { (mask, items) ->
                if (mask == null) drawGroup(items)
                else clipPath(mask, ClipOp.Difference) { drawGroup(items) }
            }
        }
    }

    /** A detail crop reuses the same masked public geometry as the world overview. */
    fun drawDetail(scope: DrawScope, keys: List<String>, progress: Int, colors: MotionMapColors, target: Rect, focus: Rect) = with(scope) {
        val zoom = minOf(target.width / (focus.width * width), target.height / (focus.height * height)).coerceIn(1f, 6f)
        val center = Offset(left + focus.center.x * width, top + focus.center.y * height)
        clipRect(target.left, target.top, target.right, target.bottom) {
            translate(target.center.x - center.x, target.center.y - center.y) {
                scale(zoom, zoom, center) { draw(this, keys, progress, colors) }
            }
        }
    }

    private data class StampGeometry(val path: Path, val mask: Path?, val bounds: Rect)
    private val stamps = mutableMapOf<String, StampGeometry?>()

    private fun stamp(key: String): StampGeometry? = stamps.getOrPut(key) {
        val members = rings.filter { it.countryKey == key && it.coordinates.size >= 6 }
        if (members.isEmpty()) return@getOrPut null
        // Put the cut in the largest empty longitude interval, rather than at Greenwich or 180°.
        val longitudes = members.flatMap { ring ->
            ring.coordinates.indices.filter { it % 2 == 0 }.map { index ->
                ((ring.coordinates[index].toDouble() % 360.0) + 360.0) % 360.0
            }
        }.distinct().sorted()
        if (longitudes.isEmpty()) return@getOrPut null
        val gapIndex = longitudes.indices.maxByOrNull { i ->
            (if (i == longitudes.lastIndex) longitudes.first() + 360.0 else longitudes[i + 1]) - longitudes[i]
        } ?: return@getOrPut null
        val next = if (gapIndex == longitudes.lastIndex) longitudes.first() + 360.0 else longitudes[gapIndex + 1]
        val center = (next + longitudes[gapIndex] + 360.0) / 2.0
        fun relative(lon: Double) = ((lon - center + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        fun append(path: Path, ring: WorldMapRing) {
            val coordinates = ring.coordinates
            if (coordinates.size < 6) return
            var previous = relative(coordinates[0].toDouble())
            var i = 0
            while (i + 1 < coordinates.size) {
                var lon = relative(coordinates[i].toDouble())
                while (lon - previous > 180.0) lon -= 360.0
                while (lon - previous < -180.0) lon += 360.0
                val (x, y) = WorldMapProjection.projectUnwrapped(lon, coordinates[i + 1].toDouble())
                if (i == 0) path.moveTo(x * WorldMapProjection.ASPECT_RATIO, y)
                else path.lineTo(x * WorldMapProjection.ASPECT_RATIO, y)
                previous = lon
                i += 2
            }
            path.close()
        }
        val path = Path()
        members.forEach { append(path, it) }
        val bounds = path.getBounds()
        if (bounds.width <= 0f || bounds.height <= 0f) return@getOrPut null
        val mask = if (key in WorldMapData.PRIORITY_OVERLAY_KEYS) null else Path().apply {
            rings.filter { ring ->
                ring.countryKey in WorldMapData.PRIORITY_OVERLAY_KEYS ||
                    (key !in WorldMapData.SUBUNIT_KEYS && ring.countryKey in WorldMapData.SUBUNIT_KEYS)
            }.forEach { ring ->
                val candidate = Path()
                append(candidate, ring)
                if (candidate.getBounds().overlaps(bounds)) addPath(candidate)
            }
        }
        StampGeometry(path, mask, bounds)
    }

    fun hasStamp(key: String): Boolean = stamp(key) != null

    /** Fit the canonical country geometry in a locally centered projection, retaining overlay precedence. */
    fun drawStamp(scope: DrawScope, key: String, target: Rect, color: Color) = with(scope) {
        val geometry = stamp(key) ?: return@with
        val source = geometry.bounds
        val factor = minOf(target.width / source.width, target.height / source.height)
        clipRect(target.left, target.top, target.right, target.bottom) {
            translate(target.center.x - source.center.x, target.center.y - source.center.y) {
                scale(factor, factor, source.center) {
                    if (geometry.mask == null) drawPath(geometry.path, color)
                    else clipPath(geometry.mask, ClipOp.Difference) { drawPath(geometry.path, color) }
                }
            }
        }
    }

    companion object {
        /** Region of the selected atlas rings, never a point representing the user's location.
         * Skip dispersed or seam-crossing selections rather than imply an incorrect region. */
        fun detailFocus(rings: List<WorldMapRing>, keys: List<String>): Rect? {
            val selected = keys.toSet()
            val members = rings.filter { it.countryKey in selected }
            if (members.isEmpty() || keys.size > 12) return null
            var minX = 1f
            var minY = 1f
            var maxX = 0f
            var maxY = 0f
            for (ring in members) {
                if (ring.maxLon - ring.minLon > 180f) return null
                val points = ring.coordinates
                var i = 0
                while (i + 1 < points.size) {
                    val (x, y) = WorldMapProjection.project(points[i].toDouble(), points[i + 1].toDouble())
                    minX = minOf(minX, x)
                    minY = minOf(minY, y)
                    maxX = maxOf(maxX, x)
                    maxY = maxOf(maxY, y)
                    i += 2
                }
            }
            if (maxX < minX || maxY < minY || maxX - minX > 0.42f || maxY - minY > 0.48f) return null
            val cx = (minX + maxX) / 2f
            val cy = (minY + maxY) / 2f
            val halfX = maxOf((maxX - minX) * 0.72f, 0.08f)
            val halfY = maxOf((maxY - minY) * 0.72f, 0.10f)
            return Rect(cx - halfX, cy - halfY, cx + halfX, cy + halfY)
        }

        fun build(rings: List<WorldMapRing>, size: Size, quietPolarBackdrop: Boolean = false): MotionWorldPreviewPaths {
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
            countries.forEach { (key, path) ->
                // Keep all selected geometry; suppress only the unhighlighted polar backdrop.
                if (!quietPolarBackdrop || (key != "ATA" && key != "ANTARCTICA")) base.addPath(path)
            }
            // Same precedence as WorldMapData.countriesAt: even an unvisited enclave must mask
            // its visited surrounding territory. Build public geometry masks once, not every frame.
            val priority = Path()
            val priorityAndSubunits = Path()
            countries.forEach { (key, path) ->
                if (key in WorldMapData.PRIORITY_OVERLAY_KEYS) {
                    priority.addPath(path)
                    priorityAndSubunits.addPath(path)
                } else if (key in WorldMapData.SUBUNIT_KEYS) priorityAndSubunits.addPath(path)
            }
            val masks = countries.keys.mapNotNull { key ->
                when {
                    key in WorldMapData.PRIORITY_OVERLAY_KEYS -> null
                    key in WorldMapData.SUBUNIT_KEYS -> key to priority
                    else -> key to priorityAndSubunits
                }
            }.toMap()
            val tinyMarkers = rings.groupBy { it.countryKey }.mapNotNull { (key, members) ->
                val largest = members.maxByOrNull { it.spanDegrees } ?: return@mapNotNull null
                if (largest.spanDegrees >= 0.8f) return@mapNotNull null
                val (x, y) = WorldMapProjection.project(
                    (largest.minLon.toDouble() + largest.maxLon) / 2.0,
                    (largest.minLat.toDouble() + largest.maxLat) / 2.0,
                )
                key to Offset(left + x * width, top + y * height)
            }.toMap()
            return MotionWorldPreviewPaths(countries, tinyMarkers, masks, base, left, top, width, height, rings)
        }
    }
}
