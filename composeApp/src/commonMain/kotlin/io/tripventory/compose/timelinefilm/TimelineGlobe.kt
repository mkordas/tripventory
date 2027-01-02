package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import io.tripventory.compose.globe.GlobeCoasts
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.compose.wrapped.film.FilmType
import io.tripventory.shared.domain.timeline.TimelineTown
import io.tripventory.shared.domain.timeline.TimelineTowns
import io.tripventory.shared.domain.timeline.TimelineVector
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.CancellationException

/** An eye over the point [look], [height] radii above the ground and leaning back to the south by [tilt]. */
internal class TimelineEye(look: TimelineVector, val height: Double, tilt: Double, private val cx: Float = 540f, private val cy: Float = MIDDLE) {
    private val up = look.unit()
    private val east = (TimelineVector(0.0, 0.0, 1.0) cross up).let { if (it.length < 1e-6) TimelineVector(1.0, 0.0, 0.0) else it.unit() }
    private val north = up cross east
    val at = up + (up * cos(tilt) - north * sin(tilt)) * height
    val far = at.length
    val toward = at * (1 / far)
    private val z = (up - at).unit()
    private val down = (z cross east).let { if ((it dot north) > 0) it * -1.0 else it }
    /** Radius of the earth in the middle of the picture, in pixels. */
    val radius: Float = (FOCAL / sqrt(max(1e-6, far * far - 1))).toFloat()

    fun project(p: TimelineVector): Offset {
        val d = p - at; val depth = max(1e-4, d dot z)
        return Offset(cx + (FOCAL * (d dot east) / depth).toFloat(), cy + (FOCAL * (d dot down) / depth).toFloat())
    }
    fun direction(v: TimelineVector): Offset? { val depth = v dot z; return if (depth < .2) null else Offset(cx + (FOCAL * (v dot east) / depth).toFloat(), cy + (FOCAL * (v dot down) / depth).toFloat()) }
    fun sees(p: TimelineVector): Boolean {
        val d = p - at; val length = d.length; val b = -(d dot at) / length; val q = far * far - b * b
        return !(b > 0 && q < .9995 && b - sqrt(max(0.0, 1 - q)) < length - 2e-3)
    }
    fun horizon(points: Int = 160): Path {
        val c = 1 / far; val r = sqrt(1 - c * c); val a = (toward cross TimelineVector(.3, .9, .1)).unit(); val b = toward cross a
        return Path().apply { for (i in 0 until points) { val t = 2 * PI * i / points; val p = project(toward * c + (a * cos(t) + b * sin(t)) * r); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
    }

    companion object { const val FOCAL = 1750.0; const val MIDDLE = 850f }
}

/** The outlines of the app's own map on a sphere. Built once and only read while the film is drawn. */
internal class TimelineGlobe(rings: List<WorldMapRing>, near: List<List<FloatArray>> = emptyList(), towns: List<TimelineTown> = emptyList()) {
    private class Land(val xyz: FloatArray, val center: TimelineVector, val radius: Double)
    private fun land(c: FloatArray): Land {
        val n = c.size / 2; val xyz = FloatArray(n * 3)
        var x = 0.0; var y = 0.0; var z = 0.0
        for (i in 0 until n) { val v = TimelineVector.of(c[i * 2 + 1].toDouble(), c[i * 2].toDouble()); xyz[i * 3] = v.x.toFloat(); xyz[i * 3 + 1] = v.y.toFloat(); xyz[i * 3 + 2] = v.z.toFloat(); x += v.x; y += v.y; z += v.z }
        val center = TimelineVector(x, y, z).unit()
        return Land(xyz, center, (0 until n).maxOf { (TimelineVector(xyz[it * 3].toDouble(), xyz[it * 3 + 1].toDouble(), xyz[it * 3 + 2].toDouble()) - center).length })
    }
    private val lands = WorldMapData.visibleRings(sourceRings = rings).map { land(it.coordinates) }
    /** The same coasts in detail, for an eye close to the ground. */
    private val islands = near.getOrElse(0) { emptyList() }.map { land(GlobeCoasts.rounded(it)) }
    private val squares = near.getOrElse(1) { emptyList() }.map(::plain).map { c -> land(c) to BooleanArray(c.size / 2) { i -> val k = (i + 1) % (c.size / 2); cut(c[i * 2], c[k * 2]) || cut(c[i * 2 + 1], c[k * 2 + 1]) } }
    private val borders = near.getOrElse(2) { emptyList() }.map { land(it) }
    /**
     * Straight from corner to corner, a side of a square would pass under the ground and come out beside its neighbour. In
     * short pieces both follow the ground, and no seam can be seen.
     */
    private fun plain(c: FloatArray): FloatArray {
        val n = c.size / 2; val out = ArrayList<Float>(c.size)
        for (i in 0 until n) {
            val k = (i + 1) % n; val x = c[i * 2]; val y = c[i * 2 + 1]; val dx = c[k * 2] - x; val dy = c[k * 2 + 1] - y
            out += x; out += y
            if (!cut(x, c[k * 2]) && !cut(y, c[k * 2 + 1])) continue
            // At the same places for both neighbours.
            val a = if (dx == 0f) y else x; val d = if (dx == 0f) dy else dx; val from = floor(min(a, a + d) / STEP).toInt() + 1; val to = ceil(max(a, a + d) / STEP).toInt() - 1
            val marks = (from..to).map { it * STEP }
            for (m in if (d < 0) marks.asReversed() else marks) { out += if (dx == 0f) x else m; out += if (dx == 0f) m else y }
        }
        return out.toFloatArray()
    }
    /** A side of a square of land is no coast. */
    private fun cut(a: Float, b: Float) = a == b && a % SQUARE == 0f
    /** Lights of the towns in three sizes. */
    private val lights = List(3) { size -> towns.filter { (if (it.people > 900_000) 2 else if (it.people > 130_000) 1 else 0) == size }.map { TimelineVector.of(it.lat, it.lon) } }
    private val stars = Random(7).let { r -> List(3) { List(220) { TimelineVector(r.nextDouble(-1.0, 1.0), r.nextDouble(-1.0, 1.0), r.nextDouble(-1.0, 1.0)).unit() } } }

    fun DrawScope.drawSky(eye: TimelineEye) {
        drawRect(P.ink, size = PICTURE)
        stars.forEachIndexed { i, group -> drawPoints(group.mapNotNull(eye::direction).filter { it.x in 0f..FilmType.W && it.y in 0f..FilmType.H }, PointMode.Points, P.returningEdge.copy(alpha = .2f + .25f * i), 1.8f + 1.3f * i, StrokeCap.Round) }
    }

    fun DrawScope.drawEarth(eye: TimelineEye) {
        val edge = eye.horizon(); val r = eye.radius; val box = edge.getBounds(); val middle = box.center; val rim = min(r, 620f)
        for ((width, alpha) in listOf(.16f to .07f, .10f to .10f, .05f to .18f, .02f to .30f)) drawPath(edge, AIR.copy(alpha = alpha), style = Stroke(max(3f, rim * width)), blendMode = BlendMode.Screen)
        // Close to the ground the middle of the earth is far away, but the light stays over what is seen.
        val light = Offset((middle.x - r * .25f).coerceIn(240f, 840f), (middle.y - r * .35f).coerceIn(480f, 900f)); val reach = (r * 1.35f).coerceIn(900f, 2_000f)
        val close = if (squares.isEmpty()) 0f else ((FROM - eye.height) / (FROM - FULL)).coerceIn(0.0, 1.0).toFloat()
        clipPath(edge) {
            val sea = Brush.radialGradient(0f to Color(0xFF182652), .6f to Color(0xFF0D1530), 1f to P.ink, center = light, radius = reach)
            val ground = Brush.radialGradient(0f to Color(0xFF425492), .6f to Color(0xFF2C3A6C), 1f to Color(0xFF141C3C), center = light, radius = reach)
            if (close < 1) {
                drawRect(sea, size = PICTURE)
                val land = land(eye)
                drawPath(land, ground)
                drawPath(land, P.graticule.copy(alpha = .22f), style = Stroke(1.3f, join = StrokeJoin.Round))
            }
            if (close > 0) {
                val canvas = drawContext.canvas
                if (close < 1) canvas.saveLayer(Rect(Offset.Zero, PICTURE), Paint().apply { alpha = close })
                drawRect(sea, size = PICTURE)
                val land = Path(); val coast = Path(); val lines = Path()
                for (l in islands) if (seen(eye, l)) { trace(eye, l, land, true); trace(eye, l, coast, true) }
                for ((l, cut) in squares) if (seen(eye, l)) { trace(eye, l, land, true); trace(eye, l, coast, true, cut) }
                for (l in borders) if (seen(eye, l)) trace(eye, l, lines, false)
                // Shallow water shines softly along the coast.
                for ((width, alpha) in listOf(26f to .05f, 13f to .07f)) drawPath(coast, AIR.copy(alpha = alpha), style = Stroke(width, join = StrokeJoin.Round))
                drawPath(land, ground)
                drawPath(coast, P.returningEdge.copy(alpha = .5f), style = Stroke(1.5f, join = StrokeJoin.Round))
                drawPath(lines, P.returningEdge.copy(alpha = .3f), style = Stroke(1.4f, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 6f))))
                if (close < 1) canvas.restore()
            }
            towns(eye, close)
            drawPath(edge, AIR.copy(alpha = .22f), style = Stroke(max(8f, rim * .05f)), blendMode = BlendMode.Screen)
        }
    }

    /** The earth at night: every town is a light, and from close by it has a glow. */
    private fun DrawScope.towns(eye: TimelineEye, close: Float) {
        val h = 1 / eye.far
        lights.forEachIndexed { size, all ->
            val seen = all.filter { (it dot eye.toward) > h }.map(eye::project).filter { it.x in -20f..FilmType.W + 20 && it.y in -20f..FilmType.H + 20 }
            val width = (1.5f + size * .8f) * (1 + 1.1f * close)
            if (close > 0) drawPoints(seen, PointMode.Points, WARM.copy(alpha = .1f * close), width * 5.5f, StrokeCap.Round, blendMode = BlendMode.Screen)
            drawPoints(seen, PointMode.Points, WARM.copy(alpha = .26f + .12f * size + .2f * close), width, StrokeCap.Round, blendMode = BlendMode.Screen)
        }
    }

    private fun seen(eye: TimelineEye, l: Land): Boolean {
        if ((l.center dot eye.toward) + l.radius < 1 / eye.far) return false
        val distance = max(.004, (l.center - eye.at).length - l.radius); val size = l.radius * 2 * TimelineEye.FOCAL / distance
        if (size < 1.5) return false
        if (size > 1_500) return true
        val middle = eye.project(l.center)
        return middle.x + size > 0 && middle.x - size < FilmType.W && middle.y + size > 0 && middle.y - size < FilmType.H
    }

    private fun trace(eye: TimelineEye, l: Land, path: Path, ring: Boolean, skip: BooleanArray? = null) {
        val n = l.xyz.size / 3; val w = eye.toward; val h = 1 / eye.far; val rim = sqrt(1 - h * h)
        fun at(i: Int): Offset {
            var v = TimelineVector(l.xyz[i * 3].toDouble(), l.xyz[i * 3 + 1].toDouble(), l.xyz[i * 3 + 2].toDouble())
            val s = v dot w
            if (s < h) v = (v - w * s).unit() * rim + w * h
            return eye.project(v)
        }
        val first = at(0); path.moveTo(first.x, first.y)
        for (i in 1..if (ring) n else n - 1) { val p = if (i == n) first else at(i); if (skip != null && skip[i - 1]) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        if (ring && skip == null) path.close()
    }

    private fun land(eye: TimelineEye): Path {
        val path = Path(); val w = eye.toward; val h = 1 / eye.far; val rim = sqrt(1 - h * h)
        for (l in lands) {
            if ((l.center dot w) + l.radius < h) continue
            val distance = max(.02, (l.center - eye.at).length - l.radius)
            val size = l.radius * 2 * TimelineEye.FOCAL / distance
            if (size < 2) continue
            val middle = eye.project(l.center)
            // Only a land that is small in the picture can be told to be outside of it by its middle.
            if (size < 900 && (middle.x + size < 0 || middle.x - size > FilmType.W || middle.y + size < 0 || middle.y - size > FilmType.H)) continue
            val n = l.xyz.size / 3
            val step = if (n > 60 && size < 1400) (n * 2 / size).toInt().coerceIn(1, 8) else 1
            var i = 0; var first = true
            while (i < n) {
                var v = TimelineVector(l.xyz[i * 3].toDouble(), l.xyz[i * 3 + 1].toDouble(), l.xyz[i * 3 + 2].toDouble())
                val s = v dot w
                if (s < h) v = (v - w * s).unit() * rim + w * h
                val p = eye.project(v)
                if (first) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                first = false; i += step
            }
            path.close()
        }
        return path
    }

    companion object {
        /** With the detailed coasts and the towns. Without them the earth is still whole, only plainer from close by. */
        suspend fun load(rings: List<WorldMapRing>): TimelineGlobe = TimelineGlobe(rings, optional { GlobeCoasts.shapes(readBundledResourceBytes("files/globe/coasts.bin")) },
            optional { TimelineTowns.parse(readBundledResourceBytes("files/timeline/towns.tsv").decodeToString()).all })
        private inline fun <T> optional(read: () -> List<T>): List<T> = try { read() } catch (e: CancellationException) { throw e } catch (_: Throwable) { emptyList() }

        /** Heights between which the detailed coasts take over. */
        private const val FROM = .36
        private const val FULL = .24
        private const val SQUARE = 4f
        private const val STEP = .125f
        private val WARM = Color(0xFFFFD9A0)
        private val P = YearMapPalette
        private val PICTURE = Size(FilmType.W, FilmType.H)
        private val AIR = Color(0xFF6C8CFF)
    }
}
