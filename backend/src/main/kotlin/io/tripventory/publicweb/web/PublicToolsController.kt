package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

@RestController
class PublicToolsController(
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
) {
    // --- Permanent aliases ---
    @GetMapping("/country-counter", "/travel-map")
    fun visitedAliasEn(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).header("Location", "/visited-countries").build()

    @GetMapping("/pl/mapa-krajow")
    fun visitedAliasPl(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).header("Location", "/pl/visited-countries").build()

    // --- Visited Countries (R2, R3) ---
    @GetMapping("/visited-countries", produces = [MediaType.TEXT_HTML_VALUE])
    fun visitedEn(): ResponseEntity<String> = renderVisited(PublicLocale.EN)

    @GetMapping("/pl/visited-countries", produces = [MediaType.TEXT_HTML_VALUE])
    fun visitedPl(): ResponseEntity<String> = renderVisited(PublicLocale.PL)

    private fun renderVisited(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val unCount = catalogue.countriesInDefinition(CountryDefinition.UN_193).size
        val mapPaths = catalogue.mapGeometry.payload.paths.entries.joinToString("") { (key, d) ->
            val c = catalogue.countriesByKey[key]
            val name = layout.escapeHtml(c?.name(loc) ?: key)
            """<path class="map-land" data-key="$key" data-name="$name" d="$d" tabindex="0" role="button" aria-label="$name"/>"""
        }
        val checklistHtml = catalogue.continents.joinToString("") { cont ->
            val items = catalogue.countriesInContinent(cont.code).sortedBy { it.name(loc) }.joinToString("") { c ->
                """<label class="check-row" data-country-row="${c.mapKey}" data-search="${layout.escapeHtml("${c.nameEn} ${c.namePl} ${c.isoAlpha2.orEmpty()} ${c.isoAlpha3.orEmpty()}".lowercase())}" data-un193="${c.isUnMember}" data-un195="${c.isUnMember || c.isUnObserver}" data-iso249="${c.isIso}"><input type="checkbox" data-pick-checkbox="${c.mapKey}"> <span>${c.flagEmoji()} ${layout.escapeHtml(c.name(loc))}</span></label>"""
            }
            """<details class="cont-group" open><summary>${layout.escapeHtml(cont.name(loc))} <span class="muted tnum" data-cont-count="${cont.code}"></span></summary><div class="check-grid">$items</div></details>"""
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "visited.h1") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "visited.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "visited.subtitle"))}</p>
        </section>
        <section class="tool-workspace" id="visited-countries-app">
          <div class="toolbar card-surface">
            <div class="stat-inline">
              <strong id="vc-count" class="score-big tnum" aria-live="polite">0</strong>
              <span class="muted tnum">/ <span id="vc-denom">$unCount</span> (<span id="vc-pct">0%</span>)</span>
            </div>
            <label class="inline-field">
              <span class="small muted">${layout.escapeHtml(i18n.get(loc, "countries.definition.label"))}</span>
              <select id="vc-definition">
                <option value="UN_193" data-denom="${catalogue.countriesInDefinition(CountryDefinition.UN_193).size}">${layout.escapeHtml(i18n.get(loc, "countries.definition.un193"))}</option>
                <option value="UN_195" data-denom="${catalogue.countriesInDefinition(CountryDefinition.UN_195).size}">${layout.escapeHtml(i18n.get(loc, "countries.definition.un195"))}</option>
                <option value="ISO_249" data-denom="${catalogue.countriesInDefinition(CountryDefinition.ISO_249).size}">${layout.escapeHtml(i18n.get(loc, "countries.definition.iso249"))}</option>
                <option value="EXPANDED_270" data-denom="${catalogue.countries.size}">${layout.escapeHtml(i18n.get(loc, "countries.definition.expanded270"))}</option>
              </select>
            </label>
            <div class="toolbar-actions">
              <button type="button" id="vc-undo" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "home.selected.undo"))}</button>
              <button type="button" id="vc-redo" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.redo"))}</button>
              <button type="button" id="vc-export-png" class="btn-primary">${layout.escapeHtml(i18n.get(loc, "visited.export_png"))}</button>
              <button type="button" id="vc-export-svg" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.export_svg"))}</button>
              <button type="button" id="vc-save-account" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "home.selected.save"))}</button>
              <button type="button" id="vc-clear" class="btn-ghost">${layout.escapeHtml(i18n.get(loc, "visited.clear"))}</button>
            </div>
          </div>
          <div id="guest-merge-panel" class="card-surface" hidden>
            <h2>${layout.escapeHtml(i18n.get(loc, "js.merge.title"))}</h2>
            <p class="small muted">${layout.escapeHtml(i18n.get(loc, "js.merge.signin_note"))}</p>
            <div id="guest-merge-status" class="small"></div>
            <label id="guest-merge-optin-row" class="check-row" hidden>
              <input type="checkbox" id="guest-merge-optin">
              <span>${layout.escapeHtml(i18n.get(loc, "js.merge.optin_label"))}</span>
            </label>
            <div class="cta-row">
              <button type="button" id="guest-merge-preview-btn" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "js.merge.preview_cta"))}</button>
              <button type="button" id="guest-merge-confirm-btn" class="btn-primary" hidden>${layout.escapeHtml(i18n.get(loc, "js.merge.confirm_cta"))}</button>
              <a class="btn-secondary" href="/app/">${layout.escapeHtml(i18n.get(loc, "js.merge.signin_cta"))}</a>
              <button type="button" id="guest-merge-cancel-btn" class="btn-ghost">${layout.escapeHtml(i18n.get(loc, "js.merge.discard_cta"))}</button>
            </div>
          </div>
          <div class="map-panel card-surface">
            <svg id="vc-world-map" class="world-svg" viewBox="0 0 1000 500" role="group" aria-label="Visited countries interactive SVG map">$mapPaths</svg>
            <p class="micro muted">${layout.escapeHtml(i18n.get(loc, "visited.storage_note"))}</p>
          </div>
          <div class="card-surface paste-box">
            <label for="vc-paste-input" class="small"><strong>${layout.escapeHtml(i18n.get(loc, "home.selector.paste"))}</strong></label>
            <textarea id="vc-paste-input" rows="2" placeholder="${layout.escapeHtml(i18n.get(loc, "visited.paste_placeholder"))}"></textarea>
            <div class="cta-row">
              <button type="button" id="vc-paste-btn" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.paste_apply"))}</button>
              <a class="btn-primary" href="$pfx/fingerprint">${layout.escapeHtml(i18n.get(loc, "fingerprint.h1"))} →</a>
              <a class="btn-secondary" href="$pfx/travel-card">${layout.escapeHtml(i18n.get(loc, "travel_card.h1"))}</a>
              <a class="btn-ghost" href="$pfx/compare">${layout.escapeHtml(i18n.get(loc, "compare.h1"))}</a>
            </div>
            <div id="vc-paste-preview" class="paste-preview" hidden></div>
          </div>
          <div class="card-surface">
            <input type="search" id="vc-filter" placeholder="${layout.escapeHtml(i18n.get(loc, "nav.search.placeholder"))}" aria-label="Filter countries checklist">
            $checklistHtml
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/visited-countries", i18n.get(loc, "visited.title"), i18n.get(loc, "visited.subtitle"), includeMapScript = true), body))
    }

    // --- /fingerprint: Interactive personal silhouette composition (distinct from /travel-card, R4) ---
    @GetMapping("/fingerprint", produces = [MediaType.TEXT_HTML_VALUE])
    fun fingerprintEn(): ResponseEntity<String> = renderFingerprint(PublicLocale.EN)

    @GetMapping("/pl/fingerprint", produces = [MediaType.TEXT_HTML_VALUE])
    fun fingerprintPl(): ResponseEntity<String> = renderFingerprint(PublicLocale.PL)

    private fun renderFingerprint(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "fingerprint.h1") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "fingerprint.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "fingerprint.subtitle"))}</p>
        </section>
        <section class="detail-grid" id="fingerprint-app" data-mode="fingerprint">
          <div class="card-surface fp-frame">
            <div id="fp-live-badge" class="badge-preview">${layout.escapeHtml(i18n.get(loc, "js.fp.empty"))}</div>
            <svg id="fp-dynamic-svg" class="fp-svg" viewBox="0 0 400 400" role="img" aria-label="Personal Travel Fingerprint"></svg>
          </div>
          <div class="card-surface">
            <h2 id="fp-count-heading" class="tnum">0</h2>
            <p class="muted small" id="fp-summary">${layout.escapeHtml(i18n.get(loc, "js.fp.empty"))}</p>
            <div class="cta-row">
              <button type="button" id="fp-export-svg" class="btn-primary">${layout.escapeHtml(i18n.get(loc, "visited.export_svg"))}</button>
              <button type="button" id="fp-export-png" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.export_png"))}</button>
              <a class="btn-secondary" href="$pfx/travel-card">${layout.escapeHtml(i18n.get(loc, "travel_card.h1"))} →</a>
              <a class="btn-ghost" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "visited.h1"))}</a>
            </div>
            <p class="micro muted" style="margin-top:12px">Rendered deterministically from your local selection. Equal sets in any order yield identical geometry.</p>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/fingerprint", i18n.get(loc, "fingerprint.title"), i18n.get(loc, "fingerprint.subtitle"), includeMapScript = true), body))
    }

    // --- /travel-card: Distinct 12-theme Social Studio poster editor (R4) ---
    @GetMapping("/travel-card", produces = [MediaType.TEXT_HTML_VALUE])
    fun travelCardEn(): ResponseEntity<String> = renderTravelCard(PublicLocale.EN)

    @GetMapping("/pl/travel-card", produces = [MediaType.TEXT_HTML_VALUE])
    fun travelCardPl(): ResponseEntity<String> = renderTravelCard(PublicLocale.PL)

    private fun renderTravelCard(loc: PublicLocale): ResponseEntity<String> {
        val themes = listOf(
            "champagne-gold" to "Champagne Gold", "arctic" to "Arctic", "midnight" to "Midnight",
            "vintage-explorer" to "Vintage Explorer", "passport" to "Passport", "minimal" to "Minimal",
            "travel-dna" to "Travel DNA", "boarding-pass" to "Boarding Pass", "museum" to "Museum",
            "wrapped" to "Wrapped", "couple-edition" to "Couple Edition", "world-collector" to "World Collector",
        )
        val themeOptions = themes.joinToString("") { (id, label) -> """<option value="$id">${layout.escapeHtml(label)}</option>""" }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (loc.pathPrefix.isEmpty()) "/" else "${loc.pathPrefix}/"), i18n.get(loc, "travel_card.h1") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "travel_card.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "travel_card.subtitle"))}</p>
        </section>
        <section class="detail-grid" id="social-studio-app" data-mode="poster">
          <div class="card-surface studio-controls">
            <label><span>Theme</span><select id="studio-theme">$themeOptions</select></label>
            <label><span>Format</span>
              <select id="studio-size">
                <option value="1080x1350">1080×1350 (Portrait)</option>
                <option value="1080x1920">1080×1920 (Story)</option>
                <option value="1080x1080">1080×1080 (Square)</option>
              </select>
            </label>
            <label><span>Display name (optional)</span><input type="text" id="studio-name" maxlength="40" placeholder="Your atlas"></label>
            <label class="check-row"><input type="checkbox" id="studio-show-stats" checked><span>Show verified count &amp; percentage</span></label>
            <div class="cta-row">
              <button type="button" id="studio-export-png" class="btn-primary">${layout.escapeHtml(i18n.get(loc, "visited.export_png"))}</button>
              <button type="button" id="studio-export-svg" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.export_svg"))}</button>
            </div>
            <p id="studio-status" class="micro muted">Free export before signup. Uses your real local selection — never demo values.</p>
          </div>
          <div class="card-surface fp-frame" id="studio-preview">
            <svg id="fp-dynamic-svg" class="fp-svg" viewBox="0 0 400 400" role="img" aria-label="Travel Card preview"></svg>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/travel-card", i18n.get(loc, "travel_card.title"), i18n.get(loc, "travel_card.subtitle"), includeMapScript = true), body))
    }

    // --- Compare (R6: aliases, unknowns, definition selector, hatched SVG map, fragment invite link) ---
    @GetMapping("/compare", produces = [MediaType.TEXT_HTML_VALUE])
    fun compareEn(): ResponseEntity<String> = renderCompare(PublicLocale.EN)

    @GetMapping("/pl/compare", produces = [MediaType.TEXT_HTML_VALUE])
    fun comparePl(): ResponseEntity<String> = renderCompare(PublicLocale.PL)

    private fun renderCompare(loc: PublicLocale): ResponseEntity<String> {
        val mapPaths = catalogue.mapGeometry.payload.paths.entries.joinToString("") { (key, d) ->
            """<path class="map-land-static cmp-land" data-key="$key" d="$d"/>"""
        }
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "compare.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "compare.subtitle"))}</p>
        </section>
        <section class="detail-grid" id="compare-app">
          <div class="card-surface">
            <label><span>${layout.escapeHtml(i18n.get(loc, "countries.definition.label"))}</span>
              <select id="cmp-def">
                <option value="UN_193">${layout.escapeHtml(i18n.get(loc, "countries.definition.un193"))}</option>
                <option value="UN_195">${layout.escapeHtml(i18n.get(loc, "countries.definition.un195"))}</option>
                <option value="ISO_249">${layout.escapeHtml(i18n.get(loc, "countries.definition.iso249"))}</option>
                <option value="EXPANDED_270">${layout.escapeHtml(i18n.get(loc, "countries.definition.expanded270"))}</option>
              </select>
            </label>
            <label><span>Traveller A (names or ISO codes)</span><textarea id="cmp-a" rows="3" placeholder="Poland, Italy, FR, Spain, JP"></textarea></label>
            <label><span>Traveller B (names or ISO codes)</span><textarea id="cmp-b" rows="3" placeholder="POL, Germany, ITA, USA, Brazil"></textarea></label>
            <div class="cta-row">
              <button type="button" id="cmp-run" class="btn-primary">Compare</button>
              <button type="button" id="cmp-invite" class="btn-secondary">Copy invite link</button>
              <button type="button" id="cmp-revoke" class="btn-ghost">Clear link</button>
            </div>
            <p class="micro muted">${layout.escapeHtml(i18n.get(loc, "js.compare.both_note"))}</p>
          </div>
          <div class="card-surface" id="cmp-output">
            <div class="stat-row">
              <div class="stat-pill" style="border-color:var(--gold)"><span class="small muted">A only</span><strong id="cmp-only-a" class="tnum">—</strong></div>
              <div class="stat-pill" style="border-color:var(--emerald)"><span class="small muted">Both visited</span><strong id="cmp-inter" class="tnum">—</strong></div>
              <div class="stat-pill" style="border-color:var(--glacier)"><span class="small muted">B only</span><strong id="cmp-only-b" class="tnum">—</strong></div>
              <div class="stat-pill"><span class="small muted">Union</span><strong id="cmp-union" class="tnum">—</strong></div>
            </div>
            <p id="cmp-lists" class="small muted"></p>
            <p id="cmp-unknown" class="small" style="color:#FFB96D" hidden></p>
          </div>
        </section>
        <section class="map-panel card-surface">
          <svg id="cmp-map" class="world-svg" viewBox="0 0 1000 500" role="img" aria-label="Comparison world map">
            <defs>
              <pattern id="pat-a" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)"><rect width="6" height="6" fill="#D9B978" fill-opacity="0.72"/><line x1="0" y1="0" x2="0" y2="6" stroke="#08111F" stroke-width="1"/></pattern>
              <pattern id="pat-b" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(-45)"><rect width="6" height="6" fill="#78C9F5" fill-opacity="0.72"/><line x1="0" y1="0" x2="0" y2="6" stroke="#08111F" stroke-width="1"/></pattern>
              <pattern id="pat-both" width="6" height="6" patternUnits="userSpaceOnUse"><rect width="6" height="6" fill="#32C49A" fill-opacity="0.88"/><circle cx="3" cy="3" r="1" fill="#08111F"/></pattern>
            </defs>
            $mapPaths
          </svg>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/compare", i18n.get(loc, "compare.title"), i18n.get(loc, "compare.subtitle"), includeToolsScript = true), body))
    }

    // --- Where Next (R5: deterministic eligibility, exclude & refresh) ---
    @GetMapping("/where-next", produces = [MediaType.TEXT_HTML_VALUE])
    fun whereNextEn(): ResponseEntity<String> = renderWhereNext(PublicLocale.EN)

    @GetMapping("/pl/where-next", produces = [MediaType.TEXT_HTML_VALUE])
    fun whereNextPl(): ResponseEntity<String> = renderWhereNext(PublicLocale.PL)

    private fun renderWhereNext(loc: PublicLocale): ResponseEntity<String> {
        val slots = catalogue.whereNext(emptySet(), emptySet(), 0)
        val cards = slots.joinToString("") { s ->
            val p = s.place ?: return@joinToString ""
            val title = i18n.get(loc, "js.wn.${s.slot}")
            """<div class="atlas-card"><span class="eyebrow">${layout.escapeHtml(title)}</span><h3><a href="${loc.pathPrefix}/places/${p.slug}">${layout.escapeHtml(p.name(loc))}</a></h3><p class="small muted">${layout.escapeHtml(if (loc == PublicLocale.PL) s.reasonPl else s.reasonEn)}</p><button type="button" class="btn-mini" data-wn-exclude="${p.slug}">${layout.escapeHtml(i18n.get(loc, "js.wn.exclude"))}</button></div>"""
        }
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "where_next.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "where_next.subtitle"))}</p>
        </section>
        <section class="story-section" id="where-next-app">
          <div class="card-grid" id="wn-results">$cards</div>
          <div class="cta-row" style="margin-top:16px">
            <button type="button" id="wn-refresh" class="btn-primary">Show next eligible ideas</button>
            <button type="button" id="wn-reset" class="btn-ghost">Reset exclusions</button>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/where-next", i18n.get(loc, "where_next.title"), i18n.get(loc, "where_next.subtitle"), includeToolsScript = true), body))
    }

    // --- Travel DNA (R7) ---
    @GetMapping("/travel-personality", produces = [MediaType.TEXT_HTML_VALUE])
    fun dnaEn(): ResponseEntity<String> = renderDna(PublicLocale.EN)

    @GetMapping("/pl/travel-personality", produces = [MediaType.TEXT_HTML_VALUE])
    fun dnaPl(): ResponseEntity<String> = renderDna(PublicLocale.PL)

    private fun renderDna(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "dna.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "dna.subtitle"))}</p>
        </section>
        <section class="story-section" id="dna-app">
          <div id="dna-results" class="card-grid">
            <div class="atlas-card"><h3>${layout.escapeHtml(i18n.get(loc, "js.dna.empty"))}</h3><a class="btn-primary" href="${loc.pathPrefix}/visited-countries">${layout.escapeHtml(i18n.get(loc, "visited.h1"))}</a></div>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/travel-personality", i18n.get(loc, "dna.title"), i18n.get(loc, "dna.subtitle"), includeToolsScript = true), body))
    }

    // --- Tools hub ---
    @GetMapping("/tools", produces = [MediaType.TEXT_HTML_VALUE])
    fun toolsEn(): ResponseEntity<String> = renderToolsHub(PublicLocale.EN)

    @GetMapping("/pl/tools", produces = [MediaType.TEXT_HTML_VALUE])
    fun toolsPl(): ResponseEntity<String> = renderToolsHub(PublicLocale.PL)

    private fun renderToolsHub(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val items = listOf(
            "/visited-countries" to i18n.get(loc, "visited.h1"),
            "/fingerprint" to i18n.get(loc, "fingerprint.h1"),
            "/travel-card" to i18n.get(loc, "travel_card.h1"),
            "/compare" to i18n.get(loc, "compare.h1"),
            "/where-next" to i18n.get(loc, "where_next.h1"),
            "/travel-personality" to i18n.get(loc, "dna.h1"),
            "/flight-distance" to "Flight Distance Calculator",
            "/flight-map" to i18n.get(loc, "flight_map.h1"),
            "/travel-bingo" to "Travel Bingo",
            "/bucket-list" to "Bucket List",
            "/nearby" to "Nearby Places",
            "/quiz/flags" to "Flag Quiz",
            "/quiz/airports" to "Airport Code Quiz",
        ).joinToString("") { (path, title) ->
            """<a class="atlas-card compact" href="$pfx$path"><h3>${layout.escapeHtml(title)}</h3><span class="quiet-link small">${i18n.get(loc, "common.open")} →</span></a>"""
        }
        val body = """<section class="page-head"><h1>${layout.escapeHtml(i18n.get(loc, "tools.h1"))}</h1><p class="muted">${layout.escapeHtml(i18n.get(loc, "tools.subtitle"))}</p></section><section class="story-section"><div class="card-grid">$items</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/tools", i18n.get(loc, "tools.title"), i18n.get(loc, "tools.subtitle")), body))
    }

    // --- /flight-distance (calculator, distinct from /flight-map) ---
    @GetMapping("/flight-distance", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightDistEn(): ResponseEntity<String> = renderFlightDistance(PublicLocale.EN)

    @GetMapping("/pl/flight-distance", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightDistPl(): ResponseEntity<String> = renderFlightDistance(PublicLocale.PL)

    private fun renderFlightDistance(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>Flight distance calculator</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "common.straight_line_note"))}</p>
        </section>
        <section class="detail-grid" id="flight-distance-app">
          <div class="card-surface">
            <label><span>From (latitude, longitude)</span><input id="fd-from" value="50.0777, 19.7848" placeholder="50.0777, 19.7848"></label>
            <label><span>To (latitude, longitude)</span><input id="fd-to" value="35.7647, 140.3864" placeholder="35.7647, 140.3864"></label>
            <div class="cta-row">
              <button type="button" id="fd-calc" class="btn-primary">Calculate</button>
              <a class="btn-secondary" href="${loc.pathPrefix}/flight-map">${layout.escapeHtml(i18n.get(loc, "flight_map.h1"))} →</a>
            </div>
          </div>
          <div class="card-surface">
            <div id="fd-result" class="score-big tnum">—</div>
            <p class="micro muted">Computed with Tripventory's WGS-84 great-circle formula. No synthetic schedules or fares.</p>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/flight-distance", "Flight Distance Calculator | Tripventory", "Calculate great-circle flight distance using Tripventory's documented methodology.", includeToolsScript = true), body))
    }

    // --- /flight-map (distinct multi-leg route editor & antimeridian-safe SVG map, R8) ---
    @GetMapping("/flight-map", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightMapEn(): ResponseEntity<String> = renderFlightMap(PublicLocale.EN)

    @GetMapping("/pl/flight-map", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightMapPl(): ResponseEntity<String> = renderFlightMap(PublicLocale.PL)

    private fun renderFlightMap(loc: PublicLocale): ResponseEntity<String> {
        val land = catalogue.mapGeometry.payload.paths.values.joinToString("") { d -> """<path d="$d" class="map-land-static"/>""" }
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "flight_map.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "flight_map.subtitle"))}</p>
        </section>
        <section class="tool-workspace" id="flight-map-app">
          <div class="card-surface toolbar">
            <input id="fm-origin" placeholder="From (e.g. KRK or 50.08,19.78)" aria-label="Origin">
            <input id="fm-dest" placeholder="To (e.g. NRT or 35.76,140.39)" aria-label="Destination">
            <button type="button" id="fm-add" class="btn-primary">Add leg</button>
            <button type="button" id="fm-reverse" class="btn-secondary">Reverse</button>
            <button type="button" id="fm-clear" class="btn-ghost">Clear</button>
            <button type="button" id="fm-export-svg" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.export_svg"))}</button>
          </div>
          <div class="map-panel card-surface">
            <svg id="fm-svg" class="world-svg" viewBox="0 0 1000 500" role="img" aria-label="Multi-leg flight route map">$land<g id="fm-arcs"></g></svg>
            <p id="fm-total" class="small muted tnum">${layout.escapeHtml(i18n.get(loc, "js.fm.empty"))}</p>
          </div>
          <div id="fm-legs" class="list-rows"></div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/flight-map", i18n.get(loc, "flight_map.title"), i18n.get(loc, "flight_map.subtitle"), includeToolsScript = true), body))
    }

    // --- Bingo, Bucket List, Nearby, Quizzes ---
    @GetMapping("/travel-bingo", produces = [MediaType.TEXT_HTML_VALUE])
    fun bingoEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/travel-bingo", "Travel Bingo", "Tap tiles to track your travel moments locally.")

    @GetMapping("/pl/travel-bingo", produces = [MediaType.TEXT_HTML_VALUE])
    fun bingoPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/travel-bingo", "Bingo podróżnicze", "Zaznaczaj pola lokalnie na swoim urządzeniu.")

    @GetMapping("/bucket-list", produces = [MediaType.TEXT_HTML_VALUE])
    fun bucketEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/bucket-list", "Bucket List", "Saved places you want to visit, stored strictly on this device.")

    @GetMapping("/pl/bucket-list", produces = [MediaType.TEXT_HTML_VALUE])
    fun bucketPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/bucket-list", "Lista marzeń", "Miejsca, które chcesz odwiedzić — przechowywane tylko lokalnie.")

    @GetMapping("/nearby", produces = [MediaType.TEXT_HTML_VALUE])
    fun nearbyEn(): ResponseEntity<String> = renderNearby(PublicLocale.EN)

    @GetMapping("/pl/nearby", produces = [MediaType.TEXT_HTML_VALUE])
    fun nearbyPl(): ResponseEntity<String> = renderNearby(PublicLocale.PL)

    private fun renderNearby(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${if (loc == PublicLocale.PL) "Miejsca w pobliżu" else "Nearby places"}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "common.straight_line_note"))}</p>
        </section>
        <section class="card-surface toolbar" id="nearby-app">
          <input id="nb-lat" type="number" step="0.0001" value="41.8902" aria-label="Latitude">
          <input id="nb-lon" type="number" step="0.0001" value="12.4922" aria-label="Longitude">
          <select id="nb-radius" aria-label="Radius"><option value="25">25 km</option><option value="50">50 km</option><option value="100">100 km</option><option value="200" selected>200 km</option></select>
          <button type="button" id="nb-search" class="btn-primary">${layout.escapeHtml(i18n.get(loc, "nav.search.submit"))}</button>
        </section>
        <section class="story-section"><div id="nb-results" class="list-rows"></div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/nearby", "Nearby Places | Tripventory", "Find Tripventory places within 25, 50, 100 or 200 km straight-line distance.", includeToolsScript = true), body))
    }

    @GetMapping("/quiz/flags", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizFlagsEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/quiz/flags", "Flag Quiz", "10-question scored round generated from verified canonical territories.")

    @GetMapping("/pl/quiz/flags", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizFlagsPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/quiz/flags", "Quiz flag", "10 pytań punktowanych z kanonicznego katalogu terytoriów.")

    @GetMapping("/quiz/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizAirportsEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/quiz/airports", "Airport Code Quiz", "10-question scored round from verified IATA airport codes.")

    @GetMapping("/pl/quiz/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizAirportsPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/quiz/airports", "Quiz kodów lotnisk", "10 pytań punktowanych z zweryfikowanych kodów IATA.")

    private fun renderSimpleTool(loc: PublicLocale, path: String, h1: String, desc: String): ResponseEntity<String> {
        val body = """
        <section class="page-head"><h1>${layout.escapeHtml(h1)}</h1><p class="muted">${layout.escapeHtml(desc)}</p></section>
        <section class="story-section card-surface" data-tool-page="${layout.escapeHtml(path)}">
          <div id="tool-mount"></div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, path, "$h1 | Tripventory", desc, includeToolsScript = true), body))
    }

    // --- Achievements ---
    @GetMapping("/achievements", produces = [MediaType.TEXT_HTML_VALUE])
    fun achEn(): ResponseEntity<String> = renderAchievements(PublicLocale.EN)

    @GetMapping("/pl/achievements", produces = [MediaType.TEXT_HTML_VALUE])
    fun achPl(): ResponseEntity<String> = renderAchievements(PublicLocale.PL)

    private fun renderAchievements(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val cards = catalogue.achievements.joinToString("") { a ->
            val t = if (a.thresholds.isNotEmpty()) "Tiers: ${a.thresholds.joinToString(" · ")}" else a.kind
            """<a class="atlas-card compact" href="$pfx/achievements/${a.slug}"><span class="eyebrow">${layout.escapeHtml(a.kind)}</span><h3>${layout.escapeHtml(a.title(loc))}</h3><p class="small muted tnum">${layout.escapeHtml(t)}</p></a>"""
        }
        val body = """<section class="page-head"><h1>Achievements &amp; milestones</h1><p class="muted tnum">${catalogue.achievements.size} achievement families driven by canonical Tripventory sets.</p></section><section class="story-section"><div class="card-grid">$cards</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/achievements", "Achievements & Milestones | Tripventory", "Explore Tripventory achievement ladders and unlock thresholds."), body))
    }

    @GetMapping("/achievements/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun achDetailEn(@PathVariable slug: String): ResponseEntity<String> = renderAchievementDetail(PublicLocale.EN, slug)

    @GetMapping("/pl/achievements/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun achDetailPl(@PathVariable slug: String): ResponseEntity<String> = renderAchievementDetail(PublicLocale.PL, slug)

    private fun renderAchievementDetail(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val a = catalogue.achievementsBySlug[slug] ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not found")
        val pfx = loc.pathPrefix
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), "Achievements" to "$pfx/achievements", a.title(loc) to null))}
          <p class="kicker">${layout.escapeHtml(a.kind)}</p>
          <h1>${layout.escapeHtml(a.title(loc))}</h1>
          <p class="muted">Thresholds: <strong class="tnum">${a.thresholds.joinToString(", ").ifBlank { "Milestone" }}</strong></p>
          <a class="btn-primary" href="/app/">Track progress in app</a>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/achievements/${a.slug}", "${a.title(loc)} — Achievement | Tripventory", "Unlock criteria and thresholds for ${a.title(loc)}."), body))
    }

    private fun okHtml(html: String): ResponseEntity<String> =
        ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(html)
}
