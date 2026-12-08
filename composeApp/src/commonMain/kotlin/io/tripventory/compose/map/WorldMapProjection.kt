package io.tripventory.compose.map

import kotlin.math.abs

/**
 * Arthur Robinson pseudo-cylindrical world map projection (public-domain 1974 table).
 *
 * Maps geographic `(longitude, latitude)` in degrees into normalized `[0f, 1f] x [0f, 1f]`
 * canvas coordinates and provides an exact inverse `unproject` for tap hit-testing at any
 * zoom/pan level. Pure Kotlin, zero dependencies, 100% offline on every KMP target.
 */
internal object WorldMapProjection {
    const val ASPECT_RATIO: Float = 1.972f

    // Standard Robinson table for |latitude| = 0, 5, 10, ..., 90 degrees.
    private val X_COEFF = doubleArrayOf(
        1.0000, 0.9986, 0.9954, 0.9900, 0.9822, 0.9730, 0.9600,
        0.9427, 0.9216, 0.8962, 0.8679, 0.8350, 0.7986, 0.7597,
        0.7186, 0.6732, 0.6213, 0.5722, 0.5322
    )
    private val Y_COEFF = doubleArrayOf(
        0.0000, 0.0620, 0.1240, 0.1860, 0.2480, 0.3100, 0.3720,
        0.4340, 0.4958, 0.5571, 0.6176, 0.6769, 0.7346, 0.7903,
        0.8435, 0.8936, 0.9394, 0.9761, 1.0000
    )

    private const val MARGIN_X = 0.015
    private const val MARGIN_Y = 0.025
    private const val SPAN_X = 1.0 - 2.0 * MARGIN_X
    private const val SPAN_Y = 1.0 - 2.0 * MARGIN_Y

    fun project(longitude: Double, latitude: Double): Pair<Float, Float> =
        projectUnwrapped(longitude.coerceIn(-180.0, 180.0), latitude)

    /**
     * Like [project] but a longitude outside [-180, 180] continues past the map edge (so 190 lies just east of the antimeridian
     * instead of being clamped). Used to draw routes that cross the edge together with a second copy of the land.
     */
    fun projectUnwrapped(longitude: Double, latitude: Double): Pair<Float, Float> {
        val clampedLon = longitude
        val clampedLat = latitude.coerceIn(-90.0, 90.0)
        val absLat = abs(clampedLat)
        val scaled = absLat / 5.0
        val idx = scaled.toInt().coerceIn(0, 17)
        val frac = scaled - idx
        val xFactor = X_COEFF[idx] + (X_COEFF[idx + 1] - X_COEFF[idx]) * frac
        val yFactor = Y_COEFF[idx] + (Y_COEFF[idx + 1] - Y_COEFF[idx]) * frac

        val nx = 0.5 + (clampedLon / 360.0) * xFactor * SPAN_X
        val ny = 0.5 - (if (clampedLat >= 0.0) yFactor else -yFactor) * 0.5 * SPAN_Y
        return nx.toFloat() to ny.toFloat()
    }

    /**
     * Inverts normalized `[0f, 1f] x [0f, 1f]` coordinates back to `(longitude, latitude)`.
     * Returns `null` when the point lies outside the curved Robinson globe outline.
     */
    fun unproject(nx: Float, ny: Float): Pair<Double, Double>? {
        val signedY = (0.5 - ny.toDouble()) / (0.5 * SPAN_Y)
        val absY = abs(signedY)
        if (absY > 1.0) return null

        var idx = 0
        while (idx < 17 && Y_COEFF[idx + 1] < absY) {
            idx++
        }
        val y0 = Y_COEFF[idx]
        val y1 = Y_COEFF[idx + 1]
        val frac = if (y1 > y0) ((absY - y0) / (y1 - y0)).coerceIn(0.0, 1.0) else 0.0
        val absLat = (idx + frac) * 5.0
        val lat = if (signedY >= 0.0) absLat else -absLat

        val xFactor = X_COEFF[idx] + (X_COEFF[idx + 1] - X_COEFF[idx]) * frac
        val lon = ((nx.toDouble() - 0.5) / (xFactor * SPAN_X)) * 360.0
        if (lon < -180.0 || lon > 180.0) return null
        return lon to lat
    }
}
