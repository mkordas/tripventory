package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.shared.explore.GeoPoint

/** Label candidates are derived from the bundled polygons, never guessed from bounding-box centres. */
internal data class CountryLabelAnchor(val point: GeoPoint, val clearanceDegrees: Double)
internal data class CountryLabelRegion(val key: String, val anchors: List<CountryLabelAnchor>)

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
        if (anchors.isEmpty()) null else (width * height) to CountryLabelRegion(ring.countryKey, anchors.sortedByDescending { it.clearanceDegrees })
    }.sortedByDescending { it.first }.map { it.second }

/** Fixed screen-size, localized labels, collision-free with markers, controls and each other. */
internal fun DrawScope.drawCountryLabels(
    regions: List<CountryLabelRegion>,
    names: Map<String, String>,
    textMeasurer: TextMeasurer,
    dark: Boolean,
    excluded: List<Rect>,
    project: (GeoPoint) -> Offset,
) {
    val margin = 8.dp.toPx()
    val occupied = excluded.toMutableList()
    val style = TextStyle(
        color = if (dark) Color(0xFFCED8E2).copy(alpha = 0.82f) else Color(0xFF334155),
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
    )
    var drawn = 0
    for (region in regions) {
        if (drawn >= 12) break
        val name = names[region.key]?.takeIf { it.isNotBlank() } ?: continue
        val candidates = region.anchors.map { it to project(it.point) }.filter { (_, p) ->
            p.x in margin..(size.width - margin) && p.y in margin..(size.height - margin)
        }
        if (candidates.isEmpty()) continue
        val measured = textMeasurer.measure(name, style = style)
        val halfWidth = measured.size.width / 2f
        val halfHeight = measured.size.height / 2f
        for ((anchor, p) in candidates) {
            // Reserve enough interior space for the label rectangle, not merely its centre.
            // Sample the local projection in both directions; use the smaller scale.
            val point = anchor.point
            val radius = anchor.clearanceDegrees * 0.9
            val lonRadius = radius / kotlin.math.cos(point.lat * kotlin.math.PI / 180.0).coerceAtLeast(0.05)
            val vertical = project(GeoPoint((point.lat + radius).coerceAtMost(85.0), point.lon))
            val horizontal = project(GeoPoint(point.lat, point.lon + lonRadius))
            val safeRadius = minOf((vertical - p).getDistance(), (horizontal - p).getDistance())
            val requiredRadius = kotlin.math.sqrt(halfWidth * halfWidth + halfHeight * halfHeight) + 2.dp.toPx()
            if (safeRadius < requiredRadius) continue
            val rect = Rect(p.x - halfWidth - margin / 2, p.y - halfHeight - margin / 2,
                p.x + halfWidth + margin / 2, p.y + halfHeight + margin / 2)
            if (rect.left < margin || rect.top < margin || rect.right > size.width - margin || rect.bottom > size.height - margin) continue
            if (occupied.any { it.overlaps(rect) }) continue
            drawText(measured, topLeft = Offset(p.x - halfWidth, p.y - halfHeight))
            occupied += rect
            drawn++
            break
        }
    }
}
