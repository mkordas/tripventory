package io.tripventory.activities.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class TrashedFlightSummary(
    val originCode: String?,
    val destinationCode: String?,
    val departureDay: String?,
    val flightNumber: String?,
)

data class TrashedActivity(
    val activityId: UUID,
    val activityType: String,
    val deletedAt: Instant,
    val purgeAfter: Instant,
    val flightSummary: TrashedFlightSummary? = null,
)

/** Universal 30-day Trash over soft-deleted activities (OD-08). Rows are never purged here; they just age out of the list. */
@Service
class ActivityTrashService(private val jdbc: JdbcTemplate, private val timelineLock: UserTimelineLock) {
    @Transactional(readOnly = true)
    fun list(userId: UUID): List<TrashedActivity> = jdbc.query(
        """SELECT a.id, a.activity_type, a.deleted_at, f.activity_id AS flight_id, f.flight_number,
                  CASE WHEN f.time_precision IN ('EXACT_INSTANT', 'DATE_ONLY')
                       THEN COALESCE(f.scheduled_departure_date, f.scheduled_departure_local::date)
                  END AS departure_day,
                  COALESCE(airport_iata_on(f.origin_airport_id, COALESCE(f.scheduled_departure_date, f.scheduled_departure_local::date)),
                           origin.current_iata_code, origin.current_icao_code) AS origin_code,
                  COALESCE(airport_iata_on(f.destination_airport_id, COALESCE(f.scheduled_arrival_date, f.scheduled_arrival_local::date)),
                           destination.current_iata_code, destination.current_icao_code) AS destination_code
             FROM activity a
             LEFT JOIN flight_activity f ON f.activity_id = a.id AND f.user_id = a.user_id AND a.activity_type = 'FLIGHT'
             LEFT JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
             LEFT JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
            WHERE a.user_id = ? AND a.status = 'SOFT_DELETED' AND a.deleted_at > now() - make_interval(days => ?)
            ORDER BY a.deleted_at DESC, a.id""".trimIndent(),
        { rs, _ ->
            val deletedAt = rs.getTimestamp("deleted_at").toInstant()
            val flightSummary = if (rs.getObject("flight_id") != null) {
                TrashedFlightSummary(
                    originCode = rs.getString("origin_code")?.trim()?.takeIf(String::isNotEmpty),
                    destinationCode = rs.getString("destination_code")?.trim()?.takeIf(String::isNotEmpty),
                    departureDay = rs.getObject("departure_day", LocalDate::class.java)?.toString(),
                    flightNumber = rs.getString("flight_number")?.trim()?.takeIf(String::isNotEmpty),
                )
            } else null
            TrashedActivity(
                rs.getObject("id", UUID::class.java), rs.getString("activity_type"), deletedAt,
                deletedAt.plusSeconds(RETENTION_DAYS * 86_400), flightSummary,
            )
        }, userId, RETENTION_DAYS.toInt()
    )

    @Transactional
    fun restore(userId: UUID, activityId: UUID): TrashedActivity {
        timelineLock.lockIfExists(userId)
        val row = jdbc.query(
            """SELECT activity_type, status_before_delete, deleted_at, occupied_start_at, occupied_end_at FROM activity
                WHERE id = ? AND user_id = ? AND status = 'SOFT_DELETED' AND deleted_at > now() - make_interval(days => ?)""".trimIndent(),
            { rs, _ -> Triple(rs.getString("activity_type"), rs.getString("status_before_delete") ?: "COMPLETED", rs.getTimestamp("deleted_at").toInstant()) },
            activityId, userId, RETENTION_DAYS.toInt()
        ).firstOrNull() ?: throw NotFoundException("Nothing to restore: the item is not in Trash or its 30 days have passed")
        // Timed activities must not now overlap a live one unless a typed ActivityRelation links them (UTC comparison).
        val overlaps = jdbc.queryForObject(
            """SELECT EXISTS(
                 SELECT 1 FROM activity me JOIN activity other ON other.user_id = me.user_id AND other.id <> me.id
                  WHERE me.id = ? AND me.user_id = ? AND me.occupied_start_at IS NOT NULL AND me.occupied_end_at IS NOT NULL
                    AND other.occupied_start_at IS NOT NULL AND other.occupied_end_at IS NOT NULL
                    AND other.status <> 'SOFT_DELETED' AND other.deleted_at IS NULL AND other.status <> 'CANCELLED'
                    AND other.occupied_start_at < me.occupied_end_at AND other.occupied_end_at > me.occupied_start_at
                    AND NOT EXISTS (SELECT 1 FROM activity_relation r WHERE r.user_id = me.user_id
                         AND ((r.activity_id = me.id AND r.related_activity_id = other.id)
                           OR (r.activity_id = other.id AND r.related_activity_id = me.id))))""".trimIndent(),
            Boolean::class.java, activityId, userId
        ) ?: false
        if (overlaps) throw ConflictException("Restoring this would overlap another activity. Link them with an explicit relation or edit the other one first.")
        jdbc.update(
            """UPDATE activity SET status = ?, deleted_at = NULL, status_before_delete = NULL, updated_at = now(),
                      row_version = row_version + 1 WHERE id = ? AND user_id = ?""".trimIndent(),
            row.second, activityId, userId
        )
        return TrashedActivity(activityId, row.first, row.third, row.third.plusSeconds(RETENTION_DAYS * 86_400))
    }

    companion object { const val RETENTION_DAYS = 30L }
}
