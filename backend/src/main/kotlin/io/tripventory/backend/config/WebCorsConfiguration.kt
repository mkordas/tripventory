package io.tripventory.backend.config

import io.tripventory.shared.auth.SessionTokenRules
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.CorsConfigurationSource
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

/** Production origins must be explicitly configured; wildcards are rejected and an empty list allows no browser origin. */
@Configuration
@Profile("!local & !geonames-import")
class ProductionWebCorsConfiguration(
    @Value("\${tripventory.web.allowed-origins:}") private val allowedOriginsProperty: String
) {
    private val allowedOrigins = allowedOriginsProperty
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .also { origins ->
            require(origins.none { it == "*" }) { "Wildcard CORS origins are forbidden in production configuration" }
        }

    @Bean
    fun corsConfigurationSource(): CorsConfigurationSource {
        val source = UrlBasedCorsConfigurationSource()
        // The map relay is read-only, public, cookie-free and restricted to the canonical Web origin.
        source.registerCorsConfiguration("/api/v1/offline-maps/countries/**", CorsConfiguration().apply {
            this.allowedOrigins = listOf("https://tripventory.app")
            allowedMethods = listOf("GET", "OPTIONS")
            allowedHeaders = listOf("Range", "Accept")
            exposedHeaders = listOf("Content-Range", "Content-Length", "Accept-Ranges", "Retry-After")
            allowCredentials = false
            maxAge = 1800
        })
        if (allowedOrigins.isEmpty()) return source

        val config = CorsConfiguration().apply {
            this.allowedOrigins = this@ProductionWebCorsConfiguration.allowedOrigins
            allowedMethods = listOf("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            allowedHeaders = listOf(
                "Content-Type",
                "Authorization",
                "Accept",
                "Accept-Language",
                "If-Match",
                "If-None-Match",
                "Tripventory-Live-Link", "X-Request-Id",
                SessionTokenRules.SESSION_CSRF_HEADER
            )
            exposedHeaders = listOf("X-Request-Id", "X-Tripventory-New-Actual-Flight")
            allowCredentials = true
            maxAge = 1_800
        }
        source.registerCorsConfiguration("/api/**", config)
        return source
    }
}
