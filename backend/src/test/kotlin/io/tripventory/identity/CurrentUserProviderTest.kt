package io.tripventory.identity

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CurrentUserProviderTest {
    @Test
    fun `legacy Google issuer spelling normalizes to canonical issuer`() {
        assertEquals("https://accounts.google.com", canonicalGoogleIssuer("accounts.google.com"))
        assertEquals("https://accounts.google.com", canonicalGoogleIssuer("https://accounts.google.com"))
    }
}
