package io.tripventory.connect

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.backend.TripventoryApplication
import io.tripventory.connect.application.ConnectConfirmationService
import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.readValue
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.connect.enabled=true"]
)
@ActiveProfiles("local")
class ConnectEndToEndIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var oauthService: ConnectOAuthService
    @Autowired private lateinit var confirmations: ConnectConfirmationService
    @Autowired private lateinit var archiveService: PersonalArchiveService
    @Autowired private lateinit var objectMapper: ObjectMapper

    private val http: HttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
    private val userA = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val userB = UUID.fromString("22222222-2222-4222-8222-222222222222")

    @BeforeEach
    fun setup() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userA)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userB)
        jdbc.update("DELETE FROM connect_oauth_connection WHERE user_id IN (?, ?)", userA, userB)
        jdbc.update("DELETE FROM connect_mutation_confirmation WHERE user_id IN (?, ?)", userA, userB)
        jdbc.update("DELETE FROM connect_idempotency_key WHERE user_id IN (?, ?)", userA, userB)
    }

    @Test
    fun `discovery endpoints and unauthenticated MCP challenges follow RFC 9728 and RFC 8414`() {
        val prm = httpGet("/.well-known/oauth-protected-resource")
        assertEquals(200, prm.statusCode())
        val prmBody: Map<String, Any?> = objectMapper.readValue(prm.body())
        assertEquals("https://api.tripventory.app/mcp", prmBody["resource"])

        val asMeta = httpGet("/.well-known/oauth-authorization-server")
        assertEquals(200, asMeta.statusCode())
        val asBody: Map<String, Any?> = objectMapper.readValue(asMeta.body())
        assertEquals(true, asBody["authorization_response_iss_parameter_supported"])
        assertEquals(false, asBody["client_id_metadata_document_supported"])
        assertEquals(listOf("S256"), asBody["code_challenge_methods_supported"])

        val unauthMcp = httpPostJson("/mcp", """{"jsonrpc":"2.0","id":1,"method":"ping"}""", null)
        assertEquals(401, unauthMcp.statusCode())
        val wwwAuth = unauthMcp.headers().firstValue("WWW-Authenticate").orElse("")
        assertTrue(wwwAuth.contains("resource_metadata="), "Expected resource_metadata in WWW-Authenticate, got: $wwwAuth")

        val getMcp = httpGet("/mcp")
        assertEquals(405, getMcp.statusCode())
    }

    @Test
    fun `authorization redirects only to the client registered callback`() {
        val registered = "https://assistant.example.test/callback"
        val client = oauthService.registerClient(io.tripventory.connect.application.DcrRequest("Example assistant", listOf(registered)))
        val request = arrayOf("client_id" to client.clientId, "redirect_uri" to "https://assistant.example.test/other")
        val invalidGet = httpGet("/oauth2/authorize?" + form(*request, "response_type" to "unsupported"))
        val invalidDeny = httpPostForm("/oauth2/authorize", form(*request, "decision" to "deny"))
        val invalidApprove = httpPostForm("/oauth2/authorize", form(*request, "decision" to "approve"))
        for (result in listOf(invalidGet, invalidDeny, invalidApprove)) {
            assertEquals(400, result.statusCode())
            assertTrue(result.headers().firstValue("Location").isEmpty)
        }
        val valid = httpPostForm("/oauth2/authorize", form(
            "client_id" to client.clientId, "redirect_uri" to registered, "decision" to "deny"
        ))
        assertEquals(302, valid.statusCode())
        assertTrue(valid.headers().firstValue("Location").orElseThrow().startsWith("$registered?"))
    }

    @Test
    fun `local authorization preview rejects malformed PKCE and mismatched audience before consent`() {
        val redirect = "https://assistant.example.test/callback"
        val client = oauthService.registerClient(
            io.tripventory.connect.application.DcrRequest("Example assistant", listOf(redirect))
        )
        val fixed = arrayOf(
            "client_id" to client.clientId, "redirect_uri" to redirect, "code_challenge_method" to "S256"
        )
        val challenge = ConnectTokenCrypto.pkceS256Challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk_123456")
        val invalid = listOf(
            form(*fixed, "code_challenge" to "!" + challenge.drop(1)),
            form(*fixed, "code_challenge" to challenge, "resource" to "https://example.test/mcp")
        )
        invalid.forEach { query ->
            val response = httpGet("/oauth2/authorize?$query")
            assertEquals(400, response.statusCode())
            assertTrue(response.headers().firstValue("Location").isEmpty)
        }
        assertEquals(200, httpGet("/oauth2/authorize?" + form(*fixed, "code_challenge" to challenge)).statusCode())
    }

    @Test
    fun `full OAuth 2_1 flow, refresh replay revocation, token isolation, MCP workflows, and management revoke`() {
        // 1. Dynamic Client Registration (RFC 7591)
        val redirectUri = "https://claude.ai/api/mcp/auth_callback"
        val dcrResp = httpPostJson(
            "/oauth2/register",
            """{"client_name":"Claude Test","redirect_uris":["$redirectUri"],"token_endpoint_auth_method":"none"}""",
            null
        )
        assertEquals(201, dcrResp.statusCode())
        val dcr: Map<String, Any?> = objectMapper.readValue(dcrResp.body())
        val clientId = dcr["client_id"] as String

        // 2. Authorize with PKCE S256 & verify RFC 9207 `iss` parameter
        val verifier = "a".repeat(48)
        val challenge = ConnectTokenCrypto.pkceS256Challenge(verifier)
        val authForm = form(
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "decision" to "approve",
            "scope" to "profile:read travel:read flights:read discovery:read trips:read",
            "state" to "xyz123",
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "resource" to "https://api.tripventory.app/mcp"
        )
        val authResp = httpPostForm("/oauth2/authorize", authForm)
        assertEquals(302, authResp.statusCode())
        val location = URI.create(authResp.headers().firstValue("Location").orElseThrow())
        val params = location.query.split("&").associate {
            val (k, v) = it.split("=", limit = 2)
            k to java.net.URLDecoder.decode(v, StandardCharsets.UTF_8)
        }
        assertEquals("https://api.tripventory.app", params["iss"])
        assertEquals("xyz123", params["state"])
        val code = params["code"]!!

        // 3. Exchange authorization code for access + refresh tokens
        val tokenResp = httpPostForm(
            "/oauth2/token",
            form(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to redirectUri,
                "code_verifier" to verifier,
                "client_id" to clientId,
                "resource" to "https://api.tripventory.app/mcp"
            )
        )
        assertEquals(200, tokenResp.statusCode())
        val tokens: Map<String, Any?> = objectMapper.readValue(tokenResp.body())
        val accessToken = tokens["access_token"] as String
        val refreshToken1 = tokens["refresh_token"] as String
        assertTrue(accessToken.startsWith("tvc_at_"))

        // 4. Token isolation: Connect token MUST be rejected on first-party /api/**
        val apiAttempt = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/countries"))
                .header("Authorization", "Bearer $accessToken")
                .GET()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(401, apiAttempt.statusCode())

        // 5. MCP initialize + tools/list + multi-tool travel workflow
        val initResp = mcpCall(accessToken, "initialize", mapOf("capabilities" to mapOf("extensions" to mapOf("io.modelcontextprotocol/ui" to emptyMap<String, Any>()))))
        assertEquals(200, initResp.statusCode())
        assertTrue(initResp.body().contains("io.modelcontextprotocol/ui"))

        val profileResp = mcpCall(accessToken, "tools/call", mapOf("name" to "get_profile", "arguments" to emptyMap<String, Any>()))
        assertEquals(200, profileResp.statusCode())
        assertTrue(profileResp.body().contains("prf_$userA"))

        val overviewResp = mcpCall(accessToken, "tools/call", mapOf("name" to "get_travel_overview", "arguments" to mapOf("compareYears" to listOf(2024, 2025, 2026))))
        assertEquals(200, overviewResp.statusCode())
        assertTrue(overviewResp.body().contains("AUTHORITATIVE_TRIPVENTORY"))

        val countriesResp = mcpCall(accessToken, "tools/call", mapOf("name" to "list_countries", "arguments" to mapOf("status" to "UNVISITED", "limit" to 5)))
        assertEquals(200, countriesResp.statusCode())
        assertTrue(countriesResp.body().contains("UNVISITED"))

        // 6. Write tools are not listed or callable in the read-only preview.
        val inventory = mcpCall(accessToken, "tools/list", emptyMap())
        assertTrue(inventory.body().contains("get_profile"))
        assertTrue(!inventory.body().contains("preview_flight_import"))
        val denied = mcpCall(accessToken, "tools/call", mapOf("name" to "confirm_flight_import"))
        assertTrue(denied.body().contains("-32003"))

        val issuingConnection = requireNotNull(oauthService.authenticateAccessToken(accessToken)).connectionId
        val issuedPreview = confirmations.issue(userA, issuingConnection, "FLIGHT_IMPORT", emptyMap<String, Any>(), emptyMap<String, Any>())
        assertTrue(confirmations.consumeAndVerify(issuedPreview.confirmationToken, userB, issuingConnection, "FLIGHT_IMPORT")
            is io.tripventory.connect.application.ConfirmationVerification.Rejected)
        assertTrue(confirmations.consumeAndVerify(issuedPreview.confirmationToken, userA, UUID.randomUUID(), "FLIGHT_IMPORT")
            is io.tripventory.connect.application.ConfirmationVerification.Rejected)
        assertTrue(confirmations.consumeAndVerify(issuedPreview.confirmationToken, userA, issuingConnection, "FLIGHT_IMPORT")
            is io.tripventory.connect.application.ConfirmationVerification.Valid)

        // 7. Refresh token rotation & replay family revocation
        val refreshResp = httpPostForm(
            "/oauth2/token",
            form("grant_type" to "refresh_token", "refresh_token" to refreshToken1, "client_id" to clientId)
        )
        assertEquals(200, refreshResp.statusCode())
        val rotated: Map<String, Any?> = objectMapper.readValue(refreshResp.body())
        val refreshToken2 = rotated["refresh_token"] as String
        assertTrue(refreshToken2 != refreshToken1)

        // Replaying old refreshToken1 MUST fail and revoke the family (invalidating refreshToken2 too)
        assertThrows<ConnectOAuthException> {
            oauthService.refreshTokens(refreshToken1, clientId, null, null)
        }
        assertThrows<ConnectOAuthException> {
            oauthService.refreshTokens(refreshToken2, clientId, null, null)
        }

        // 8. Management API lists and revokes connection
        val listConn = httpGet("/api/v1/connect/assistants")
        assertEquals(200, listConn.statusCode())
        val overviewDto: Map<String, Any?> = objectMapper.readValue(listConn.body())
        @Suppress("UNCHECKED_CAST")
        val conns = overviewDto["connections"] as List<Map<String, Any?>>
        assertEquals(1, conns.size)
        val connId = conns.first()["id"] as String

        val delResp = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/connect/assistants/$connId"))
                .DELETE()
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, delResp.statusCode())
        assertNull(oauthService.authenticateAccessToken(accessToken))
    }

    @Test
    fun `GDPR account erasure cascades and removes all Connect connections and tokens`() {
        val tempUser = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", tempUser)
        val client = oauthService.registerClient(
            io.tripventory.connect.application.DcrRequest("Temp AI", listOf("https://chatgpt.com/connector_platform_oauth_redirect"))
        )
        val verifier = "b".repeat(48)
        val code = oauthService.issueAuthorizationCode(
            tempUser, client.clientId, "https://chatgpt.com/connector_platform_oauth_redirect",
            "profile:read", ConnectTokenCrypto.pkceS256Challenge(verifier), "S256",
            "https://api.tripventory.app/mcp", null
        )
        val issued = oauthService.exchangeAuthorizationCode(
            code, client.clientId, null, "https://chatgpt.com/connector_platform_oauth_redirect",
            verifier, "https://api.tripventory.app/mcp"
        )
        assertNotNull(oauthService.authenticateAccessToken(issued.accessToken))

        archiveService.eraseAccount(tempUser)
        assertNull(oauthService.authenticateAccessToken(issued.accessToken))
        val remaining = jdbc.queryForObject("SELECT COUNT(*) FROM connect_oauth_connection WHERE user_id = ?", Int::class.java, tempUser)
        assertEquals(0, remaining)
    }

    private fun mcpCall(token: String, method: String, params: Map<String, Any?>): HttpResponse<String> =
        httpPostJson(
            "/mcp",
            objectMapper.writeValueAsString(mapOf("jsonrpc" to "2.0", "id" to 1, "method" to method, "params" to params)),
            token
        )

    private fun httpGet(path: String): HttpResponse<String> =
        http.send(HttpRequest.newBuilder(URI.create("http://localhost:$port$path")).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun httpPostJson(path: String, json: String, bearer: String?): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json))
        if (bearer != null) builder.header("Authorization", "Bearer $bearer")
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun httpPostForm(path: String, body: String): HttpResponse<String> =
        http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )

    private fun form(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, StandardCharsets.UTF_8)}=${URLEncoder.encode(v, StandardCharsets.UTF_8)}"
        }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_connect_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
