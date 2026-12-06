package io.tripventory.common

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * The one per-user timeline lock. Every writer that checks a user's activities for overlaps (flights, road trips, GPS
 * recordings) takes it first, so two concurrent writes cannot both pass the check. Call inside a transaction.
 */
@Component
class UserTimelineLock(private val jdbc: JdbcTemplate) {
    fun lock(userId: UUID) {
        val locked = jdbc.query("SELECT id FROM app_user WHERE id = ? FOR UPDATE", { rs, _ -> rs.getObject("id", UUID::class.java) }, userId)
        if (locked.isEmpty()) throw NotFoundException("User account was not found")
    }
}
