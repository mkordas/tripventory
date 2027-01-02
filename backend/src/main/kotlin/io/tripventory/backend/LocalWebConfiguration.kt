package io.tripventory.backend

import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.web.servlet.config.annotation.CorsRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

@Configuration
@Profile("local")
class LocalWebConfiguration : WebMvcConfigurer {
    override fun addCorsMappings(registry: CorsRegistry) {
        registry.addMapping("/api/**")
            .allowedOrigins("http://localhost:8080", "http://127.0.0.1:8080")
            .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            .allowedHeaders("Content-Type", "Authorization", "Accept", "Accept-Language", "If-Match", "If-None-Match", "Tripventory-Live-Link", "Tripventory-Together-Token", "X-Request-Id", "X-Tripventory-Session")
            .exposedHeaders("X-Request-Id", "X-Tripventory-New-Actual-Flight")
            .allowCredentials(false)
            .maxAge(3600)
    }
}
