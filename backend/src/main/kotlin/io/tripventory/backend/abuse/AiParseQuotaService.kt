package io.tripventory.backend.abuse

import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

@Service
class AiParseQuotaService(
    private val properties: AbuseLimitProperties,
    private val repository: JdbcAiParseQuotaRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val usageDay: LocalDate
        get() = LocalDate.now(clock.withZone(ZoneOffset.UTC))

    fun globalCapActive(): Boolean = properties.aiParse.globalDaily > 0

    fun globalLimitReached(): Boolean =
        globalLimitReached(usageDay)

    private fun globalLimitReached(day: LocalDate): Boolean =
        globalCapActive() && repository.currentGlobalCount(day) >= properties.aiParse.globalDaily

    fun reserve(userId: UUID) {
        // A reservation and any compensation must debit the same UTC day, even
        // when the database calls straddle midnight.
        val now = clock.instant()
        val day = LocalDate.ofInstant(now, ZoneOffset.UTC)
        if (globalLimitReached(day)) throw AiParseGlobalLimitException()
        val userLimit = properties.aiParse.perUserDaily
        val globalLimit = properties.aiParse.globalDaily
        val reservedGlobal = if (globalCapActive()) {
            repository.tryIncrementGlobal(day, globalLimit)
        } else {
            1
        }
        if (reservedGlobal == null) throw AiParseGlobalLimitException()
        val reservedUser = repository.tryIncrementUser(userId, day, userLimit)
        if (reservedUser == null) {
            if (globalCapActive()) repository.decrementGlobal(day)
            throw TooManyRequestsException(
                TokenBucketIpLimiter.retryAfterUntilUtcMidnight(now.toEpochMilli() * 1_000_000L)
            )
        }
    }
}