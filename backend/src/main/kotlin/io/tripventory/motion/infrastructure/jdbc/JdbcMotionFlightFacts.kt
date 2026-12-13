package io.tripventory.motion.infrastructure.jdbc

import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.wrapped.WrappedFlight
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcMotionFlightFacts(private val jdbc: JdbcTemplate) {
    fun timedFlownSegments(ownerId: UUID, year: Int?): List<WrappedFlight> {
        val yearFilter = if (year == null) "" else
            "AND f.scheduled_departure_local >= ? AND f.scheduled_departure_local < ?"
        val parameters = if (year == null) arrayOf(ownerId) else
            arrayOf(ownerId, LocalDate.of(year, 1, 1), LocalDate.of(year + 1, 1, 1))
        return jdbc.query(
            """
                SELECT extract(year from f.scheduled_departure_local) AS departure_year,
                       extract(month from f.scheduled_departure_local) AS departure_month,
                       origin.latitude AS origin_lat, origin.longitude AS origin_lon,
                       destination.latitude AS destination_lat, destination.longitude AS destination_lon
                  FROM activity a
                  JOIN flight_activity f ON f.activity_id = a.id
                  LEFT JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
                  LEFT JOIN airport_detail destination ON destination.geo_entity_id =
                      COALESCE(f.actual_destination_airport_id, f.destination_airport_id)
                 WHERE a.user_id = ?
                   AND a.deleted_at IS NULL
                   AND a.status <> 'SOFT_DELETED'
                   AND f.time_precision = 'EXACT_INSTANT'
                   AND f.flight_status IN ('COMPLETED', 'DIVERTED')
                   $yearFilter
                 ORDER BY a.id
            """.trimIndent(),
            { row, _ ->
                val origin = row.coordinates("origin_lat", "origin_lon")
                val destination = row.coordinates("destination_lat", "destination_lon")
                WrappedFlight(
                    year = row.getInt("departure_year"), month = row.getInt("departure_month"),
                    // This adapter only needs the flown count and distance. It never reads airport codes.
                    originCode = "", destinationCode = "",
                    distanceKm = if (origin != null && destination != null) {
                        FlightDistanceCalculator.greatCircleKm(origin, destination)
                    } else null
                )
            },
            *parameters
        )
    }

    private fun ResultSet.coordinates(lat: String, lon: String): GeoCoordinate? =
        GeoCoordinate.fromNullable((getObject(lat) as? Number)?.toDouble(), (getObject(lon) as? Number)?.toDouble())
}
