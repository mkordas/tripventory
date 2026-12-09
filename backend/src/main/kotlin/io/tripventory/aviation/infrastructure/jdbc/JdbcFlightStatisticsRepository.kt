package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.FlightStatisticsRecord
import io.tripventory.aviation.application.FlightStatisticsRepository
import io.tripventory.aviation.domain.FlightStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcFlightStatisticsRepository(private val jdbc: JdbcTemplate) : FlightStatisticsRepository {
    override fun findFlightSegmentsForStatistics(userId: UUID): List<FlightStatisticsRecord> = jdbc.query(
        """
            SELECT a.id AS activity_id,
                   f.flight_status,
                   f.scheduled_departure_at,
                   f.actual_departure_at,
                   f.origin_airport_id,
                   origin.latitude AS origin_latitude,
                   origin.longitude AS origin_longitude,
                   f.destination_airport_id AS scheduled_destination_airport_id,
                   sched_dest.latitude AS scheduled_destination_latitude,
                   sched_dest.longitude AS scheduled_destination_longitude,
                   f.actual_destination_airport_id,
                   actual_dest.latitude AS actual_destination_latitude,
                   actual_dest.longitude AS actual_destination_longitude
              FROM activity a
              JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
              JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
              JOIN airport_detail sched_dest ON sched_dest.geo_entity_id = f.destination_airport_id
              LEFT JOIN airport_detail actual_dest ON actual_dest.geo_entity_id = f.actual_destination_airport_id
             WHERE a.user_id = ?
               AND a.deleted_at IS NULL
               AND a.status <> 'SOFT_DELETED'
             ORDER BY COALESCE(f.actual_departure_at, f.scheduled_departure_at) DESC, a.id
        """.trimIndent(),
        { rs, _ -> mapRecord(rs) },
        userId
    )

    private fun mapRecord(rs: ResultSet): FlightStatisticsRecord = FlightStatisticsRecord(
        activityId = rs.getObject("activity_id", UUID::class.java),
        status = FlightStatus.valueOf(rs.getString("flight_status")),
        scheduledDepartureAt = rs.getTimestamp("scheduled_departure_at").toInstant(),
        actualDepartureAt = rs.getTimestamp("actual_departure_at")?.toInstant(),
        originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
        originLatitude = rs.nullableDouble("origin_latitude"),
        originLongitude = rs.nullableDouble("origin_longitude"),
        scheduledDestinationAirportId = rs.getObject("scheduled_destination_airport_id", UUID::class.java),
        scheduledDestinationLatitude = rs.nullableDouble("scheduled_destination_latitude"),
        scheduledDestinationLongitude = rs.nullableDouble("scheduled_destination_longitude"),
        actualDestinationAirportId = rs.getObject("actual_destination_airport_id", UUID::class.java),
        actualDestinationLatitude = rs.nullableDouble("actual_destination_latitude"),
        actualDestinationLongitude = rs.nullableDouble("actual_destination_longitude")
    )

    private fun ResultSet.nullableDouble(column: String): Double? = (getObject(column) as? Number)?.toDouble()
}
