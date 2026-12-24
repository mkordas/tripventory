package io.tripventory.compose.globe

import androidx.compose.runtime.Immutable
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Earth-centred vector on a unit sphere: `x` towards 0°N 0°E, `y` towards 0°N 90°E, `z` towards the North Pole.
 * Working in 3D removes every antimeridian and polar special case from routes, camera and occlusion.
 */
@Immutable
internal data class GlobeVector(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: GlobeVector) = GlobeVector(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: GlobeVector) = GlobeVector(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = GlobeVector(x * k, y * k, z * k)
    infix fun dot(o: GlobeVector): Double = x * o.x + y * o.y + z * o.z
    infix fun cross(o: GlobeVector) = GlobeVector(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length: Double get() = sqrt(x * x + y * y + z * z)

    fun normalized(fallback: GlobeVector = NORTH): GlobeVector {
        val l = length
        return if (l < 1e-12) fallback else GlobeVector(x / l, y / l, z / l)
    }

    fun toCoordinate(): GeoCoordinate {
        val n = normalized()
        return GeoCoordinate(
            (asin(n.z.coerceIn(-1.0, 1.0)) * DEG).coerceIn(-90.0, 90.0),
            (atan2(n.y, n.x) * DEG).coerceIn(-180.0, 180.0),
        )
    }

    companion object {
        val NORTH = GlobeVector(0.0, 0.0, 1.0)
        const val RAD = PI / 180.0
        const val DEG = 180.0 / PI

        fun of(latitude: Double, longitude: Double): GlobeVector {
            val lat = latitude * RAD
            val lon = longitude * RAD
            return GlobeVector(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
        }

        fun of(point: GeoCoordinate) = of(point.latitude, point.longitude)

        /** Central angle in radians; stable for both tiny and near-antipodal separations. */
        fun angle(a: GlobeVector, b: GlobeVector): Double = atan2((a cross b).length, a dot b)

        /** Constant-speed interpolation along the shortest great circle between two unit vectors. */
        fun slerp(a: GlobeVector, b: GlobeVector, t: Double): GlobeVector {
            val angle = angle(a, b)
            if (angle < 1e-9) return b
            if (PI - angle < 1e-6) {
                // Antipodal: every great circle is shortest, so leave over the axis least aligned with [a].
                val axis = (a cross (if (kotlin.math.abs(a.z) < 0.9) NORTH else GlobeVector(1.0, 0.0, 0.0))).normalized()
                return rotate(a, axis, angle * t)
            }
            val s = sin(angle)
            return (a * (sin((1 - t) * angle) / s) + b * (sin(t * angle) / s)).normalized(a)
        }

        /** Rodrigues rotation of [v] around unit [axis]. */
        fun rotate(v: GlobeVector, axis: GlobeVector, radians: Double): GlobeVector {
            val c = cos(radians)
            val s = sin(radians)
            return v * c + (axis cross v) * s + axis * ((axis dot v) * (1 - c))
        }

        /** Centre and angular radius (radians) of a small cap containing every point. */
        fun boundingCap(points: List<GlobeVector>): Pair<GlobeVector, Double>? {
            if (points.isEmpty()) return null
            var center = points.fold(GlobeVector(0.0, 0.0, 0.0)) { acc, p -> acc + p }.normalized(points[points.size / 2])
            // Badoiu-Clarkson style refinement: walk towards the farthest point with a shrinking step.
            repeat(48) { i ->
                val far = points.maxBy { angle(center, it) }
                center = slerp(center, far, 1.0 / (i + 2))
            }
            return center to points.maxOf { acos((center dot it).coerceIn(-1.0, 1.0)) }
        }
    }
}

/** Local east/north axes at a surface point; well defined at the poles, where east follows the 90°E meridian. */
internal class GlobeTangentFrame(val up: GlobeVector) {
    val east: GlobeVector = (GlobeVector.NORTH cross up).let { if (it.length < 1e-9) GlobeVector(0.0, 1.0, 0.0) else it.normalized() }
    val north: GlobeVector = (up cross east).normalized()

    /** Unit tangent pointing along compass [headingDegrees]. */
    fun direction(headingDegrees: Double): GlobeVector {
        val h = headingDegrees * GlobeVector.RAD
        return north * cos(h) + east * sin(h)
    }
}
