package io.tripventory.connect

import io.tripventory.connect.api.ConnectOAuthController
import io.tripventory.connect.application.ConnectOAuthService
import io.tripventory.connect.domain.ConnectOAuthException
import io.tripventory.identity.CurrentUserProvider
import org.mockito.Mockito.mock
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockHttpServletRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ConnectAuthorizationHarnessTest {
    @Test
    fun `deployed profiles cannot render or bypass future first party consent`() {
        for (profile in listOf("production", "staging", "preview")) {
            val environment = MockEnvironment().withProperty("tripventory.connect.enabled", "true")
            environment.setActiveProfiles(profile)
            val oauth = mock(ConnectOAuthService::class.java)
            val currentUser = mock(CurrentUserProvider::class.java)
            val controller = ConnectOAuthController(oauth, environment, currentUser)
            val callback = "https://assistant.example.test/callback"
            val denied = listOf(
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
}
