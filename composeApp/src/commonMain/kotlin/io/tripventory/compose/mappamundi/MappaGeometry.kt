package io.tripventory.compose.mappamundi

import androidx.compose.ui.geometry.Offset
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.mappamundi.MappaMeasure
import io.tripventory.shared.mappamundi.MappaMundiCountry
import io.tripventory.shared.mappamundi.mappaMundiLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val A1 = 1.340264
private const val A2 = -0.081106
private const val A3 = 0.000893
private const val A4 = 0.003796
private val m = sqrt(3.0) / 2.0
private val halfWidth = PI / (m * A1)
private val halfHeight = northing(PI / 3)

private fun northing(theta: Double): Double {
    val t2 = theta * theta
    return theta * (A1 + t2 * (A2 + t2 * t2 * (A3 + t2 * A4)))
}

/** Equal Earth, normalized to the layout's 2 × 1 world, north at the top. */
internal fun equalEarth(lon: Double, lat: Double): Pair<Double, Double> {
    val theta = asin(m * sin(lat * PI / 180))
    val t2 = theta * theta
    val derivative = A1 + t2 * (3 * A2 + t2 * t2 * (7 * A3 + 9 * A4 * t2))
    val x = lon * PI / 180 * cos(theta) / (m * derivative)
    return (1 + x / halfWidth) to (0.5 - northing(theta) / (2 * halfHeight))
}

internal data class Anchor(val x: Double, val y: Double, val area: Double)
internal data class MappaWorld(val anchors: Map<String, Anchor>, val outlines: List<FloatArray>)

internal fun projectWorld(rings: List<WorldMapRing>): MappaWorld {
    val anchors = mutableMapOf<String, Anchor>()
    val outlines = ArrayList<FloatArray>(rings.size)
    for (ring in rings) {
        val points = ring.coordinates
        if (points.size < 6) continue
        // Translate before summing cross products so microstates retain precision.
        val (x0, y0) = equalEarth(points[0].toDouble(), points[1].toDouble())
        val outline = FloatArray(points.size)
        outline[0] = x0.toFloat()
        outline[1] = y0.toFloat()
        var twiceArea = 0.0
        var cx = 0.0
        var cy = 0.0
        var px = 0.0
        var py = 0.0
        for (i in 2 until points.size step 2) {
            val (x, y) = equalEarth(points[i].toDouble(), points[i + 1].toDouble())
            outline[i] = x.toFloat()
            outline[i + 1] = y.toFloat()
            val dx = x - x0
            val dy = y - y0
            val cross = px * dy - py * dx
            twiceArea += cross
            cx += (px + dx) * cross
            cy += (py + dy) * cross
            px = dx
            py = dy
        }
        outlines.add(outline)
        val area = abs(twiceArea) / 2
        if (area <= (anchors[ring.countryKey]?.area ?: -1.0)) continue
        val x = if (area < 1e-16) x0 else x0 + cx / (3 * twiceArea)
        val y = if (area < 1e-16) y0 else y0 + cy / (3 * twiceArea)
        anchors[ring.countryKey] = Anchor(x.coerceIn(0.0, 2.0), y.coerceIn(0.0, 1.0), area)
    }
    return MappaWorld(anchors, outlines)
}

internal val OverviewStatsCountryDto.key: String get() = mapKey ?: isoAlpha3.orEmpty()

internal data class MappaMark(
    val country: OverviewStatsCountryDto,
    val start: Offset,
    val center: Offset,
    val radius: Float,
)

internal fun MappaWorld.marks(countries: List<OverviewStatsCountryDto>, measure: MappaMeasure): List<MappaMark> {
    val byKey = countries.associateBy { it.key }
    val input = byKey.mapNotNull { (key, country) ->
        val anchor = anchors[key] ?: return@mapNotNull null
        MappaMundiCountry(key, anchor.x, anchor.y, measure.value(requireNotNull(country.mappa)))
    }
    val circles = mappaMundiLayout(input).associateBy { it.iso }
    return input.sortedBy { it.iso }.map {
        val circle = circles[it.iso]
        val start = Offset(it.x.toFloat(), it.y.toFloat())
        MappaMark(byKey.getValue(it.iso), start,
            if (circle == null) start else Offset(circle.x.toFloat(), circle.y.toFloat()),
            circle?.radius?.toFloat() ?: 0f)
    }
}
