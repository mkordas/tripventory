package io.tripventory.identity.application

import io.tripventory.shared.api.ProfileDto
import io.tripventory.shared.domain.ProfileFirstName
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * TV-378: the user's optional first name (booking matching only). A user edit (`USER`) always beats Google;
 * clearing removes the name so the next Google sign-in may refill it. The value is never logged or shared.
 */
@Service
class UserProfileService(private val jdbc: JdbcTemplate) {

    @Transactional(readOnly = true)
    fun get(userId: UUID): ProfileDto =
        jdbc.query(
            "SELECT first_name, first_name_source FROM app_user WHERE id = ?",
            { rs, _ -> ProfileDto(rs.getString("first_name"), rs.getString("first_name_source")) },
            userId
        ).firstOrNull() ?: ProfileDto()

    /** Sets the name from a verified Google sign-in unless the user chose their own. A missing claim changes nothing. */
    @Transactional
    fun syncFromGoogle(userId: UUID, googleFirstName: String?) {
        if (googleFirstName.isNullOrBlank()) return
        jdbc.update(
            """UPDATE app_user SET first_name = ?, first_name_source = 'GOOGLE', updated_at = now()
                WHERE id = ? AND (first_name_source IS NULL OR first_name_source <> 'USER')
                  AND (first_name IS DISTINCT FROM ? OR first_name_source IS DISTINCT FROM 'GOOGLE')""".trimIndent(),
            googleFirstName, userId, googleFirstName
        )
    }

    /** A user edit; blank clears. Over-long input throws [IllegalArgumentException] (HTTP 400 with the message). */
    @Transactional
    fun update(userId: UUID, rawFirstName: String?): ProfileDto {
        val name = ProfileFirstName.normalizeUserInput(rawFirstName)
        val source = if (name == null) null else ProfileFirstName.SOURCE_USER
        jdbc.update(
            """INSERT INTO app_user(id, first_name, first_name_source) VALUES (?, ?, ?)
               ON CONFLICT (id) DO UPDATE SET first_name = EXCLUDED.first_name,
                   first_name_source = EXCLUDED.first_name_source, updated_at = now()""".trimIndent(),
            userId, name, source
        )
        return ProfileDto(name, source)
    }
}
