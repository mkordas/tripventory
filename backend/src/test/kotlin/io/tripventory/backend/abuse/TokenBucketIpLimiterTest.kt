package io.tripventory.backend.abuse

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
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
    }
}