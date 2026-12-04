package io.tripventory.security

import io.tripventory.identity.application.FirstPartySessionProperties
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.time.Duration

class FirstPartySessionPropertiesTest {
    @Test
    fun `default session properties pass validation`() {
        assertDoesNotThrow { FirstPartySessionProperties().validate() }
    }

    @Test
    fun `SameSite None requires Secure cookie flag`() {
        val insecure = FirstPartySessionProperties(cookieSameSite = "None", cookieSecure = false)
        assertThrows(IllegalArgumentException::class.java) { insecure.validate() }

        val secure = FirstPartySessionProperties(cookieSameSite = "None", cookieSecure = true)
        assertDoesNotThrow { secure.validate() }
    }

    @Test
    fun `token lifetimes and session bounds fail fast on invalid settings`() {
        assertThrows(IllegalArgumentException::class.java) {
            FirstPartySessionProperties(accessTokenTtl = Duration.ofHours(2)).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            FirstPartySessionProperties(
                accessTokenTtl = Duration.ofMinutes(15),
                refreshTokenTtl = Duration.ofMinutes(10)
            ).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            FirstPartySessionProperties(
                refreshTokenTtl = Duration.ofDays(30),
                maxSessionLifetime = Duration.ofDays(7)
            ).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            FirstPartySessionProperties(maxActiveSessionsPerUser = 0).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            FirstPartySessionProperties(cookiePath = "api/v1/auth/sessions").validate()
        }
    }
}
