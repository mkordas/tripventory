package io.tripventory.backend.abuse

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TokenBucketIpLimiterTest {
    @Test
    fun `advisory lock scope IDs remain stable across rolling deployments`() {
        assertEquals(0, AbuseLimitScope.AUTH_SESSIONS.advisoryLockId)
        assertEquals(1, AbuseLimitScope.PUBLIC_SNAPSHOTS.advisoryLockId)
        assertEquals(2, AbuseLimitScope.CONNECT_ENDPOINTS.advisoryLockId)
        assertEquals(3, AbuseLimitScope.LIVE_IP.advisoryLockId)
        assertEquals(4, AbuseLimitScope.LIVE_LINK.advisoryLockId)
        assertEquals(AbuseLimitScope.entries.size, AbuseLimitScope.entries.map { it.advisoryLockId }.toSet().size)
    }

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
            hashKey = "synthetic-hmac-pepper-01-not-a-real-key",
        )
        val otherKeyAuthHash = TokenBucketIpLimiter.hashClientIdentity(
            AbuseLimitScope.AUTH_SESSIONS.storageKey,
            ip,
            hashKey = "synthetic-hmac-pepper-02-not-a-real-key",
        )

        assertEquals(64, authHash.length)
        assertEquals(64, keyedAuthHash.length)
        assertTrue(authHash.all { it in '0'..'9' || it in 'a'..'f' })
        assertTrue(keyedAuthHash.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(authHash, snapshotHash, "Each unconfigured scope has its own aggregate bucket")
        assertNotEquals(authHash, keyedAuthHash, "Keyed HMAC must differ from the shared scope bucket")
        assertNotEquals(keyedAuthHash, otherKeyAuthHash, "Different HMAC keys must produce distinct digests")
        assertEquals(
            keyedAuthHash,
            TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.AUTH_SESSIONS.storageKey, ip, "synthetic-hmac-pepper-01-not-a-real-key"),
        )
    }

    @Test
    fun `missing key persists no address-derived identifiers and keeps scopes separate`() {
        val scope = AbuseLimitScope.AUTH_SESSIONS.storageKey
        val a = TokenBucketIpLimiter.hashClientIdentity(scope, "203.0.113.15")
        val b = TokenBucketIpLimiter.hashClientIdentity(scope, "198.51.100.40")
        assertEquals(a, b)
        assertEquals(a, TokenBucketIpLimiter.hashClientIdentity(scope, "2001:db8::1", " "))
        assertNotEquals(a, TokenBucketIpLimiter.hashClientIdentity(AbuseLimitScope.PUBLIC_SNAPSHOTS.storageKey, "203.0.113.15"))
        val key = "synthetic-hmac-pepper-01-not-a-real-key"
        assertNotEquals(TokenBucketIpLimiter.hashClientIdentity(scope, "203.0.113.15", key),
            TokenBucketIpLimiter.hashClientIdentity(scope, "198.51.100.40", key))
        assertThrows(IllegalArgumentException::class.java) { AbuseLimitProperties(hashKey = "short") }
    }

    @Test
    fun `AbuseLimitProperties toString redacts hashKey`() {
        val secret = "synthetic-super-secret-pepper-999-not-real"
        val props = AbuseLimitProperties(hashKey = secret)
        val rendered = props.toString()
        assertFalse(rendered.contains(secret), "hashKey must never appear in toString()")
        assertTrue(rendered.contains("[redacted]"))
    }
}
