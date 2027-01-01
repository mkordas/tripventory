package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.domain.wrapped.YearMapFilmData
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The Natural Earth projection (T. Patterson; polynomial by B. Savric, public). The app's Robinson table bends at every fifth
 * parallel, which a close camera would show; this one is smooth at every scale. Radians in, [y] grows to the south.
 */
internal object YearMapProjection {
    /** Half of the width of the whole world. */
    const val HALF_WIDTH = 2.7354f

    fun x(lon: Double, lat: Double): Double {
        val p = lat * lat
        val q = p * p
        return lon * (0.8707 - 0.131979 * p + q * (-0.013791 + q * (0.003971 * p - 0.001529 * q)))
    }

    fun y(lat: Double): Double {
        val p = lat * lat
        val q = p * p
        return -lat * (1.007226 + p * (0.015085 + q * (-0.044475 + 0.028874 * p - 0.005916 * q)))
    }

    fun point(lonDegrees: Double, latDegrees: Double): Offset =
        Offset(x(lonDegrees * RAD, latDegrees * RAD).toFloat(), y(latDegrees * RAD).toFloat())

    const val RAD = PI / 180
}

/** Where the picture looks: degrees relative to the middle meridian of the map, and pixels of the 1080 wide picture per map unit. */
internal data class YearMapCamera(val lon: Double, val lat: Double, val scale: Double, val focusY: Double = 860.0) {
    /**
     * Map to picture. Near the edge of a world map the land leans; the closer the camera, the more this straightens the land
     * around the middle of the picture, so a country looks as on a map of its own. The outlines themselves are never changed.
     */
    fun matrix(): Matrix {
        val p = YearMapProjection
        val lo = lon * p.RAD
        val la = lat * p.RAD
        val h = 1e-4
        val c = cos(la).coerceAtLeast(0.1)
        // Steps of the same real length to the east and to the south, as they appear on the map.
        val ex = (p.x(lo + h, la) - p.x(lo - h, la)) / (2 * h * c)
        val sx = -(p.x(lo, la + h) - p.x(lo, la - h)) / (2 * h)
        val sy = -(p.y(la + h) - p.y(la - h)) / (2 * h)
        val size = sqrt(abs(ex * sy))
        // Inverse of [ex sx; 0 sy], kept at the same area.
        val close = smooth(((ln(scale) - ln(280.0)) / (ln(900.0) - ln(280.0))).coerceIn(0.0, 1.0))
        val a = 1 + (size / ex - 1) * close
        val b = (-sx * size / (ex * sy)) * close
        val d = 1 + (size / sy - 1) * close
        val x0 = p.x(lo, la)
        val y0 = p.y(la)
        return Matrix().apply {
            values[Matrix.ScaleX] = (scale * a).toFloat()
            values[Matrix.SkewX] = (scale * b).toFloat()
            values[Matrix.ScaleY] = (scale * d).toFloat()
            values[Matrix.TranslateX] = (540.0 - scale * (a * x0 + b * y0)).toFloat()
            values[Matrix.TranslateY] = (focusY - scale * d * y0).toFloat()
        }
    }

    companion object {
        fun smooth(t: Double): Double = t * t * (3 - 2 * t)

        /**
         * One flight by J. van Wijk and W. Nuij (2003): it rises far enough to see both ends on the way, and the picture passes at an
         * even speed, close up as well as from afar. [e] is already eased.
         */
        fun between(a: YearMapCamera, b: YearMapCamera, e: Double): YearMapCamera {
            val path = Path(a, b)
            val (share, scale) = path.at(e)
            return YearMapCamera(a.lon + (b.lon - a.lon) * share, a.lat + (b.lat - a.lat) * share, scale, a.focusY + (b.focusY - a.focusY) * e)
        }

        /** How long a flight feels: pictures passed by, in units of the zoom by a factor of e. */
        fun length(a: YearMapCamera, b: YearMapCamera): Double = Path(a, b).length

        private class Path(private val a: YearMapCamera, private val b: YearMapCamera) {
            private val way = (YearMapProjection.point(b.lon, b.lat) - YearMapProjection.point(a.lon, a.lat)).getDistance().toDouble()
            private val w0 = VIEW / a.scale
            private val w1 = VIEW / b.scale
            private val flat = way < 1e-3 * minOf(w0, w1)
            private val r0 = if (flat) 0.0 else -asinh((w1 * w1 - w0 * w0 + R2 * R2 * way * way) / (2 * w0 * R2 * way))
            private val r1 = if (flat) 0.0 else -asinh((w1 * w1 - w0 * w0 - R2 * R2 * way * way) / (2 * w1 * R2 * way))
            val length: Double = if (flat) abs(ln(w1 / w0)) / RISE else (r1 - r0) / RISE

            /** Share of the way and the scale at [e]. */
            fun at(e: Double): Pair<Double, Double> = when {
                e <= 0.0 -> 0.0 to a.scale
                e >= 1.0 -> 1.0 to b.scale
                flat -> e to exp(ln(a.scale) + (ln(b.scale) - ln(a.scale)) * e)
                else -> {
                    val r = r0 + (r1 - r0) * e
                    w0 / R2 * (cosh(r0) * tanh(r) - sinh(r0)) / way to a.scale * cosh(r) / cosh(r0)
                }
            }
        }

        private const val VIEW = 900.0
        /** How willingly a flight rises. */
        private const val RISE = 1.25
        private const val R2 = RISE * RISE
    }
}

/**
 * How closely an outline follows the source. A point that lies closer to the one before than [step] map units cannot be seen up to
 * [most] pixels per unit, not even in the largest video; leaving it out makes the preview fast enough for a phone.
 */
internal enum class YearMapDetail(val most: Double, val step: Float) {
    WORLD(300.0, 0.0032f), REGION(1_000.0, 0.0011f), CLOSE(Double.MAX_VALUE, 0f);
    companion object { fun of(scale: Double) = entries.first { scale <= it.most } }
}

internal class YearMapShape { val path = Path(); val outline = Path(); val bounds: Rect by lazy { path.getBounds() } }

/** One country on the map of the film. */
internal class YearMapLand(val key: String, private val levels: List<YearMapShape>, /** The main body, without far islands and overseas parts. */ val main: Rect, val coast: Path, /** In the open sea, more than a degree from any other country. */ val remote: Boolean) {
    /** Extent of the largest single piece; an archipelago of atolls is wide, yet none of its islands can be seen from afar. */
    val body: Rect = coast.getBounds()
    val piece: Float = maxOf(body.width, body.height)
    /** Too small to be seen in the closest picture of an ordinary country. */
    val small: Boolean = piece < 0.026f
    /** The outline for a picture of [scale] pixels per map unit. */
    fun shape(scale: Double): YearMapShape = levels[YearMapDetail.of(scale).ordinal]
    val bounds: Rect = levels.last().bounds
    /** Where a sign stands. Between far atolls there is only water, so a small country has it on its largest island. */
    val center: Offset get() = if (small) body.center else main.center
}

/**
 * The outlines of the world, projected once around [middle] and cached. Only the camera changes from frame to frame.
 */
internal class YearMapGeometry(rings: List<WorldMapRing>, film: YearMapFilmData) {
    /** Longitude in the middle of the map. The usual one cuts through the Bering Strait; it moves only when the cut would hit a visited country. */
    val middle: Double
    val lands: Map<String, YearMapLand>
    private val tiles = YearMapDetail.entries.map { HashMap<Int, YearMapShape>() }

    /** The quiet world under the coloured countries, for a picture of [scale] pixels per map unit. Parts outside [view] are not drawn at all. */
    fun world(scale: Double, view: Rect): List<YearMapShape> = tiles[YearMapDetail.of(scale).ordinal].values.filter { it.bounds.overlaps(view) }
    val graticule = Path()
    /** Small countries drawn inside or over others, such as Kosovo or the Vatican, keep their own colour on top. */
    val order: List<YearMapLand>

    init {
        val keys = film.countries.mapTo(hashSetOf()) { it.key }
        // The film shows the country set of the person: parts are drawn instead of the whole only when one of them is listed.
        val uk = WorldMapData.UK_CONSTITUENT_KEYS.any { it in keys }
        val groups = WorldMapData.ISO_EXPANDED_GROUPS.filterValues { (_, units) -> units.any { it in keys } }.keys
        val shown = WorldMapData.visibleRings(includeUkConstituents = uk, sourceRings = rings, expandedGroups = groups)
        val byKey = shown.groupBy { it.countryKey }
        middle = middleFor(film.visited.mapNotNull { c -> byKey[c.key]?.let(::largest) }.map { (it.minLon + it.maxLon) / 2.0 })
        val lands = LinkedHashMap<String, YearMapLand>()
        for ((key, parts) in byKey) {
            val land = if (key in keys) land(key, parts, shown) else null
            if (land != null) lands[key] = land
            if (key != "ATA" || key in keys) for (ring in parts) {
                if (ring.coordinates.size < 6) continue
                for (part in cut(ring.coordinates)) {
                    val points = part.map { (lon, lat) -> YearMapProjection.point(lon, lat) }
                    val middle = points[points.size / 2]
                    for (detail in YearMapDetail.entries) {
                        val cell = if (detail == YearMapDetail.WORLD) 0 else ((middle.x + 3) / 0.55f).toInt() * 100 + ((middle.y + 2) / 0.55f).toInt()
                        trace(part, points, detail.step, tiles[detail.ordinal].getOrPut(cell) { YearMapShape() })
                    }
                }
            }
        }
        this.lands = lands
        order = lands.values.sortedBy { if (it.key in WorldMapData.PRIORITY_OVERLAY_KEYS) 1 else 0 }
        for (lon in -180..180 step 15) line((-90..90 step 3).map { YearMapProjection.point(lon.toDouble(), it.toDouble()) })
        for (lat in -75..75 step 15) line((-180..180 step 6).map { YearMapProjection.point(it.toDouble(), lat.toDouble()) })
    }

    /** Degrees relative to [middle], within half a turn. */
    fun relative(lon: Double): Double = ((lon - middle + 540.0) % 360.0 + 360.0) % 360.0 - 180.0

    /** Latitude and longitude, both relative to the map, of a point of the map. */
    fun unproject(at: Offset): Pair<Double, Double> {
        var lat = -at.y / 1.0
        repeat(12) { lat -= (YearMapProjection.y(lat) - at.y) / ((YearMapProjection.y(lat + 1e-5) - YearMapProjection.y(lat - 1e-5)) / 2e-5) }
        return at.x / YearMapProjection.x(1.0, lat) / YearMapProjection.RAD to lat / YearMapProjection.RAD
    }

    /**
     * Adds one ring as a surface and as a coast. The data cut countries at 180 degrees and the map cuts them at its edge; neither
     * is a coast. Leaves out points closer than [step] to the one before.
     */
    private fun trace(part: List<Pair<Double, Double>>, points: List<Offset>, step: Float, into: YearMapShape) {
        val (path, outline) = into.path to into.outline
        val kept = ArrayList<Int>(points.size)
        for (i in points.indices) if (i == 0 || step == 0f || onSeam(part[i].first) || (points[i] - points[kept.last()]).getDistance() >= step) kept += i
        // Specks that vanish from afar: the countries of the film have signs for them.
        if (kept.size < 3) return
        kept.forEachIndexed { n, i -> if (n == 0) path.moveTo(points[i].x, points[i].y) else path.lineTo(points[i].x, points[i].y) }
        path.close()
        for (n in 0..kept.size) {
            val i = kept[n % kept.size]
            val before = part[kept[(n + kept.size - 1) % kept.size]].first
            val seam = onSeam(part[i].first) && onSeam(before) && abs(part[i].first - before) < 0.01
            if (n == 0 || seam) outline.moveTo(points[i].x, points[i].y) else outline.lineTo(points[i].x, points[i].y)
        }
    }

    private fun line(points: List<Offset>) = points.forEachIndexed { i, p -> if (i == 0) graticule.moveTo(p.x, p.y) else graticule.lineTo(p.x, p.y) }

    private fun land(key: String, rings: List<WorldMapRing>, world: List<WorldMapRing>): YearMapLand {
        val levels = YearMapDetail.entries.map { YearMapShape() }
        val coast = YearMapShape()
        val first = largest(rings)
        val midLon = (first.minLon + first.maxLon) / 2
        val midLat = (first.minLat + first.maxLat) / 2
        val reach = first.spanDegrees * 1.1f + 2f
        val body = Path()
        for (ring in rings) {
            val c = ring.coordinates
            if (c.size < 6) continue
            val near = abs((ring.minLon + ring.maxLon) / 2 - midLon) < reach && abs((ring.minLat + ring.maxLat) / 2 - midLat) < reach
            for (part in cut(c)) {
                val points = part.map { (lon, lat) -> YearMapProjection.point(lon, lat) }
                for (detail in YearMapDetail.entries) trace(part, points, detail.step, levels[detail.ordinal])
                if (near) { points.forEachIndexed { i, p -> if (i == 0) body.moveTo(p.x, p.y) else body.lineTo(p.x, p.y) }; body.close() }
                if (ring === first) trace(part, points, 0f, coast)
            }
        }
        return YearMapLand(key, levels, if (body.isEmpty) levels.last().bounds else body.getBounds(), coast.outline,
            world.none { it.countryKey != key && midLon > it.minLon - 1 && midLon < it.maxLon + 1 && midLat > it.minLat - 1 && midLat < it.maxLat + 1 })
    }

    private fun onSeam(lon: Double) = abs(abs(lon) - 180) < 0.02 || abs(abs(lon + middle) - 180) < 0.02

    /** A ring relative to the middle meridian, split where it crosses the edge of the map. */
    private fun cut(c: FloatArray): List<List<Pair<Double, Double>>> {
        val points = (0 until c.size / 2).map { (c[it * 2] - middle) to c[it * 2 + 1].toDouble() }
        val low = points.minOf { it.first }
        val high = points.maxOf { it.first }
        return when {
            low >= -180 && high <= 180 -> listOf(points)
            high <= -180 -> listOf(points.map { it.first + 360 to it.second })
            low >= 180 -> listOf(points.map { it.first - 360 to it.second })
            low < -180 -> listOf(clip(points, -180.0, 1), clip(points, -180.0, -1).map { it.first + 360 to it.second })
            else -> listOf(clip(points, 180.0, -1), clip(points, 180.0, 1).map { it.first - 360 to it.second })
        }.filter { it.size >= 3 }
    }

    /** Sutherland and Hodgman for one meridian; [side] is 1 to keep the east. */
    private fun clip(points: List<Pair<Double, Double>>, at: Double, side: Int): List<Pair<Double, Double>> {
        val out = ArrayList<Pair<Double, Double>>()
        for (i in points.indices) {
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val inA = (a.first - at) * side >= 0
            val inB = (b.first - at) * side >= 0
            if (inA) out += a
            if (inA != inB) out += at to a.second + (b.second - a.second) * (at - a.first) / (b.first - a.first)
        }
        return out
    }

    private fun largest(rings: List<WorldMapRing>): WorldMapRing =
        rings.maxBy { (it.maxLon - it.minLon).toDouble() * (it.maxLat - it.minLat) * cos((it.maxLat + it.minLat) / 2 * YearMapProjection.RAD) }

    companion object {
        private const val USUAL = 11.0

        fun middleFor(visited: List<Double>): Double {
            fun clearance(middle: Double) = visited.minOfOrNull { lon -> 180 - abs(((lon - middle + 540) % 360 + 360) % 360 - 180) } ?: 180.0
            return if (clearance(USUAL) >= 12) USUAL else listOf(USUAL, 160.0, -100.0, 70.0).maxBy(::clearance)
        }
    }
}
