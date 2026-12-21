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
        globalCapActive() && repository.currentGlobalCount(usageDay) >= properties.aiParse.globalDaily

    fun reserve(userId: UUID) {
        if (globalLimitReached()) throw AiParseGlobalLimitException()
        val userLimit = properties.aiParse.perUserDaily
        val globalLimit = properties.aiParse.globalDaily
        val reservedGlobal = if (globalCapActive()) {
            repository.tryIncrementGlobal(usageDay, globalLimit)
        } else {
            1
        }
        if (reservedGlobal == null) throw AiParseGlobalLimitException()
        val reservedUser = repository.tryIncrementUser(userId, usageDay, userLimit)
        if (reservedUser == null) {
            if (globalCapActive()) repository.decrementGlobal(usageDay)
            throw TooManyRequestsException(
                TokenBucketIpLimiter.retryAfterUntilUtcMidnight(clock.millis() * 1_000_000L)
            )
        }
    }
}