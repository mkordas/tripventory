package io.tripventory.backend.abuse

import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Types
import java.time.Clock

/**
 * Durable, bounded PostgreSQL token-bucket rate limiter shared across replicas and restarts (TV-1006).
 *
 * Tokens are stored in fixed-point token-milliseconds ([TOKEN_SCALE] = 60,000 units per token) so refill
 * arithmetic (`elapsedMs * refillPerMinute`) is exact integer math with zero floating-point drift.
 * Only scoped cryptographic digests are stored; raw IP addresses, tokens, and keys are never stored or logged.
 */
class JdbcIpRateLimiter(
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
    private val properties: AbuseLimitProperties,
    private val clock: Clock? = null,
) : IpRateLimiter {
    private val namedJdbc = NamedParameterJdbcTemplate(jdbc)
    private val transactions = TransactionTemplate(transactionManager)

    private val nowMsSql: String = if (clock != null) {
        "CAST(:nowMs AS BIGINT)"
    } else {
        "CAST(FLOOR(EXTRACT(EPOCH FROM clock_timestamp()) * 1000) AS BIGINT)"
    }

    override fun tryConsume(
        scope: AbuseLimitScope,
        identityHash: String,
        limits: AbuseLimitProperties.IpBucketLimits,
    ): Long? {
        val capacityScaled = limits.capacity.toLong() * TOKEN_SCALE
        val refillRate = limits.refillPerMinute.toLong()
        val maxRefillMs = ceilDiv(capacityScaled, refillRate)
        val scopeKey = scope.storageKey

        // Fast path: existing bucket with available tokens (single PK update, no scope lock or count).
        if (tryUpdateExisting(scopeKey, identityHash, capacityScaled, refillRate, maxRefillMs)) {
            return null
        }

        // Distinguish an exhausted existing bucket from a brand-new client identity.
        val existing = readBucketState(scopeKey, identityHash)
        if (existing != null) {
            val retryAfter = computeRetryAfterOrNull(existing, capacityScaled, refillRate, maxRefillMs)
            if (retryAfter != null) return retryAfter
            if (tryUpdateExisting(scopeKey, identityHash, capacityScaled, refillRate, maxRefillMs)) {
                return null
            }
            val refreshed = readBucketState(scopeKey, identityHash)
            if (refreshed != null) {
                return computeRetryAfterOrNull(refreshed, capacityScaled, refillRate, maxRefillMs)
                    ?: fallbackRetryAfterSeconds(refillRate)
            }
        }

        // Cold path: unseen identity in this scope. Enforce bounded cardinality atomically under a scope lock.
        val retryAfter = transactions.execute {
            consumeNewOrOverflowInTx(scope, identityHash, capacityScaled, refillRate, maxRefillMs)
        } ?: fallbackRetryAfterSeconds(refillRate)
        return retryAfter.takeIf { it > 0L }
    }

    /**
     * Deletes fully refilled buckets in bounded batches. Expiry makes a row eligible for
     * removal, but the sweep may lag during a backlog or downtime.
     */
    @Scheduled(initialDelay = 60_000L, fixedDelay = 60_000L)
    fun purgeExpiredBuckets(): Int {
        var totalPurged = 0
        for (batch in 0 until MAX_PURGE_BATCHES_PER_RUN) {
            val params = baseTimeParams().addValue("batchSize", PURGE_BATCH_SIZE, Types.INTEGER)
            val deleted = namedJdbc.update(
                """
                DELETE FROM abuse_rate_limit_bucket
                WHERE (scope, identity_hash) IN (
                    SELECT scope, identity_hash
                    FROM abuse_rate_limit_bucket
                    WHERE expires_at <= to_timestamp(CAST($nowMsSql AS DOUBLE PRECISION) / 1000)
                    LIMIT :batchSize
                    FOR UPDATE SKIP LOCKED
                )
                """.trimIndent(),
                params,
            )
            totalPurged += deleted
            if (deleted < PURGE_BATCH_SIZE) break
        }
        if (totalPurged > 0) {
            log.debug("Purged {} expired abuse rate-limit buckets", totalPurged)
        }
        return totalPurged
    }

    /** Returns 0L when allowed, or retry-after seconds (>= 1L) when rate limited. */
    private fun consumeNewOrOverflowInTx(
        scope: AbuseLimitScope,
        identityHash: String,
        capacityScaled: Long,
        refillRate: Long,
        maxRefillMs: Long,
    ): Long {
        val scopeKey = scope.storageKey
        jdbc.query(
            "SELECT pg_advisory_xact_lock(?, ?)",
            { _, _ -> Unit },
            ADVISORY_LOCK_NAMESPACE,
            scope.advisoryLockId,
        )

        // A racing request for the exact same identity may have created the bucket while we waited.
        if (tryUpdateExisting(scopeKey, identityHash, capacityScaled, refillRate, maxRefillMs)) {
            return 0L
        }
        val racedExisting = readBucketState(scopeKey, identityHash)
        if (racedExisting != null) {
            return computeRetryAfterOrNull(racedExisting, capacityScaled, refillRate, maxRefillMs)
                ?: fallbackRetryAfterSeconds(refillRate)
        }

        val maxBuckets = properties.maxBucketsPerScope
        var trackedBuckets = countTrackedBucketsCapped(scopeKey, maxBuckets)
        if (trackedBuckets >= maxBuckets) {
            purgeExpiredForScope(scopeKey)
            trackedBuckets = countTrackedBucketsCapped(scopeKey, maxBuckets)
        }

        if (trackedBuckets < maxBuckets) {
            // We cannot identify past overflow users without retaining more per-IP state. Seed
            // every newly available slot from any active overflow debt under the scope lock.
            // The upsert below then charges one token or denies without resetting the balance.
            namedJdbc.update(
                """
                INSERT INTO abuse_rate_limit_bucket (scope, identity_hash, tokens_scaled, last_refill_ms, expires_at)
                SELECT scope, :identityHash, tokens_scaled, last_refill_ms, expires_at
                FROM abuse_rate_limit_bucket
                WHERE scope = :scope AND identity_hash = :overflowKey
                  AND expires_at > to_timestamp(CAST($nowMsSql AS DOUBLE PRECISION) / 1000)
                ON CONFLICT (scope, identity_hash) DO NOTHING
                """.trimIndent(),
                baseTimeParams()
                    .addValue("scope", scopeKey, Types.VARCHAR)
                    .addValue("identityHash", identityHash, Types.VARCHAR)
                    .addValue("overflowKey", OVERFLOW_BUCKET_KEY, Types.VARCHAR),
            )
            if (tryUpsertBucket(scopeKey, identityHash, capacityScaled, refillRate, maxRefillMs)) {
                return 0L
            }
            val afterConflict = readBucketState(scopeKey, identityHash)
            return afterConflict?.let {
                computeRetryAfterOrNull(it, capacityScaled, refillRate, maxRefillMs)
            } ?: fallbackRetryAfterSeconds(refillRate)
        }

        // Active bucket cap reached: bound table cardinality by sharing a single overflow bucket for unseen IPs.
        if (tryUpsertBucket(scopeKey, OVERFLOW_BUCKET_KEY, capacityScaled, refillRate, maxRefillMs)) {
            return 0L
        }
        val overflowState = readBucketState(scopeKey, OVERFLOW_BUCKET_KEY)
        return overflowState?.let {
            computeRetryAfterOrNull(it, capacityScaled, refillRate, maxRefillMs)
        } ?: fallbackRetryAfterSeconds(refillRate)
    }

    private fun tryUpdateExisting(
        scopeKey: String,
        identityHash: String,
        capacityScaled: Long,
        refillRate: Long,
        maxRefillMs: Long,
    ): Boolean {
        val params = bucketParams(scopeKey, identityHash, capacityScaled, refillRate, maxRefillMs)
        return namedJdbc.query(
            """
            UPDATE abuse_rate_limit_bucket
            SET
                tokens_scaled = LEAST(
                    p.capacity_scaled,
                    abuse_rate_limit_bucket.tokens_scaled
                        + LEAST(GREATEST(CAST(0 AS BIGINT), p.now_ms - abuse_rate_limit_bucket.last_refill_ms), p.max_refill_ms) * p.refill_rate
                ) - $TOKEN_SCALE,
                last_refill_ms = GREATEST(abuse_rate_limit_bucket.last_refill_ms, p.now_ms),
                expires_at = to_timestamp(
                    CAST(
                        GREATEST(abuse_rate_limit_bucket.last_refill_ms, p.now_ms)
                        + ((
                            p.capacity_scaled
                            - (LEAST(
                                p.capacity_scaled,
                                abuse_rate_limit_bucket.tokens_scaled
                                    + LEAST(GREATEST(CAST(0 AS BIGINT), p.now_ms - abuse_rate_limit_bucket.last_refill_ms), p.max_refill_ms) * p.refill_rate
                            ) - $TOKEN_SCALE)
                            + p.refill_rate - 1
                        ) / p.refill_rate)
                        AS DOUBLE PRECISION
                    ) / 1000
                )
            FROM (
                SELECT
                    $nowMsSql AS now_ms,
                    CAST(:capacityScaled AS BIGINT) AS capacity_scaled,
                    CAST(:refillRate AS BIGINT) AS refill_rate,
                    CAST(:maxRefillMs AS BIGINT) AS max_refill_ms
            ) AS p
            WHERE abuse_rate_limit_bucket.scope = :scope
              AND abuse_rate_limit_bucket.identity_hash = :identityHash
              AND LEAST(
                  p.capacity_scaled,
                  abuse_rate_limit_bucket.tokens_scaled
                      + LEAST(GREATEST(CAST(0 AS BIGINT), p.now_ms - abuse_rate_limit_bucket.last_refill_ms), p.max_refill_ms) * p.refill_rate
              ) >= $TOKEN_SCALE
            RETURNING abuse_rate_limit_bucket.tokens_scaled
            """.trimIndent(),
            params,
        ) { rs, _ -> rs.getLong(1) }.isNotEmpty()
    }

    private fun tryUpsertBucket(
        scopeKey: String,
        identityHash: String,
        capacityScaled: Long,
        refillRate: Long,
        maxRefillMs: Long,
    ): Boolean {
        val params = bucketParams(scopeKey, identityHash, capacityScaled, refillRate, maxRefillMs)
        return namedJdbc.query(
            """
            INSERT INTO abuse_rate_limit_bucket (scope, identity_hash, tokens_scaled, last_refill_ms, expires_at)
            SELECT
                :scope,
                :identityHash,
                CAST(:capacityScaled AS BIGINT) - $TOKEN_SCALE,
                t.now_ms,
                to_timestamp(
                    CAST(
                        t.now_ms + (($TOKEN_SCALE + CAST(:refillRate AS BIGINT) - 1) / CAST(:refillRate AS BIGINT))
                        AS DOUBLE PRECISION
                    ) / 1000
                )
            FROM (SELECT $nowMsSql AS now_ms) AS t
            ON CONFLICT (scope, identity_hash) DO UPDATE
            SET
                tokens_scaled = LEAST(
                    CAST(:capacityScaled AS BIGINT),
                    abuse_rate_limit_bucket.tokens_scaled
                        + LEAST(GREATEST(CAST(0 AS BIGINT), EXCLUDED.last_refill_ms - abuse_rate_limit_bucket.last_refill_ms), CAST(:maxRefillMs AS BIGINT)) * CAST(:refillRate AS BIGINT)
                ) - $TOKEN_SCALE,
                last_refill_ms = GREATEST(abuse_rate_limit_bucket.last_refill_ms, EXCLUDED.last_refill_ms),
                expires_at = to_timestamp(
                    CAST(
                        GREATEST(abuse_rate_limit_bucket.last_refill_ms, EXCLUDED.last_refill_ms)
                        + ((
                            CAST(:capacityScaled AS BIGINT)
                            - (LEAST(
                                CAST(:capacityScaled AS BIGINT),
                                abuse_rate_limit_bucket.tokens_scaled
                                    + LEAST(GREATEST(CAST(0 AS BIGINT), EXCLUDED.last_refill_ms - abuse_rate_limit_bucket.last_refill_ms), CAST(:maxRefillMs AS BIGINT)) * CAST(:refillRate AS BIGINT)
                            ) - $TOKEN_SCALE)
                            + CAST(:refillRate AS BIGINT) - 1
                        ) / CAST(:refillRate AS BIGINT))
                        AS DOUBLE PRECISION
                    ) / 1000
                )
            WHERE LEAST(
                CAST(:capacityScaled AS BIGINT),
                abuse_rate_limit_bucket.tokens_scaled
                    + LEAST(GREATEST(CAST(0 AS BIGINT), EXCLUDED.last_refill_ms - abuse_rate_limit_bucket.last_refill_ms), CAST(:maxRefillMs AS BIGINT)) * CAST(:refillRate AS BIGINT)
            ) >= $TOKEN_SCALE
            RETURNING tokens_scaled
            """.trimIndent(),
            params,
        ) { rs, _ -> rs.getLong(1) }.isNotEmpty()
    }

    private fun readBucketState(scopeKey: String, identityHash: String): BucketState? {
        val params = baseTimeParams()
            .addValue("scope", scopeKey, Types.VARCHAR)
            .addValue("identityHash", identityHash, Types.VARCHAR)
        return namedJdbc.query(
            """
            SELECT tokens_scaled, last_refill_ms, $nowMsSql AS now_ms
            FROM abuse_rate_limit_bucket
            WHERE scope = :scope AND identity_hash = :identityHash
            """.trimIndent(),
            params,
        ) { rs, _ ->
            BucketState(
                tokensScaled = rs.getLong("tokens_scaled"),
                lastRefillMs = rs.getLong("last_refill_ms"),
                nowMs = rs.getLong("now_ms"),
            )
        }.firstOrNull()
    }

    private fun countTrackedBucketsCapped(scopeKey: String, limit: Int): Int {
        val params = MapSqlParameterSource()
            .addValue("scope", scopeKey, Types.VARCHAR)
            .addValue("overflowKey", OVERFLOW_BUCKET_KEY, Types.VARCHAR)
            .addValue("limit", limit, Types.INTEGER)
        return namedJdbc.query(
            """
            SELECT COUNT(*) FROM (
                SELECT 1
                FROM abuse_rate_limit_bucket
                WHERE scope = :scope
                  AND identity_hash <> :overflowKey
                LIMIT :limit
            ) AS tracked
            """.trimIndent(),
            params,
        ) { rs, _ -> rs.getInt(1) }.firstOrNull() ?: 0
    }

    private fun purgeExpiredForScope(scopeKey: String) {
        val params = baseTimeParams()
            .addValue("scope", scopeKey, Types.VARCHAR)
            .addValue("batchSize", SCOPE_PURGE_BATCH_SIZE, Types.INTEGER)
        namedJdbc.update(
            """
            DELETE FROM abuse_rate_limit_bucket
            WHERE (scope, identity_hash) IN (
                SELECT scope, identity_hash
                FROM abuse_rate_limit_bucket
                WHERE scope = :scope
                  AND expires_at <= to_timestamp(CAST($nowMsSql AS DOUBLE PRECISION) / 1000)
                LIMIT :batchSize
                FOR UPDATE SKIP LOCKED
            )
            """.trimIndent(),
            params,
        )
    }

    private fun bucketParams(
        scopeKey: String,
        identityHash: String,
        capacityScaled: Long,
        refillRate: Long,
        maxRefillMs: Long,
    ): MapSqlParameterSource = baseTimeParams()
        .addValue("scope", scopeKey, Types.VARCHAR)
        .addValue("identityHash", identityHash, Types.VARCHAR)
        .addValue("capacityScaled", capacityScaled, Types.BIGINT)
        .addValue("refillRate", refillRate, Types.BIGINT)
        .addValue("maxRefillMs", maxRefillMs, Types.BIGINT)

    private fun baseTimeParams(): MapSqlParameterSource =
        MapSqlParameterSource().apply {
            if (clock != null) {
                addValue("nowMs", clock.millis(), Types.BIGINT)
            }
        }

    private fun computeRetryAfterOrNull(
        state: BucketState,
        capacityScaled: Long,
        refillRate: Long,
        maxRefillMs: Long,
    ): Long? {
        val elapsedMs = (state.nowMs - state.lastRefillMs).coerceIn(0L, maxRefillMs)
        val availableScaled = minOf(capacityScaled, state.tokensScaled + elapsedMs * refillRate)
        if (availableScaled >= TOKEN_SCALE) return null
        val deficitScaled = TOKEN_SCALE - availableScaled
        val waitMs = ceilDiv(deficitScaled, refillRate)
        return ceilDiv(waitMs, 1_000L).coerceAtLeast(1L)
    }

    private fun fallbackRetryAfterSeconds(refillRate: Long): Long =
        ceilDiv(ceilDiv(TOKEN_SCALE, refillRate), 1_000L).coerceAtLeast(1L)

    private data class BucketState(
        val tokensScaled: Long,
        val lastRefillMs: Long,
        val nowMs: Long,
    )

    companion object {
        const val TOKEN_SCALE: Long = 60_000L
        const val OVERFLOW_BUCKET_KEY: String = "__overflow__"
        private const val ADVISORY_LOCK_NAMESPACE: Int = 1006
        private const val PURGE_BATCH_SIZE: Int = 1_000
        private const val SCOPE_PURGE_BATCH_SIZE: Int = 500
        private const val MAX_PURGE_BATCHES_PER_RUN: Int = 50
        private val log = LoggerFactory.getLogger(JdbcIpRateLimiter::class.java)

        internal fun ceilDiv(numerator: Long, denominator: Long): Long =
            (numerator + denominator - 1L) / denominator
    }
}
