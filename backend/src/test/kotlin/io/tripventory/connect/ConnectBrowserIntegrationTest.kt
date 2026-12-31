package io.tripventory.connect

import io.tripventory.backend.TripventoryApplication
import io.tripventory.connect.application.ConnectConsentService
import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.application.DcrRequest
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectScope
import io.tripventory.connect.domain.ConnectTokenCrypto
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.application.PlaceSnapshotService
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.URLDecoder
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    properties = [
        "tripventory.connect.enabled=true",
        "tripventory.connect.chatgpt-redirect-uri=https://chatgpt.com/connector_platform_oauth_redirect"
    ]
)
@ActiveProfiles("local")
class ConnectBrowserIntegrationTest {
    @Autowired private lateinit var consent: ConnectConsentService
    @Autowired private lateinit var oauth: ConnectOAuthService
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var places: PlaceSnapshotService
    @Autowired private lateinit var footprint: UserFootprintService

    @Test
    fun `only the claiming account and session can grant access and save one visit`() {
        val user = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", user)
        val actor = AuthenticatedSessionPrincipal(user, UUID.randomUUID(), "https://example.test", "synthetic")
        val other = actor.copy(sessionId = UUID.randomUUID())
        val callback = "https://chatgpt.com/connector_platform_oauth_redirect"
        val client = oauth.registerClient(DcrRequest("ChatGPT", listOf(callback)))
        val verifier = "x".repeat(48)
        val resource = "https://api.tripventory.app/mcp"
        val scopes = "discovery:read travel:read visits:request"
        fun begin() = consent.start(
            client.clientId, callback, "code", scopes, "state&demo", ConnectTokenCrypto.pkceS256Challenge(verifier),
            "S256", resource, null
        ).also { assertTrue(it.startsWith("https://tripventory.app/app/#connect=")) }.substringAfter("#connect=")
        assertThrows<ConnectOAuthException> { consent.checkRegistration(listOf(callback + "/extra")) }
        assertThrows<ConnectOAuthException> { ConnectScope.parseBrowserRequest("travel:read trips:write") }
        val denied = begin()
        assertThrows<ConnectOAuthException> { consent.review(actor, denied, "approve") }
        consent.review(actor, denied, "claim")
        val denial = consent.review(actor, denied, "deny").getValue("redirect")
        assertTrue("error=access_denied" in denial)
        assertFalse("code=" in denial)
        val expired = begin()
        jdbc.update("UPDATE connect_consent_request SET expires_at = now() WHERE digest = ?", ConnectTokenCrypto.sha256Hex(expired))
        assertThrows<ConnectOAuthException> { consent.review(actor, expired, "claim") }

        val handle = begin()
        assertTrue("visits:request" in consent.review(actor, handle, "claim").getValue("detail"))
        assertThrows<ConnectOAuthException> { consent.review(other, handle, "claim") }
        assertThrows<ConnectOAuthException> { consent.review(other, handle, "approve") }
        val redirect = consent.review(actor, handle, "approve").getValue("redirect")
        assertThrows<ConnectOAuthException> { consent.review(actor, handle, "approve") }
        val args = URI.create(redirect).rawQuery.split("&").associate {
            it.substringBefore("=") to URLDecoder.decode(it.substringAfter("="), Charsets.UTF_8)
        }
        assertEquals("state&demo", args["state"])
        assertEquals("https://api.tripventory.app", args["iss"])
        val tokens = oauth.exchangeAuthorizationCode(
            args.getValue("code"), client.clientId, null, callback, verifier, resource
        )
        val principal = checkNotNull(oauth.authenticateAccessToken(tokens.accessToken))
        val id = places.snapshot().places.first { it.entityType == "ATTRACTION" && it.parentCountryIds.size == 1 }.geoEntityId
        fun proposal() = consent.propose(principal, id, LocalDate.of(2025, 2, 1)).also { assertTrue(it.startsWith("https://tripventory.app/app/#connect=")) }.substringAfter("#connect=")
        val visit = proposal()
        assertThrows<ConnectOAuthException> { consent.review(actor.copy(userId = UUID.randomUUID()), visit, "claim") }
        assertTrue("2025-02-01" in consent.review(actor, visit, "claim").getValue("detail"))
        assertFalse(id in footprint.visitedEntityIds(user))
        consent.review(actor, visit, "approve")
        assertTrue(id in footprint.visitedEntityIds(user))
        assertThrows<ConnectOAuthException> { consent.review(actor, visit, "approve") }
        val revoked = proposal()
        oauth.revokeConnection(user, principal.connectionId)
        assertThrows<ConnectOAuthException> { consent.review(actor, revoked, "claim") }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_connect_browser") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
