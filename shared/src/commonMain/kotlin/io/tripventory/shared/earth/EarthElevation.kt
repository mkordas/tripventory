package io.tripventory.shared.earth

import kotlin.math.round

/** Vertical reference carried by a local elevation derivative. */
enum class EarthElevationVerticalDatum {
    EGM2008,
    WGS84_ELLIPSOID,
    UNKNOWN,
}

/**
 * A north-up, pixel-is-point grid decoded from an authorized local GLO-30 derivative.
 * Heights stay in the source datum; no geoid conversion is performed here.
 * A true [voidMask] entry marks a sample that must not contribute to interpolation.
 * Coordinates are the first and last sample points, not external pixel-cell edges.
 */
class EarthElevationGrid(
    val width: Int,
    val height: Int,
    val westLongitude: Double,
    val northLatitude: Double,
    val longitudeSpacingArcSeconds: Double,
    val latitudeSpacingArcSeconds: Double,
    val verticalDatum: EarthElevationVerticalDatum,
    samplesMeters: List<Double>,
    voidMask: List<Boolean>,
) {
    private val samples: List<Double>
    private val voids: List<Boolean>
    private val longitudeSpacingDegrees = longitudeSpacingArcSeconds / ARC_SECONDS_PER_DEGREE
    private val latitudeSpacingDegrees = latitudeSpacingArcSeconds / ARC_SECONDS_PER_DEGREE
    private val eastLongitude = westLongitude + (width.toDouble() - 1.0) * longitudeSpacingDegrees
    private val southLatitude = northLatitude - (height.toDouble() - 1.0) * latitudeSpacingDegrees

    init {
        require(width > 0 && height > 0)
        val count = width.toLong() * height.toLong()
        require(samplesMeters.size.toLong() == count && voidMask.size.toLong() == count)
        require(westLongitude.isFinite() && westLongitude in -180.0..180.0)
        require(northLatitude.isFinite() && northLatitude in -90.0..90.0)
        require(longitudeSpacingDegrees.isFinite() && longitudeSpacingDegrees > 0.0)
        require(latitudeSpacingDegrees.isFinite() && latitudeSpacingDegrees > 0.0)
        require(eastLongitude.isFinite() && eastLongitude in westLongitude..180.0)
        require(southLatitude.isFinite() && southLatitude in -90.0..northLatitude)
        // Reject metadata whose spacing collapses adjacent coordinates at double precision.
        require(width == 1 || (longitudeSpacingDegrees >= maxOf(kotlin.math.abs(westLongitude), kotlin.math.abs(eastLongitude)) * MIN_RELATIVE_GRID_SPACING &&
            westLongitude + longitudeSpacingDegrees > westLongitude &&
            eastLongitude - longitudeSpacingDegrees < eastLongitude))
        require(height == 1 || (latitudeSpacingDegrees >= maxOf(kotlin.math.abs(northLatitude), kotlin.math.abs(southLatitude)) * MIN_RELATIVE_GRID_SPACING &&
            northLatitude - latitudeSpacingDegrees < northLatitude &&
            southLatitude + latitudeSpacingDegrees > southLatitude))
        samples = samplesMeters.toList()
        voids = voidMask.toList()
        require(samples.size.toLong() == count && voids.size == samples.size)
        // A decoded void may have a non-finite sentinel, but no unmasked value can.
        require(samples.indices.all { voids[it] || samples[it].isFinite() })
    }

    /** Returns an interpolated height only when all positively weighted neighbours are valid. */
    fun heightMetersAt(
        latitude: Double,
        longitude: Double,
        requestedDatum: EarthElevationVerticalDatum = verticalDatum,
    ): Double? {
        if (verticalDatum == EarthElevationVerticalDatum.UNKNOWN || requestedDatum != verticalDatum) return null
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (longitude !in westLongitude..eastLongitude || latitude !in southLatitude..northLatitude) return null

        val x = gridIndex(longitude, westLongitude, longitudeSpacingDegrees, width - 1)
        val y = gridIndex(latitude, northLatitude, -latitudeSpacingDegrees, height - 1)
        val left = x.toInt()
        val top = y.toInt()
        val right = minOf(left + 1, width - 1)
        val bottom = minOf(top + 1, height - 1)
        val xFraction = x - left
        val yFraction = y - top

        var result = 0.0
        for (row in 0..1) {
            val rowIndex = if (row == 0) top else bottom
            val rowWeight = if (row == 0) 1.0 - yFraction else yFraction
            if (rowWeight == 0.0) continue
            for (column in 0..1) {
                val columnIndex = if (column == 0) left else right
                val columnWeight = if (column == 0) 1.0 - xFraction else xFraction
                if (columnWeight == 0.0) continue
                val index = rowIndex * width + columnIndex
                if (voids[index]) return null
                result += samples[index] * rowWeight * columnWeight
            }
        }
        return result.takeIf(Double::isFinite)
    }

    /** Subtraction can lose low bits around a nonzero origin. Snap only an exact reconstructed
     * source point; do not extend coverage, snap genuinely off-grid queries, or bypass a void. */
    private fun gridIndex(coordinate: Double, origin: Double, signedSpacing: Double, lastIndex: Int): Double {
        val raw = (coordinate - origin) / signedSpacing
        val nearest = round(raw).coerceIn(0.0, lastIndex.toDouble())
        if (coordinate == origin + nearest * signedSpacing) return nearest
        // Strict coordinate bounds are checked before this method; guard quotient rounding only.
        return raw.coerceIn(0.0, lastIndex.toDouble())
    }

    private companion object {
        const val ARC_SECONDS_PER_DEGREE = 3600.0
        // Conservative two-relative-ulp bound prevents interior sample-point collisions.
        const val MIN_RELATIVE_GRID_SPACING = 4.440892098500626e-16
    }
}
