package io.tripventory.connect

import io.tripventory.connect.api.ConnectOAuthController
import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.connect.domain.ConnectProperties
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectAuditRepository
import io.tripventory.connect.infrastructure.jdbc.JdbcConnectOAuthRepository
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.identity.application.UserProfileService
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConnectAuthorizationHarnessTest {
    @Test
    fun `deployed profiles cannot render or bypass future first party consent`() {
        for (profiles in listOf(
            arrayOf("prod"), arrayOf("staging"), arrayOf("preview"),
            arrayOf("local", "prod"), arrayOf("local", "preview"), emptyArray<String>()
        )) {
            val environment = MockEnvironment().withProperty("tripventory.connect.enabled", "true")
            environment.setActiveProfiles(*profiles)
            environment.setDefaultProfiles("local")
            val oauth = mock(ConnectOAuthService::class.java)
            val currentUser = mock(CurrentUserProvider::class.java)
            val controller = ConnectOAuthController(oauth, environment, currentUser)
            val callback = "https://assistant.example.test/callback"
            val denied = listOf(
                assertFailsWith<ConnectOAuthException> { controller.registerClient(emptyMap()) },
                assertFailsWith<ConnectOAuthException> {
                    controller.authorizePage("client", callback, "code", null, null, null, null, null, null)
                },
                assertFailsWith<ConnectOAuthException> {
                    controller.approveAuthorize("client", callback, "approve", null, null, null, null, null, null)
                },
                assertFailsWith<ConnectOAuthException> {
                    controller.token(
                        "authorization_code", "unused", callback, "unused", null, "client", null, null,
                        MockHttpServletRequest()
                    )
                }
            )
            denied.forEach { assertEquals(404, it.status) }
            verifyNoInteractions(oauth, currentUser)
        }
    }

    @Test
    fun `deployed discovery advertises token maintenance but not new linking`() {
        val oauth = ConnectOAuthService(
            ConnectProperties(),
            mock(JdbcConnectOAuthRepository::class.java),
            mock(JdbcConnectAuditRepository::class.java),
            mock(UserProfileService::class.java)
        )
        val environment = MockEnvironment()
        val controller = ConnectOAuthController(oauth, environment, mock(CurrentUserProvider::class.java))
        environment.setActiveProfiles("local", "prod")
        val deployed = requireNotNull(controller.authorizationServerMetadata().body)
        for (key in listOf("authorization_endpoint", "registration_endpoint", "code_challenge_methods_supported")) {
            assertFalse(deployed.containsKey(key), key)
        }
        assertEquals(emptyList<String>(), deployed["response_types_supported"])
        assertEquals(listOf("refresh_token"), deployed["grant_types_supported"])
        assertTrue(deployed.containsKey("token_endpoint"))
        assertTrue(deployed.containsKey("revocation_endpoint"))

        environment.setActiveProfiles("local")
        val local = requireNotNull(controller.authorizationServerMetadata().body)
        assertTrue(local.containsKey("authorization_endpoint"))
        assertTrue(local.containsKey("registration_endpoint"))
        assertEquals(listOf("authorization_code", "refresh_token"), local["grant_types_supported"])
    }
}
