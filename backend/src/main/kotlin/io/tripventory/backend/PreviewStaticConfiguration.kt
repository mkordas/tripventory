package io.tripventory.backend

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.annotation.Conditional
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.core.env.Profiles
import org.springframework.core.io.Resource
import org.springframework.core.io.ResourceLoader
import org.springframework.core.type.AnnotatedTypeMetadata
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import java.time.Duration

internal fun isLocalPreviewConfigured(environment: Environment): Boolean =
    environment.acceptsProfiles(Profiles.of("local & !prod")) &&
        !environment.getProperty("tripventory.local.preview-static-root").isNullOrBlank()

class LocalPreviewConfigured : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata): Boolean =
        isLocalPreviewConfigured(context.environment)
}

/** Only the private, per-instance preview context has immutable Wasm URLs. */
@Configuration(proxyBeanMethods = false)
@Conditional(LocalPreviewConfigured::class)
class PreviewStaticConfiguration(
    @Value("\${tripventory.local.preview-static-root}") private val root: String
) : WebMvcConfigurer {
    override fun addResourceHandlers(registry: ResourceHandlerRegistry) {
        registry.addResourceHandler("/*.wasm")
            .addResourceLocations(root)
            .setCacheControl(CacheControl.maxAge(Duration.ofMinutes(30)).cachePrivate().immutable())
    }
}


/** Serve the actual prebuilt app at the private scoped root without redirecting off its context. */
@RestController
@Conditional(LocalPreviewConfigured::class)
class PreviewAppRootController(
    @Value("\${tripventory.local.preview-static-root}") root: String,
    resourceLoader: ResourceLoader,
) {
    private val index = resourceLoader.getResource(root.trimEnd('/') + "/index.html")

    @GetMapping("/", produces = [MediaType.TEXT_HTML_VALUE])
    fun index(): ResponseEntity<Resource> {
        if (!index.isReadable) return ResponseEntity.notFound().build()
        return ResponseEntity.ok().contentType(MediaType.TEXT_HTML)
            .cacheControl(CacheControl.noStore()).body(index)
    }
}
