package io.tripventory.backend.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

/** Production origins must be explicitly configured; an empty list means no browser origin is allowed. */
@Configuration
@Profile("!local & !geonames-import")
class ProductionWebCorsConfiguration(
    @Value("\${tripventory.web.allowed-origins:}") private val allowedOriginsProperty: String
) : WebMvcConfigurer {
    private val allowedOrigins = allowedOriginsProperty
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()

    override fun addCorsMappings(registry: CorsRegistry) {
        if (allowedOrigins.isEmpty()) return

        registry.addMapping("/api/**")
            .allowedOrigins(*allowedOrigins.toTypedArray())
            .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            .allowedHeaders("Content-Type", "Authorization", "Accept", "If-Match", "If-None-Match", "X-Request-Id")
            .exposedHeaders("X-Request-Id")
            .maxAge(1_800)
    }
}
