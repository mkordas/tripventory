package io.tripventory.publicweb.web

import io.tripventory.common.NotFoundException
import io.tripventory.founder.application.FounderPublicService
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.JsonLdBuilder
import io.tripventory.shared.api.FounderGuideDto
import io.tripventory.shared.api.FounderIdentity
import io.tripventory.shared.api.FounderListingDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.FounderTextField
import io.tripventory.shared.api.FounderTopic
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/** `/michal` and its published pages. An unpublished or withdrawn page looks the same as one that never existed. */
@RestController
class PublicFounderController(
    private val founder: FounderPublicService,
    private val html: FounderHtml,
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
    private val properties: PublicWebProperties,
) {
    @GetMapping("/michal", produces = [MediaType.TEXT_HTML_VALUE])
    fun profileEn(): ResponseEntity<String> = profile(PublicLocale.EN)

    @GetMapping("/pl/michal", produces = [MediaType.TEXT_HTML_VALUE])
    fun profilePl(): ResponseEntity<String> = profile(PublicLocale.PL)

    @GetMapping("/michal/{section}/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun guideEn(@PathVariable section: String, @PathVariable slug: String): ResponseEntity<String> = guide(PublicLocale.EN, section, slug)

    @GetMapping("/pl/michal/{section}/{slug}", produces = [MediaType.TEXT_HTML_VALUE])
    fun guidePl(@PathVariable section: String, @PathVariable slug: String): ResponseEntity<String> = guide(PublicLocale.PL, section, slug)

    private fun profile(loc: PublicLocale): ResponseEntity<String> {
        val profile = founder.profile(loc.code) ?: return notFound(loc)
        val intro = html.body(profile.texts, FounderTextField.INTRO).orEmpty()
        val headline = html.body(profile.texts, FounderTextField.HEADLINE)
        val closing = html.body(profile.texts, FounderTextField.CLOSING)?.let { """<p class="founder-quote founder-closing"${html.lang(profile.locale, loc)}>${html.esc(it)}</p>""" }.orEmpty()
        val url = properties.normalizedBaseUrl + loc.pathPrefix + FounderIdentity.PUBLIC_PATH
        val figures = listOfNotNull(
            profile.stats.countries?.let { it to "founder.stat.countries" },
            profile.stats.continents?.let { it to "founder.stat.continents" },
            profile.stats.airports?.let { it to "founder.stat.airports" },
        )
        val figuresHtml = if (figures.isEmpty()) "" else
            """<dl class="founder-stats">${figures.joinToString("") { (value, key) -> """<div><dt>${html.t(loc, key)}</dt><dd class="tnum">$value</dd></div>""" }}</dl>
            <p class="micro muted">${html.t(loc, "founder.stat.note", rules(profile.countingRules, loc))} <a href="${loc.pathPrefix}/methodology">${html.t(loc, "common.methodology_link")}</a></p>"""
        var heroMap = ""
        val mapHtml = if (profile.countries.isEmpty()) "" else {
            val visited = profile.countries.associateBy { it.mapKey }
            val paths = catalogue.mapGeometry.payload.paths.entries.joinToString("") { (key, d) ->
                val country = visited[key] ?: return@joinToString """<path class="map-land-static" d="$d"/>"""
                val shape = """<path class="map-land-static is-visited" d="$d"><title>${html.esc(country.name)}</title></path>"""
                // The list below the map holds the same links for a keyboard and a screen reader.
                catalogue.countriesByKey[key]?.let { """<a href="${loc.pathPrefix}/countries/${it.slug}" tabindex="-1">$shape</a>""" } ?: shape
            }
            val list = profile.countries.sortedBy { it.name }.joinToString("") { country ->
                val label = "${country.flagEmoji.orEmpty()} ${html.esc(country.name)}"
                catalogue.countriesByKey[country.mapKey]?.let { """<a class="dir-link" href="${loc.pathPrefix}/countries/${it.slug}">$label</a>""" }
                    ?: """<span class="dir-link">$label</span>"""
            }
            heroMap = """<div class="hero-map-frame founder-map"><svg class="world-svg" viewBox="110 24 800 385" aria-hidden="true">$paths</svg></div>"""
            """<section class="story-section founder-map" id="map" aria-labelledby="map-title"><h2 id="map-title">${html.t(loc, "founder.map.title")}</h2>
              <p class="muted">${summary(profile.countries.map { it.name }.sorted(), loc)}</p>
              <details><summary>${html.t(loc, "founder.map.list", profile.countries.size)}</summary><div class="dir-grid">$list</div></details>
              <p><a class="btn-secondary" href="/app/#/michal/compare">${html.t(loc, "founder.compare")}</a></p></section>"""
        }
        val story = html.body(profile.texts, FounderTextField.STORY)?.let { """<section class="founder-prose"${html.lang(profile.locale, loc)}>${html.paragraphs(it)}</section>""" }.orEmpty()
        // Without a released country map the opening leads with one page of his, which is then not repeated below.
        val lead = (profile.journeys.firstOrNull { it.featured } ?: profile.journeys.firstOrNull())?.takeIf { heroMap.isEmpty() && it.cover.isNotEmpty() }
        val leadHtml = lead?.let { """<div class="founder-hero-lead">${card(loc, "journeys", it)}</div>""" }.orEmpty()
        val body = """
        <section class="founder-hero${if (heroMap.isEmpty() && lead == null) "" else " has-map"}">
          <div class="founder-hero-copy">
            ${html.monogram()}
            <p class="kicker">${html.t(loc, "founder.role")}</p>
            <h1>${html.esc(profile.name)}</h1>
            ${headline?.let { """<p class="founder-quote"${html.lang(profile.locale, loc)}>${html.esc(it)}</p>""" }.orEmpty()}
            <p class="lead"${html.lang(profile.locale, loc)}>${html.esc(intro)}</p>
            <div class="cta-row">
              ${if (profile.countries.isEmpty()) "" else """<a class="btn-primary" href="#map">${html.t(loc, "founder.map.cta")}</a>"""}
              <a class="btn-secondary" href="${FounderIdentity.INSTAGRAM_URL}" rel="me noopener noreferrer" target="_blank">Instagram</a>
            </div>
          </div>
          $heroMap$leadHtml
        </section>
        $figuresHtml
        ${listings(loc, "journeys", "founder.featured", profile.journeys.filter { it.featured && it != lead })}
        ${listings(loc, "journeys", "founder.journeys", profile.journeys.filter { !it.featured && it != lead })}
        ${listings(loc, "collections", "founder.collections", profile.collections)}
        $story
        ${listings(loc, "stories", "founder.stories", profile.stories.filter { it.topic == null })}
        ${FounderTopic.entries.joinToString("") { topic -> listings(loc, "stories", "founder.topic.${topic.name.lowercase()}", profile.stories.filter { it.topic == topic.name }) }}
        $mapHtml
        $closing
        """.trimIndent()
        val jsonLd = JsonLdBuilder.graph(JsonLdBuilder.person(url, profile.name, FounderIdentity.INSTAGRAM_URL))
        return page(loc, FounderIdentity.PUBLIC_PATH, "${profile.name} | Tripventory", intro, jsonLd, body)
    }

    /** What the picture says, in words: how many countries and the first few names. */
    private fun summary(names: List<String>, loc: PublicLocale): String =
        if (names.size <= SUMMARY_NAMES) html.t(loc, "founder.map.one", names.joinToString(", "))
        else html.t(loc, "founder.map.summary", names.size, names.take(SUMMARY_NAMES).joinToString(", "))

    private fun rules(rules: List<String>, loc: PublicLocale): String =
        i18n.get(loc, if (rules.toSet() == setOf("un_member", "un_observer")) "founder.rules.un" else "founder.rules.custom", rules.size)

    private fun listings(loc: PublicLocale, section: String, titleKey: String, items: List<FounderListingDto>): String {
        if (items.isEmpty()) return ""
        val cards = items.joinToString("") { card(loc, section, it) }
        val anchor = titleKey.replace('.', '-')
        return """<section class="story-section" aria-labelledby="$anchor"><h2 id="$anchor">${html.t(loc, titleKey)}</h2><div class="card-grid founder-cards">$cards</div></section>"""
    }

    private fun card(loc: PublicLocale, section: String, item: FounderListingDto): String {
        val count = if (item.placeCount > 0) """<p class="small muted tnum">${html.t(loc, "founder.places", item.placeCount)}</p>""" else ""
        return """<a class="atlas-card founder-card" href="${loc.pathPrefix}${FounderIdentity.PUBLIC_PATH}/$section/${item.slug}"${html.lang(item.locale, loc)}>${html.atlas(item.cover, connected = section == "journeys")}<h3>${html.esc(item.title)}</h3>
          ${item.intro?.let { """<p class="muted small">${html.esc(it.take(180))}</p>""" }.orEmpty()}$count</a>"""
    }

    private fun guide(loc: PublicLocale, section: String, slug: String): ResponseEntity<String> {
        val kind = when (section) {
            "journeys" -> FounderSubjectKind.JOURNEY
            "collections" -> FounderSubjectKind.COLLECTION
            "stories" -> FounderSubjectKind.STORY
            else -> return notFound(loc)
        }
        val guide = try { founder.guide(kind, slug, loc.code) } catch (_: NotFoundException) { return notFound(loc) }
        val intro = html.body(guide.texts, FounderTextField.INTRO)
        val path = "${FounderIdentity.PUBLIC_PATH}/$section/${guide.slug}"
        val action = when (kind) {
            FounderSubjectKind.JOURNEY -> """<a class="btn-primary" href="/app/#/michal/journey/${guide.slug}">${html.t(loc, "founder.journey.copy")}</a>"""
            FounderSubjectKind.COLLECTION -> """<a class="btn-primary" href="/app/#/michal/collection/${guide.slug}">${html.t(loc, "founder.collection.open")}</a>"""
            else -> ""
        }
        val texts = guide.texts.filter { it.field != FounderTextField.INTRO.name }
            .joinToString("") { html.text(it.field, it.body, loc, hideLabel = it.field == FounderTextField.STORY.name).replace(" class=\"founder-verdict\"", "") }
        // Only a selection can hold places he has not seen. A journey is a trip he finished.
        val signature = if (kind == FounderSubjectKind.COLLECTION) html.t(loc, "founder.selected_by", FounderIdentity.NAME) else html.esc(FounderIdentity.NAME)
        val home = loc.pathPrefix.ifEmpty { "/" }
        val body = """
        <section class="page-head founder-guide-head">
          ${layout.breadcrumbsHtml(loc, listOf("Tripventory" to home, FounderIdentity.NAME to loc.pathPrefix + FounderIdentity.PUBLIC_PATH, guide.title to null))}
          <p class="kicker">${html.t(loc, "founder.$section")}</p>
          <h1${html.lang(guide.locale, loc)}>${html.esc(guide.title)}</h1>
          ${intro?.let { """<p class="lead"${html.lang(guide.locale, loc)}>${html.esc(it)}</p>""" }.orEmpty()}
          <p class="small muted founder-signed">${html.monogram()}<span>$signature${guide.updatedOn?.let { " · " + html.t(loc, "founder.updated", it) }.orEmpty()}</span></p>
          ${if (action.isEmpty()) "" else """<div class="cta-row">$action</div>"""}
        </section>
        ${html.atlas(guide.stops.mapNotNull { it.point }, connected = kind == FounderSubjectKind.JOURNEY)}
        ${if (kind == FounderSubjectKind.JOURNEY && guide.stops.size > 1) """<p class="micro muted">${html.t(loc, "founder.route.note")}</p>""" else ""}
        <div class="founder-guide-body">${if (guide.stops.isEmpty()) "" else """<div>${stops(guide, loc)}${if (action.isEmpty() || guide.stops.size < 6) "" else """<div class="cta-row">$action</div>"""}</div>"""}${if (texts.isEmpty()) "" else """<section class="founder-prose"${html.lang(guide.locale, loc)}>$texts</section>"""}</div>
        """.trimIndent()
        return page(loc, path, "${guide.title} | Tripventory", intro?.ifBlank { null } ?: guide.title, "", body)
    }

    private fun stops(guide: FounderGuideDto, loc: PublicLocale): String {
        if (guide.stops.isEmpty()) return ""
        if (guide.stops.all { it.day == null }) {
            return """<ol class="founder-stops">${guide.stops.joinToString("") { "<li>${html.stopRow(it, loc)}</li>" }}</ol>"""
        }
        return guide.stops.groupBy { it.day }.entries.joinToString("", prefix = """<div class="founder-days">""", postfix = "</div>") { (day, stops) ->
            """<section><h2 class="tnum">${html.t(loc, "founder.day", day ?: 1)}</h2><ul>${stops.joinToString("") { "<li>${html.stopRow(it, loc)}</li>" }}</ul></section>"""
        }
    }

    private fun page(loc: PublicLocale, path: String, title: String, description: String, jsonLd: String, body: String): ResponseEntity<String> =
        ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(
            layout.render(PublicPageMeta(loc, path, title, description.take(180), jsonLd = jsonLd), body))

    private fun notFound(loc: PublicLocale): ResponseEntity<String> = ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).body(
        layout.render(
            PublicPageMeta(loc, "/404", i18n.get(loc, "error.not_found.title"), i18n.get(loc, "error.not_found.body"), robots = "noindex, follow", hasAlternateLocale = false),
            """<section class="page-head"><h1>${html.t(loc, "error.not_found.h1")}</h1><p class="muted">${html.t(loc, "error.not_found.body")}</p><a class="btn-primary" href="${loc.pathPrefix}/explore">${html.t(loc, "nav.explore")}</a></section>""",
        ),
    )

    private companion object { const val SUMMARY_NAMES = 5 }
}
