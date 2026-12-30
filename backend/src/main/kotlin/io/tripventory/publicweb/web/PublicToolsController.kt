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

    // --- Visited Countries ---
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
              <button type="button" id="vc-clear" class="btn-ghost">${layout.escapeHtml(i18n.get(loc, "visited.clear"))}</button>
            </div>
          </div>
          <div class="map-panel card-surface">
            <svg id="vc-world-map" class="world-svg" viewBox="0 0 1000 500" role="group" aria-label="Visited countries interactive SVG map">$mapPaths</svg>
            <p class="micro muted">${layout.escapeHtml(i18n.get(loc, "visited.storage_note"))} · Zero WebGL required.</p>
          </div>
          <div class="card-surface paste-box">
            <label for="vc-paste-input" class="small"><strong>${layout.escapeHtml(i18n.get(loc, "home.selector.paste"))}</strong></label>
            <textarea id="vc-paste-input" rows="2" placeholder="${layout.escapeHtml(i18n.get(loc, "visited.paste_placeholder"))}"></textarea>
            <div class="cta-row">
              <button type="button" id="vc-paste-btn" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.paste_apply"))}</button>
              <a class="btn-primary" href="$pfx/fingerprint">${layout.escapeHtml(i18n.get(loc, "fingerprint.h1"))} →</a>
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

    // --- Fingerprint & Travel Card Studio ---
    @GetMapping("/fingerprint", produces = [MediaType.TEXT_HTML_VALUE])
    fun fingerprintEn(): ResponseEntity<String> = renderStudio(PublicLocale.EN, "/fingerprint")

    @GetMapping("/pl/fingerprint", produces = [MediaType.TEXT_HTML_VALUE])
    fun fingerprintPl(): ResponseEntity<String> = renderStudio(PublicLocale.PL, "/fingerprint")

    @GetMapping("/travel-card", produces = [MediaType.TEXT_HTML_VALUE])
    fun travelCardEn(): ResponseEntity<String> = renderStudio(PublicLocale.EN, "/travel-card")

    @GetMapping("/pl/travel-card", produces = [MediaType.TEXT_HTML_VALUE])
    fun travelCardPl(): ResponseEntity<String> = renderStudio(PublicLocale.PL, "/travel-card")

    private fun renderStudio(loc: PublicLocale, logicalPath: String): ResponseEntity<String> {
        val themes = listOf(
            "Champagne Gold", "Arctic", "Midnight", "Vintage Explorer", "Passport", "Minimal",
            "Travel DNA", "Boarding Pass", "Museum", "Wrapped", "Couple Edition", "World Collector",
        )
        val themeOptions = themes.joinToString("") { """<option value="${layout.escapeHtml(it.lowercase().replace(' ', '-'))}">${layout.escapeHtml(it)}</option>""" }
        val fpSvg = catalogue.mapGeometry.fingerprintPreviewSvg(listOf("POL", "ITA", "FRA", "ESP", "JPN", "ISL", "NOR", "USA"))
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "fingerprint.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "fingerprint.subtitle"))}</p>
        </section>
        <section class="detail-grid" id="social-studio-app">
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
            <div class="cta-row">
              <button type="button" id="studio-export-png" class="btn-primary">${layout.escapeHtml(i18n.get(loc, "visited.export_png"))}</button>
              <button type="button" id="studio-export-svg" class="btn-secondary">${layout.escapeHtml(i18n.get(loc, "visited.export_svg"))}</button>
            </div>
            <p class="micro muted">Free basic export before any signup request. Rendered locally on your device.</p>
          </div>
          <div class="card-surface fp-frame" id="studio-preview">$fpSvg</div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, logicalPath, i18n.get(loc, "fingerprint.title"), i18n.get(loc, "fingerprint.subtitle"), includeMapScript = true), body))
    }

    // --- Compare ---
    @GetMapping("/compare", produces = [MediaType.TEXT_HTML_VALUE])
    fun compareEn(): ResponseEntity<String> = renderCompare(PublicLocale.EN)

    @GetMapping("/pl/compare", produces = [MediaType.TEXT_HTML_VALUE])
    fun comparePl(): ResponseEntity<String> = renderCompare(PublicLocale.PL)

    private fun renderCompare(loc: PublicLocale): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "compare.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "compare.subtitle"))}</p>
        </section>
        <section class="detail-grid" id="compare-app">
          <div class="card-surface">
            <label><span>Traveller A (ISO codes, comma-separated)</span><textarea id="cmp-a" rows="3" placeholder="POL, ITA, FRA, ESP, JPN"></textarea></label>
            <label><span>Traveller B (ISO codes, comma-separated)</span><textarea id="cmp-b" rows="3" placeholder="POL, DEU, ITA, USA, BRA"></textarea></label>
            <div class="cta-row"><button type="button" id="cmp-run" class="btn-primary">Compare</button></div>
            <p class="micro muted">Data stays local until you explicitly export or share. "Both visited" never implies you travelled together.</p>
          </div>
          <div class="card-surface" id="cmp-output">
            <div class="stat-row">
              <div class="stat-pill" style="border-color:var(--gold)"><span class="small muted">A only</span><strong id="cmp-only-a" class="tnum">—</strong></div>
              <div class="stat-pill" style="border-color:var(--emerald)"><span class="small muted">Both visited</span><strong id="cmp-inter" class="tnum">—</strong></div>
              <div class="stat-pill" style="border-color:var(--glacier)"><span class="small muted">B only</span><strong id="cmp-only-b" class="tnum">—</strong></div>
              <div class="stat-pill"><span class="small muted">Combined</span><strong id="cmp-union" class="tnum">—</strong></div>
            </div>
            <div id="cmp-lists" class="small muted"></div>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/compare", i18n.get(loc, "compare.title"), i18n.get(loc, "compare.subtitle"), includeToolsScript = true), body))
    }

    // --- Where Next & Travel DNA ---
    @GetMapping("/where-next", produces = [MediaType.TEXT_HTML_VALUE])
    fun whereNextEn(): ResponseEntity<String> = renderWhereNext(PublicLocale.EN)

    @GetMapping("/pl/where-next", produces = [MediaType.TEXT_HTML_VALUE])
    fun whereNextPl(): ResponseEntity<String> = renderWhereNext(PublicLocale.PL)

    private fun renderWhereNext(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val top = catalogue.places.take(3)
        val cards = listOf("Something familiar", "Something different", "Something extraordinary").mapIndexed { idx, label ->
            val p = top.getOrNull(idx)
            if (p == null) "" else """<a class="atlas-card" href="$pfx/places/${p.slug}"><span class="eyebrow">$label</span><h3>${layout.escapeHtml(p.name(loc))}</h3><p class="small muted">${layout.escapeHtml(p.description(loc).orEmpty().take(120))}</p></a>"""
        }.joinToString("")
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "where_next.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "where_next.subtitle"))}</p>
        </section>
        <section class="story-section" id="where-next-app">
          <div class="card-grid" id="wn-results">$cards</div>
          <div class="cta-row"><button type="button" id="wn-refresh" class="btn-secondary">Refresh from my selected countries</button></div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/where-next", i18n.get(loc, "where_next.title"), i18n.get(loc, "where_next.subtitle"), includeToolsScript = true), body))
    }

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
            <div class="atlas-card"><h3>Select countries first</h3><p class="muted small">Open the Visited Countries Map to compute your deterministic Travel DNA archetypes locally.</p><a class="btn-primary" href="${loc.pathPrefix}/visited-countries">Open map</a></div>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/travel-personality", i18n.get(loc, "dna.title"), i18n.get(loc, "dna.subtitle"), includeToolsScript = true), body))
    }

    // --- Tools hub + calculators + quizzes ---
    @GetMapping("/tools", produces = [MediaType.TEXT_HTML_VALUE])
    fun toolsEn(): ResponseEntity<String> = renderToolsHub(PublicLocale.EN)

    @GetMapping("/pl/tools", produces = [MediaType.TEXT_HTML_VALUE])
    fun toolsPl(): ResponseEntity<String> = renderToolsHub(PublicLocale.PL)

    private fun renderToolsHub(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val items = listOf(
            "/visited-countries" to "Visited Countries Map",
            "/fingerprint" to "Travel Fingerprint & Social Studio",
            "/compare" to "Compare Our Worlds",
            "/where-next" to "Where Next",
            "/travel-personality" to "Travel DNA",
            "/flight-distance" to "Flight Distance Calculator",
            "/flight-map" to "Flight Route Map",
            "/travel-bingo" to "Travel Bingo",
            "/bucket-list" to "Bucket List",
            "/nearby" to "Nearby Places",
            "/quiz/flags" to "Flag Quiz",
            "/quiz/airports" to "Airport Code Quiz",
        ).joinToString("") { (path, title) ->
            """<a class="atlas-card compact" href="$pfx$path"><h3>$title</h3><span class="quiet-link small">${i18n.get(loc, "common.open")} →</span></a>"""
        }
        val body = """<section class="page-head"><h1>${layout.escapeHtml(i18n.get(loc, "tools.h1"))}</h1><p class="muted">${layout.escapeHtml(i18n.get(loc, "tools.subtitle"))}</p></section><section class="story-section"><div class="card-grid">$items</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/tools", i18n.get(loc, "tools.title"), i18n.get(loc, "tools.subtitle")), body))
    }

    @GetMapping("/flight-distance", "/flight-map", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightDistEn(): ResponseEntity<String> = renderFlightTool(PublicLocale.EN, "/flight-distance")

    @GetMapping("/pl/flight-distance", "/pl/flight-map", produces = [MediaType.TEXT_HTML_VALUE])
    fun flightDistPl(): ResponseEntity<String> = renderFlightTool(PublicLocale.PL, "/flight-distance")

    private fun renderFlightTool(loc: PublicLocale, logicalPath: String): ResponseEntity<String> {
        val body = """
        <section class="page-head">
          <h1>Flight distance &amp; great-circle map</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "common.straight_line_note"))}</p>
        </section>
        <section class="detail-grid" id="flight-distance-app">
          <div class="card-surface">
            <label><span>From (latitude, longitude or preset)</span><input id="fd-from" value="50.0777, 19.7848" placeholder="50.0777, 19.7848"></label>
            <label><span>To (latitude, longitude)</span><input id="fd-to" value="35.7647, 140.3864" placeholder="35.7647, 140.3864"></label>
            <button type="button" id="fd-calc" class="btn-primary">Calculate great-circle distance</button>
          </div>
          <div class="card-surface">
            <div id="fd-result" class="score-big tnum">—</div>
            <p class="micro muted">Computed with Tripventory's WGS-84 great-circle formula. No synthetic schedules or fares.</p>
          </div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, logicalPath, "Flight Distance Calculator | Tripventory", "Calculate great-circle flight distance using Tripventory's documented methodology.", includeToolsScript = true), body))
    }

    @GetMapping("/travel-bingo", produces = [MediaType.TEXT_HTML_VALUE])
    fun bingoEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/travel-bingo", "Travel Bingo", "Tap tiles to track your travel moments locally.")

    @GetMapping("/pl/travel-bingo", produces = [MediaType.TEXT_HTML_VALUE])
    fun bingoPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/travel-bingo", "Bingo podróżnicze", "Zaznaczaj pola lokalnie na swoim urządzeniu.")

    @GetMapping("/bucket-list", produces = [MediaType.TEXT_HTML_VALUE])
    fun bucketEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/bucket-list", "Bucket List", "Saved places you want to visit, stored strictly on this device.")

    @GetMapping("/pl/bucket-list", produces = [MediaType.TEXT_HTML_VALUE])
    fun bucketPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/bucket-list", "Lista marzeń", "Miejsca, które chcesz odwiedzić — przechowywane tylko lokalnie.")

    @GetMapping("/nearby", produces = [MediaType.TEXT_HTML_VALUE])
    fun nearbyEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/nearby", "Nearby Places", "Browse Tripventory places ordered by straight-line distance.")

    @GetMapping("/pl/nearby", produces = [MediaType.TEXT_HTML_VALUE])
    fun nearbyPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/nearby", "Miejsca w pobliżu", "Przeglądaj miejsca według odległości w linii prostej.")

    @GetMapping("/quiz/flags", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizFlagsEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/quiz/flags", "Flag Quiz", "Test your knowledge of world flags with instant feedback.")

    @GetMapping("/pl/quiz/flags", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizFlagsPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/quiz/flags", "Quiz flag", "Sprawdź znajomość flag świata.")

    @GetMapping("/quiz/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizAirportsEn(): ResponseEntity<String> = renderSimpleTool(PublicLocale.EN, "/quiz/airports", "Airport Code Quiz", "Practise three-letter IATA airport codes.")

    @GetMapping("/pl/quiz/airports", produces = [MediaType.TEXT_HTML_VALUE])
    fun quizAirportsPl(): ResponseEntity<String> = renderSimpleTool(PublicLocale.PL, "/quiz/airports", "Quiz kodów lotnisk", "Ćwicz trzyliterowe kody IATA.")

    private fun renderSimpleTool(loc: PublicLocale, path: String, h1: String, desc: String): ResponseEntity<String> {
        val body = """
        <section class="page-head"><h1>${layout.escapeHtml(h1)}</h1><p class="muted">${layout.escapeHtml(desc)}</p></section>
        <section class="story-section card-surface" data-tool-page="${layout.escapeHtml(path)}">
          <div id="tool-mount"><p class="muted small">Ready — interact below or open <a href="${loc.pathPrefix}/visited-countries">Visited Countries Map</a>.</p></div>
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
