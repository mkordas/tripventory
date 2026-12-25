package io.tripventory.dashboard.infrastructure.jdbc

import io.tripventory.dashboard.application.DashboardRoadTripSummary
import io.tripventory.dashboard.application.DashboardSummaryRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcDashboardSummaryRepository(
    private val jdbc: JdbcTemplate
) : DashboardSummaryRepository {
    override fun findRoadTripSummary(userId: UUID): DashboardRoadTripSummary {
        val counts = jdbc.queryForObject(
            ROAD_TRIP_SUMMARY_SQL,
            { rs, _ ->
                Triple(
                    rs.getInt("total_trips"),
                    rs.getInt("completed_trips"),
                    rs.getInt("active_recordings")
                )
            },
            userId
        )

        val gpsDistanceKm = jdbc.queryForObject(GPS_DISTANCE_SQL, Double::class.java, userId) ?: 0.0
        return DashboardRoadTripSummary(
            totalRoadTrips = counts.first,
            completedRoadTrips = counts.second,
            activeRecordings = counts.third,
            gpsRecordedRoadDistanceKm = gpsDistanceKm
        )
    }

    override fun findVisitedPlaceCount(userId: UUID): Int =
        jdbc.queryForObject(VISITED_PLACES_SQL, Int::class.java, userId, userId) ?: 0

    private companion object {
        const val ROAD_TRIP_SUMMARY_SQL = """
            SELECT
                COUNT(*)::int AS total_trips,
                COUNT(*) FILTER (WHERE t.status = 'COMPLETED')::int AS completed_trips,
                COUNT(*) FILTER (WHERE t.status = 'RECORDING')::int AS active_recordings
            FROM road_trip_entry t
            JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
            WHERE t.user_id = ?
              AND a.deleted_at IS NULL
              AND a.status <> 'SOFT_DELETED'
        """

        // Drive from the user-indexed road_trip_entry table and use a window function over
        // the (road_trip_id, sequence_no) index instead of a full scan + correlated subquery.
        const val GPS_DISTANCE_SQL = """
            WITH ordered_segments AS (
                SELECT
                    LAG(p.location) OVER (PARTITION BY p.road_trip_id ORDER BY p.sequence_no) AS prev_location,
                    p.location AS current_location
                FROM road_trip_entry t
                JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
                JOIN road_trip_track_point p
                  ON p.road_trip_id = t.id AND p.user_id = t.user_id
                WHERE t.user_id = ?
                  AND t.capture_mode = 'GPS_RECORDING'
                  AND a.deleted_at IS NULL
                  AND a.status <> 'SOFT_DELETED'
            )
            SELECT COALESCE(
                SUM(ST_Distance(prev_location::geography, current_location::geography)),
                0.0
            ) / 1000.0
            FROM ordered_segments
            WHERE prev_location IS NOT NULL
        """

        // Exclude AIRPORT / TRANSPORT_HUB entities so airport transit never inflates visited places,
        // matching CountryCatalogService's entity-type rules.
        const val VISITED_PLACES_SQL = """
            SELECT COUNT(DISTINCT place_id)::int
            FROM (
                SELECT v.geo_entity_id AS place_id
                FROM visit_episode v
                JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                JOIN geo_entity g ON g.id = v.geo_entity_id
                WHERE v.user_id = ?
                  AND a.deleted_at IS NULL
                  AND a.status <> 'SOFT_DELETED'
                  AND g.entity_type IN ('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION')
                UNION
                SELECT stop.city_geo_entity_id AS place_id
                FROM road_trip_city_stop stop
                JOIN geo_entity place ON place.id = stop.city_geo_entity_id AND place.entity_type IN ('CITY', 'ATTRACTION')
                JOIN road_trip_entry trip
                  ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                JOIN activity a ON a.id = trip.activity_id AND a.user_id = trip.user_id
                WHERE stop.user_id = ? AND NOT stop.is_transit
                  AND trip.capture_mode = 'HISTORICAL_CITIES'
                  AND trip.status = 'COMPLETED'
                  AND a.deleted_at IS NULL
                  AND a.status <> 'SOFT_DELETED'
            ) visited_places
        """
    }
}
