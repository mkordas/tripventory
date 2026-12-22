package io.tripventory.backend.abuse

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcAiParseQuotaRepository(private val jdbc: JdbcTemplate) {
    fun currentUserCount(userId: UUID, usageDay: LocalDate): Int =
        jdbc.query(
            "SELECT call_count FROM ai_parse_user_daily WHERE user_id = ? AND usage_day = ?",
            { rs, _ -> rs.getInt(1) },
            userId,
            usageDay
        ).firstOrNull() ?: 0

    fun currentGlobalCount(usageDay: LocalDate): Int =
        jdbc.query(
            "SELECT call_count FROM ai_parse_global_daily WHERE usage_day = ?",
            { rs, _ -> rs.getInt(1) },
            usageDay
        ).firstOrNull() ?: 0

    /**
     * Atomically increments the user's daily counter when below [limit]. Returns the new count, or null when the cap is already reached.
     */
    fun tryIncrementUser(userId: UUID, usageDay: LocalDate, limit: Int): Int? =
        jdbc.query(
            """
            INSERT INTO ai_parse_user_daily (user_id, usage_day, call_count)
            VALUES (?, ?, 1)
            ON CONFLICT (user_id, usage_day) DO UPDATE
            SET call_count = ai_parse_user_daily.call_count + 1
            WHERE ai_parse_user_daily.call_count < ?
            RETURNING call_count
            """.trimIndent(),
            { rs, _ -> rs.getInt(1) },
            userId,
            usageDay,
            limit
        ).firstOrNull()

    fun tryIncrementGlobal(usageDay: LocalDate, limit: Int): Int? =
        jdbc.query(
            """
            INSERT INTO ai_parse_global_daily (usage_day, call_count)
            VALUES (?, 1)
            ON CONFLICT (usage_day) DO UPDATE
            SET call_count = ai_parse_global_daily.call_count + 1
            WHERE ai_parse_global_daily.call_count < ?
            RETURNING call_count
            """.trimIndent(),
            { rs, _ -> rs.getInt(1) },
            usageDay,
            limit
        ).firstOrNull()

    fun decrementGlobal(usageDay: LocalDate) {
        jdbc.update(
            """
            UPDATE ai_parse_global_daily
            SET call_count = GREATEST(call_count - 1, 0)
            WHERE usage_day = ?
            """.trimIndent(),
            usageDay
        )
    }
}