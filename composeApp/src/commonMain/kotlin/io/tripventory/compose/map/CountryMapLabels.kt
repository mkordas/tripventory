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
internal data class CountryLabelRegion(val key: String, val anchors: List<GeoPoint>)

internal fun countryLabelRegions(rings: List<WorldMapRing>): List<CountryLabelRegion> =
    rings.groupBy { it.countryKey }.values.mapNotNull { parts ->
        // The largest geographic ring provides the main label; no labels for offshore fragments.
        val ring = parts.maxByOrNull { (it.maxLon - it.minLon) * (it.maxLat - it.minLat) } ?: return@mapNotNull null
        val width = ring.maxLon - ring.minLon
        val height = ring.maxLat - ring.minLat
        if (width < 0.25f || height < 0.25f || width > 180f) return@mapNotNull null
        val anchors = buildList {
            // Centre first for stability, then nearby interior positions for clipped regional views.
            for (fraction in listOf(0.5, 0.25, 0.75, 0.125, 0.875)) {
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
                        add(GeoPoint(lat, left + (right - left) * position))
                    }
                }
            }
        }
        if (anchors.isEmpty()) null else (width * height) to CountryLabelRegion(ring.countryKey, anchors)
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
        val candidates = region.anchors.map(project).filter { p ->
            p.x in margin..(size.width - margin) && p.y in margin..(size.height - margin)
        }
        if (candidates.isEmpty()) continue
        val measured = textMeasurer.measure(name, style = style)
        val halfWidth = measured.size.width / 2f
        val halfHeight = measured.size.height / 2f
        for (p in candidates) {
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
