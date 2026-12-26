package io.tripventory.shared.earth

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
    private val samples = samplesMeters.toList()
    private val voids = voidMask.toList()
    private val longitudeSpacingDegrees = longitudeSpacingArcSeconds / ARC_SECONDS_PER_DEGREE
    private val latitudeSpacingDegrees = latitudeSpacingArcSeconds / ARC_SECONDS_PER_DEGREE

    init {
        require(width > 0 && height > 0)
        require(samples.size.toLong() == width.toLong() * height.toLong())
        require(voids.size == samples.size)
        require(westLongitude.isFinite() && westLongitude in -180.0..180.0)
        require(northLatitude.isFinite() && northLatitude in -90.0..90.0)
        require(longitudeSpacingArcSeconds.isFinite() && longitudeSpacingArcSeconds > 0.0)
        require(latitudeSpacingArcSeconds.isFinite() && latitudeSpacingArcSeconds > 0.0)
        require(samples.all(Double::isFinite))
    }

    /** Returns an interpolated height only when all weighted neighbours are valid and datum matches. */
    fun heightMetersAt(
        latitude: Double,
        longitude: Double,
        requestedDatum: EarthElevationVerticalDatum = verticalDatum,
    ): Double? {
        if (verticalDatum == EarthElevationVerticalDatum.UNKNOWN || requestedDatum != verticalDatum) return null
        if (!latitude.isFinite() || !longitude.isFinite()) return null

        val x = (longitude - westLongitude) / longitudeSpacingDegrees
        val y = (northLatitude - latitude) / latitudeSpacingDegrees
        if (x < 0.0 || y < 0.0 || x > width - 1.0 || y > height - 1.0) return null

        val left = x.toInt()
        val top = y.toInt()
        val right = minOf(left + 1, width - 1)
        val bottom = minOf(top + 1, height - 1)
        val xFraction = x - left
        val yFraction = y - top

        val weightedSamples = listOf(
            Triple(top * width + left, (1.0 - xFraction) * (1.0 - yFraction)),
            Triple(top * width + right, xFraction * (1.0 - yFraction)),
            Triple(bottom * width + left, (1.0 - xFraction) * yFraction),
            Triple(bottom * width + right, xFraction * yFraction),
        )
        if (weightedSamples.any { (index, weight) -> weight > 0.0 && voids[index] }) return null

        return weightedSamples.sumOf { (index, weight) -> samples[index] * weight }
    }

    private companion object {
        const val ARC_SECONDS_PER_DEGREE = 3600.0
    }
}
