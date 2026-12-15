package io.tripventory.backend

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.CacheControl
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Duration

/** Only the private, per-instance preview context has immutable Wasm URLs. */
@Configuration
@Profile("local")
@ConditionalOnProperty(name = ["tripventory.local.preview-static-root"])
class PreviewStaticConfiguration(
    @Value("\${tripventory.local.preview-static-root}") private val root: String
) : WebMvcConfigurer {
    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry.addResourceHandler("/*.wasm")
            .addResourceLocations(root)
            .setCacheControl(CacheControl.maxAge(Duration.ofMinutes(30)).cachePrivate().immutable())
    }
}
