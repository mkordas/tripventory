package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/**
 * Unlisted, noindex, no-store, no-referrer wrapper routes for explicitly shared snapshots,
 * flight shares, trip shares, and opt-in public profiles (/u/{username}).
 * Always serves generic brand OG fallback metadata so crawlers never see personal data.
 */
@RestController
class PublicSharePageController(
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
) {
    @GetMapping("/s/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun snapshotEn(@PathVariable token: String): ResponseEntity<String> = unavailable(PublicLocale.EN, "/s")

    @GetMapping("/pl/s/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun snapshotPl(@PathVariable token: String): ResponseEntity<String> = unavailable(PublicLocale.PL, "/s")

    @GetMapping("/s/flight/{token}", "/pl/s/flight/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightShare(@PathVariable token: String): ResponseEntity<String> = unavailable(PublicLocale.EN, "/s/flight")

    @GetMapping("/trips/{shareId}", "/pl/trips/{shareId}", produces = [MediaType.TEXT_HTML_VALUE])
    fun tripShare(@PathVariable shareId: String): ResponseEntity<String> = unavailable(PublicLocale.EN, "/trips")

    @GetMapping("/u/{username}", "/pl/u/{username}", produces = [MediaType.TEXT_HTML_VALUE])
    fun profile(@PathVariable username: String): ResponseEntity<String> = unavailable(PublicLocale.EN, "/u")

    private fun unavailable(loc: PublicLocale, logicalPath: String): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "share.unavailable.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "share.unavailable.body"))}</p>
          <div class="cta-row">
            <a class="btn-primary" href="${loc.pathPrefix}/visited-countries">${layout.escapeHtml(i18n.get(loc, "share.cta"))}</a>
            <a class="btn-secondary" href="${loc.pathPrefix}/explore">${layout.escapeHtml(i18n.get(loc, "nav.explore"))}</a>
          </div>
        </section>
        """.trimIndent()
        val html = layout.render(
            PublicPageMeta(
                locale = loc,
                logicalPath = logicalPath,
                title = i18n.get(loc, "share.unavailable.title"),
                description = "Shared Tripventory view.",
                robots = "noindex, nofollow",
                hasAlternateLocale = false,
                ogImagePath = "/public-assets/og/brand-fallback.png",
                ogImageAlt = "Tripventory",
                referrerPolicy = "no-referrer",
            ),
            body,
        )
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("X-Robots-Tag", "noindex, nofollow")
            .header("Referrer-Policy", "no-referrer")
            .header(HttpHeaders.PRAGMA, "no-cache")
            .body(html)
    }
}
