package io.tripventory.publicweb.seo

import io.tripventory.publicweb.config.PublicWebProperties
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

/**
 * Environment-aware robots.txt. Does not disallow noindex routes that crawlers must fetch
 * to observe the noindex directive, and never discloses token or secret paths.
 */
@RestController
class RobotsController(
    private val properties: PublicWebProperties,
) {
    @GetMapping("/robots.txt", produces = [MediaType.TEXT_PLAIN_VALUE])
    fun robots(): ResponseEntity<String> {
        val body = if (!properties.indexable) {
            """
            # Non-production / preview environment — indexing disabled
            User-agent: *
            Disallow: /
            """.trimIndent() + "\n"
        } else {
            """
            User-agent: *
            Allow: /
            Allow: /public-assets/
            Disallow: /api/
            Disallow: /app/
            Sitemap: ${properties.normalizedBaseUrl}/sitemap.xml
            """.trimIndent() + "\n"
        }
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
            .body(body)
    }
}
