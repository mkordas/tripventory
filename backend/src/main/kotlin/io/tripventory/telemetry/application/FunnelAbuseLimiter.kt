package io.tripventory.telemetry.application

import io.tripventory.telemetry.domain.FunnelTelemetryProperties
import java.security.MessageDigest
import java.security.SecureRandom
import org.springframework.scheduling.annotation.Scheduled
import java.util.LinkedHashMap
import java.util.concurrent.Semaphore
import kotlin.math.min

/**
 * Bounded, ephemeral, in-memory abuse limiter for anonymous funnel ingestion (TV-716 section 4).
 *
 * - Per-source token bucket keyed by an ephemeral per-process salted hash (never persisted, never logged).
 * - Global service token bucket.
 * - Bounded source-key capacity with TTL eviction to resist key-churn memory exhaustion.
 * - Bounded concurrent DB-ingest permit semaphore (saturation drops counts without hurting product availability).
 */
class FunnelAbuseLimiter(
    private val properties: FunnelTelemetryProperties,
    private val nanoClock: () -> Long = System::nanoTime,
) {
    private val ephemeralSalt: ByteArray = ByteArray(16).also { SecureRandom().nextBytes(it) }
    private val sourceBuckets = LinkedHashMap<String, Bucket>(16, 0.75f, true)
    private val serviceBucket = Bucket(properties.servicePerMinute.toDouble(), nanoClock(), nanoClock())
    private val concurrencyPermits = Semaphore(properties.maxConcurrentIngests)

    private data class Bucket(
        var tokens: Double,
        var lastRefillNanos: Long,
        var lastSeenNanos: Long,
    )

    fun tryAcquireRateLimit(sourceIdentity: String?): Boolean {
        if (sourceIdentity.isNullOrBlank()) {
            return consumeFromBucket(serviceBucket, properties.servicePerMinute, nanoClock())
        }

        val key = ephemeralHash(sourceIdentity)
        val sourceBucket = synchronized(sourceBuckets) {
            // Take the clock inside the lock so last-access order and timestamps agree.
            val sourceNow = nanoClock()
            evictExpiredLocked(sourceNow)
            val bucket = sourceBuckets[key] ?: run {
                // Capacity test and insertion are one critical section.
                if (sourceBuckets.size >= properties.maxSourceKeys) return false
                Bucket(properties.perSourcePerMinute.toDouble(), sourceNow, sourceNow).also { sourceBuckets[key] = it }
            }
            bucket.lastSeenNanos = sourceNow
            if (!consumeFromBucket(bucket, properties.perSourcePerMinute, sourceNow)) {
                return false
            }
            bucket
        }

        val acquiredService = consumeFromBucket(serviceBucket, properties.servicePerMinute, nanoClock())
        if (!acquiredService) {
            // Refund the per-source token when the global service budget rejects the request.
            synchronized(sourceBucket) {
                sourceBucket.tokens = min(properties.perSourcePerMinute.toDouble(), sourceBucket.tokens + 1.0)
            }
        }
        return acquiredService
    }

    fun tryAcquireConcurrencyPermit(): Boolean = concurrencyPermits.tryAcquire()

    fun releaseConcurrencyPermit() {
        concurrencyPermits.release()
    }

    internal fun trackedSourceKeyCount(): Int = synchronized(sourceBuckets) { sourceBuckets.size }

    /** Evict even if no subsequent traffic arrives; order by last access to avoid scanning live keys. */
    @Scheduled(fixedDelay = 1_000L)
    fun purgeExpiredSourceKeys() {
        synchronized(sourceBuckets) { evictExpiredLocked(nanoClock()) }
    }

    private fun evictExpiredLocked(now: Long) {
        val ttlNanos = properties.sourceKeyTtl.toNanos()
        val iterator = sourceBuckets.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (now - entry.value.lastSeenNanos < ttlNanos) break
            iterator.remove()
        }
    }

    private fun consumeFromBucket(bucket: Bucket, perMinute: Int, now: Long): Boolean {
        val refillPerNanos = perMinute / 60.0 / NANOS_PER_SECOND
        synchronized(bucket) {
            val elapsed = (now - bucket.lastRefillNanos).coerceAtLeast(0L)
            if (elapsed > 0L) {
                bucket.tokens = min(perMinute.toDouble(), bucket.tokens + elapsed * refillPerNanos)
                bucket.lastRefillNanos = now
            }
            if (bucket.tokens >= 1.0) {
                bucket.tokens -= 1.0
                return true
            }
            return false
        }
    }

    private fun ephemeralHash(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(ephemeralSalt)
        digest.update(raw.encodeToByteArray())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000.0
    }
}
