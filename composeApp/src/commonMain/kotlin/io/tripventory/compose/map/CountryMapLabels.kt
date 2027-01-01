package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.explore.GeoPoint

/** Label candidates are derived from the bundled polygons, never guessed from bounding-box centres. */
internal data class CountryLabelAnchor(val point: GeoPoint, val clearanceDegrees: Double)
internal data class CountryLabelRegion(val key: String, val anchors: List<CountryLabelAnchor>, val ring: WorldMapRing)

/**
 * The label centre must lie inside the projected country, and no outline segment may
 * intersect its padded rectangle. Unlike an inscribed circle, this permits long narrow
 * labels inside long narrow countries. The slab test also rejects concave notches.
 */
internal fun countryLabelRectFits(rect: Rect, outline: List<Offset>): Boolean {
    if (outline.size < 3) return false
    val center = rect.center
    var inside = false
    var previous = outline.last()
    for (point in outline) {
        if ((point.y > center.y) != (previous.y > center.y) &&
            center.x < (previous.x - point.x) * (center.y - point.y) / (previous.y - point.y) + point.x) {
            inside = !inside
        }
        // Fast bounding-box rejection before testing intersection with the rectangle.
        if (maxOf(previous.x, point.x) >= rect.left && minOf(previous.x, point.x) <= rect.right &&
            maxOf(previous.y, point.y) >= rect.top && minOf(previous.y, point.y) <= rect.bottom) {
            var low = 0f
            var high = 1f
            fun clipAxis(start: Float, end: Float, min: Float, max: Float): Boolean {
                val delta = end - start
                if (delta == 0f) return start in min..max
                val a = (min - start) / delta
                val b = (max - start) / delta
                low = maxOf(low, minOf(a, b))
                high = minOf(high, maxOf(a, b))
                return low <= high
            }
            if (clipAxis(previous.x, point.x, rect.left, rect.right) &&
                clipAxis(previous.y, point.y, rect.top, rect.bottom)) return false
        }
        previous = point
    }
    return inside
}

/** Minimum angular distance to the source outline, in a local latitude-corrected plane. */
internal fun countryLabelClearance(ring: WorldMapRing, point: GeoPoint): Double {
    val longitudeFactor = kotlin.math.cos(point.lat * kotlin.math.PI / 180.0).coerceAtLeast(0.05)
    val coordinates = ring.coordinates
    if (coordinates.size < 6) return 0.0
    var best = Double.POSITIVE_INFINITY
    var previous = coordinates.size - 2
    for (i in coordinates.indices step 2) {
        if (i + 1 >= coordinates.size) break
        val ax = (coordinates[previous] - point.lon) * longitudeFactor
        val ay = coordinates[previous + 1] - point.lat
        val bx = (coordinates[i] - point.lon) * longitudeFactor
        val by = coordinates[i + 1] - point.lat
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared > 0) (-(ax * dx + ay * dy) / lengthSquared).coerceIn(0.0, 1.0) else 0.0
        val x = ax + t * dx
        val y = ay + t * dy
        best = minOf(best, x * x + y * y)
        previous = i
    }
    return kotlin.math.sqrt(best)
}

internal fun countryLabelRegions(rings: List<WorldMapRing>): List<CountryLabelRegion> =
    rings.groupBy { it.countryKey }.values.mapNotNull { parts ->
        // The largest geographic ring provides the main label; no labels for offshore fragments.
        val ring = parts.maxByOrNull { (it.maxLon - it.minLon) * (it.maxLat - it.minLat) } ?: return@mapNotNull null
        val width = ring.maxLon - ring.minLon
        val height = ring.maxLat - ring.minLat
        if (width < 0.25f || height < 0.25f || width > 180f) return@mapNotNull null
        val anchors = buildList {
            // Centre first for stability, then nearby interior positions for clipped regional views.
            for (fraction in listOf(0.5, 0.375, 0.625, 0.25, 0.75, 0.125, 0.875)) {
                val lat = ring.minLat + height * fraction
                val crossings = mutableListOf<Double>()
                val coordinates = ring.coordinates
                var previous = coordinates.size - 2
                for (i in coordinates.indices step 2) {
                    if (i + 1 >= coordinates.size || previous < 0) break
                    val y1 = coordinates[previous + 1].toDouble()
                    val y2 = coordinates[i + 1].toDouble()
                    if ((y1 > lat) != (y2 > lat)) {
                        val x1 = coordinates[previous].toDouble()
                        val x2 = coordinates[i].toDouble()
                        crossings += x1 + (lat - y1) / (y2 - y1) * (x2 - x1)
                    }
                    previous = i
                }
                val sorted = crossings.sorted()
                for (i in 0 until sorted.size - 1 step 2) {
                    val left = sorted[i]
                    val right = sorted[i + 1]
                    if (right - left < 0.2) continue
                    for (position in listOf(0.5, 0.25, 0.75)) {
                        val point = GeoPoint(lat, left + (right - left) * position)
                        val clearance = countryLabelClearance(ring, point)
                        if (clearance > 1e-8) add(CountryLabelAnchor(point, clearance))
                    }
                }
            }
        }
        if (anchors.isEmpty()) null else (width * height) to CountryLabelRegion(ring.countryKey, anchors.sortedByDescending { it.clearanceDegrees }, ring)
    }.sortedByDescending { it.first }.map { it.second }

/** Fixed screen-size, localized labels, collision-free with markers, controls and each other. */
internal fun DrawScope.drawCountryLabels(
    regions: List<CountryLabelRegion>,
    names: Map<String, String>,
    textMeasurer: TextMeasurer,
    dark: Boolean,
    excluded: List<Rect>,
    priorityKeys: Set<String> = emptySet(),
    /** Keeps names readable over pictures. */
    halo: Shadow? = null,
    /** Colour of a thin line around the letters, for a map with its own colours underneath. */
    outline: Color? = null,
    project: (GeoPoint) -> Offset,
): List<Rect> {
    val margin = 8.dp.toPx()
    val occupied = excluded.toMutableList()
    val style = TextStyle(
        color = if (halo != null) Color.White.copy(alpha = 0.95f) else if (dark) Color(0xFFCED8E2).copy(alpha = 0.82f) else Color(0xFF334155),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        shadow = halo,
        letterSpacing = if (outline != null) 1.8.sp else TextUnit.Unspecified,
    )
    var drawn = 0
    for (region in regions.sortedByDescending { it.key in priorityKeys }) {
        if (drawn >= 12) break
        val name = names[region.key]?.takeIf { it.isNotBlank() }?.let { if (outline != null) it.uppercase() else it } ?: continue
        val candidates = region.anchors.map { it to project(it.point) }.filter { (_, p) ->
            p.x in margin..(size.width - margin) && p.y in margin..(size.height - margin)
        }
        if (candidates.isEmpty()) continue
        // Project the outline only if the fast interior-circle test cannot fit a label.
        val shape by lazy {
            val coords = region.ring.coordinates
            buildList(coords.size / 2) {
                for (i in 0 until coords.size - 1 step 2) {
                    add(project(GeoPoint(coords[i + 1].toDouble(), coords[i].toDouble())))
                }
            }
        }
        var placed = false
        // Keep the normal type size first. A compact but legible size is allowed for small countries.
        for (fontSize in listOf(11.sp, 10.sp)) {
            val measured = textMeasurer.measure(name, style = style.copy(fontSize = fontSize))
            val halfWidth = measured.size.width / 2f
            val halfHeight = measured.size.height / 2f
            for ((anchor, p) in candidates) {
                val rect = Rect(p.x - halfWidth - margin / 2, p.y - halfHeight - margin / 2,
                    p.x + halfWidth + margin / 2, p.y + halfHeight + margin / 2)
                if (rect.left < margin || rect.top < margin || rect.right > size.width - margin || rect.bottom > size.height - margin) continue
                if (occupied.any { it.overlaps(rect) }) continue
                val point = anchor.point
                val radius = anchor.clearanceDegrees * 0.9
                val lonRadius = radius / kotlin.math.cos(point.lat * kotlin.math.PI / 180.0).coerceAtLeast(0.05)
                val vertical = project(GeoPoint((point.lat + radius).coerceAtMost(85.0), point.lon))
                val horizontal = project(GeoPoint(point.lat, point.lon + lonRadius))
                val safeRadius = minOf((vertical - p).getDistance(), (horizontal - p).getDistance())
                val requiredRadius = kotlin.math.sqrt(halfWidth * halfWidth + halfHeight * halfHeight) + 2.dp.toPx()
                val inkBounds = Rect(p.x - halfWidth - 1.dp.toPx(), p.y - halfHeight - 1.dp.toPx(),
                    p.x + halfWidth + 1.dp.toPx(), p.y + halfHeight + 1.dp.toPx())
                if (safeRadius < requiredRadius && !countryLabelRectFits(inkBounds, shape)) continue
                outline?.let { drawText(measured, it, Offset(p.x - halfWidth, p.y - halfHeight), drawStyle = Stroke(1.8.dp.toPx(), join = StrokeJoin.Round)) }
                drawText(measured, topLeft = Offset(p.x - halfWidth, p.y - halfHeight))
                occupied += rect
                drawn++
                placed = true
                break
            }
            if (placed) break
        }
    }
    return occupied.drop(excluded.size)
}
