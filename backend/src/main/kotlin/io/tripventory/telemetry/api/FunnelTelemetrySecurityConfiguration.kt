package io.tripventory.telemetry.api

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.cors.CorsConfiguration
import org.springframework.web.cors.UrlBasedCorsConfigurationSource

/**
 * Dedicated, narrowly matched security chain for `/api/v1/telemetry/funnels` ahead of existing session/OIDC chains.
 *
 * - Never resolves a user identity, session, cookie, or OIDC JWT.
 * - Restrictive CORS: explicit approved origins only (no wildcards), `allowCredentials = false`, POST/OPTIONS + Content-Type only.
 * - Leaves all other protected routes and public snapshot routes untouched.
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class FunnelTelemetrySecurityConfiguration(
    @Value("\${tripventory.web.allowed-origins:}") private val allowedOriginsProperty: String,
) {
    private val allowedOrigins: List<String> = allowedOriginsProperty
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .also { origins ->
            require(origins.none { it == "*" }) { "Wildcard CORS origins are forbidden for funnel telemetry" }
        }

    @Bean
    @Order(-10)
    fun funnelTelemetrySecurityFilterChain(http: HttpSecurity): SecurityFilterChain {
        val corsSource = UrlBasedCorsConfigurationSource()
        if (allowedOrigins.isNotEmpty()) {
            val config = CorsConfiguration().apply {
                this.allowedOrigins = this@FunnelTelemetrySecurityConfiguration.allowedOrigins
                allowedMethods = listOf(HttpMethod.POST.name(), HttpMethod.OPTIONS.name())
                allowedHeaders = listOf("Content-Type")
                exposedHeaders = emptyList()
                allowCredentials = false
                maxAge = 1_800
            }
            corsSource.registerCorsConfiguration(FunnelTelemetryController.INGEST_PATH, config)
        }

        http
            .securityMatcher(FunnelTelemetryController.INGEST_PATH)
            .cors { it.configurationSource(corsSource) }
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .anonymous { it.disable() }
            .securityContext { it.disable() }
            .requestCache { it.disable() }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
        return http.build()
    }
}
