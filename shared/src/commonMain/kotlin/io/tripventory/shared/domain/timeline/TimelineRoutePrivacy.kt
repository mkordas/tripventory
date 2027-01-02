package io.tripventory.shared.domain.timeline

import kotlin.math.abs
import kotlin.math.atan2

/** A route uses shortest spherical arcs between exported points, not just isolated samples. */
internal object TimelineRoutePrivacy {
    private const val EARTH_METERS = 6_371_008.8
    private const val BUFFER_METERS = 600.0

    fun permits(way: TimelineWay, zones: List<TimelineZone>, countries: Set<String>, atlas: TimelineAtlas): Boolean {
        if (!wellFormed(way)) return false
        for (i in 0 until way.lats.lastIndex) {
            val aLat = way.lats[i]; val aLon = way.lons[i]; val bLat = way.lats[i + 1]; val bLon = way.lons[i + 1]
            // Flying over a country is not being there. Both airports are checked, and on the ground the whole way.
            if (way.mode == TimelineMode.FLIGHT) {
                if (!atlas.certifiesCountryAvoidance(aLat, aLon, aLat, aLon, countries) || !atlas.certifiesCountryAvoidance(bLat, bLon, bLat, bLon, countries)) return false
            } else if (!atlas.certifiesCountryAvoidance(aLat, aLon, bLat, bLon, countries)) return false
            for (zone in zones) if (!avoidsZone(aLat, aLon, bLat, bLon, zone)) return false
        }
        return true
    }

    /** These are precisely the coordinate/epoch pairs consumed by the planner.
     * A flight is rendered as one first-to-last arc, so only two endpoints can be admitted.
     * The shape check must be independent of whether a geographic exclusion is present.
     */
    internal fun wellFormed(way: TimelineWay): Boolean {
        val size = way.lats.size
        if (size < 2 || size != way.lons.size || size != way.epochs.size ||
            (way.mode == TimelineMode.FLIGHT && size != 2) || !way.km.isFinite() || way.km < 0) return false
        for (i in 0 until size) {
            if (!valid(way.lats[i], way.lons[i])) return false
            if (i > 0) {
                if (way.epochs[i] < way.epochs[i - 1]) return false
                val a = TimelineVector.of(way.lats[i - 1], way.lons[i - 1])
                val b = TimelineVector.of(way.lats[i], way.lons[i])
                if (!minorArc(a, b)) return false
            }
        }
        return true
    }

    private fun minorArc(a: TimelineVector, b: TimelineVector) =
        angle(a, b) < kotlin.math.PI - 1e-8

    private fun valid(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0

    // Angular distance remains well-conditioned for short and nearly antipodal points.
    private fun angle(a: TimelineVector, b: TimelineVector) = atan2((a cross b).length, a dot b)

    internal fun avoidsZone(aLat: Double, aLon: Double, bLat: Double, bLon: Double, zone: TimelineZone): Boolean {
        if (!valid(aLat, aLon) || !valid(bLat, bLon) || !valid(zone.lat, zone.lon) ||
            !zone.meters.isFinite() || zone.meters < 0) return false
        val a = TimelineVector.of(aLat, aLon); val b = TimelineVector.of(bLat, bLon)
        val center = TimelineVector.of(zone.lat, zone.lon)
        val limit = (zone.meters + BUFFER_METERS + 1.0) / EARTH_METERS
        if (angle(center, a) <= limit || angle(center, b) <= limit) return false
        if (!minorArc(a, b)) return false
        val cross = a cross b
        val arc = angle(a, b)
        // Coincident endpoints are already outside the buffered exclusion.
        if (cross.length < 1e-12) return arc < 1e-12
        val normal = cross.unit()
        val projection = center - normal * (center dot normal)
        if (projection.length < 1e-12) return kotlin.math.PI / 2 > limit
        val p = projection.unit()
        // The nearer perpendicular foot lies on the minor arc precisely when
        // the endpoint-to-foot angles add to the arc. Include numerical tolerance.
        if (abs(angle(a, p) + angle(p, b) - arc) <= 1e-9) return angle(center, p) > limit
        return true // nearest point is one of the already checked endpoints
    }
}
