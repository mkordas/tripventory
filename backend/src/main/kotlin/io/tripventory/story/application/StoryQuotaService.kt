package io.tripventory.story.application

import io.tripventory.backend.abuse.TokenBucketIpLimiter
import io.tripventory.backend.abuse.TooManyRequestsException
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Global Travel Story audio quota exhausted for the UTC day; carries `Retry-After` seconds. */
class StoryAudioGlobalLimitException(
    val retryAfterSeconds: Long,
    message: String? = null
) : RuntimeException(message)

/**
 * Dedicated daily audio-second quotas for Travel Story chunked recording (OD-61, §7).
 * Internal chunks NEVER consume the daily AI parse quota.
 */
@Service
class StoryQuotaService(
    private val jdbc: JdbcTemplate,
    @Value("\${tripventory.abuse-limits.story-audio.per-user-daily-seconds:3600}") private val perUserDailySeconds: Int,
    @Value("\${tripventory.abuse-limits.story-audio.global-daily-seconds:360000}") private val globalDailySeconds: Int,
    private val clock: Clock = Clock.systemUTC()
) {
    @Transactional
    fun reserveSeconds(userId: UUID, seconds: Int) {
        val requested = seconds.coerceAtLeast(1)
        val day = LocalDate.now(clock.withZone(ZoneOffset.UTC))
        if (globalDailySeconds > 0) {
            val globalUpdated = jdbc.query(
                """INSERT INTO story_audio_quota_global_daily(usage_day, used_seconds)
                   SELECT CAST(? AS DATE), CAST(? AS INTEGER)
                   WHERE ? <= ?
                   ON CONFLICT (usage_day) DO UPDATE
                     SET used_seconds = story_audio_quota_global_daily.used_seconds + EXCLUDED.used_seconds
                   WHERE story_audio_quota_global_daily.used_seconds + EXCLUDED.used_seconds <= ?
                   RETURNING used_seconds""".trimIndent(),
                { rs, _ -> rs.getInt(1) }, day, requested, requested, globalDailySeconds, globalDailySeconds
            ).firstOrNull()
            if (globalUpdated == null) {
                throw StoryAudioGlobalLimitException(
                    TokenBucketIpLimiter.retryAfterUntilUtcMidnight(clock.millis() * 1_000_000L),
                    "Voice transcription daily capacity has been reached. Your draft is saved; you can continue later or paste text instead."
                )
            }
        }
        val userUpdated = jdbc.query(
            """INSERT INTO story_audio_quota_user_daily(user_id, usage_day, used_seconds)
               SELECT CAST(? AS UUID), CAST(? AS DATE), CAST(? AS INTEGER)
               WHERE ? <= ?
               ON CONFLICT (user_id, usage_day) DO UPDATE
                 SET used_seconds = story_audio_quota_user_daily.used_seconds + EXCLUDED.used_seconds
               WHERE story_audio_quota_user_daily.used_seconds + EXCLUDED.used_seconds <= ?
               RETURNING used_seconds""".trimIndent(),
            { rs, _ -> rs.getInt(1) }, userId, day, requested, requested, perUserDailySeconds, perUserDailySeconds
        ).firstOrNull()
        if (userUpdated == null) {
            if (globalDailySeconds > 0) {
                jdbc.update(
                    "UPDATE story_audio_quota_global_daily SET used_seconds = GREATEST(0, used_seconds - ?) WHERE usage_day = ?",
                    requested, day
                )
            }
            throw TooManyRequestsException(TokenBucketIpLimiter.retryAfterUntilUtcMidnight(clock.millis() * 1_000_000L))
        }
    }
}
