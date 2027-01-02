package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.config.PublicWebProperties
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

@RestController
class PublicProductController(
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
    private val properties: PublicWebProperties,
) {
    private val featurePages = mapOf(
        "atlas" to ("Interactive World Atlas" to "Track countries, capitals, Top Cities 250 and territory definitions with honest disputed-entity handling."),
        "flights" to ("Flight Log & Aviation Cards" to "One flight = one segment. Great-circle distance, approach context, airlines, aircraft and transit vs qualifying stays."),
        "collections" to ("Canonical Collections" to "Track World Icons, Islands, National Parks, Peaks, Waterfalls and World Capitals without duplicate credits."),
        "sharing" to ("Privacy-First Sharing" to "ONLY_ME by default. Revocable redacted snapshots with no-store headers and zero leaked personal records."),
        "wrapped" to ("Wrapped & Travel Fingerprint" to "Compose Champagne Gold visuals and shareable summary decks straight from your verified travel history."),
    )

    @GetMapping("/features", produces = [MediaType.TEXT_HTML_VALUE])
    fun featuresEn(): ResponseEntity<String> = renderFeatures(PublicLocale.EN)

    @GetMapping("/pl/features", produces = [MediaType.TEXT_HTML_VALUE])
    fun featuresPl(): ResponseEntity<String> = renderFeatures(PublicLocale.PL)

    private fun renderFeatures(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val cards = featurePages.entries.joinToString("") { (slug, pair) ->
            """<a class="atlas-card" href="$pfx/features/$slug"><h3>${layout.escapeHtml(pair.first)}</h3><p class="small muted">${layout.escapeHtml(pair.second)}</p></a>"""
        }
        val body = """<section class="page-head"><h1>Tripventory features</h1><p class="muted">Real capabilities built on Tripventory's Kotlin Multiplatform domain engine.</p></section><section class="story-section"><div class="card-grid">$cards</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/features", "Features | Tripventory", "Explore Tripventory's atlas, flights, collections, sharing and Wrapped capabilities."), body))
    }

    @GetMapping("/features/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun featureEn(@PathVariable slug: String): ResponseEntity<String> = renderFeatureDetail(PublicLocale.EN, slug)

    @GetMapping("/pl/features/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun featurePl(@PathVariable slug: String): ResponseEntity<String> = renderFeatureDetail(PublicLocale.PL, slug)

    private fun renderFeatureDetail(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val pair = featurePages[slug] ?: return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Not found")
        val pfx = loc.pathPrefix
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), "Features" to "$pfx/features", pair.first to null))}
          <h1>${layout.escapeHtml(pair.first)}</h1>
          <p class="lead">${layout.escapeHtml(pair.second)}</p>
          <div class="cta-row"><a class="btn-primary" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_primary"))}</a><a class="btn-secondary" href="/app/">${layout.escapeHtml(i18n.get(loc, "nav.open_app"))}</a></div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/features/$slug", "${pair.first} | Tripventory", pair.second), body))
    }

    @GetMapping("/methodology", produces = [MediaType.TEXT_HTML_VALUE])
    fun methodologyEn(): ResponseEntity<String> = renderMethodology(PublicLocale.EN)

    @GetMapping("/pl/methodology", produces = [MediaType.TEXT_HTML_VALUE])
    fun methodologyPl(): ResponseEntity<String> = renderMethodology(PublicLocale.PL)

    private fun worldHeritageCredits(loc: PublicLocale): String {
        val pl = loc == PublicLocale.PL
        val title = if (pl) "Dane o światowym dziedzictwie" else "World Heritage data"
        val changes = if (pl) {
            "Tripventory łączy i normalizuje nazwy, współrzędne i powiązania z krajami. Uzupełnienia pochodzą z Unesco.cc i Wikidanych (CC0)."
        } else {
            "Tripventory combines and normalises names, coordinates and country links, with additional fields from Unesco.cc and Wikidata (CC0)."
        }
        val terms = if (pl) {
            "Opracowany zbiór danych o światowym dziedzictwie udostępniamy na licencji"
        } else {
            "We share the adapted World Heritage dataset under"
        }
        val reuse = if (pl) {
            "Przy ponownym udostępnianiu podaj autorów i źródła, dołącz odnośnik do licencji i oznacz zmiany. Opracowania udostępniaj na tej samej lub zgodnej licencji. UNESCO nie patronuje Tripventory."
        } else {
            "When sharing, credit the creators and sources, link to the licence and indicate changes. Share adaptations under the same or a compatible licence. No UNESCO endorsement is implied."
        }
        return """
            <section id="world-heritage-data" class="prose card-surface">
              <h2>$title</h2>
              <p>UNESCO World Heritage Centre · <a href="https://data.unesco.org/explore/assets/whc001/">UNESCO DataHub (whc001)</a> · <a href="https://www.unesco.cc/en/world-heritage-observatory.htm">Unesco.cc</a> · <a href="https://www.wikidata.org/">Wikidata</a></p>
              <p>$changes</p>
              <p>$terms <a rel="license" href="https://creativecommons.org/licenses/by-sa/4.0/">CC BY-SA 4.0</a>. $reuse</p>
            </section>
        """.trimIndent()
    }

    private fun renderMethodology(loc: PublicLocale): ResponseEntity<String> {
        val pl = loc == PublicLocale.PL
        val correction = properties.correctionChannelUrl.takeIf { it.isNotBlank() }?.let {
            val label = if (pl) "Zgłoś błąd w danych" else "Submit a correction"
            """<p class="small"><a href="${layout.escapeHtml(it)}">$label</a></p>"""
        }.orEmpty()
        val rules = if (pl) """
        <section class="page-head"><h1>Metodologia i zasady oceniania</h1><p class="lead">Jak oceniamy miejsca, liczymy odwiedzone kraje i mierzymy odległości.</p></section>
        <section class="prose card-surface">
          <h2>Oceny miejsc i lotnisk</h2>
          <p>Na ocenę od 0 do 100 punktów składają się pierwsze wrażenie (30%), wyjątkowość (25%), znaczenie (20%), atmosfera (15%) i doświadczenie podróżnego (10%). Rankingi obejmują tylko ocenione pozycje opublikowane w katalogu Tripventory.</p>
          <h2 id="author">Kto ocenia</h2>
          <p>Autorem oceny Tripventory jest Michał Kordas, założyciel serwisu. Ocenia według tej metodologii także miejsca, których jeszcze nie odwiedził, więc sama ocena nie oznacza wizyty. Wizyty, typy i sprawdzone informacje mają osobne oznaczenia i widać je tylko tam, gdzie je udostępnił.</p>
          <h2>Jak liczymy kraje</h2>
          <p>Możesz liczyć 193 państwa członkowskie ONZ, 195 państw z obserwatorami, 249 krajów i terytoriów według ISO 3166-1 lub 270 pozycji rozszerzonego atlasu. Przy atrakcjach transgranicznych wybierasz odwiedzoną stronę granicy.</p>
          <h2>Loty i odległości</h2>
          <p>Odległość mierzymy po łuku wielkiego koła między punktami o współrzędnych WGS-84. Wynik może różnić się od długości trasy drogowej. Samo lądowanie nie zalicza wizyty w mieście. Kraj wliczamy po spełnieniu kryteriów pobytu.</p>
          <h2>Źródła i poprawki</h2>
          <p>Natural Earth (domena publiczna), GeoNames (CC BY 4.0), OurAirports (domena publiczna), Wikidata (CC0).</p>
        """.trimIndent() else """
        <section class="page-head"><h1>Methodology &amp; scoring rules</h1><p class="lead">Plain-language rules behind Tripventory ratings, country counts and distances.</p></section>
        <section class="prose card-surface">
          <h2>Place &amp; airport editorial scores</h2>
          <p>Tripventory scores combine five weighted dimensions on a 0–100 scale: <strong>Wow (30%)</strong>, <strong>Uniqueness (25%)</strong>, <strong>Significance (20%)</strong>, <strong>Atmosphere (15%)</strong>, and <strong>Experience (10%)</strong>. Coverage is incomplete and growing; rankings always state they cover only reviewed entries published in Tripventory's catalogue.</p>
          <h2 id="author">Who rates</h2>
          <p>Michał Kordas, the founder of Tripventory, is the author of the Tripventory score. He applies this methodology to places he has yet to visit too, so a score alone does not mean he was there. Visits, picks and checked facts carry their own labels, only where he chose to share them.</p>
          <h2>Country counting definitions</h2>
          <p>Tripventory never hardcodes a single global denominator. Choose UN Member States (193), UN Members + Observers (195), ISO 3166-1 Territories (249), or Extended Atlas (270). Transboundary sights use explicit country-side selection.</p>
          <h2>Flight &amp; distance calculations</h2>
          <p>All public distances use WGS-84 great-circle straight-line geometry — never driving time. Airport arrivals never credit cities, and only qualifying stays credit countries.</p>
          <h2>Sources &amp; corrections</h2>
          <p>Natural Earth (public domain), GeoNames (CC BY 4.0), OurAirports (public domain), Wikidata (CC0).</p>
        """.trimIndent()
        val body = """
          $rules
          ${worldHeritageCredits(loc)}
          $correction
        </section>
        """.trimIndent()
        val title = if (pl) "Metodologia i zasady oceniania | Tripventory" else "Methodology | Tripventory"
        val description = if (pl) "Sprawdź, jak Tripventory ocenia miejsca i lotniska, liczy kraje i mierzy odległości między nimi." else "How Tripventory calculates ratings, country definitions and great-circle distances."
        return okHtml(layout.render(PublicPageMeta(loc, "/methodology", title, description), body))
    }

    @GetMapping("/about", produces = [MediaType.TEXT_HTML_VALUE])
    fun aboutEn(): ResponseEntity<String> = renderInfoPage(PublicLocale.EN, "/about", "About Tripventory", "Tripventory is a personal travel atlas built with Kotlin Multiplatform. Geographic data credits: Natural Earth (public domain), GeoNames (CC BY 4.0), OurAirports (public domain), Wikidata (CC0).")

    @GetMapping("/pl/about", produces = [MediaType.TEXT_HTML_VALUE])
    fun aboutPl(): ResponseEntity<String> = renderInfoPage(PublicLocale.PL, "/about", "O Tripventory", "Tripventory to osobisty atlas podróży zbudowany w Kotlin Multiplatform. Źródła danych: Natural Earth (domena publiczna), GeoNames (CC BY 4.0), OurAirports (domena publiczna), Wikidata (CC0).")

    @GetMapping("/help", produces = [MediaType.TEXT_HTML_VALUE])
    fun helpEn(): ResponseEntity<String> = renderInfoPage(PublicLocale.EN, "/help", "Help & FAQ", "You can browse, count visited countries, compare lists and export PNG/SVG cards anonymously without creating an account. Selections stay in your browser until you explicitly sign in and merge.")

    @GetMapping("/pl/help", produces = [MediaType.TEXT_HTML_VALUE])
    fun helpPl(): ResponseEntity<String> = renderInfoPage(PublicLocale.PL, "/help", "Pomoc", "Możesz przeglądać katalog, zaznaczać kraje, porównywać listy i eksportować karty PNG/SVG bez zakładania konta. Dane zostają lokalnie w przeglądarce.")

    @GetMapping("/download", produces = [MediaType.TEXT_HTML_VALUE])
    fun downloadEn(): ResponseEntity<String> = renderDownload(PublicLocale.EN)

    @GetMapping("/pl/download", produces = [MediaType.TEXT_HTML_VALUE])
    fun downloadPl(): ResponseEntity<String> = renderDownload(PublicLocale.PL)

    private fun renderDownload(loc: PublicLocale): ResponseEntity<String> {
        val android = properties.androidStoreUrl.takeIf { it.isNotBlank() }?.let { """<a class="btn-primary" href="${layout.escapeHtml(it)}">Google Play</a>""" }
            ?: """<span class="badge-preview">Android store release pending</span>"""
        val ios = properties.iosStoreUrl.takeIf { it.isNotBlank() }?.let { """<a class="btn-primary" href="${layout.escapeHtml(it)}">App Store</a>""" }
            ?: """<span class="badge-preview">iOS store release pending</span>"""
        val body = """<section class="page-head"><h1>Download Tripventory</h1><p class="muted">Web app available now at /app/ — native store listings appear only when verified and published.</p><div class="cta-row"><a class="btn-primary" href="/app/">Open web app</a>$android$ios</div></section>"""
        return okHtml(layout.render(PublicPageMeta(loc, "/download", "Download | Tripventory", "Tripventory platform availability."), body))
    }

    @GetMapping("/changelog", produces = [MediaType.TEXT_HTML_VALUE])
    fun changelogEn(): ResponseEntity<String> = renderInfoPage(PublicLocale.EN, "/changelog", "Changelog", "Latest release highlights: Public server-rendered atlas in EN & PL, zero-WebGL SVG visited-countries map, Travel Fingerprint SVG studio, anonymous Compare, and privacy-safe OG previews.")

    @GetMapping("/pl/changelog", produces = [MediaType.TEXT_HTML_VALUE])
    fun changelogPl(): ResponseEntity<String> = renderInfoPage(PublicLocale.PL, "/changelog", "Zmiany", "Najnowsze zmiany: publiczny atlas EN/PL renderowany po stronie serwera, mapa SVG bez WebGL, Ślad Podróży i anonimowe porównanie.")

    @GetMapping("/privacy", produces = [MediaType.TEXT_HTML_VALUE])
    fun privacyEn(): ResponseEntity<String> = renderLegal(PublicLocale.EN, "/privacy", "Privacy Policy")

    @GetMapping("/pl/privacy", produces = [MediaType.TEXT_HTML_VALUE])
    fun privacyPl(): ResponseEntity<String> = renderLegal(PublicLocale.PL, "/privacy", "Polityka prywatności")

    @GetMapping("/terms", produces = [MediaType.TEXT_HTML_VALUE])
    fun termsEn(): ResponseEntity<String> = renderLegal(PublicLocale.EN, "/terms", "Terms of Service")

    @GetMapping("/pl/terms", produces = [MediaType.TEXT_HTML_VALUE])
    fun termsPl(): ResponseEntity<String> = renderLegal(PublicLocale.PL, "/terms", "Regulamin")

    private fun renderLegal(loc: PublicLocale, path: String, title: String): ResponseEntity<String> {
        val content = if (properties.legalContactsVerified) {
            val email = if (path == "/privacy") "privacy@tripventory.app" else "contact@tripventory.app"
            PublicLegalPages.content(loc, path == "/privacy", email)
        } else {
            val pending = if (loc == PublicLocale.PL) "Dokument czeka na weryfikację danych kontaktowych." else "This document is pending verification of contact details."
            """<p class="draft-banner" role="note">$pending</p>"""
        }
        val body = """<section class="page-head"><h1>$title</h1></section>$content"""
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(layout.render(PublicPageMeta(loc, path, "$title | Tripventory", title, robots = "noindex, nofollow", hasAlternateLocale = false), body))
    }

    // --- Synthetic isolated Demo (noindex) ---
    @GetMapping("/demo", produces = [MediaType.TEXT_HTML_VALUE])
    fun demoEn(): ResponseEntity<String> = renderDemo(PublicLocale.EN)

    @GetMapping("/pl/demo", produces = [MediaType.TEXT_HTML_VALUE])
    fun demoPl(): ResponseEntity<String> = renderDemo(PublicLocale.PL)

    private fun renderDemo(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val sampleKeys = listOf("POL", "DEU", "FRA", "ITA", "ESP", "GBR", "NOR", "ISL", "GRC", "JPN", "THA", "USA", "CAN", "BRA", "MAR", "EGY", "AUS", "PER", "NZL", "PRT", "AUT", "CHE", "NLD", "SWE")
        val fpSvg = catalogue.mapGeometry.fingerprintPreviewSvg(sampleKeys, "Synthetic Demo Atlas")
        val body = """
        <section class="page-head">
          <span class="badge-preview">Synthetic Demo · Isolated from your device &amp; account</span>
          <h1>Interactive demo traveller</h1>
          <p class="muted">24 sample territories across 5 continents. Demo records are never imported into your guest map or real account.</p>
          <div class="cta-row"><a class="btn-primary" href="$pfx/visited-countries">Start my own map</a><a class="btn-secondary" href="$pfx/compare">Compare example</a></div>
        </section>
        <section class="story-section fp-frame card-surface">$fpSvg</section>
        """.trimIndent()
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(layout.render(PublicPageMeta(loc, "/demo", "Live Demo | Tripventory", "Explore a synthetic Tripventory demo atlas.", robots = "noindex, nofollow"), body))
    }

    // --- Search (noindex, usable with JS disabled) ---
    @GetMapping("/search", produces = [MediaType.TEXT_HTML_VALUE])
    fun searchEn(@RequestParam(required = false, defaultValue = "") q: String): ResponseEntity<String> = renderSearch(PublicLocale.EN, q)

    @GetMapping("/pl/search", produces = [MediaType.TEXT_HTML_VALUE])
    fun searchPl(@RequestParam(required = false, defaultValue = "") q: String): ResponseEntity<String> = renderSearch(PublicLocale.PL, q)

    private fun renderSearch(loc: PublicLocale, rawQ: String): ResponseEntity<String> {
        val q = rawQ.trim().take(100)
        val results = if (q.isEmpty()) emptyList() else catalogue.search(q, loc, limitPerGroup = 10)
        val grouped = results.groupBy { it.group }
        val resultsHtml = when {
            q.isEmpty() -> """<p class="muted">Enter a country, city, landmark, collection, airport code, airline or aircraft model.</p>"""
            results.isEmpty() -> """<p class="muted">No catalogue matches for <strong>${layout.escapeHtml(q)}</strong>. Try a shorter query or an ISO/IATA code.</p>"""
            else -> grouped.entries.joinToString("") { (group, items) ->
                val rows = items.joinToString("") { r ->
                    """<a class="list-row" href="${r.href}"><strong>${layout.escapeHtml(r.title)}</strong><span class="small muted">${layout.escapeHtml(r.subtitle)}</span></a>"""
                }
                """<section class="story-section"><h2>${layout.escapeHtml(group)} <span class="muted tnum">(${items.size})</span></h2><div class="list-rows">$rows</div></section>"""
            }
        }
        val body = """
        <section class="page-head">
          <h1>${layout.escapeHtml(i18n.get(loc, "nav.search.label"))}</h1>
          <form action="${loc.pathPrefix}/search" method="get" class="search-form-inline" role="search">
            <input name="q" type="search" value="${layout.escapeHtml(q)}" placeholder="${layout.escapeHtml(i18n.get(loc, "nav.search.placeholder"))}" aria-label="${layout.escapeHtml(i18n.get(loc, "nav.search.label"))}">
            <button type="submit" class="btn-primary">${layout.escapeHtml(i18n.get(loc, "nav.search.submit"))}</button>
          </form>
        </section>
        $resultsHtml
        """.trimIndent()
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore().cachePrivate())
            .body(layout.render(PublicPageMeta(loc, "/search", "Search | Tripventory", "Search Tripventory's public catalogue.", robots = "noindex, follow", hasAlternateLocale = false), body))
    }

    private fun renderInfoPage(loc: PublicLocale, path: String, h1: String, text: String): ResponseEntity<String> {
        val body = """<section class="page-head"><h1>${layout.escapeHtml(h1)}</h1><p class="lead">${layout.escapeHtml(text)}</p></section>""" +
            if (path == "/about") worldHeritageCredits(loc) else ""
        return okHtml(layout.render(PublicPageMeta(loc, path, "$h1 | Tripventory", text.take(155)), body))
    }

    private fun okHtml(html: String): ResponseEntity<String> =
        ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(html)
}
