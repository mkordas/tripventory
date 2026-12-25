package io.tripventory.backend.abuse

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TokenBucketIpLimiterTest {
    @Test
    fun `caps bursts and refills over time`() {
        val limiter = TokenBucketIpLimiter(capacity = 2, refillPerMinute = 60)
        val key = TokenBucketIpLimiter.hashClientAddress("203.0.113.10")
        var now = 0L
        assertNull(limiter.tryConsume(key, now))
        assertNull(limiter.tryConsume(key, now))
        assertNotNull(limiter.tryConsume(key, now))
        now += 1_000_000_000L
        assertNull(limiter.tryConsume(key, now))
    }

    @Test
    fun `hashing is stable and does not return the raw address`() {
        val raw = "198.51.100.2"
        val hashed = TokenBucketIpLimiter.hashClientAddress(raw)
        assertEquals(hashed, TokenBucketIpLimiter.hashClientAddress(raw))
        assertEquals(64, hashed.length)
        assertFalse(hashed.contains(raw))
    }

    @Test
    fun `scoped client identity hashing isolates scopes and supports keyed HMAC`() {
        val ip = "203.0.113.15"
        val authHash = TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.AUTH_SESSIONS.storageKey, ip)
        val snapshotHash = TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey, ip)
        val keyedAuthHash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.AUTH_SESSIONS.storageKey,
            ip,
            hashKey = "synth-hmac-pepper-01",
        )
        val otherKeyAuthHash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.AUTH_SESSIONS.storageKey,
            ip,
            hashKey = "synth-hmac-pepper-02",
        )

        assertEquals(64, authHash.length)
        assertEquals(64, keyedAuthHash.length)
        assertTrue(authHash.all { it in '0'..'9' || it in 'a'..'f' })
        assertTrue(keyedAuthHash.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(authHash, snapshotHash, "Different scopes must not share correlated hashes")
        assertNotEquals(authHash, keyedAuthHash, "Keyed HMAC must differ from unkeyed digest")
        assertNotEquals(keyedAuthHash, otherKeyAuthHash, "Different HMAC keys must produce distinct digests")
        assertEquals(
            keyedAuthHash,
            TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.AUTH_SESSIONS.storageKey, ip, "synth-hmac-pepper-01"),
        )
    }

    @Test
    fun `AbuseLimitProperties toString redacts hashKey`() {
        val secret = "synth-super-secret-pepper-999"
        val props = AbuseLimitProperties(hashKey = secret)
        val rendered = props.toString()
        assertFalse(rendered.contains(secret), "hashKey must never appear in toString()")
        assertTrue(rendered.contains("[redacted]"))
    }
}
