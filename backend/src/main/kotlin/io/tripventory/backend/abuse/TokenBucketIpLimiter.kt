package io.tripventory.backend.abuse

import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.ceil
import kotlin.math.min

/**
 * In-memory token bucket and shared identity-hashing/retry-after helpers.
 * Production HTTP filtering uses [JdbcIpRateLimiter] so buckets survive restarts and share state across replicas.
 * Keys are never logged; raw IPs are never retained.
 */
class TokenBucketIpLimiter(
    private val capacity: Int,
    private val refillPerMinute: Int,
) {
    private data class Bucket(var tokens: Double, var lastRefillNanos: Long)
    private val buckets = ConcurrentHashMap<String, Bucket>()

    /** @return null when allowed, otherwise seconds until one token is expected to be available. */
    fun tryConsume(identityKey: String, nowNanos: Long = System.nanoTime()): Long? {
        val refillPerNanos = refillPerMinute / 60.0 / NANOS_PER_SECOND
        val bucket = buckets.compute(identityKey) { _, existing ->
            val state = existing ?: Bucket(capacity.toDouble(), nowNanos)
            val elapsed = (nowNanos - state.lastRefillNanos).coerceAtLeast(0L)
            if (elapsed > 0) {
                state.tokens = min(capacity.toDouble(), state.tokens + elapsed * refillPerNanos)
                state.lastRefillNanos = nowNanos
            }
            state
        } ?: return null
        synchronized(bucket) {
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0
                return null
            }
            val deficit = 1.0 - bucket.tokens
            return ceil(deficit / refillPerNanos / NANOS_PER_SECOND).toLong().coerceAtLeast(1L)
        }
    }

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000.0
        private val HEX = HexFormat.of()

        fun hashClientAddress(raw: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest(raw.encodeToByteArray())
            return HEX.formatHex(bytes)
        }

        /**
         * Derives a 64-char lowercase hex bucket key isolated to [scope].
         * Only a configured deployment key may hash an address. Without a key, a conservative shared
         * scope bucket carries no address-derived information and cannot be reversed to an IP.
         */
        fun hashClientIdentity(scope: String, normalizedAddress: String, hashKey: String = ""): String {
            val message = "$scope\u0000$normalizedAddress".encodeToByteArray()
            val bytes = if (hashKey.isNotBlank()) {
                val mac = Mac.getInstance("HmacSHA256")
                mac.init(SecretKeySpec(hashKey.encodeToByteArray(), "HmacSHA256"))
                mac.doFinal(message)
            } else {
                MessageDigest.getInstance("SHA-256").digest("$scope\u0000unkeyed-scope".encodeToByteArray())
            }
            return HEX.formatHex(bytes)
        }

        fun retryAfterUntilUtcMidnight(nowNanos: Long): Long {
            val nowMillis = nowNanos / 1_000_000L
            val dayMillis = Duration.ofDays(1).toMillis()
            val utcDayStart = nowMillis - Math.floorMod(nowMillis, dayMillis)
            val nextDay = utcDayStart + dayMillis
            return ((nextDay - nowMillis) / 1000L).coerceAtLeast(1L)
        }
    }
}
