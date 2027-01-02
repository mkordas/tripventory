package io.tripventory.publicweb.web

import io.tripventory.flightshare.api.PublicFlightShareController
import io.tripventory.privacy.application.PrivacyService
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.ObjectProvider
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/**
 * Unlisted, noindex, no-store, no-referrer routes for explicitly shared snapshots.
 *
 * - `/s/{token}` and `/pl/s/{token}` resolve authorised redacted snapshots through the real
 *   [PrivacyService.resolvePublicSnapshot] contract (checking syntax, expiry, revocation, and
 *   `ONLY_ME` effective visibility on every read). Generic brand OG metadata is ALWAYS served
 *   so link-preview crawlers never receive personal data.
 * - Flight aliases use the same guest page and access checks as /f/{token}.
 * - `/trips/{shareId}`, and `/u/{username}` remain fail-closed `404`
 *   until their respective backend share/discoverability contracts exist on `main`.
 */
@RestController
class PublicSharePageController(
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
    private val privacyService: ObjectProvider<PrivacyService>,
    private val flights: PublicFlightShareController? = null,
) {
    @GetMapping("/s/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun snapshotEn(@PathVariable token: String): ResponseEntity<String> = resolveSnapshot(PublicLocale.EN, token)

    @GetMapping("/pl/s/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun snapshotPl(@PathVariable token: String): ResponseEntity<String> = resolveSnapshot(PublicLocale.PL, token)

    @GetMapping("/s/flight/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightShareEn(@PathVariable token: String, request: HttpServletRequest? = null): ResponseEntity<String> =
        if (flights != null && request != null) flights.guestPage(token, "en", request)
        else unavailable(PublicLocale.EN, "/s/flight")

    @GetMapping("/pl/s/flight/{token}", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightSharePl(@PathVariable token: String, request: HttpServletRequest? = null): ResponseEntity<String> =
        if (flights != null && request != null) flights.guestPage(token, "pl", request)
        else unavailable(PublicLocale.PL, "/s/flight")

    @GetMapping("/trips/{shareId}", produces = [MediaType.TEXT_HTML_VALUE])
    fun tripShareEn(@PathVariable shareId: String): ResponseEntity<String> = unavailable(PublicLocale.EN, "/trips")

    @GetMapping("/pl/trips/{shareId}", produces = [MediaType.TEXT_HTML_VALUE])
    fun tripSharePl(@PathVariable shareId: String): ResponseEntity<String> = unavailable(PublicLocale.PL, "/trips")

    @GetMapping("/u/{username}", produces = [MediaType.TEXT_HTML_VALUE])
    fun profileEn(@PathVariable username: String): ResponseEntity<String> = unavailable(PublicLocale.EN, "/u")

    @GetMapping("/pl/u/{username}", produces = [MediaType.TEXT_HTML_VALUE])
    fun profilePl(@PathVariable username: String): ResponseEntity<String> = unavailable(PublicLocale.PL, "/u")

    private fun resolveSnapshot(loc: PublicLocale, token: String): ResponseEntity<String> {
        val service = privacyService.ifAvailable ?: return unavailable(loc, "/s")
        val snapshot: PublicRedactedSnapshotDto = try {
            service.resolvePublicSnapshot(token) ?: return unavailable(loc, "/s")
        } catch (_: RuntimeException) {
            return temporaryUnavailable(loc, "/s")
        }
        return renderSnapshot(loc, snapshot)
    }

    private fun renderSnapshot(loc: PublicLocale, dto: PublicRedactedSnapshotDto): ResponseEntity<String> {
        val titleText = layout.escapeHtml(dto.title)
        val periodLine = dto.periodYear?.let { """<span class="badge-preview tnum">$it</span>""" }.orEmpty()
        val wrappedHtml = dto.wrappedSummary?.let { w ->
            """
            <div class="stat-row">
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.countries"))}</span><strong class="tnum">${w.visitedCountries} / ${w.totalCountries}</strong></div>
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.world_pct"))}</span><strong class="tnum">${"%.1f".format(w.worldPercent)}%</strong></div>
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.flights"))}</span><strong class="tnum">${w.flights}</strong></div>
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.distance"))}</span><strong class="tnum">${"%,d".format(w.distanceKm)} km</strong></div>
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.airports"))}</span><strong class="tnum">${w.airports}</strong></div>
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.hours"))}</span><strong class="tnum">${w.hoursInAir} h</strong></div>
            </div>
            """.trimIndent()
        }.orEmpty()

        val trophyHtml = dto.trophySummary?.let { t ->
            val famRows = t.families.take(12).joinToString("") { f ->
                val totalStr = f.total?.let { " / $it" }.orEmpty()
                val tierStr = f.highestTier?.let { " · ${layout.escapeHtml(it)}" }.orEmpty()
                """<div class="list-row"><strong>${layout.escapeHtml(f.familyId.replace('_', ' '))}</strong><span class="tnum small muted">${f.collected}$totalStr$tierStr</span></div>"""
            }
            """
            <div class="stat-row">
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.total_tp"))}</span><strong class="tnum">${t.totalTp} TP</strong></div>
              <div class="stat-pill"><span class="small muted">${layout.escapeHtml(i18n.get(loc, "share.stat.trophies"))}</span><strong class="tnum">${t.unlockedTrophyCount}</strong></div>
            </div>
            ${if (famRows.isNotBlank()) """<div class="list-rows">$famRows</div>""" else ""}
            """.trimIndent()
        }.orEmpty()

        val body = """
        <section class="page-head">
          <div class="cta-row"><span class="badge-preview">${layout.escapeHtml(i18n.get(loc, "share.snapshot.badge"))}</span>$periodLine</div>
          <h1>$titleText</h1>
          <p class="muted small">${layout.escapeHtml(i18n.get(loc, "share.snapshot.note"))} · <span class="tnum">${layout.escapeHtml(dto.generatedDate)}</span></p>
        </section>
        <section class="story-section card-surface">
          $wrappedHtml
          $trophyHtml
          <div class="cta-row" style="margin-top:20px">
            <a class="btn-primary" href="${loc.pathPrefix}/visited-countries">${layout.escapeHtml(i18n.get(loc, "share.cta"))}</a>
            <a class="btn-secondary" href="${loc.pathPrefix}/explore">${layout.escapeHtml(i18n.get(loc, "nav.explore"))}</a>
          </div>
        </section>
        """.trimIndent()

        val html = layout.render(
            PublicPageMeta(
                locale = loc,
                logicalPath = "/s",
                title = i18n.get(loc, "share.snapshot.title"),
                description = "Shared Tripventory summary.",
                robots = "noindex, nofollow",
                hasAlternateLocale = false,
                ogImagePath = "/public-assets/og/brand-fallback.png",
                ogImageAlt = "Tripventory",
                referrerPolicy = "no-referrer",
            ),
            body,
        )
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header("X-Robots-Tag", "noindex, nofollow")
            .header("Referrer-Policy", "no-referrer")
            .header(HttpHeaders.PRAGMA, "no-cache")
            .body(html)
    }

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

    private fun temporaryUnavailable(loc: PublicLocale, logicalPath: String): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "share.temp_unavailable.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "share.temp_unavailable.body"))}</p>
          <a class="btn-secondary" href="${loc.pathPrefix}/explore">${layout.escapeHtml(i18n.get(loc, "nav.explore"))}</a>
        </section>
        """.trimIndent()
        val html = layout.render(
            PublicPageMeta(
                locale = loc,
                logicalPath = logicalPath,
                title = i18n.get(loc, "share.temp_unavailable.title"),
                description = "Temporarily unavailable.",
                robots = "noindex, nofollow",
                hasAlternateLocale = false,
                ogImagePath = "/public-assets/og/brand-fallback.png",
                ogImageAlt = "Tripventory",
                referrerPolicy = "no-referrer",
            ),
            body,
        )
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .cacheControl(CacheControl.noStore().cachePrivate())
            .header(HttpHeaders.RETRY_AFTER, "5")
            .header("X-Robots-Tag", "noindex, nofollow")
            .header("Referrer-Policy", "no-referrer")
            .body(html)
    }
}
