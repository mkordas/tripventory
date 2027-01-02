package io.tripventory.publicweb.web

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.JsonLdBuilder
import io.tripventory.publicweb.seo.PublicUrlCanonicalizer
import io.tripventory.publicweb.seo.PublicationValidator
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

@RestController
class PublicGeoController(
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
    private val canonicalizer: PublicUrlCanonicalizer,
    private val properties: PublicWebProperties,
    private val validator: PublicationValidator,
) {
    private val pageSize = 24

    // --- Explore ---
    @GetMapping("/explore", produces = [MediaType.TEXT_HTML_VALUE])
    fun exploreEn(): ResponseEntity<String> = renderExplore(PublicLocale.EN)

    @GetMapping("/pl/explore", produces = [MediaType.TEXT_HTML_VALUE])
    fun explorePl(): ResponseEntity<String> = renderExplore(PublicLocale.PL)

    private fun renderExplore(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val base = properties.normalizedBaseUrl
        val dots = catalogue.places.joinToString("") { p ->
            val (x, y) = catalogue.mapGeometry.projectLonLat(p.longitude, p.latitude)
            val title = layout.escapeHtml(p.name(loc))
            val conts = p.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.continentCode }.distinct().joinToString(",")
            """<a href="$pfx/places/${p.slug}" class="explore-dot" data-cont="$conts" data-cat="${layout.escapeHtml(p.category)}" data-name="${layout.escapeHtml(title.lowercase())}" aria-label="$title"><circle cx="${x.toInt()}" cy="${y.toInt()}" r="3.4" fill="#D9B978" fill-opacity="0.85" stroke="#08111F" stroke-width="0.6"><title>$title</title></circle></a>"""
        }
        val land = catalogue.mapGeometry.payload.paths.values.joinToString("") { d ->
            """<path d="$d" class="map-land-static"/>"""
        }
        val continentsHtml = catalogue.continents.joinToString("") { c ->
            val cnt = catalogue.countriesInContinent(c.code).size
            """<a class="chip-link" href="$pfx/continents/${c.slug}">${layout.escapeHtml(c.name(loc))} <span class="muted tnum">($cnt)</span></a>"""
        }
        val categories = catalogue.places.map { it.category }.distinct().sorted()
        val catOptions = categories.joinToString("") { """<option value="${layout.escapeHtml(it)}">${layout.escapeHtml(it)}</option>""" }
        val contOptions = catalogue.continents.joinToString("") { """<option value="${it.code}">${layout.escapeHtml(it.name(loc))}</option>""" }
        val featuredPlaces = catalogue.places.take(24)
        val featured = featuredPlaces.joinToString("") { p ->
            val conts = p.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.continentCode }.distinct().joinToString(",")
            placeCard(p, loc, dataAttrs = """ data-explore-card data-cont="$conts" data-cat="${layout.escapeHtml(p.category)}" data-name="${layout.escapeHtml(p.name(loc).lowercase())}" """)
        }
        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.breadcrumb(listOf("Tripventory" to "$base${if (pfx.isEmpty()) "/" else "$pfx/"}", i18n.get(loc, "nav.explore") to "$base$pfx/explore"))
        )
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.explore") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "nav.explore"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "explore.subtitle", catalogue.places.size, catalogue.countries.size))}</p>
          <div class="chip-grid">$continentsHtml</div>
        </section>
        <section class="card-surface toolbar" id="explore-filters">
          <select id="exp-cont" aria-label="${layout.escapeHtml(i18n.get(loc, "js.explore.continent_aria"))}"><option value="">${layout.escapeHtml(i18n.get(loc, "js.explore.all_continents"))}</option>$contOptions</select>
          <select id="exp-cat" aria-label="${layout.escapeHtml(i18n.get(loc, "js.explore.category_aria"))}"><option value="">${layout.escapeHtml(i18n.get(loc, "js.explore.all_categories"))}</option>$catOptions</select>
          <input id="exp-q" type="search" placeholder="${layout.escapeHtml(i18n.get(loc, "nav.search.placeholder"))}" aria-label="${layout.escapeHtml(i18n.get(loc, "js.explore.filter_aria"))}">
          <span id="exp-count" class="small muted tnum" aria-live="polite" aria-atomic="true">${layout.escapeHtml(i18n.get(loc, "js.explore.featured_count", featuredPlaces.size, featuredPlaces.size))}</span>
        </section>
        <section class="map-panel card-surface">
          <svg class="world-svg" viewBox="0 0 1000 500" role="img" aria-label="${layout.escapeHtml(i18n.get(loc, "js.explore.map_aria"))}">$land$dots</svg>
        </section>
        <section class="story-section">
          <div class="section-head">
            <h2>${layout.escapeHtml(i18n.get(loc, "places.h1"))}</h2>
            <a class="quiet-link" href="$pfx/places">${layout.escapeHtml(i18n.get(loc, "common.view_all"))} →</a>
          </div>
          <div class="card-grid" id="explore-cards">$featured</div>
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/explore", "${i18n.get(loc, "nav.explore")} | Tripventory", i18n.get(loc, "explore.meta_desc"), jsonLd = jsonLd, includeToolsScript = true), body))
    }

    // --- Places paginated listing ---
    @GetMapping("/places", produces = [MediaType.TEXT_HTML_VALUE])
    fun placesEn(@RequestParam(required = false) page: String?): ResponseEntity<String> = renderPlaces(PublicLocale.EN, page)

    @GetMapping("/pl/places", produces = [MediaType.TEXT_HTML_VALUE])
    fun placesPl(@RequestParam(required = false) page: String?): ResponseEntity<String> = renderPlaces(PublicLocale.PL, page)

    private fun renderPlaces(loc: PublicLocale, pageParam: String?): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val totalPages = maxOf(1, ceil(catalogue.places.size.toDouble() / pageSize).toInt())
        val pageNum = when {
            pageParam == null -> 1
            pageParam == "1" -> {
                return ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY)
                    .header(HttpHeaders.LOCATION, "$pfx/places")
                    .build()
            }
            else -> {
                val parsed = pageParam.toIntOrNull()
                if (parsed == null || parsed < 1 || parsed > totalPages) {
                    return notFound(loc)
                }
                parsed
            }
        }
        val slice = catalogue.places.drop((pageNum - 1) * pageSize).take(pageSize)
        val cards = slice.joinToString("") { placeCard(it, loc) }
        val prevHref = when (pageNum) {
            1 -> null
            2 -> "$pfx/places"
            else -> "$pfx/places?page=${pageNum - 1}"
        }
        val nextHref = if (pageNum < totalPages) "$pfx/places?page=${pageNum + 1}" else null
        val pageQuery = if (pageNum > 1) "page=$pageNum" else null
        val base = properties.normalizedBaseUrl
        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.breadcrumb(listOf("Tripventory" to "$base${if (pfx.isEmpty()) "/" else "$pfx/"}", "Places" to "$base$pfx/places")),
            JsonLdBuilder.itemList("Places page $pageNum", slice.map { it.name(loc) to "$base$pfx/places/${it.slug}" }),
        )
        val paginationHtml = buildString {
            append("""<nav class="pagination" aria-label="${layout.escapeHtml(i18n.get(loc, "js.nav.pagination_aria"))}">""")
            if (prevHref != null) append("""<a class="btn-secondary" href="$prevHref">← ${layout.escapeHtml(i18n.get(loc, "common.previous"))}</a>""")
            append("""<span class="muted tnum">${layout.escapeHtml(i18n.get(loc, "common.page_of", pageNum, totalPages))}</span>""")
            if (nextHref != null) append("""<a class="btn-secondary" href="$nextHref">${layout.escapeHtml(i18n.get(loc, "common.next"))} →</a>""")
            append("</nav>")
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.explore") to "$pfx/explore", "Places" to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "places.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "places.subtitle"))} <a href="$pfx/methodology">${layout.escapeHtml(i18n.get(loc, "common.methodology_link"))}</a></p>
        </section>
        <section class="story-section">
          <div class="card-grid">$cards</div>
          $paginationHtml
        </section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/places", i18n.get(loc, "places.title"), i18n.get(loc, "places.subtitle"), jsonLd = jsonLd, canonicalOverrideQuery = pageQuery), body))
    }

    // --- Place detail ---
    @GetMapping("/places/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun placeEn(@PathVariable slug: String): ResponseEntity<String> = renderPlace(PublicLocale.EN, slug)

    @GetMapping("/pl/places/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun placePl(@PathVariable slug: String): ResponseEntity<String> = renderPlace(PublicLocale.PL, slug)

    private fun renderPlace(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val place = catalogue.placesBySlug[slug] ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val base = properties.normalizedBaseUrl
        val isIndexable = validator.isEligible("/places/${place.slug}", loc)
        val hasAltLocale = validator.isEligible("/places/${place.slug}", if (loc == PublicLocale.EN) PublicLocale.PL else PublicLocale.EN)
        val countriesHtml = place.countryKeys.mapNotNull { catalogue.countriesByKey[it] }.joinToString(", ") { c ->
            """<a href="$pfx/countries/${c.slug}">${c.flagEmoji()} ${layout.escapeHtml(c.name(loc))}</a>"""
        }
        val scoreHtml = place.score?.let { s ->
            """
            <div class="score-panel card-surface">
              <div class="score-header">
                <div>
                  <span class="eyebrow">Tripventory score</span>
                  <div class="score-big tnum">${"%.1f".format(s.totalOutOf100)}<span>/100</span></div>
                </div>
                <a class="quiet-link small" href="$pfx/methodology">${layout.escapeHtml(i18n.get(loc, "common.methodology_link"))} →</a>
              </div>
              <div class="score-bars">
                ${scoreBar(i18n.get(loc, "places.dimension.wow"), s.wow)}
                ${scoreBar(i18n.get(loc, "places.dimension.uniqueness"), s.uniqueness)}
                ${scoreBar(i18n.get(loc, "places.dimension.significance"), s.significance)}
                ${scoreBar(i18n.get(loc, "places.dimension.atmosphere"), s.atmosphere)}
                ${scoreBar(i18n.get(loc, "places.dimension.experience"), s.experience)}
              </div>
              ${if (s.rationaleEn.isNotBlank() && loc == PublicLocale.EN) """<p class="small muted">${layout.escapeHtml(s.rationaleEn)}</p>""" else ""}
            </div>
            """.trimIndent()
        }.orEmpty()
        val nearby = catalogue.nearbyPlaces(place, 200)
        val nearbyHtml = if (nearby.isEmpty()) {
            """<p class="muted small">${layout.escapeHtml(i18n.get(loc, "js.nearby.empty"))}</p>"""
        } else {
            """<div class="list-rows">""" + nearby.joinToString("") { m ->
                """<a class="list-row" href="$pfx/places/${m.place.slug}"><span><strong>${layout.escapeHtml(m.place.name(loc))}</strong> <span class="muted small">(${m.place.category})</span></span><span class="tnum small muted">${"%.1f".format(m.distanceKm)} km · ≤${m.bandKm} km</span></a>"""
            } + "</div>"
        }
        val collectionsHtml = place.setCodes.mapNotNull { code -> catalogue.collections.firstOrNull { it.code == code } }
            .joinToString("") { col -> """<a class="chip-link" href="$pfx/collections/${col.slug}">${layout.escapeHtml(col.name(loc))}</a>""" }
        val canonicalUrl = canonicalizer.canonicalUrl(canonicalizer.localizedPath(loc, "/places/${place.slug}"))
        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.breadcrumb(listOf("Tripventory" to "$base${if (pfx.isEmpty()) "/" else "$pfx/"}", "Places" to "$base$pfx/places", place.name(loc) to canonicalUrl)),
            JsonLdBuilder.touristAttraction(canonicalUrl, place.name(loc), place.description(loc), place.latitude, place.longitude),
        )
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), "Places" to "$pfx/places", place.name(loc) to null))}
          <p class="kicker">${layout.escapeHtml(place.category)}${place.elevationMeters?.let { " · ${it} m" }.orEmpty()}</p>
          <h1>${layout.escapeHtml(place.name(loc))}</h1>
          <p class="lead">${layout.escapeHtml(place.description(loc) ?: "Canonical Tripventory catalogue entry with coordinates and nearby sights.")}</p>
          <p class="small">$countriesHtml · <span class="tnum muted">${"%.4f".format(place.latitude)}, ${"%.4f".format(place.longitude)}</span></p>
          <div class="cta-row">
            <button type="button" class="btn-primary" data-wishlist-add="${layout.escapeHtml(place.slug)}" data-wishlist-name="${layout.escapeHtml(place.name(loc))}">${layout.escapeHtml(i18n.get(loc, "common.want_to_go"))}</button>
            <a class="btn-secondary" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "common.been_here"))}</a>
            <a class="btn-ghost" href="https://www.openstreetmap.org/?mlat=${place.latitude}&amp;mlon=${place.longitude}#map=12/${place.latitude}/${place.longitude}" rel="noopener noreferrer" target="_blank">${layout.escapeHtml(i18n.get(loc, "common.open_maps"))}</a>
          </div>
        </section>
        <section class="detail-grid">
          <div>
            $scoreHtml
            ${if (collectionsHtml.isNotBlank()) """<div class="story-section"><h2>${layout.escapeHtml(i18n.get(loc, "places.collections"))}</h2><div class="chip-grid">$collectionsHtml</div></div>""" else ""}
          </div>
          <div class="card-surface">
            <h2>${layout.escapeHtml(i18n.get(loc, "places.nearby"))}</h2>
            <p class="micro muted">${layout.escapeHtml(i18n.get(loc, "common.straight_line_note"))}</p>
            $nearbyHtml
          </div>
        </section>
        """.trimIndent()
        return okHtml(
            layout.render(
                PublicPageMeta(
                    locale = loc,
                    logicalPath = "/places/${place.slug}",
                    title = "${place.name(loc)} — Highlights and Nearby Places | Tripventory",
                    description = place.description(loc) ?: "Explore ${place.name(loc)}, coordinates, score breakdown and nearby places.",
                    robots = if (isIndexable) "index, follow" else "noindex, follow",
                    hasAlternateLocale = hasAltLocale,
                    ogImagePath = "/public-assets/og/place/${place.slug}.png",
                    ogImageAlt = place.name(loc),
                    jsonLd = jsonLd,
                ),
                body,
            )
        )
    }

    // --- Countries ---
    @GetMapping("/countries", produces = [MediaType.TEXT_HTML_VALUE])
    fun countriesEn(): ResponseEntity<String> = renderCountries(PublicLocale.EN)

    @GetMapping("/pl/countries", produces = [MediaType.TEXT_HTML_VALUE])
    fun countriesPl(): ResponseEntity<String> = renderCountries(PublicLocale.PL)

    private fun renderCountries(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val base = properties.normalizedBaseUrl
        val defs = CountryDefinition.entries.joinToString("") { def ->
            val cnt = catalogue.countriesInDefinition(def).size
            """<div class="stat-pill"><span class="muted small">${layout.escapeHtml(i18n.get(loc, def.labelKey))}</span><strong class="tnum">$cnt</strong></div>"""
        }
        val continentsHtml = catalogue.continents.joinToString("") { c ->
            val list = catalogue.countriesInContinent(c.code)
            val links = list.sortedBy { it.name(loc) }.joinToString("") { country ->
                """<a class="dir-link" href="$pfx/countries/${country.slug}">${country.flagEmoji()} ${layout.escapeHtml(country.name(loc))}</a>"""
            }
            """
            <section class="story-section">
              <div class="section-head">
                <h2><a href="$pfx/continents/${c.slug}">${layout.escapeHtml(c.name(loc))}</a></h2>
                <span class="muted tnum">${list.size}</span>
              </div>
              <div class="dir-grid">$links</div>
            </section>
            """.trimIndent()
        }
        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.breadcrumb(listOf("Tripventory" to "$base${if (pfx.isEmpty()) "/" else "$pfx/"}", i18n.get(loc, "nav.countries") to "$base$pfx/countries"))
        )
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.countries") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "countries.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "countries.subtitle"))}</p>
          <div class="stat-row">$defs</div>
          <div class="cta-row"><a class="btn-primary" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_primary"))}</a></div>
        </section>
        $continentsHtml
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/countries", i18n.get(loc, "countries.title"), i18n.get(loc, "countries.subtitle"), jsonLd = jsonLd), body))
    }

    // --- Continent detail ---
    @GetMapping("/continents/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun continentEn(@PathVariable slug: String): ResponseEntity<String> = renderContinent(PublicLocale.EN, slug)

    @GetMapping("/pl/continents/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun continentPl(@PathVariable slug: String): ResponseEntity<String> = renderContinent(PublicLocale.PL, slug)

    private fun renderContinent(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val cont = catalogue.continentBySlug(slug) ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val members = catalogue.countriesInContinent(cont.code).sortedBy { it.name(loc) }
        val grid = members.joinToString("") { c ->
            val pCount = catalogue.placesInCountry(c.mapKey).size
            """<a class="atlas-card compact" href="$pfx/countries/${c.slug}"><h3>${c.flagEmoji()} ${layout.escapeHtml(c.name(loc))}</h3><p class="small muted tnum">${listOfNotNull(c.capitalEn, if (pCount > 0) "$pCount places" else null).joinToString(" · ")}</p></a>"""
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.countries") to "$pfx/countries", cont.name(loc) to null))}
          <h1>${layout.escapeHtml(cont.name(loc))}</h1>
          <p class="muted tnum">${members.size} countries and territories across Tripventory's extended atlas.</p>
        </section>
        <section class="story-section"><div class="card-grid">$grid</div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/continents/${cont.slug}", "${cont.name(loc)} — Countries & Places | Tripventory", "Explore ${members.size} territories in ${cont.name(loc)}."), body))
    }

    // --- Country detail ---
    @GetMapping("/countries/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun countryEn(@PathVariable slug: String): ResponseEntity<String> = renderCountry(PublicLocale.EN, slug)

    @GetMapping("/pl/countries/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun countryPl(@PathVariable slug: String): ResponseEntity<String> = renderCountry(PublicLocale.PL, slug)

    private fun renderCountry(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val c = catalogue.countriesBySlug[slug] ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val base = properties.normalizedBaseUrl
        val cont = catalogue.continents.firstOrNull { it.code == c.continentCode }
        val countryPlaces = catalogue.placesInCountry(c.mapKey)
        val silSvg = catalogue.mapGeometry.countrySilhouetteSvg(c.mapKey, c.name(loc))
        val placesHtml = if (countryPlaces.isEmpty()) {
            """<p class="muted small">No scored attractions published for this territory yet.</p>"""
        } else {
            """<div class="card-grid">""" + countryPlaces.take(18).joinToString("") { placeCard(it, loc) } + "</div>"
        }
        val neighbours = catalogue.countriesInContinent(c.continentCode)
            .filter { it.mapKey != c.mapKey }.take(10)
            .joinToString("") { n -> """<a class="chip-link" href="$pfx/countries/${n.slug}">${n.flagEmoji()} ${layout.escapeHtml(n.name(loc))}</a>""" }
        val facts = buildList {
            c.capitalEn?.let { add("Capital" to it) }
            c.isoAlpha2?.let { add("ISO 3166-1" to "$it / ${c.isoAlpha3.orEmpty()}") }
            c.population?.let { add(i18n.get(loc, "countries.population") to "%,d".format(it)) }
            c.touristArrivals?.let { add(i18n.get(loc, "countries.arrivals") to "%,d".format(it)) }
            c.safetyTier?.let { add(i18n.get(loc, "countries.safety") to "Tier $it / 7") }
            c.sovereignCode?.let { add(i18n.get(loc, "countries.sovereign_note") to it) }
        }
        val factsHtml = facts.joinToString("") { (k, v) ->
            """<div class="fact-item"><span class="muted small">${layout.escapeHtml(k)}</span><strong class="tnum">${layout.escapeHtml(v)}</strong></div>"""
        }
        val canonicalUrl = canonicalizer.canonicalUrl(canonicalizer.localizedPath(loc, "/countries/${c.slug}"))
        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.breadcrumb(listOf("Tripventory" to "$base${if (pfx.isEmpty()) "/" else "$pfx/"}", i18n.get(loc, "nav.countries") to "$base$pfx/countries", c.name(loc) to canonicalUrl)),
            JsonLdBuilder.country(canonicalUrl, c.name(loc), c.isoAlpha2),
        )
        val countSuffix = if (countryPlaces.isNotEmpty()) " — ${countryPlaces.size} places to explore" else " — Country Atlas"
        val regionalWarning = io.tripventory.shared.connect.RegionalWarning.forDestination(c.mapKey)?.let { warning ->
            val copy = layout.escapeHtml(i18n.get(loc, "countries.mobile." + warning.label))
            """<p>$copy <a href="${warning.source}">${warning.publisher} · ${warning.reviewed}</a></p>"""
        }.orEmpty()
        val body = """
        <section class="hero-country">
          <div>
            ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), cont?.name(loc).orEmpty() to "$pfx/continents/${cont?.slug ?: "europe"}", c.name(loc) to null))}
            <p class="kicker">${if (c.isUnMember) "UN Member State" else if (c.isDisputed) "Disputed / Special Atlas Unit" else "Territory"}</p>
            <h1>${c.flagEmoji()} ${layout.escapeHtml(c.name(loc))}</h1>
            <div class="cta-row">
              <button type="button" class="btn-primary" data-pick-key="${c.mapKey}" aria-pressed="false">${layout.escapeHtml(i18n.get(loc, "common.been_here"))}</button>
              <a class="btn-secondary" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_primary"))}</a>
            </div>
            <div class="facts-grid">$factsHtml</div>
            ${if (c.safetyTier != null) """<p class="micro muted">${layout.escapeHtml(i18n.get(loc, "countries.safety_caveat"))}</p>""" else ""}
          </div>
          <div class="silhouette-frame card-surface">$silSvg</div>
        </section>
        <section class="story-section">
          <h2>${layout.escapeHtml(i18n.get(loc, "countries.mobile"))} · ${layout.escapeHtml(c.name(loc))}</h2>
          <p>${layout.escapeHtml(i18n.get(loc, if (c.mapKey == "SABA") "countries.mobile.saba" else "countries.mobile.check"))}</p>
          $regionalWarning
          <p>${layout.escapeHtml(i18n.get(loc, "countries.mobile.ship"))}</p>
          <a href="${io.tripventory.shared.connect.EU_SOURCE}">European Commission · ${io.tripventory.shared.connect.CHECKED}</a>
        </section>
        <section class="story-section">
          <h2>${layout.escapeHtml(i18n.get(loc, "countries.top_places"))}</h2>
          $placesHtml
        </section>
        <section class="story-section">
          <h2>${layout.escapeHtml(i18n.get(loc, "countries.neighbours"))}</h2>
          <div class="chip-grid">$neighbours</div>
        </section>
        """.trimIndent()
        return okHtml(
            layout.render(
                PublicPageMeta(
                    locale = loc,
                    logicalPath = "/countries/${c.slug}",
                    title = "${c.name(loc)}$countSuffix | Tripventory",
                    description = "Explore ${c.name(loc)}: geography, counting definitions, places and nearby destinations on Tripventory.",
                    ogImagePath = "/public-assets/og/country/${c.slug}.png",
                    ogImageAlt = c.name(loc),
                    jsonLd = jsonLd,
                    includeMapScript = true,
                ),
                body,
            )
        )
    }

    // --- Collections ---
    @GetMapping("/collections", produces = [MediaType.TEXT_HTML_VALUE])
    fun collectionsEn(): ResponseEntity<String> = renderCollections(PublicLocale.EN)

    @GetMapping("/pl/collections", produces = [MediaType.TEXT_HTML_VALUE])
    fun collectionsPl(): ResponseEntity<String> = renderCollections(PublicLocale.PL)

    private fun renderCollections(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val cards = catalogue.collections.joinToString("") { col ->
            """<a class="atlas-card" href="$pfx/collections/${col.slug}"><div class="card-top"><span class="eyebrow tnum">${col.memberCount} items</span><span class="gold-dot"></span></div><h3>${layout.escapeHtml(col.name(loc))}</h3><p class="muted small">${layout.escapeHtml(col.description(loc))}</p></a>"""
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.collections") to null))}
          <h1>${layout.escapeHtml(i18n.get(loc, "collections.h1"))}</h1>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "collections.subtitle"))}</p>
        </section>
        <section class="story-section"><div class="card-grid">$cards</div></section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/collections", i18n.get(loc, "collections.title"), i18n.get(loc, "collections.subtitle")), body))
    }

    @GetMapping("/collections/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun collectionEn(@PathVariable slug: String): ResponseEntity<String> = renderCollection(PublicLocale.EN, slug)

    @GetMapping("/pl/collections/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun collectionPl(@PathVariable slug: String): ResponseEntity<String> = renderCollection(PublicLocale.PL, slug)

    private fun renderCollection(loc: PublicLocale, slug: String): ResponseEntity<String> {
        val col = catalogue.collectionsBySlug[slug] ?: return notFound(loc)
        val pfx = loc.pathPrefix
        val members = col.sampleMemberSlugs.mapNotNull { catalogue.placesBySlug[it] }
        val membersHtml = if (members.isNotEmpty()) {
            """<div class="card-grid">""" + members.joinToString("") { placeCard(it, loc) } + "</div>"
        } else {
            """<p class="muted">Canonical membership is tracked inside the Tripventory app across all <strong class="tnum">${col.memberCount}</strong> items.</p>"""
        }
        val body = """
        <section class="page-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to (if (pfx.isEmpty()) "/" else "$pfx/"), i18n.get(loc, "nav.collections") to "$pfx/collections", col.name(loc) to null))}
          <p class="kicker tnum">${col.memberCount} ${layout.escapeHtml(i18n.get(loc, "collections.members"))}</p>
          <h1>${layout.escapeHtml(col.name(loc))}</h1>
          <p class="lead">${layout.escapeHtml(col.description(loc))}</p>
          <p class="micro muted">${layout.escapeHtml(col.sourceNote)}</p>
          <div class="cta-row"><a class="btn-primary" href="/app/">Start checklist in app</a></div>
        </section>
        <section class="story-section">$membersHtml</section>
        """.trimIndent()
        return okHtml(layout.render(PublicPageMeta(loc, "/collections/${col.slug}", "${col.name(loc)} (${col.memberCount}) | Tripventory", col.description(loc)), body))
    }

    private fun placeCard(p: io.tripventory.publicweb.catalogue.PublicPlace, loc: PublicLocale, dataAttrs: String = ""): String {
        val pfx = loc.pathPrefix
        val scorePill = p.score?.let { """<span class="score-pill tnum">${"%.1f".format(it.totalOutOf100)}</span>""" }.orEmpty()
        val countryText = p.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.name(loc) }.joinToString(", ")
        return """<a class="atlas-card"$dataAttrs href="$pfx/places/${p.slug}">${destinationArt(p)}<div class="card-top"><span class="eyebrow">${layout.escapeHtml(p.category)}</span>$scorePill</div><h3>${layout.escapeHtml(p.name(loc))}</h3><p class="muted small">${layout.escapeHtml(countryText)}</p></a>"""
    }

    private fun scoreBar(label: String, valueOutOf1000: Int): String {
        val pct = (valueOutOf1000 / 10.0).coerceIn(0.0, 100.0)
        return """<div class="score-bar-row"><span>${layout.escapeHtml(label)}</span><div class="bar-track"><div class="bar-fill" style="width:${"%.0f".format(pct)}%"></div></div><span class="tnum small">${"%.1f".format(pct)}</span></div>"""
    }

    private fun okHtml(html: String): ResponseEntity<String> =
        ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(html)

    private fun notFound(loc: PublicLocale): ResponseEntity<String> =
        ResponseEntity.status(HttpStatus.NOT_FOUND).body(
            layout.render(
                PublicPageMeta(loc, "/404", i18n.get(loc, "error.not_found.title"), i18n.get(loc, "error.not_found.body"), robots = "noindex, follow", hasAlternateLocale = false),
                """<section class="page-head"><h1>${layout.escapeHtml(i18n.get(loc, "error.not_found.h1"))}</h1><p class="muted">${layout.escapeHtml(i18n.get(loc, "error.not_found.body"))}</p><a class="btn-primary" href="${loc.pathPrefix}/explore">${layout.escapeHtml(i18n.get(loc, "nav.explore"))}</a></section>""",
            )
        )
}

internal fun destinationArt(place: io.tripventory.publicweb.catalogue.PublicPlace): String {
    // Stable variation keeps neighbouring cards distinct without implying a photo of the site.
    val seed = place.slug.hashCode().ushr(1)
    val sun = 38 + seed % 184
    val sky = when (seed % 4) {
        0 -> "#336883"
        1 -> "#714C65"
        2 -> "#27666B"
        else -> "#455C86"
    }
    val distant = when (seed % 3) {
        0 -> "M0 50L60 23L95 45L165 17L235 51L260 30V90H0Z"
        1 -> "M0 35Q54 15 128 40T260 25V90H0Z"
        else -> "M0 27L78 45L121 24L200 50L260 25V90H0Z"
    }
    val horizon = when (place.category.uppercase()) {
        "CANYON", "DESERT" -> "M0 10H54L68 42H95L110 70L155 60L171 32H203L220 7H260V90H0Z"
        "CITY", "LANDMARK", "CAPITAL", "TEMPLE" -> "M0 65H33V40H55V63H75V24H90V52H109V35L130 12L151 35V55H180V30H199V63H224V42H260V90H0Z"
        "ISLAND", "BEACH", "LAKE", "WATERFALL" -> "M0 68Q60 64 92 44T167 55L220 68H260V90H0Z"
        else -> "M0 70L46 32L72 48L112 8L155 53L182 36L230 68H260V90H0Z"
    }
    return """<svg class="destination-art" aria-hidden="true" viewBox="0 0 260 90" preserveAspectRatio="xMidYMid slice"><rect width="260" height="90" fill="$sky"/><circle cx="$sun" cy="25" r="16" fill="#F6D795"/><path d="$distant" fill="#BBD8DC" opacity=".28"/><path d="$horizon" fill="#284966"/><path d="M0 46Q55 85 146 64T260 48V90H0Z" fill="#163751"/><path d="M0 70Q74 53 130 77T260 70V90H0Z" fill="#0C2035"/></svg>"""
}
