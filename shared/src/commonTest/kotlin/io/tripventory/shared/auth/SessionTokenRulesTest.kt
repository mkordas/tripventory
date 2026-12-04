package io.tripventory.shared.auth

import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.FunSpec
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionTokenRulesTest {
    @Test
    fun `first-party access and refresh token prefixes are strictly separated from JWTs`() {
        val access = "tvs_at_0123456789abcdefghijklmnopqrstuvwxyzABCDEF"
        val refresh = "tvs_rt_0123456789abcdefghijklmnopqrstuvwxyzABCDEF"
        val googleJwt = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxMjM0NSJ9.signature"

        assertTrue(SessionTokenRules.isFirstPartyAccessToken(access))
        assertFalse(SessionTokenRules.isFirstPartyRefreshToken(access))

        assertTrue(SessionTokenRules.isFirstPartyRefreshToken(refresh))
        assertFalse(SessionTokenRules.isFirstPartyAccessToken(refresh))

        assertFalse(SessionTokenRules.isFirstPartyAccessToken(googleJwt))
        assertFalse(SessionTokenRules.isFirstPartyRefreshToken(googleJwt))
        assertFalse(SessionTokenRules.isFirstPartyAccessToken("tvs_at_short"))
        assertFalse(SessionTokenRules.isFirstPartyRefreshToken("tvs_rt_bad.char!"))
    }

    @Test
    fun `access token refresh window triggers before expiry and fails safe when expiry is missing`() {
        val expiry = 1_800_000_000_000L
        assertFalse(SessionTokenRules.shouldRefreshAccessToken(expiry - 60_001L, expiry))
        assertTrue(SessionTokenRules.shouldRefreshAccessToken(expiry - 60_000L, expiry))
        assertTrue(SessionTokenRules.shouldRefreshAccessToken(expiry + 10_000L, expiry))
        assertTrue(SessionTokenRules.shouldRefreshAccessToken(expiry, null))
        assertTrue(SessionTokenRules.shouldRefreshAccessToken(expiry, 0L))
    }

    @Test
    fun `iso utc instant parser handles epoch, leap day, fractional seconds and rejects invalid dates`() {
        assertEquals(0L, SessionTokenRules.parseIsoUtcEpochMillis("1970-01-01T00:00:00Z"))
        assertEquals(1_796_391_045_123L, SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T13:30:45.123456Z"))
        assertEquals(1_709_164_800_000L, SessionTokenRules.parseIsoUtcEpochMillis("2024-02-29T00:00:00Z"))
        assertNull(SessionTokenRules.parseIsoUtcEpochMillis("2025-02-29T00:00:00Z"))
        assertNull(SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T13:30:45+02:00"))
        assertNull(SessionTokenRules.parseIsoUtcEpochMillis("not-a-timestamp"))
    }
}

@OptIn(ExperimentalKotest::class)
class SessionTokenRulesPropertyTest : FunSpec({
    test("refresh window monotonicity holds across bounded timestamps") {
        checkAll(
            PropTestConfig(iterations = 500, seed = 2026120401L),
            Arb.long(1_700_000_000_000L..1_900_000_000_000L),
            Arb.long(0L..300_000L),
            Arb.long(0L..300_000L)
        ) { now, remaining, skew ->
            val expiresAt = now + remaining
            assertEquals(
                remaining <= skew,
                SessionTokenRules.shouldRefreshAccessToken(now, expiresAt, skew)
            )
        }
    }
})
