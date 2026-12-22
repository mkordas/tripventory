package io.tripventory.connect

import io.tripventory.backend.observability.PiiRedactor
import io.tripventory.connect.application.CimdClientMetadataResolver
import io.tripventory.connect.application.tools.matchesAircraftQuery
import io.tripventory.connect.application.tools.parseBookingTextDeterministically
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.ConnectTokenCrypto
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.InetAddress
import java.time.Clock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectOAuthSecurityTest {

    private val objectMapper = jacksonObjectMapper()

    @Test
    fun `PKCE S256 accepts matching verifier and rejects mismatch or short verifier`() {
        val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk_123456"
        val challenge = ConnectTokenCrypto.pkceS256Challenge(verifier)
        assertTrue(ConnectTokenCrypto.verifyPkceS256(verifier, challenge))
        assertFalse(ConnectTokenCrypto.verifyPkceS256(verifier + "x", challenge))
        assertFalse(ConnectTokenCrypto.verifyPkceS256("too-short", challenge))
    }

    @Test
    fun `Connect scopes default to least-privilege read-only permissions`() {
        val defaults = ConnectScope.parseOrDefault(null)
        assertTrue(defaults.contains(ConnectScope.PROFILE_READ.value))
        assertTrue(defaults.contains(ConnectScope.TRAVEL_READ.value))
        assertTrue(defaults.contains(ConnectScope.FLIGHTS_READ.value))
        assertTrue(defaults.contains(ConnectScope.DISCOVERY_READ.value))
        assertTrue(defaults.contains(ConnectScope.TRIPS_READ.value))
        assertFalse(defaults.contains(ConnectScope.TRIPS_WRITE.value))
        assertFalse(defaults.contains(ConnectScope.FLIGHTS_WRITE.value))

        val filtered = ConnectScope.parseOrDefault("travel:read bogus:admin flights:write")
        assertEquals(listOf("travel:read", "flights:write"), filtered)
    }

    @Test
    fun `staged OAuth scopes and CIMD transport fail closed`() {
        assertFalse("flights:write" in ConnectScope.allSupportedValues())
        assertEquals(listOf("flights:read"), ConnectScope.parseReadOnlyRequest("flights:read"))
        assertFailsWith<ConnectOAuthException> { ConnectScope.parseReadOnlyRequest("flights:write") }
        val resolver = CimdClientMetadataResolver(
            objectMapper = objectMapper,
            clock = Clock.systemUTC(),
            addressResolver = { error("Disabled remote metadata must not resolve DNS") }
        )
        assertFailsWith<ConnectOAuthException> { resolver.resolve("https://assistant.example.test/client.json") }
    }

    @Test
    fun `CIMD resolver blocks HTTP, localhost, private IPs, and cloud metadata IPs`() {
        val resolver = CimdClientMetadataResolver(
            objectMapper = objectMapper,
            clock = Clock.systemUTC(),
            addressResolver = { host ->
                when (host) {
                    "meta.test" -> arrayOf(InetAddress.getByName("169.254.169.254"))
                    "priv.test" -> arrayOf(InetAddress.getByName("10.0.0.5"))
                    "lan.test" -> arrayOf(InetAddress.getByName("192.168.1.10"))
                    else -> arrayOf(InetAddress.getByName("127.0.0.1"))
                }
            },
            fetcher = { "{}" }
        )

        assertFailsWith<ConnectOAuthException> { resolver.validateSafeHttpsUri("http://example.com/client.json") }
        assertFailsWith<ConnectOAuthException> { resolver.validateSafeHttpsUri("https://localhost/client.json") }
        assertFailsWith<ConnectOAuthException> { resolver.validateSafeHttpsUri("https://meta.test/client.json") }
        assertFailsWith<ConnectOAuthException> { resolver.validateSafeHttpsUri("https://priv.test/client.json") }
        assertFailsWith<ConnectOAuthException> { resolver.validateSafeHttpsUri("https://lan.test/client.json") }
        assertFailsWith<ConnectOAuthException> { resolver.validateSafeHttpsUri("https://user:pass@chatgpt.com/oauth/client.json") }
    }

    @Test
    fun `CIMD resolver validates matching client_id and infers ChatGPT provider hint`() {
        val clientId = "https://chatgpt.com/oauth/client.json"
        val resolver = CimdClientMetadataResolver(
            objectMapper = objectMapper,
            clock = Clock.systemUTC(),
            addressResolver = { arrayOf(InetAddress.getByName("104.18.12.34")) },
            fetcher = {
                """
                {
                  "client_id": "$clientId",
                  "client_name": "ChatGPT",
                  "redirect_uris": ["https://chatgpt.com/connector_platform_oauth_redirect"],
                  "token_endpoint_auth_methods_supported": ["none", "private_key_jwt"]
                }
                """.trimIndent()
            }
        )
        val client = resolver.resolve(clientId)
        assertEquals(clientId, client.clientId)
        assertEquals("chatgpt", client.providerHint)
        assertEquals("CIMD", client.registrationType)
        assertEquals("none", client.tokenEndpointAuthMethod)
    }

    @Test
    fun `PiiRedactor masks all Tripventory Connect token types`() {
        val access = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.ACCESS_TOKEN_PREFIX)
        val refresh = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.REFRESH_TOKEN_PREFIX)
        val code = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.AUTH_CODE_PREFIX)
        val confirm = ConnectTokenCrypto.generateToken(ConnectTokenCrypto.CONFIRMATION_PREFIX)

        val line = "auth=$access refresh=$refresh code=$code cfm=$confirm"
        val redacted = PiiRedactor.redact(line)
        assertFalse(redacted.contains(access))
        assertFalse(redacted.contains(refresh))
        assertFalse(redacted.contains(code))
        assertFalse(redacted.contains(confirm))
    }

    @Test
    fun `aircraft family matching handles Boeing 747 and Airbus A380 variants`() {
        assertTrue(matchesAircraftQuery("B744", "Boeing 747"))
        assertTrue(matchesAircraftQuery("B748", "747"))
        assertTrue(matchesAircraftQuery("747-400", "B744"))
        assertFalse(matchesAircraftQuery("A320", "Boeing 747"))
        assertTrue(matchesAircraftQuery("A388", "A380"))
    }

    @Test
    fun `deterministic booking parser extracts flight segments safely`() {
        val text = "Flight LH1363 WAW-FRA 2026-07-10 08:15 10:05\nReturn LO380 FRA->WAW 2026-07-14"
        val parsed = parseBookingTextDeterministically(text)
        assertEquals(2, parsed.size)
        assertEquals("LH1363", parsed[0].flightNumber)
        assertEquals("WAW", parsed[0].originIata)
        assertEquals("FRA", parsed[0].destinationIata)
        assertEquals("2026-07-10", parsed[0].departureDate)
        assertEquals("08:15", parsed[0].departureTime)
        assertEquals("10:05", parsed[0].arrivalTime)
        assertEquals("LO380", parsed[1].flightNumber)
        assertEquals("FRA", parsed[1].originIata)
        assertEquals("WAW", parsed[1].destinationIata)
        assertEquals("PLANNED", parsed[1].status)
    }
}
