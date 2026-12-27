package io.tripventory.compose.mappamundi

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.mappamundi.FloatingCountry
import io.tripventory.shared.mappamundi.MappaMeasure
import io.tripventory.shared.mappamundi.MappaMundiCountry
import io.tripventory.shared.mappamundi.floatingContinents
import io.tripventory.shared.mappamundi.mappaMundiLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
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
internal class MappaWorld(
    val anchors: Map<String, Anchor>,
    val outlines: List<FloatArray>,
    val shapes: Map<String, MappaShape>,
    val rings: List<WorldMapRing>,
)

/**
 * A country's real outline without the projection's shear, fitted into a unit circle around its middle.
 * [toWorld] maps it back onto the map, relative to the country's anchor and in world units.
 */
internal class MappaShape(val outlines: List<FloatArray>, val toWorld: Back) {
    /** World offset of a unit point (u, v): x = [xx] (u + [mx]) + [xy] (v + [my]), y = [yy] (v + [my]). */
    class Back(val xx: Float, val xy: Float, val yy: Float, val mx: Float, val my: Float)

    val area: Double by lazy {
        outlines.sumOf { ring ->
            var twice = 0.0
            var j = ring.size - 2
            for (i in ring.indices step 2) {
                twice += ring[j].toDouble() * ring[i + 1] - ring[i].toDouble() * ring[j + 1]
                j = i
            }
            abs(twice) / 2
        }
    }

    /** Circles (x, y, radius) that cover the outline, the roomiest first. They stand in for it in the layout. */
    val lobes: FloatArray by lazy { cover() }

    val top: Float by lazy { outlines.minOf { ring -> (1 until ring.size step 2).minOf { ring[it] } } }
    val bottom: Float by lazy { outlines.maxOf { ring -> (1 until ring.size step 2).maxOf { ring[it] } } }

    fun contains(x: Float, y: Float): Boolean = outlines.any { it.encloses(x, y) }

    private fun edgeDistance(x: Float, y: Float): Float {
        var best = Float.POSITIVE_INFINITY
        for (ring in outlines) {
            var j = ring.size - 2
            for (i in ring.indices step 2) {
                val dx = ring[i] - ring[j]
                val dy = ring[i + 1] - ring[j + 1]
                val length = dx * dx + dy * dy
                val t = if (length == 0f) 0f else (((x - ring[j]) * dx + (y - ring[j + 1]) * dy) / length).coerceIn(0f, 1f)
                val ex = x - ring[j] - t * dx
                val ey = y - ring[j + 1] - t * dy
                best = minOf(best, ex * ex + ey * ey)
                j = i
            }
        }
        return sqrt(best)
    }

    private fun cover(): FloatArray {
        val step = 2f / LOBE_GRID
        val inside = buildList {
            for (row in 0..LOBE_GRID) for (column in 0..LOBE_GRID) {
                val x = -1 + column * step
                val y = -1 + row * step
                if (contains(x, y)) add(floatArrayOf(x, y, maxOf(edgeDistance(x, y), step * 0.55f)))
            }
        }.sortedByDescending { it[2] }
        val chosen = mutableListOf<FloatArray>()
        for (spot in inside) if (chosen.none { hypot(it[0] - spot[0], it[1] - spot[1]) < it[2] }) chosen += spot
        // Islands that slip between grid points still need their own space.
        for (ring in outlines) if (inside.none { ring.encloses(it[0], it[1]) }) {
            val left = (ring.indices step 2).minOf { ring[it] }
            val right = (ring.indices step 2).maxOf { ring[it] }
            val high = (1 until ring.size step 2).minOf { ring[it] }
            val low = (1 until ring.size step 2).maxOf { ring[it] }
            chosen += floatArrayOf((left + right) / 2, (high + low) / 2, maxOf(right - left, low - high) / 2)
        }
        // Capes and peninsulas reach past the inner circles; guard their tips as well.
        for (ring in outlines) for (i in ring.indices step 2) {
            if (chosen.none { hypot(it[0] - ring[i], it[1] - ring[i + 1]) < it[2] + LOBE_SLACK }) {
                chosen += floatArrayOf(ring[i], ring[i + 1], LOBE_SLACK)
            }
        }
        return FloatArray(chosen.size * 3) { chosen[it / 3][it % 3] }
    }
}

private const val LOBE_GRID = 16
private const val LOBE_SLACK = 0.05f

/** Even-odd test for a flat x/y ring. */
internal fun FloatArray.encloses(x: Float, y: Float): Boolean {
    var inside = false
    var j = size - 2
    for (i in indices step 2) {
        if ((this[i + 1] > y) != (this[j + 1] > y) &&
            x < (this[j] - this[i]) * (y - this[i + 1]) / (this[j + 1] - this[i + 1]) + this[i]) inside = !inside
        j = i
    }
    return inside
}

// The fine coast is a few pixels off at the deepest zoom; the coarse one stays below a pixel up to COARSE_SCALE.
private const val LAND_DETAIL = 0.0003f
private const val COARSE_DETAIL = 0.0012f
internal const val COARSE_SCALE = 800f
private const val SHAPE_DETAIL = 0.006f
private const val SHAPE_REACH = 0.35f
private const val SHAPE_MIN_AREA = 0.01

private class ProjectedRing(val source: WorldMapRing, val outline: FloatArray, val area: Double)

internal fun FloatArray.coarse(): FloatArray = simplified(COARSE_DETAIL)

/** Drops vertices closer than [detail] to the last kept one. Small rings stay exact. */
private fun FloatArray.simplified(detail: Float): FloatArray {
    if (size <= 24) return this
    val kept = FloatArray(size)
    kept[0] = this[0]
    kept[1] = this[1]
    var n = 2
    for (i in 2 until size step 2) {
        val dx = this[i] - kept[n - 2]
        val dy = this[i + 1] - kept[n - 1]
        if (dx * dx + dy * dy < detail * detail) continue
        kept[n++] = this[i]
        kept[n++] = this[i + 1]
    }
    return if (n < 12) this else kept.copyOf(n)
}

/** The largest polygon plus its near neighbours, so Japan keeps its islands but France stays in Europe. */
private fun shapeOf(rings: List<ProjectedRing>, anchor: Anchor): MappaShape? {
    val main = rings.maxByOrNull { it.area }?.takeIf { it.area > 0.0 } ?: return null
    val box = main.source
    val reach = box.spanDegrees * SHAPE_REACH
    val near = rings.filter {
        val lon = (it.source.minLon + it.source.maxLon) / 2
        val lat = (it.source.minLat + it.source.maxLat) / 2
        it === main || it.area >= main.area * SHAPE_MIN_AREA &&
            lon in box.minLon - reach..box.maxLon + reach && lat in box.minLat - reach..box.maxLat + reach
    }
    // Invert the projection's local derivative to get true local proportions.
    val lon = (box.minLon + box.maxLon) / 2.0
    val lat = ((box.minLat + box.maxLat) / 2.0).coerceIn(-85.0, 85.0)
    val step = 0.01
    val west = equalEarth(lon - step, lat)
    val east = equalEarth(lon + step, lat)
    val south = equalEarth(lon, lat - step)
    val north = equalEarth(lon, lat + step)
    val a = (east.first - west.first) / (2 * step)
    val b = (north.first - south.first) / (2 * step)
    val d = (north.second - south.second) / (2 * step)
    val shrink = cos(lat * PI / 180)
    val xx = shrink / a
    val xy = -shrink * b / (a * d)
    val yy = -1 / d
    var left = Double.POSITIVE_INFINITY
    var right = Double.NEGATIVE_INFINITY
    var top = Double.POSITIVE_INFINITY
    var bottom = Double.NEGATIVE_INFINITY
    fun visit(block: (Double, Double) -> Unit) = near.forEach { ring ->
        for (i in ring.outline.indices step 2) {
            val x = ring.outline[i] - anchor.x
            val y = ring.outline[i + 1] - anchor.y
            block(xx * x + xy * y, yy * y)
        }
    }
    visit { x, y ->
        left = minOf(left, x); right = maxOf(right, x)
        top = minOf(top, y); bottom = maxOf(bottom, y)
    }
    val mx = (left + right) / 2
    val my = (top + bottom) / 2
    var radius = 0.0
    visit { x, y -> radius = maxOf(radius, hypot(x - mx, y - my)) }
    if (radius <= 0.0) return null
    return MappaShape(
        near.map { ring ->
            FloatArray(ring.outline.size) {
                val i = it / 2 * 2
                val x = ring.outline[i] - anchor.x
                val y = ring.outline[i + 1] - anchor.y
                ((if (it % 2 == 0) xx * x + xy * y - mx else yy * y - my) / radius).toFloat()
            }.simplified(SHAPE_DETAIL)
        },
        MappaShape.Back((radius / xx).toFloat(), (-xy * radius / (xx * yy)).toFloat(), (radius / yy).toFloat(),
            (mx / radius).toFloat(), (my / radius).toFloat())
    )
}

internal fun projectWorld(rings: List<WorldMapRing>): MappaWorld {
    val anchors = mutableMapOf<String, Anchor>()
    val outlines = ArrayList<FloatArray>(rings.size)
    val projected = mutableMapOf<String, MutableList<ProjectedRing>>()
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
        outlines.add(outline.simplified(LAND_DETAIL))
        val area = abs(twiceArea) / 2
        projected.getOrPut(ring.countryKey) { mutableListOf() }.add(ProjectedRing(ring, outline, area))
        if (area <= (anchors[ring.countryKey]?.area ?: -1.0)) continue
        val x = if (area < 1e-16) x0 else x0 + cx / (3 * twiceArea)
        val y = if (area < 1e-16) y0 else y0 + cy / (3 * twiceArea)
        anchors[ring.countryKey] = Anchor(x.coerceIn(0.0, 2.0), y.coerceIn(0.0, 1.0), area)
    }
    val shapes = projected.mapNotNull { (key, own) ->
        shapeOf(own, anchors.getValue(key))?.let { key to it }
    }.toMap()
    return MappaWorld(anchors, outlines, shapes, rings)
}

/** The part of the world the travelled circles occupy, padded for their rings. Null means the whole world. */
internal fun List<MappaMark>.frame(): Rect? {
    if (isEmpty()) return null
    val pad = 0.03f
    return Rect(
        minOf { minOf(it.center.x - it.radius, it.start.x) } - pad, minOf { it.center.y - it.radius } - pad,
        maxOf { maxOf(it.center.x + it.radius, it.start.x) } + pad, maxOf { it.center.y + it.radius } + pad
    )
}

internal val OverviewStatsCountryDto.key: String get() = mapKey ?: isoAlpha3.orEmpty()

internal data class MappaMark(
    val country: OverviewStatsCountryDto,
    val start: Offset,
    val center: Offset,
    val radius: Float,
    /** Whether [radius] is a bubble's, rather than the reach of the country's own outline. */
    val bubble: Boolean = true,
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

/** Real outlines with areas proportional to the measure, drifted apart so that none touch. */
internal fun MappaWorld.floating(countries: List<OverviewStatsCountryDto>, measure: MappaMeasure): List<MappaMark> {
    val byKey = countries.associateBy { it.key }.filterKeys { it in anchors && it in shapes }
    val places = floatingContinents(byKey.map { (key, country) ->
        val anchor = anchors.getValue(key)
        val shape = shapes.getValue(key)
        FloatingCountry(key, anchor.x, anchor.y, measure.value(requireNotNull(country.mappa)), shape.area, shape.lobes)
    }).associateBy { it.key }
    return byKey.keys.sorted().map { key ->
        val anchor = anchors.getValue(key)
        val start = Offset(anchor.x.toFloat(), anchor.y.toFloat())
        val place = places[key]
        MappaMark(byKey.getValue(key), start,
            if (place == null) start else Offset(place.x.toFloat(), place.y.toFloat()), place?.scale?.toFloat() ?: 0f, bubble = false)
    }
}
