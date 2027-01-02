package io.tripventory.backend.abuse

import io.tripventory.common.ApiErrorCode
import io.tripventory.common.ApiErrorMessages
import io.tripventory.common.ApiExceptionHandler
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.Collections

class AbuseLimitFilterRateLimitTest {
    private val problems = ApiExceptionHandler()
    private val objectMapper = jacksonObjectMapper()

    @Test
    fun `canonicalizes IPv6 variants and IPv4-mapped IPv6 to identical bucket keys`() {
        val ipv6Variants = listOf(
            "2001:0DB8:0000:0000:0000:0000:0000:0001",
            "2001:db8::1",
            "2001:db8:0:0::1",
            "[2001:DB8::1]:443",
            "[2001:db8::1]",
            "2001:db8::1%eth0",
            " 2001:0db8::0001%25en0 ",
        )
        ipv6Variants.forEach { variant ->
            assertEquals("2001:db8::1", ClientAddressNormalizer.parseIpLiteralOrNull(variant), "Failed for $variant")
        }

        val ipv4Variants = listOf(
            "203.0.113.10",
            "203.0.113.10:54321",
            "::ffff:203.0.113.10",
            "::FFFF:203.0.113.10",
            "0:0:0:0:0:ffff:203.0.113.10",
            "::ffff:cb00:710a",
            "[::ffff:203.0.113.10]:8080",
        )
        ipv4Variants.forEach { variant ->
            assertEquals("203.0.113.10", ClientAddressNormalizer.parseIpLiteralOrNull(variant), "Failed for $variant")
        }

        // RFC 5952 edge cases: loopback, unspecified, single-zero preservation, leftmost tie-break
        assertEquals("::1", ClientAddressNormalizer.parseIpLiteralOrNull("0:0:0:0:0:0:0:1"))
        assertEquals("::", ClientAddressNormalizer.parseIpLiteralOrNull("0:0:0:0:0:0:0:0"))
        assertEquals("2001:db8:0:1:1:1:1:1", ClientAddressNormalizer.parseIpLiteralOrNull("2001:db8:0:1:1:1:1:1"))
        assertEquals("2001:db8::1:0:0:1", ClientAddressNormalizer.parseIpLiteralOrNull("2001:db8:0:0:1:0:0:1"))
        assertEquals("2001:0:0:1::1", ClientAddressNormalizer.parseIpLiteralOrNull("2001:0:0:1:0:0:0:1"))
    }

    @Test
    fun `rejects malformed, octal-ambiguous, and hostname inputs without DNS`() {
        val invalid = listOf(
            "",
            "   ",
            "example.com",
            "010.0.0.1",
            "203.0.113.256",
            "203.0.113",
            "203.0.113.10:99999",
            "203.0.113.10:080",
            ":::",
            "2001:db8::1::2",
            "1:2:3:4:5:6:7:8:9",
            "2001:db8:g::1",
            "[203.0.113.10]:80",
            "203.0.113.10; DROP TABLE abuse_rate_limit_bucket;",
        )
        invalid.forEach { candidate ->
            assertNull(ClientAddressNormalizer.parseIpLiteralOrNull(candidate), "Expected null for $candidate")
        }
    }

    @Test
    fun `trusted proxy resolution picks rightmost untrusted hop across multiple headers and resists XFF spoofing`() {
        val trusted = setOf("10.0.0.1", "10.0.0.2")

        // Untrusted peer cannot spoof X-Forwarded-For.
        assertEquals(
            "198.51.100.7",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "198.51.100.7",
                forwardedHeaders = Collections.enumeration(listOf("192.0.2.99")),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Trusted proxy with attacker-prepended spoofed hop + real client + inner trusted hop.
        assertEquals(
            "198.51.100.7",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "10.0.0.1",
                forwardedHeaders = Collections.enumeration(listOf("192.0.2.99, 198.51.100.7, 10.0.0.2")),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Multiple X-Forwarded-For header lines (attacker header #1, proxy-appended header #2).
        assertEquals(
            "203.0.113.50",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "10.0.0.1",
                forwardedHeaders = Collections.enumeration(listOf("192.0.2.1", "203.0.113.50")),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Massive attacker prefix (> 32 forged hops) cannot push proxy-appended rightmost IP out of window.
        val forgedPrefix = (1..80).joinToString(", ") { "192.0.2.${(it % 250) + 1}" }
        assertEquals(
            "203.0.113.77",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "10.0.0.1",
                forwardedHeaders = Collections.enumeration(listOf("$forgedPrefix, 203.0.113.77")),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Malformed XFF falls back safely to the trusted peer address.
        assertEquals(
            "10.0.0.1",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "10.0.0.1",
                forwardedHeaders = Collections.enumeration(listOf("not-an-ip, 10.0.0.2")),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Malformed rightmost hop must stop traversal fail-closed rather than trusting a spoofed left hop.
        assertEquals(
            "10.0.0.1",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "10.0.0.1",
                forwardedHeaders = Collections.enumeration(listOf("192.0.2.99, unknown")),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Comma-flooded header stops within bounded segments and falls back safely.
        assertEquals(
            "10.0.0.1",
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "10.0.0.1",
                forwardedHeaders = Collections.enumeration(listOf("192.0.2.99" + ",".repeat(500))),
                normalizedTrustedProxies = trusted,
            ),
        )

        // Missing remoteAddr fails closed to a conservative shared bucket instead of bypassing limits.
        assertEquals(
            ClientAddressNormalizer.UNKNOWN_CLIENT_IDENTITY,
            ClientAddressNormalizer.resolveClientIdentity(
                remoteAddr = "   ",
                forwardedHeaders = null,
                normalizedTrustedProxies = trusted,
            ),
        )
    }

    @Test
    fun `offline pack reads consume isolated IP and deployment buckets before handler`() {
        val scopes = mutableListOf<AbuseLimitScope>()
        val limiter = object : IpRateLimiter {
            override fun tryConsume(scope: AbuseLimitScope, identityHash: String, limits: AbuseLimitProperties.IpBucketLimits): Long? {
                scopes += scope
                return if (scope == AbuseLimitScope.OFFLINE_MAP_GLOBAL) 12L else null
            }
        }
        val path = "/api/v1/offline-maps/countries/20261231/POL.pack"
        val request = MockHttpServletRequest("GET", path).apply { servletPath = path; remoteAddr = "203.0.113.10" }
        val response = MockHttpServletResponse()
        val chain = MockFilterChain()
        AbuseLimitFilter(AbuseLimitProperties(), limiter, problems, objectMapper).doFilter(request, response, chain)
        assertEquals(listOf(AbuseLimitScope.OFFLINE_MAP_IP, AbuseLimitScope.OFFLINE_MAP_GLOBAL), scopes)
        assertEquals(503, response.status)
        assertEquals("12", response.getHeader(HttpHeaders.RETRY_AFTER))
        assertNull(chain.request)

        val exhaustedIp = object : IpRateLimiter {
            override fun tryConsume(scope: AbuseLimitScope, identityHash: String, limits: AbuseLimitProperties.IpBucketLimits): Long? {
                assertEquals(AbuseLimitScope.OFFLINE_MAP_IP, scope)
                return 120L
            }
        }
        val ipRequest = MockHttpServletRequest("GET", path).apply { servletPath = path; remoteAddr = "203.0.113.10" }
        val ipResponse = MockHttpServletResponse()
        val ipChain = MockFilterChain()
        AbuseLimitFilter(AbuseLimitProperties(), exhaustedIp, problems, objectMapper).doFilter(ipRequest, ipResponse, ipChain)
        assertEquals(503, ipResponse.status)
        assertEquals("60", ipResponse.getHeader(HttpHeaders.RETRY_AFTER))
        assertNull(ipChain.request)
    }

    @Test
    fun `rate limits HEAD and GET public snapshots, sign-in sessions, and Connect endpoints with single Retry-After`() {
        val recorded = mutableListOf<Pair<AbuseLimitScope, String>>()
        val rejectingLimiter = object : IpRateLimiter {
            var remaining = 1
            override fun tryConsume(
                scope: AbuseLimitScope,
                identityHash: String,
                limits: AbuseLimitProperties.IpBucketLimits,
            ): Long? {
                recorded.add(scope to identityHash)
                return if (remaining-- > 0) null else 42L
            }
        }
        val properties = AbuseLimitProperties(
            authSessions = AbuseLimitProperties.IpBucketLimits(capacity = 2, refillPerMinute = 2),
            publicSnapshots = AbuseLimitProperties.IpBucketLimits(capacity = 2, refillPerMinute = 2),
            trustedProxies = listOf("::1"),
            hashKey = "synthetic-filter-test-key-not-a-real-secret",
        )
        val filter = AbuseLimitFilter(properties, rejectingLimiter, problems, objectMapper)

        // First HEAD request on public snapshot passes and is bucketed under PUBLIC_SNAPSHOTS.
        val headAllowed = MockHttpServletRequest("HEAD", "/api/v1/public/snapshots/tvs_snap_SYNTH00000000000000000000000000000000000001").apply {
            servletPath = "/api/v1/public/snapshots/tvs_snap_SYNTH00000000000000000000000000000000000001"
            remoteAddr = "0:0:0:0:0:0:0:1"
            addHeader("X-Forwarded-For", "::ffff:203.0.113.10")
        }
        val headAllowedResp = MockHttpServletResponse()
        filter.doFilter(headAllowed, headAllowedResp, MockFilterChain())
        assertEquals(200, headAllowedResp.status)

        // Second HEAD request from equivalent IPv4 form hits the exact same hash and gets 429 with empty body.
        val headBlocked = MockHttpServletRequest("HEAD", "/api/v1/public/snapshots/tvs_snap_SYNTH00000000000000000000000000000000000001").apply {
            servletPath = "/api/v1/public/snapshots/tvs_snap_SYNTH00000000000000000000000000000000000001"
            remoteAddr = "::1"
            addHeader("X-Forwarded-For", "203.0.113.10")
        }
        val headBlockedResp = MockHttpServletResponse()
        filter.doFilter(headBlocked, headBlockedResp, MockFilterChain())
        assertEquals(429, headBlockedResp.status)
        assertEquals(listOf("42"), headBlockedResp.getHeaders(HttpHeaders.RETRY_AFTER))
        assertEquals("no-store", headBlockedResp.getHeader(HttpHeaders.CACHE_CONTROL))
        assertEquals("", headBlockedResp.contentAsString)

        // POST /api/v1/auth/sessions/google gets localized 429 JSON with a single Retry-After header and distinct scope hash.
        val authBlocked = MockHttpServletRequest("POST", "/api/v1/auth/sessions/google").apply {
            servletPath = "/api/v1/auth/sessions/google"
            remoteAddr = "::1"
            addHeader("X-Forwarded-For", "203.0.113.10")
            addHeader(HttpHeaders.ACCEPT_LANGUAGE, "pl")
        }
        val authBlockedResp = MockHttpServletResponse()
        filter.doFilter(authBlocked, authBlockedResp, MockFilterChain())
        assertEquals(429, authBlockedResp.status)
        assertEquals(listOf("42"), authBlockedResp.getHeaders(HttpHeaders.RETRY_AFTER))
        assertEquals("no-store", authBlockedResp.getHeader(HttpHeaders.CACHE_CONTROL))
        val authProblem = objectMapper.readTree(authBlockedResp.contentAsString)
        assertEquals(ApiErrorMessages.message(ApiErrorCode.TOO_MANY_REQUESTS, "pl"), authProblem.path("detail").asString())
        assertTrue(authBlockedResp.contentAsString.contains("too_many_requests"))

        // Unmatched route bypasses filter completely.
        val flightsReq = MockHttpServletRequest("GET", "/api/v1/flights").apply {
            servletPath = "/api/v1/flights"
            remoteAddr = "203.0.113.10"
        }
        val flightsResp = MockHttpServletResponse()
        filter.doFilter(flightsReq, flightsResp, MockFilterChain())
        assertEquals(200, flightsResp.status)

        assertEquals(3, recorded.size)
        assertEquals(AbuseLimitScope.PUBLIC_SNAPSHOTS, recorded[0].first)
        assertEquals(AbuseLimitScope.PUBLIC_SNAPSHOTS, recorded[1].first)
        assertEquals(recorded[0].second, recorded[1].second, "IPv4-mapped IPv6 and IPv4 must share the same bucket hash")
        assertEquals(AbuseLimitScope.AUTH_SESSIONS, recorded[2].first)
        assertNotEquals(recorded[0].second, recorded[2].second, "Auth and public snapshot scopes must derive unlinkable hashes")
        assertFalse(recorded.any { it.second.contains("203.0.113.10") })
    }
}
