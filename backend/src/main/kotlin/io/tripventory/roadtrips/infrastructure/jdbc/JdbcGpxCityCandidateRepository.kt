package io.tripventory.roadtrips.infrastructure.jdbc

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

data class GpxCityCandidate(val geoEntityId: UUID, val name: String, val distanceKm: Double, val latitude: Double, val longitude: Double)

/** Nearest canonical cities and landmarks to one GPS location, found through the GiST index (never a scan of the whole catalogue). */
@Repository
class JdbcGpxCityCandidateRepository(private val jdbc: JdbcTemplate) {
    fun nearestCities(latitude: Double, longitude: Double, radiusMeters: Double, limit: Int): List<GpxCityCandidate> =
        nearestEntities("CITY", includeComponentPoints = false, latitude, longitude, radiusMeters, limit)

    fun nearestLandmarks(latitude: Double, longitude: Double, radiusMeters: Double, limit: Int): List<GpxCityCandidate> =
        nearestEntities("ATTRACTION", includeComponentPoints = true, latitude, longitude, radiusMeters, limit)

    private fun nearestEntities(
        entityType: String,
        includeComponentPoints: Boolean,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
        limit: Int
    ): List<GpxCityCandidate> {
        // A degree box on the raw geometry lets the planner use the GiST index; the exact geography distance then runs on the few survivors.
        val latDegrees = radiusMeters / METERS_PER_DEGREE
        val lonDegrees = minOf(180.0, radiusMeters / (METERS_PER_DEGREE * maxOf(0.01, kotlin.math.cos(Math.toRadians(latitude)))))
        val latitudeMin = maxOf(-90.0, latitude - latDegrees)
        val latitudeMax = minOf(90.0, latitude + latDegrees)
        val longitudeRanges = when {
            lonDegrees >= 180.0 -> listOf(-180.0 to 180.0)
            longitude - lonDegrees < -180.0 -> listOf(
                -180.0 to (longitude + lonDegrees),
                (longitude - lonDegrees + 360.0) to 180.0
            )
            longitude + lonDegrees > 180.0 -> listOf(
                (longitude - lonDegrees) to 180.0,
                -180.0 to (longitude + lonDegrees - 360.0)
            )
            else -> listOf((longitude - lonDegrees) to (longitude + lonDegrees))
        }
        val envelopesSql = longitudeRanges.joinToString(" OR ") { "g.geom && ST_MakeEnvelope(?, ?, ?, ?, 4326)" }
        val envelopeArgs = longitudeRanges.flatMap { (minLon, maxLon) -> listOf(minLon, latitudeMin, maxLon, latitudeMax) }
        val roleClause = if (includeComponentPoints) "g.geometry_role IN ('PRIMARY', 'COMPONENT_POINT')" else "g.geometry_role = 'PRIMARY'"
        val sql = if (includeComponentPoints) {
            """SELECT id, canonical_name, meters, lat, lon
                 FROM (
                   SELECT DISTINCT ON (e.id)
                          e.id, e.canonical_name,
                          ST_Distance(g.geom::geography, p.pt::geography) AS meters,
                          ST_Y(ST_PointOnSurface(g.geom)) AS lat,
                          ST_X(ST_PointOnSurface(g.geom)) AS lon
                     FROM (SELECT ST_SetSRID(ST_MakePoint(?, ?), 4326) AS pt) p
                     JOIN geo_entity_geometry g ON $roleClause AND ($envelopesSql)
                     JOIN geo_entity e ON e.id = g.geo_entity_id AND e.entity_type = ? AND e.canonical_entity_id IS NULL
                    WHERE ST_DWithin(g.geom::geography, p.pt::geography, ?)
                    ORDER BY e.id, meters
                 ) closest
                ORDER BY meters, canonical_name
                LIMIT ?""".trimIndent()
        } else {
            """SELECT e.id, e.canonical_name, ST_Distance(g.geom::geography, p.pt::geography) AS meters,
                      ST_Y(ST_PointOnSurface(g.geom)) AS lat, ST_X(ST_PointOnSurface(g.geom)) AS lon
                 FROM (SELECT ST_SetSRID(ST_MakePoint(?, ?), 4326) AS pt) p
                 JOIN geo_entity_geometry g ON $roleClause AND ($envelopesSql)
                 JOIN geo_entity e ON e.id = g.geo_entity_id AND e.entity_type = ? AND e.canonical_entity_id IS NULL
                WHERE ST_DWithin(g.geom::geography, p.pt::geography, ?)
                ORDER BY meters, e.canonical_name
                LIMIT ?""".trimIndent()
        }
        return jdbc.query(
            sql,
            { rs, _ -> GpxCityCandidate(rs.getObject("id", UUID::class.java), rs.getString("canonical_name"), rs.getDouble("meters") / 1000.0, rs.getDouble("lat"), rs.getDouble("lon")) },
            longitude, latitude, *envelopeArgs.toTypedArray(), entityType, radiusMeters, limit
        )
    }

    private companion object { const val METERS_PER_DEGREE = 111_320.0 }
}
