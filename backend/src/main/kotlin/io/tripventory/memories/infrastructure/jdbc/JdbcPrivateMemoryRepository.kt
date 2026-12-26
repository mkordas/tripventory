package io.tripventory.memories.infrastructure.jdbc

import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.api.PrivateMemoryContentDto
import io.tripventory.shared.api.PrivateMemoryDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.ObjectMapper
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

@Repository
class JdbcPrivateMemoryRepository(private val jdbc: JdbcTemplate, private val mapper: ObjectMapper) {
    /** One projection for HTTP, write responses and both archive formats. Never load a sealed payload. */
    fun read(userId: UUID, now: Instant, id: UUID? = null): List<PrivateMemoryDto> = privateQuery {
        val filter = if (id == null) "" else " AND id = ?"
        // Releases are whole seconds. A JDBC microsecond round-up must never unlock one nanosecond early.
        val args = listOfNotNull<Any>(Timestamp.from(now.truncatedTo(ChronoUnit.SECONDS)), userId, id).toTypedArray()
        jdbc.query(
            """
            SELECT id, version, unlock_on, unlock_zone, unlock_at,
                   CASE WHEN unlock_at > ? THEN NULL ELSE content END AS visible_content
              FROM private_memory
             WHERE user_id = ? AND deleted_at IS NULL$filter
             ORDER BY id
            """.trimIndent(),
            { rs, _ ->
                val visible = rs.getString("visible_content")
                PrivateMemoryDto(
                    id = rs.getString("id"),
                    version = rs.getLong("version"),
                    locked = visible == null,
                    content = visible?.let { mapper.readValue(it, PrivateMemoryContentDto::class.java) },
                    unlockOn = rs.getObject("unlock_on", LocalDate::class.java)?.toString(),
                    unlockZone = rs.getString("unlock_zone"),
                    unlockAt = rs.getTimestamp("unlock_at")?.toInstant()?.toString()
                )
            },
            *args
        )
    }

    /** Caller holds the same account lock as erasure. */
    fun save(userId: UUID, id: UUID, request: SavePrivateMemoryDto, release: Instant?): Boolean = privateQuery {
        val json = mapper.writeValueAsString(request.content)
        val day = request.unlockOn?.let { LocalDate.parse(it) }
        val at = release?.let { Timestamp.from(it) }
        val changed = if (request.expectedVersion == 0L) {
            jdbc.update(
                """INSERT INTO private_memory(user_id, id, version, content, unlock_on, unlock_zone, unlock_at)
                   VALUES (?, ?, 1, ?, ?, ?, ?) ON CONFLICT (user_id, id) DO NOTHING""",
                userId, id, json, day, request.unlockZone, at
            )
        } else {
            jdbc.update(
                """UPDATE private_memory SET version = version + 1, content = ?, unlock_on = ?,
                          unlock_zone = ?, unlock_at = ?
                   WHERE user_id = ? AND id = ? AND version = ? AND deleted_at IS NULL""",
                json, day, request.unlockZone, at, userId, id, request.expectedVersion
            )
        }
        changed == 1
    }

    fun delete(userId: UUID, id: UUID, version: Long, now: Instant): Boolean = privateQuery {
        jdbc.update(
            """UPDATE private_memory SET version = version + 1, deleted_at = ?, content = NULL,
                      unlock_on = NULL, unlock_zone = NULL, unlock_at = NULL
               WHERE user_id = ? AND id = ? AND version = ? AND deleted_at IS NULL""",
            Timestamp.from(now), userId, id, version
        ) == 1
    }

    // Driver diagnostics can include failing rows and decoder errors can quote input.
    private inline fun <T> privateQuery(block: () -> T): T = try {
        block()
    } catch (_: DataAccessException) {
        throw ServiceUnavailableException("Private memories unavailable")
    } catch (_: JacksonException) {
        throw ServiceUnavailableException("Private memories unavailable")
    }
}
