package io.tripventory.compose.timelinefilm

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.wrapped.YearMapPalette
import io.tripventory.compose.wrapped.film.FilmType
import io.tripventory.shared.domain.timeline.TimelineVector
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** An eye over the point [look], [height] radii above the ground and leaning back to the south by [tilt]. */
internal class TimelineEye(look: TimelineVector, height: Double, tilt: Double, private val cx: Float = 540f, private val cy: Float = MIDDLE) {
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
internal class TimelineGlobe(rings: List<WorldMapRing>) {
    private class Land(val xyz: FloatArray, val center: TimelineVector, val radius: Double)
    private val lands = WorldMapData.visibleRings(sourceRings = rings).map { ring ->
        val n = ring.coordinates.size / 2; val xyz = FloatArray(n * 3)
        var x = 0.0; var y = 0.0; var z = 0.0
        for (i in 0 until n) { val v = TimelineVector.of(ring.coordinates[i * 2 + 1].toDouble(), ring.coordinates[i * 2].toDouble()); xyz[i * 3] = v.x.toFloat(); xyz[i * 3 + 1] = v.y.toFloat(); xyz[i * 3 + 2] = v.z.toFloat(); x += v.x; y += v.y; z += v.z }
        val center = TimelineVector(x, y, z).unit()
        Land(xyz, center, (0 until n).maxOf { (TimelineVector(xyz[it * 3].toDouble(), xyz[it * 3 + 1].toDouble(), xyz[it * 3 + 2].toDouble()) - center).length })
    }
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
        clipPath(edge) {
            drawRect(Brush.radialGradient(0f to Color(0xFF182652), .6f to Color(0xFF0D1530), 1f to P.ink, center = light, radius = reach), size = PICTURE)
            val land = land(eye)
            drawPath(land, Brush.radialGradient(0f to Color(0xFF425492), .6f to Color(0xFF2C3A6C), 1f to Color(0xFF141C3C), center = light, radius = reach))
            drawPath(land, P.graticule.copy(alpha = .22f), style = Stroke(1.3f, join = StrokeJoin.Round))
            drawPath(edge, AIR.copy(alpha = .22f), style = Stroke(max(8f, rim * .05f)), blendMode = BlendMode.Screen)
        }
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

    private companion object {
        private val P = YearMapPalette
        private val PICTURE = Size(FilmType.W, FilmType.H)
        private val AIR = Color(0xFF6C8CFF)
    }
}
