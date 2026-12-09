package io.tripventory.shared.domain

import kotlin.math.abs

/** Coordinate-derived World Sets (TV-233). Membership is computed at read time from a place's point; nothing is stored. */
enum class SpatialWorldSet { ARCTIC_CIRCLE, EQUATORIAL_BELT, HIGH_ALTITUDE }

/** One of the four hemisphere quadrants collected by the Four Hemispheres set. */
enum class HemisphereQuadrant { NORTH_EAST, NORTH_WEST, SOUTH_EAST, SOUTH_WEST }

/** A spatial set a place belongs to, with the plain-language `because` provenance (Tier B). */
data class SpatialMembership(val set: SpatialWorldSet, val because: String)

object SpatialWorldSets {
    /** Latitude north of which a place is inside the Arctic Circle (spec: >66.56°N). */
    const val ARCTIC_CIRCLE_LATITUDE = 66.56

    /** Half-width of the Equatorial Belt in degrees of latitude. Implementation default, not locked by the owner. */
    const val EQUATORIAL_BELT_HALF_WIDTH = 10.0

    /** Elevation above which a place counts as High-Altitude (spec: >3,000 m). */
    const val HIGH_ALTITUDE_METERS = 3000

    /**
     * Sets a point belongs to. An unknown [elevationMeters] never qualifies for High-Altitude: unknowns stay
     * unknown (Tier E) instead of being guessed.
     */
    fun memberships(latitude: Double, elevationMeters: Int?): List<SpatialMembership> {
        require(latitude in -90.0..90.0) { "latitude out of range: $latitude" }
        val result = mutableListOf<SpatialMembership>()
        if (latitude > ARCTIC_CIRCLE_LATITUDE) {
            result += SpatialMembership(SpatialWorldSet.ARCTIC_CIRCLE, "north of $ARCTIC_CIRCLE_LATITUDE°N")
        }
        if (abs(latitude) <= EQUATORIAL_BELT_HALF_WIDTH) {
            result += SpatialMembership(SpatialWorldSet.EQUATORIAL_BELT, "within $EQUATORIAL_BELT_HALF_WIDTH° of the equator")
        }
        if (elevationMeters != null && elevationMeters > HIGH_ALTITUDE_METERS) {
            result += SpatialMembership(SpatialWorldSet.HIGH_ALTITUDE, "$elevationMeters m is above $HIGH_ALTITUDE_METERS m")
        }
        return result
    }

    /**
     * Hemisphere quadrants a point lies in. A point exactly on the equator, prime meridian or antimeridian sits on
     * the border and counts toward every adjacent quadrant, so no traveller is shortchanged by a line.
     */
    fun quadrants(latitude: Double, longitude: Double): Set<HemisphereQuadrant> {
        require(latitude in -90.0..90.0) { "latitude out of range: $latitude" }
        require(longitude in -180.0..180.0) { "longitude out of range: $longitude" }
        val north = latitude >= 0.0
        val south = latitude <= 0.0
        val onAntimeridian = abs(longitude) == 180.0
        val east = longitude >= 0.0 || onAntimeridian
        val west = longitude <= 0.0 || onAntimeridian
        return buildSet {
            if (north && east) add(HemisphereQuadrant.NORTH_EAST)
            if (north && west) add(HemisphereQuadrant.NORTH_WEST)
            if (south && east) add(HemisphereQuadrant.SOUTH_EAST)
            if (south && west) add(HemisphereQuadrant.SOUTH_WEST)
        }
    }

    /** Quadrants collected so far out of [HemisphereQuadrant.entries] for a set of visited points (lat, lon). */
    fun collectedQuadrants(visitedPoints: Collection<Pair<Double, Double>>): Set<HemisphereQuadrant> =
        visitedPoints.flatMapTo(mutableSetOf()) { (lat, lon) -> quadrants(lat, lon) }
}
