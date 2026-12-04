package io.tripventory.identity.application

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import java.time.Duration

@ConfigurationProperties("tripventory.security.session")
data class FirstPartySessionProperties(
    var accessTokenTtl: Duration = Duration.ofMinutes(15),
    var refreshTokenTtl: Duration = Duration.ofDays(30),
    var maxSessionLifetime: Duration = Duration.ofDays(90),
    var cookieName: String = "tripventory_refresh",
    var cookiePath: String = "/api/v1/auth/sessions",
    var cookieSecure: Boolean = true,
    var cookieSameSite: String = "Lax",
    var maxActiveSessionsPerUser: Int = 20
) {
    fun validate() {
        require(!accessTokenTtl.isNegative && !accessTokenTtl.isZero && accessTokenTtl <= Duration.ofHours(1)) {
            "Session access token TTL must be between 1 second and 1 hour"
        }
        require(refreshTokenTtl > accessTokenTtl) {
            "Session refresh token TTL must exceed access token TTL"
        }
        require(maxSessionLifetime >= refreshTokenTtl) {
            "Maximum session lifetime must be at least the refresh token TTL"
        }
        require(cookieName.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) {
            "Session cookie name contains invalid characters"
        }
        require(cookiePath.startsWith("/")) {
            "Session cookie path must start with '/'"
        }
        require(cookieSameSite in setOf("Strict", "Lax", "None")) {
            "Session cookie SameSite must be Strict, Lax, or None"
        }
        if (cookieSameSite == "None") {
            require(cookieSecure) { "SameSite=None refresh cookies require Secure=true" }
        }
        require(maxActiveSessionsPerUser in 1..100) {
            "maxActiveSessionsPerUser must be between 1 and 100"
        }
    }
}

@Configuration
@EnableConfigurationProperties(FirstPartySessionProperties::class)
class FirstPartySessionPropertiesConfiguration
