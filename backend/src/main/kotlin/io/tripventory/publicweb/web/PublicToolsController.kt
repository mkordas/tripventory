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
    private fun msg(loc: PublicLocale, key: String, vararg args: Any): String =
        layout.escapeHtml(i18n.get(loc, key, *args))

    // --- Permanent aliases ---
    @GetMapping("/country-counter", "/travel-map")
    fun visitedAliasEn(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).header("Location", "/visited-countries").build()

    @GetMapping("/pl/mapa-krajow")
    fun visitedAliasPl(): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY).header("Location", "/pl/visited-countries").build()

    // --- Visited Countries (A1/A2/A5) ---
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
          <h1>${msg(loc, "visited.h1")}</h1>
          <p class="muted">${msg(loc, "visited.subtitle")}</p>
        </section>
        <section class="tool-workspace" id="visited-countries-app">
          <div class="toolbar card-surface">
            <div class="stat-inline">
              <strong id="vc-count" class="score-big tnum" aria-live="polite">0</strong>
              <span id="vc-denom-wrap" class="muted tnum">/ <span id="vc-denom">$unCount</span> (<span id="vc-pct">0%</span>)</span>
              <span id="vc-stats-status" class="small muted" hidden></span>
              <button type="button" id="vc-stats-retry" class="btn-mini" hidden>${msg(loc, "js.stats.retry")}</button>
            </div>
            <label class="inline-field">
              <span class="small muted">${msg(loc, "countries.definition.label")}</span>
              <select id="vc-definition">
                <option value="UN_193" data-denom="${catalogue.countriesInDefinition(CountryDefinition.UN_193).size}">${msg(loc, "countries.definition.un193")}</option>
                <option value="UN_195" data-denom="${catalogue.countriesInDefinition(CountryDefinition.UN_195).size}">${msg(loc, "countries.definition.un195")}</option>
                <option value="ISO_249" data-denom="${catalogue.countriesInDefinition(CountryDefinition.ISO_249).size}">${msg(loc, "countries.definition.iso249")}</option>
                <option value="EXPANDED_270" data-denom="${catalogue.countries.size}">${msg(loc, "countries.definition.expanded270")}</option>
              </select>
            </label>
            <div class="toolbar-actions">
              <button type="button" id="vc-undo" class="btn-secondary">${msg(loc, "home.selected.undo")}</button>
              <button type="button" id="vc-redo" class="btn-secondary">${msg(loc, "visited.redo")}</button>
              <button type="button" id="vc-export-png" class="btn-primary">${msg(loc, "visited.export_png")}</button>
              <button type="button" id="vc-export-svg" class="btn-secondary">${msg(loc, "visited.export_svg")}</button>
              <button type="button" id="vc-save-account" class="btn-secondary">${msg(loc, "home.selected.save")}</button>
              <button type="button" id="vc-clear" class="btn-ghost">${msg(loc, "visited.clear")}</button>
            </div>
          </div>
          <p id="vc-out-of-def" class="micro muted" hidden></p>
          <div id="guest-merge-panel" class="card-surface merge-panel" hidden>
            <h2>${msg(loc, "js.merge.title")}</h2>
            <p class="small muted">${msg(loc, "js.merge.signin_note")}</p>
            <div id="guest-merge-status" class="small merge-status" role="status" aria-live="polite"></div>
            <div id="guest-merge-diff" class="merge-diff" hidden></div>
            <label id="guest-merge-optin-row" class="check-row" hidden>
              <input type="checkbox" id="guest-merge-optin">
              <span>${msg(loc, "js.merge.optin_label")}</span>
            </label>
            <div class="cta-row">
              <button type="button" id="guest-merge-preview-btn" class="btn-secondary">${msg(loc, "js.merge.preview_cta")}</button>
              <button type="button" id="guest-merge-confirm-btn" class="btn-primary" hidden>${msg(loc, "js.merge.confirm_cta")}</button>
              <button type="button" id="guest-merge-retry-btn" class="btn-primary" hidden>${msg(loc, "js.merge.retry_cta")}</button>
              <button type="button" id="guest-merge-clear-saved-btn" class="btn-secondary" hidden>${msg(loc, "js.merge.clear_saved_cta")}</button>
              <a id="guest-merge-signin-link" class="btn-secondary" href="/app/" hidden>${msg(loc, "js.merge.signin_cta")}</a>
              <button type="button" id="guest-merge-cancel-btn" class="btn-ghost">${msg(loc, "js.merge.discard_cta")}</button>
            </div>
          </div>
          <div class="map-panel card-surface">
            <svg id="vc-world-map" class="world-svg" viewBox="0 0 1000 500" role="group" aria-label="${msg(loc, "js.vc.map_aria")}">$mapPaths</svg>
            <p class="micro muted">${msg(loc, "visited.storage_note")}</p>
          </div>
          <div class="card-surface paste-box">
            <label for="vc-paste-input" class="small"><strong>${msg(loc, "home.selector.paste")}</strong></label>
            <textarea id="vc-paste-input" rows="2" placeholder="${msg(loc, "visited.paste_placeholder")}"></textarea>
            <div class="cta-row">
              <button type="button" id="vc-paste-btn" class="btn-secondary">${msg(loc, "visited.paste_apply")}</button>
              <a class="btn-primary" href="$pfx/fingerprint">${msg(loc, "fingerprint.h1")} →</a>
              <a class="btn-secondary" href="$pfx/travel-card">${msg(loc, "travel_card.h1")}</a>
              <a class="btn-ghost" href="$pfx/compare">${msg(loc, "compare.h1")}</a>
            </div>
            <div id="vc-paste-preview" class="paste-preview" hidden></div>
          </div>
          <div class="card-surface">
            <input type="search" id="vc-filter" placeholder="${msg(loc, "nav.search.placeholder")}" aria-label="${msg(loc, "js.vc.filter_aria")}">
            $checklistHtml
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/visited-countries", i18n.get(loc, "visited.title"), i18n.get(loc, "visited.subtitle"), includeMapScript = true), body))
    }

    // --- /fingerprint: Interactive personal silhouette composition (A5/A6 R4) ---
    @GetMapping("/fingerprint", produces = [MediaType.TEXT_HTML_VALUE])
    fun fingerprintEn(): ResponseEntity<String> = renderFingerprint(PublicLocale.EN)

    @GetMapping("/pl/fingerprint", produces = [MediaType.TEXT_HTML_VALUE])
    fun fingerprintPl(): ResponseEntity<String> = renderFingerprint(PublicLocale.PL)

    private fun renderFingerprint(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "fingerprint.h1") to null))}
          <h1>${msg(loc, "fingerprint.h1")}</h1>
          <p class="muted">${msg(loc, "fingerprint.subtitle")}</p>
        </section>
        <section class="detail-grid" id="fingerprint-app" data-mode="fingerprint">
          <div class="card-surface fp-frame">
            <div id="fp-live-badge" class="badge-preview">${msg(loc, "js.fp.empty")}</div>
            <svg id="fp-dynamic-svg" class="fp-svg" viewBox="0 0 400 400" role="img" aria-label="${msg(loc, "js.studio.fp_aria")}"></svg>
            <p id="fp-legend" class="micro muted" hidden></p>
          </div>
          <div class="card-surface">
            <h2 id="fp-count-heading" class="tnum">0</h2>
            <p class="muted small" id="fp-summary">${msg(loc, "js.fp.empty")}</p>
            <div id="fp-error-row" class="cta-row" hidden>
              <span id="fp-error-msg" class="small muted"></span>
              <button type="button" id="fp-retry-btn" class="btn-mini">${msg(loc, "js.stats.retry")}</button>
            </div>
            <div class="cta-row">
              <button type="button" id="fp-export-svg" class="btn-primary">${msg(loc, "visited.export_svg")}</button>
              <button type="button" id="fp-export-png" class="btn-secondary">${msg(loc, "visited.export_png")}</button>
              <a class="btn-secondary" href="$pfx/travel-card">${msg(loc, "travel_card.h1")} →</a>
              <a class="btn-ghost" href="$pfx/visited-countries">${msg(loc, "visited.h1")}</a>
            </div>
            <p class="micro muted" style="margin-top:12px">${msg(loc, "js.studio.fp_note")}</p>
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
          <h1>${msg(loc, "travel_card.h1")}</h1>
          <p class="muted">${msg(loc, "travel_card.subtitle")}</p>
        </section>
        <section class="detail-grid" id="social-studio-app" data-mode="poster">
          <div class="card-surface studio-controls">
            <label><span>${msg(loc, "js.studio.theme")}</span><select id="studio-theme">$themeOptions</select></label>
            <label><span>${msg(loc, "js.studio.format")}</span>
              <select id="studio-size">
                <option value="1080x1350">${msg(loc, "js.studio.format_portrait")}</option>
                <option value="1080x1920">${msg(loc, "js.studio.format_story")}</option>
                <option value="1080x1080">${msg(loc, "js.studio.format_square")}</option>
              </select>
            </label>
            <label><span>${msg(loc, "js.studio.display_name")}</span><input type="text" id="studio-name" maxlength="40" placeholder="${msg(loc, "js.studio.name_placeholder")}"></label>
            <label class="check-row"><input type="checkbox" id="studio-show-stats" checked><span>${msg(loc, "js.studio.show_stats")}</span></label>
            <div id="fp-error-row" class="cta-row" hidden>
              <span id="fp-error-msg" class="small muted"></span>
              <button type="button" id="fp-retry-btn" class="btn-mini">${msg(loc, "js.stats.retry")}</button>
            </div>
            <div class="cta-row">
              <button type="button" id="studio-export-png" class="btn-primary">${msg(loc, "visited.export_png")}</button>
              <button type="button" id="studio-export-svg" class="btn-secondary">${msg(loc, "visited.export_svg")}</button>
            </div>
            <a id="studio-start" class="btn-secondary" href="${loc.pathPrefix}/visited-countries">${msg(loc, "visited.h1")}</a>
            <p id="studio-status" class="micro muted">${msg(loc, "js.studio.note")}</p>
          </div>
          <div class="card-surface fp-frame" id="studio-preview">
            <svg id="fp-dynamic-svg" class="fp-svg" viewBox="0 0 400 400" role="img" aria-label="${msg(loc, "js.studio.card_aria")}"></svg>
            <p id="fp-legend" class="micro muted" hidden></p>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/travel-card", i18n.get(loc, "travel_card.title"), i18n.get(loc, "travel_card.subtitle"), includeMapScript = true), body))
    }

    // --- Compare (A3 local compute + A4 real revocable invitations + pure-JS QR) ---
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
          <h1>${msg(loc, "compare.h1")}</h1>
          <p class="muted">${msg(loc, "compare.subtitle")}</p>
        </section>
        <div id="cmp-legacy-banner" class="card-surface" style="margin-bottom:16px" hidden>
          <p class="small">${msg(loc, "js.compare.legacy_notice")}</p>
          <div class="cta-row">
            <button type="button" id="cmp-legacy-import" class="btn-secondary">${msg(loc, "js.compare.legacy_import")}</button>
            <button type="button" id="cmp-legacy-dismiss" class="btn-ghost">${msg(loc, "js.compare.legacy_dismiss")}</button>
          </div>
        </div>
        <div id="cmp-invite-banner" class="card-surface" style="margin-bottom:16px" hidden>
          <p id="cmp-invite-banner-text" class="small" role="status" aria-live="polite"></p>
        </div>
        <section class="detail-grid" id="compare-app">
          <div class="card-surface">
            <label><span>${msg(loc, "countries.definition.label")}</span>
              <select id="cmp-def">
                <option value="UN_193">${msg(loc, "countries.definition.un193")}</option>
                <option value="UN_195">${msg(loc, "countries.definition.un195")}</option>
                <option value="ISO_249">${msg(loc, "countries.definition.iso249")}</option>
                <option value="EXPANDED_270">${msg(loc, "countries.definition.expanded270")}</option>
              </select>
            </label>
            <label><span>${msg(loc, "js.compare.traveller_a")}</span><textarea id="cmp-a" rows="3" placeholder="${msg(loc, "js.compare.example_a")}"></textarea></label>
            <label><span>${msg(loc, "js.compare.traveller_b")}</span><textarea id="cmp-b" rows="3" placeholder="${msg(loc, "js.compare.example_b")}"></textarea></label>
            <div class="cta-row">
              <button type="button" id="cmp-run" class="btn-primary">${msg(loc, "js.compare.run")}</button>
              <button type="button" id="cmp-example" class="btn-ghost" disabled>${msg(loc, "js.compare.example")}</button>
            </div>
            <p class="micro muted">${msg(loc, "js.compare.both_note")}</p>
          </div>
          <div class="card-surface" id="cmp-output">
            <div class="stat-row">
              <div class="stat-pill" style="border-color:var(--gold)"><span class="small muted">${msg(loc, "js.compare.a_only")}</span><strong id="cmp-only-a" class="tnum">—</strong></div>
              <div class="stat-pill" style="border-color:var(--emerald)"><span class="small muted">${msg(loc, "js.compare.both")}</span><strong id="cmp-inter" class="tnum">—</strong></div>
              <div class="stat-pill" style="border-color:var(--glacier)"><span class="small muted">${msg(loc, "js.compare.b_only")}</span><strong id="cmp-only-b" class="tnum">—</strong></div>
              <div class="stat-pill"><span class="small muted">${msg(loc, "js.compare.union")}</span><strong id="cmp-union" class="tnum">—</strong></div>
            </div>
            <p id="cmp-lists" class="small muted"></p>
            <p id="cmp-unknown" class="small" style="color:#FFB96D" hidden></p>
            <hr class="sep">
            <div class="invite-box" id="cmp-invite-section">
              <h3>${msg(loc, "js.compare.invite_heading")}</h3>
              <p id="cmp-invite-disclosure" class="micro muted"></p>
              <div class="cta-row">
                <button type="button" id="cmp-create-invite" class="btn-secondary">${msg(loc, "js.compare.create_invite")}</button>
              </div>
              <p id="cmp-invite-status" class="small muted" role="status" aria-live="polite"></p>
              <div id="cmp-invite-list-wrap" hidden style="margin-top:12px">
                <h4 class="small muted">${msg(loc, "js.compare.invite_list_heading")}</h4>
                <div id="cmp-invite-list" class="invite-list"></div>
              </div>
            </div>
          </div>
        </section>
        <section class="map-panel card-surface">
          <svg id="cmp-map" class="world-svg" viewBox="0 0 1000 500" role="img" aria-label="${msg(loc, "js.compare.map_aria")}">
            <defs>
              <pattern id="pat-a" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(45)"><rect width="6" height="6" fill="#D9B978" fill-opacity="0.72"/><line x1="0" y1="0" x2="0" y2="6" stroke="#08111F" stroke-width="1"/></pattern>
              <pattern id="pat-b" width="6" height="6" patternUnits="userSpaceOnUse" patternTransform="rotate(-45)"><rect width="6" height="6" fill="#78C9F5" fill-opacity="0.72"/><line x1="0" y1="0" x2="0" y2="6" stroke="#08111F" stroke-width="1"/></pattern>
              <pattern id="pat-both" width="6" height="6" patternUnits="userSpaceOnUse"><rect width="6" height="6" fill="#32C49A" fill-opacity="0.88"/><circle cx="3" cy="3" r="1" fill="#08111F"/></pattern>
            </defs>
            $mapPaths
          </svg>
        </section>
        """.trimIndent()
        return okHtml(
            layout.render(
                PublicPageMeta(
                    loc, "/compare",
                    i18n.get(loc, "compare.title"),
                    i18n.get(loc, "compare.subtitle"),
                    includeToolsScript = true,
                    includeQrScript = true,
                    referrerPolicy = "no-referrer",
                ),
                body,
            )
        )
    }

    // --- Where Next (A3 local compute + R5 preview vs personal badge) ---
    @GetMapping("/where-next", produces = [MediaType.TEXT_HTML_VALUE])
    fun whereNextEn(): ResponseEntity<String> = renderWhereNext(PublicLocale.EN)

    @GetMapping("/pl/where-next", produces = [MediaType.TEXT_HTML_VALUE])
    fun whereNextPl(): ResponseEntity<String> = renderWhereNext(PublicLocale.PL)

    private fun renderWhereNext(loc: PublicLocale): ResponseEntity<String> {
        val slots = catalogue.whereNext(emptySet(), emptySet(), 0)
        val cards = slots.joinToString("") { s ->
            val p = s.place ?: return@joinToString ""
            val title = i18n.get(loc, "js.wn.${s.slot}")
            """<div class="atlas-card"><span class="eyebrow">${layout.escapeHtml(title)}</span><h3><a href="${loc.pathPrefix}/places/${p.slug}">${layout.escapeHtml(p.name(loc))}</a></h3><p class="small muted">${layout.escapeHtml(if (loc == PublicLocale.PL) s.reasonPl else s.reasonEn)}</p><button type="button" class="btn-mini" data-wn-exclude="${p.slug}">${msg(loc, "js.wn.exclude")}</button></div>"""
        }
        val body = """
        <section class="page-head compact-start-head">
          <div class="cta-row"><span id="wn-mode-badge" class="badge-preview">${msg(loc, "js.wn.preview_badge")}</span></div>
          <h1>${msg(loc, "where_next.h1")}</h1>
          <p class="muted">${msg(loc, "where_next.subtitle")}</p>
        </section>
        <section class="story-section compact-start-content" id="where-next-app">
          <div class="cta-row recommendation-actions">
            <button type="button" id="wn-refresh" class="btn-primary">${msg(loc, "js.wn.refresh")}</button>
            <button type="button" id="wn-reset" class="btn-ghost">${msg(loc, "js.wn.reset")}</button>
          </div>
          <div class="card-grid" id="wn-results">$cards</div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/where-next", i18n.get(loc, "where_next.title"), i18n.get(loc, "where_next.subtitle"), includeToolsScript = true), body))
    }

    // --- Travel DNA (A3 local compute) ---
    @GetMapping("/travel-personality", produces = [MediaType.TEXT_HTML_VALUE])
    fun dnaEn(): ResponseEntity<String> = renderDna(PublicLocale.EN)

    @GetMapping("/pl/travel-personality", produces = [MediaType.TEXT_HTML_VALUE])
    fun dnaPl(): ResponseEntity<String> = renderDna(PublicLocale.PL)

    private fun renderDna(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head compact-start-head">
          <h1>${msg(loc, "dna.h1")}</h1>
          <p class="muted">${msg(loc, "dna.subtitle")}</p>
        </section>
        <section class="story-section compact-start-content" id="dna-app">
          <div id="dna-results" class="card-grid">
            <div class="atlas-card"><h3>${msg(loc, "js.dna.empty")}</h3>
              <div class="dna-example"><strong>${msg(loc, "js.dna.example")}</strong><p class="small">${msg(loc, "js.dna.example_note")}</p></div><a class="btn-primary" href="${loc.pathPrefix}/visited-countries">${msg(loc, "visited.h1")}</a></div>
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

    private fun toolIcon(path: String): String {
        val lines = when (path) {
            "/visited-countries" -> "M3 5l6-2 6 2 6-2v16l-6 2-6-2-6 2zM9 3v16m6-14v16"
            "/fingerprint" -> "M3 12a9 9 0 1 1 18 0v3M6 17v-5a6 6 0 0 1 12 0v7M9 20v-8a3 3 0 1 1 6 0v9m-3-9v7"
            "/travel-card" -> "M4 2h16v20H4zM4 16l6-7 4 5 2-2 4 4M8 19h8"
            "/compare" -> "M15 12a6 6 0 1 1-12 0 6 6 0 1 1 12 0M21 12a6 6 0 1 1-12 0 6 6 0 1 1 12 0"
            "/where-next" -> "M3 11l18-8-8 18-2-8z"
            "/travel-personality" -> "M6 2c0 12 12 8 12 20M18 2C18 14 6 10 6 22M7 5h10M7 19h10"
            "/flight-distance" -> "M3 15L15 3l6 6L9 21zM12 6l3 3M9 9l2 2m-5 1 3 3"
            "/flight-map" -> "M2 16Q12-4 22 16M2 19h4m12 0h4"
            "/travel-bingo" -> "M3 3h18v18H3zM9 3v18m6-18v18M3 9h18M3 15h18"
            "/bucket-list" -> "M3 6l2 2 4-5M3 15l2 2 4-5M12 7h9m-9 9h9"
            "/nearby" -> "M12 22S4 14 4 10a8 8 0 1 1 16 0c0 4-8 12-8 12M15 10a3 3 0 1 1-6 0 3 3 0 1 1 6 0"
            "/quiz/flags" -> "M5 22V3h14l-3 5 3 5H5"
            else -> "M12 2v19M3 13l9-6 9 6M8 22l4-3 4 3"
        }
        return """<svg aria-hidden="true" width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="var(--gold)" stroke-width="1.5" stroke-linejoin="round" stroke-linecap="round"><path d="$lines"/></svg>"""
    }

    private fun renderToolsHub(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val items = listOf(
            "/visited-countries" to i18n.get(loc, "visited.h1"),
            "/fingerprint" to i18n.get(loc, "fingerprint.h1"),
            "/travel-card" to i18n.get(loc, "travel_card.h1"),
            "/compare" to i18n.get(loc, "compare.h1"),
            "/where-next" to i18n.get(loc, "where_next.h1"),
            "/travel-personality" to i18n.get(loc, "dna.h1"),
            "/flight-distance" to i18n.get(loc, "js.fd.title"),
            "/flight-map" to i18n.get(loc, "flight_map.h1"),
            "/travel-bingo" to i18n.get(loc, "js.bingo.title"),
            "/bucket-list" to i18n.get(loc, "js.bucket.title"),
            "/nearby" to i18n.get(loc, "js.nearby.title"),
            "/quiz/flags" to i18n.get(loc, "js.quiz.flags.title"),
            "/quiz/airports" to i18n.get(loc, "js.quiz.airports.title"),
        ).joinToString("") { (path, title) ->
            """<a class="atlas-card compact" href="$pfx$path">${toolIcon(path)}<h3>${layout.escapeHtml(title)}</h3><span class="quiet-link small">${msg(loc, "common.open")} →</span></a>"""
        }
        val body = """<section class="page-head"><h1>${msg(loc, "tools.h1")}</h1><p class="muted">${msg(loc, "tools.subtitle")}</p></section><section class="story-section"><div class="card-grid">$items</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/tools", i18n.get(loc, "tools.title"), i18n.get(loc, "tools.subtitle")), body))
    }

    // --- /flight-distance (A3 local WGS-84 great-circle compute) ---
    @GetMapping("/flight-distance", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightDistEn(): ResponseEntity<String> = renderFlightDistance(PublicLocale.EN)

    @GetMapping("/pl/flight-distance", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightDistPl(): ResponseEntity<String> = renderFlightDistance(PublicLocale.PL)

    private fun renderFlightDistance(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${msg(loc, "js.fd.title")}</h1>
          <p class="muted">${msg(loc, "common.straight_line_note")}</p>
        </section>
        <section class="detail-grid" id="flight-distance-app">
          <div class="card-surface">
            <label><span>${msg(loc, "js.fd.from_label")}</span><input id="fd-from" value="50.0777, 19.7848" placeholder="50.0777, 19.7848"></label>
            <label><span>${msg(loc, "js.fd.to_label")}</span><input id="fd-to" value="35.7647, 140.3864" placeholder="35.7647, 140.3864"></label>
            <div class="cta-row">
              <button type="button" id="fd-calc" class="btn-primary">${msg(loc, "js.fd.calc")}</button>
              <a class="btn-secondary" href="${loc.pathPrefix}/flight-map">${msg(loc, "flight_map.h1")} →</a>
            </div>
          </div>
          <div class="card-surface">
            <div id="fd-result" class="score-big tnum" aria-live="polite">—</div>
            <p class="micro muted">${msg(loc, "js.fd.note")}</p>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/flight-distance", "${i18n.get(loc, "js.fd.title")} | Tripventory", i18n.get(loc, "common.straight_line_note"), includeToolsScript = true), body))
    }

    // --- /flight-map ---
    @GetMapping("/flight-map", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightMapEn(): ResponseEntity<String> = renderFlightMap(PublicLocale.EN)

    @GetMapping("/pl/flight-map", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightMapPl(): ResponseEntity<String> = renderFlightMap(PublicLocale.PL)

    private fun renderFlightMap(loc: PublicLocale): ResponseEntity<String> {
        val land = catalogue.mapGeometry.payload.paths.values.joinToString("") { d -> """<path d="$d" class="map-land-static"/>""" }
        val body = """
        <section class="page-head">
          <h1>${msg(loc, "flight_map.h1")}</h1>
          <p class="muted">${msg(loc, "flight_map.subtitle")}</p>
        </section>
        <section class="tool-workspace" id="flight-map-app">
          <div class="card-surface toolbar">
            <input id="fm-origin" placeholder="${msg(loc, "js.fm.origin_placeholder")}" aria-label="${msg(loc, "js.fm.origin_aria")}">
            <input id="fm-dest" placeholder="${msg(loc, "js.fm.dest_placeholder")}" aria-label="${msg(loc, "js.fm.dest_aria")}">
            <button type="button" id="fm-add" class="btn-primary">${msg(loc, "js.fm.add")}</button>
            <button type="button" id="fm-example" class="btn-secondary">${msg(loc, "js.fm.example")}</button>
            <button type="button" id="fm-reverse" class="btn-secondary">${msg(loc, "js.fm.reverse")}</button>
            <button type="button" id="fm-clear" class="btn-ghost">${msg(loc, "js.fm.clear")}</button>
            <button type="button" id="fm-export-svg" class="btn-secondary">${msg(loc, "visited.export_svg")}</button>
          </div>
          <div class="map-panel card-surface">
            <svg id="fm-svg" class="world-svg" viewBox="0 0 1000 500" role="img" aria-label="${msg(loc, "js.fm.map_aria")}">$land<g id="fm-arcs"></g></svg>
            <p id="fm-total" class="small muted tnum">${msg(loc, "js.fm.empty")}</p>
          </div>
          <div id="fm-legs" class="list-rows"></div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/flight-map", i18n.get(loc, "flight_map.title"), i18n.get(loc, "flight_map.subtitle"), includeToolsScript = true), body))
    }

    // --- Bingo, Bucket List, Nearby (A3 local compute + opt-in geolocation), Quizzes ---
    @GetMapping("/travel-bingo", produces = [MediaType.TEXT_HTML_VALUE])
    fun bingoEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/travel-bingo", i18n.get(PublicLocale.EN, "js.bingo.title"), i18n.get(PublicLocale.EN, "js.bingo.subtitle"))

    @GetMapping("/pl/travel-bingo", produces = [MediaType.TEXT_HTML_VALUE])
    fun bingoPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/travel-bingo", i18n.get(PublicLocale.PL, "js.bingo.title"), i18n.get(PublicLocale.PL, "js.bingo.subtitle"))

    @GetMapping("/bucket-list", produces = [MediaType.TEXT_HTML_VALUE])
    fun bucketEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/bucket-list", i18n.get(PublicLocale.EN, "js.bucket.title"), i18n.get(PublicLocale.EN, "js.bucket.subtitle"))

    @GetMapping("/pl/bucket-list", produces = [MediaType.TEXT_HTML_VALUE])
    fun bucketPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/bucket-list", i18n.get(PublicLocale.PL, "js.bucket.title"), i18n.get(PublicLocale.PL, "js.bucket.subtitle"))

    @GetMapping("/nearby", produces = [MediaType.TEXT_HTML_VALUE])
    fun nearbyEn(): ResponseEntity<String> = renderNearby(PublicLocale.EN)

    @GetMapping("/pl/nearby", produces = [MediaType.TEXT_HTML_VALUE])
    fun nearbyPl(): ResponseEntity<String> = renderNearby(PublicLocale.PL)

    private fun renderNearby(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${msg(loc, "js.nearby.title")}</h1>
          <p class="muted">${msg(loc, "common.straight_line_note")}</p>
        </section>
        <section class="card-surface toolbar" id="nearby-app">
          <input id="nb-lat" type="number" step="0.0001" value="41.8902" aria-label="${msg(loc, "js.nearby.lat_label")}">
          <input id="nb-lon" type="number" step="0.0001" value="12.4922" aria-label="${msg(loc, "js.nearby.lon_label")}">
          <select id="nb-radius" aria-label="${msg(loc, "js.nearby.radius_label")}"><option value="25">25 km</option><option value="50">50 km</option><option value="100">100 km</option><option value="200" selected>200 km</option></select>
          <button type="button" id="nb-search" class="btn-primary">${msg(loc, "nav.search.submit")}</button>
          <button type="button" id="nb-locate" class="btn-secondary">${msg(loc, "js.nearby.use_location")}</button>
        </section>
        <p id="nb-status" class="small muted" role="status" aria-live="polite"></p>
        <section class="story-section"><div id="nb-results" class="list-rows"></div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/nearby", "${i18n.get(loc, "js.nearby.title")} | Tripventory", i18n.get(loc, "common.straight_line_note"), includeToolsScript = true), body))
    }

    @GetMapping("/quiz/flags", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizFlagsEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/quiz/flags", i18n.get(PublicLocale.EN, "js.quiz.flags.title"), i18n.get(PublicLocale.EN, "js.quiz.flags.subtitle"))

    @GetMapping("/pl/quiz/flags", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizFlagsPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/quiz/flags", i18n.get(PublicLocale.PL, "js.quiz.flags.title"), i18n.get(PublicLocale.PL, "js.quiz.flags.subtitle"))

    @GetMapping("/quiz/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizAirportsEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/quiz/airports", i18n.get(PublicLocale.EN, "js.quiz.airports.title"), i18n.get(PublicLocale.EN, "js.quiz.airports.subtitle"))

    @GetMapping("/pl/quiz/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizAirportsPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/quiz/airports", i18n.get(PublicLocale.PL, "js.quiz.airports.title"), i18n.get(PublicLocale.PL, "js.quiz.airports.subtitle"))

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
            val t = if (a.thresholds.isNotEmpty()) i18n.get(loc, "js.ach.tiers", a.thresholds.joinToString(" · ")) else a.kind
            """<a class="atlas-card compact" href="$pfx/achievements/${a.slug}"><span class="eyebrow">${layout.escapeHtml(a.kind)}</span><h3>${layout.escapeHtml(a.title(loc))}</h3><p class="small muted tnum">${layout.escapeHtml(t)}</p></a>"""
        }
        val body = """<section class="page-head"><h1>${msg(loc, "js.ach.h1")}</h1><p class="muted tnum">${msg(loc, "js.ach.subtitle", catalogue.achievements.size)}</p></section><section class="story-section"><div class="card-grid">$cards</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/achievements", "${i18n.get(loc, "js.ach.h1")} | Tripventory", i18n.get(loc, "js.ach.subtitle", catalogue.achievements.size)), body))
    }

    @GetMapping("/achievements/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun achDetailEn(@PathVariable slug: String): ResponseEntity<String> = renderAchievementDetail(PublicLocale.EN, slug)

    @GetMapping("/pl/achievements/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun achDetailPl(@PathVariable slug: String): ResponseEntity<String> = renderAchievementDetail(PublicLocale.PL, slug)

    private fun renderAchievementDetail(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val a = catalogue.achievementsBySlug[slug] ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not found")
        val pfx = loc.pathPrefix
        val thresholds = a.thresholds.joinToString(", ").ifBlank { i18n.get(loc, "js.ach.milestone") }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "js.ach.h1") to "$pfx/achievements", a.title(loc) to null))}
          <p class="kicker">${layout.escapeHtml(a.kind)}</p>
          <h1>${layout.escapeHtml(a.title(loc))}</h1>
          <p class="muted">${msg(loc, "js.ach.thresholds", thresholds)}</p>
          <a class="btn-primary" href="/app/">${msg(loc, "js.ach.track_app")}</a>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/achievements/${a.slug}", "${a.title(loc)} | Tripventory", i18n.get(loc, "js.ach.thresholds", thresholds)), body))
    }

    private fun okHtml(html: String): ResponseEntity<String> =
        ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(html)
}
