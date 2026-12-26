package io.tripventory.aviation.application

import io.tripventory.activities.application.ActivityTrashService
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Per-flight details that sit beside the flight itself: booking code, country-stay override and removal. */
@Service
class FlightExtrasService(
    private val jdbc: JdbcTemplate,
    private val activityTrash: ActivityTrashService,
    private val timelineLock: UserTimelineLock,
) {
    @Transactional(readOnly = true)
    fun bookingCode(userId: UUID, flightId: UUID): String? {
        return jdbc.query(
            """SELECT d.booking_code
                 FROM activity a
                 LEFT JOIN flight_booking_detail d ON d.activity_id = a.id AND d.user_id = a.user_id
                 WHERE a.id = ? AND a.user_id = ? AND a.activity_type = 'FLIGHT' AND a.deleted_at IS NULL""".trimIndent(),
            ResultSetExtractor<String?> { rs ->
                // An owned active flight without a booking row is a successful null result.
                if (!rs.next()) throw NotFoundException("Flight not found")
                rs.getString(1)
            },
            flightId, userId
        )
    }

    /** Blank clears the code. Codes are 5–8 letters/digits (a PNR), stored upper-case. */
    @Transactional
    fun setBookingCode(userId: UUID, flightId: UUID, code: String?): String? {
        requireOwned(userId, flightId)
        val normalized = code?.filterNot(Char::isWhitespace)?.uppercase()?.takeIf(String::isNotEmpty)
        if (normalized == null) {
            jdbc.update("DELETE FROM flight_booking_detail WHERE activity_id = ? AND user_id = ?", flightId, userId)
            return null
        }
        require(BOOKING_CODE.matches(normalized)) { "A booking code has 5 to 8 letters or digits" }
        jdbc.update(
            """INSERT INTO flight_booking_detail(activity_id, user_id, booking_code) VALUES (?, ?, ?)
               ON CONFLICT (activity_id) DO UPDATE SET booking_code = EXCLUDED.booking_code, updated_at = now()""",
            flightId, userId, normalized
        )
        return normalized
    }

    /** [mode] is COUNT, TRANSIT or AUTO (removes the override so the transit limit decides). */
    @Transactional
    fun setStayOverride(userId: UUID, flightId: UUID, mode: String): String? {
        // Reclassifying historical landings must not enter another live writer's snapshot diff.
        timelineLock.lockIfExists(userId)
        requireOwned(userId, flightId)
        val normalized = mode.uppercase()
        require(normalized in setOf("COUNT", "TRANSIT", "AUTO")) { "Mode must be COUNT, TRANSIT or AUTO" }
        if (normalized == "AUTO") {
            jdbc.update("DELETE FROM flight_country_stay_override WHERE activity_id = ? AND user_id = ?", flightId, userId)
            return null
        }
        jdbc.update(
            """INSERT INTO flight_country_stay_override(activity_id, user_id, mode) VALUES (?, ?, ?)
               ON CONFLICT (activity_id) DO UPDATE SET mode = EXCLUDED.mode, updated_at = now()""",
            flightId, userId, normalized
        )
        return normalized
    }

    /** Soft delete, the same semantics as road trips: the flight leaves every list, statistic and country count. */
    @Transactional
    fun remove(userId: UUID, flightId: UUID) {
        if (!activityTrash.softDelete(userId, flightId, expectedActivityType = "FLIGHT")) {
            throw NotFoundException("Flight not found")
        }
    }

    private fun requireOwned(userId: UUID, flightId: UUID) {
        val exists = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM activity WHERE id = ? AND user_id = ? AND activity_type = 'FLIGHT' AND deleted_at IS NULL)",
            Boolean::class.java, flightId, userId
        ) ?: false
        if (!exists) throw NotFoundException("Flight not found")
    }

    private companion object {
        val BOOKING_CODE = Regex("[A-Z0-9]{5,8}")
    }
}
