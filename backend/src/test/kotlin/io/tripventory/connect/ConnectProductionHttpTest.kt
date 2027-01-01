package io.tripventory.connect

import io.tripventory.backend.config.SecurityConfiguration
import io.tripventory.connect.api.ConnectOAuthController
import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.application.IssuedConnectTokens
import io.tripventory.connect.domain.ConnectPrincipal
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.AuthenticatedSessionPrincipal
import io.tripventory.identity.application.FirstPartySessionService
import io.tripventory.shared.auth.SessionTokenRules
import jakarta.servlet.Filter
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockServletContext
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import tools.jackson.databind.ObjectMapper
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConnectProductionHttpTest {
    @Test
    fun `production servlet denies new links but carries existing token maintenance`() {
        AnnotationConfigWebApplicationContext().use { context ->
            context.servletContext = MockServletContext()
            context.environment.setActiveProfiles("prod")
            context.register(WebSlice::class.java)
            context.refresh()
            val oauth = context.getBean(ConnectOAuthService::class.java)
            val sessions = context.getBean(FirstPartySessionService::class.java)
            val currentUser = context.getBean(CurrentUserProvider::class.java)
            val mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java))
                .build()

            val session = SessionTokenRules.ACCESS_TOKEN_PREFIX + "test"
            val owner = UUID.randomUUID()
            `when`(sessions.authenticateAccessToken(session)).thenReturn(
                AuthenticatedSessionPrincipal(owner, UUID.randomUUID(), "https://issuer.example.test", "subject")
            )
            val callback = "https://assistant.example.test/callback"
            val denied = listOf(
                mockMvc.perform(get("/oauth2/authorize").param("client_id", "client").param("redirect_uri", callback)),
                mockMvc.perform(post("/oauth2/authorize")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer $session")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("client_id", "client").param("redirect_uri", callback).param("decision", "approve")),
                mockMvc.perform(post("/oauth2/register")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"redirect_uris":["$callback"]}""")),
                mockMvc.perform(post("/oauth2/token")
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("grant_type", "authorization_code").param("code", "test-code")
                    .param("redirect_uri", callback).param("code_verifier", "verifier").param("client_id", "client"))
            )
            denied.forEach {
                val response = it.andReturn().response
                assertEquals(404, response.status)
                assertNull(response.getHeader(HttpHeaders.LOCATION))
                assertTrue(response.contentAsString.contains("authorization_unavailable"))
            }
            verify(sessions).authenticateAccessToken(session)
            verifyNoInteractions(oauth, currentUser)

            val opaque = "tvc_at_synthetic"
            val principal = ConnectPrincipal(owner, UUID.randomUUID(), "test", "chatgpt",
                "https://api.tripventory.app/mcp", setOf("profile:read"))
            `when`(oauth.authenticateAccessToken(opaque)).thenReturn(principal)
            `when`(oauth.userInfo(principal)).thenReturn(mapOf("sub" to "test"))
            val info = mockMvc.perform(get("/oauth2/userinfo").servletPath("/oauth2/userinfo")
                .header(HttpHeaders.AUTHORIZATION, "Bearer $opaque")).andReturn().response
            assertEquals(200, info.status)
            verify(oauth).userInfo(principal)

            val existing = "existing-refresh-token"
            `when`(oauth.refreshTokens(existing, null, null, null)).thenReturn(
                IssuedConnectTokens("next-access", "next-refresh", 900L, "profile:read", connectionId = UUID.randomUUID())
            )
            val refresh = mockMvc.perform(post("/oauth2/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "refresh_token").param("refresh_token", existing)).andReturn().response
            assertEquals(200, refresh.status)
            assertTrue(refresh.contentAsString.contains("next-refresh"))
            val revoke = mockMvc.perform(post("/oauth2/revoke")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).param("token", existing)).andReturn().response
            assertEquals(200, revoke.status)
            verify(oauth).refreshTokens(existing, null, null, null)
            verify(oauth).revokeToken(existing)
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import(SecurityConfiguration::class, ConnectOAuthController::class)
    class WebSlice {
        @Bean fun objectMapper(): ObjectMapper = jacksonObjectMapper()
        @Bean fun connectProperties() = ConnectProperties(enabled = true)
        @Bean fun sessions(): FirstPartySessionService = mock(FirstPartySessionService::class.java)
        @Bean fun oauth(): ConnectOAuthService = mock(ConnectOAuthService::class.java)
        @Bean fun currentUser(): CurrentUserProvider = mock(CurrentUserProvider::class.java)
        @Bean fun jwtDecoder(): JwtDecoder = JwtDecoder { error("JWT/network access is not part of this test") }
    }
}
