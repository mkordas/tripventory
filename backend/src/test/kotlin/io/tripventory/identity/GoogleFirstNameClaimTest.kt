package io.tripventory.identity

import io.tripventory.identity.application.GoogleIdTokenVerifier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.Jwt
import java.time.Instant

/** TV-378: `given_name` wins, else the first word of `name`, else nothing. */
class GoogleFirstNameClaimTest {
    private val verifier = GoogleIdTokenVerifier({ error("unused") }, "https://accounts.google.com", "client-1")

    private fun jwt(vararg claims: Pair<String, Any>) = Jwt(
        "t", Instant.now(), Instant.now().plusSeconds(60), mapOf("alg" to "none"),
        mapOf("iss" to "https://accounts.google.com", "sub" to "s1", "aud" to listOf("client-1")) + claims
    )

    @Test fun givenName() =
        assertEquals("Zoë", verifier.verifyJwt(jwt("given_name" to " Zoë ", "name" to "Other Person")).firstName)

    @Test fun onlyName() =
        assertEquals("Michał", verifier.verifyJwt(jwt("name" to "Michał Kordas")).firstName)

    @Test fun neither() = assertNull(verifier.verifyJwt(jwt()).firstName)
}
