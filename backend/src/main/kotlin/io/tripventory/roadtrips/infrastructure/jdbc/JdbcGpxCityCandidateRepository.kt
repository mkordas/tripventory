package io.tripventory.roadtrips.infrastructure.jdbc

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

data class GpxCityCandidate(val geoEntityId: UUID, val name: String, val distanceKm: Double, val latitude: Double, val longitude: Double)

/** Nearest canonical cities to one GPS location, found through the GiST index (never a scan of the whole catalogue). */
@Repository
class JdbcGpxCityCandidateRepository(private val jdbc: JdbcTemplate) {
    fun nearestCities(latitude: Double, longitude: Double, radiusMeters: Double, limit: Int): List<GpxCityCandidate> = jdbc.query(
        """SELECT e.id, e.canonical_name, ST_Distance(g.geom::geography, p.pt::geography) AS meters,
                  ST_Y(ST_PointOnSurface(g.geom)) AS lat, ST_X(ST_PointOnSurface(g.geom)) AS lon
             FROM (SELECT ST_SetSRID(ST_MakePoint(?, ?), 4326) AS pt) p
             JOIN geo_entity_geometry g ON g.geometry_role = 'PRIMARY' AND ST_DWithin(g.geom::geography, p.pt::geography, ?)
             JOIN geo_entity e ON e.id = g.geo_entity_id AND e.entity_type = 'CITY' AND e.canonical_entity_id IS NULL
            ORDER BY meters, e.canonical_name
            LIMIT ?""".trimIndent(),
        { rs, _ -> GpxCityCandidate(rs.getObject("id", UUID::class.java), rs.getString("canonical_name"), rs.getDouble("meters") / 1000.0, rs.getDouble("lat"), rs.getDouble("lon")) },
        longitude, latitude, radiusMeters, limit
    )
}
