package io.tripventory.publicweb.web

import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.founder.application.FounderPublicService
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderIdentity
import io.tripventory.shared.api.FounderMarkDto
import io.tripventory.shared.api.FounderMarkKind
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderPointDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** Founder parts of the public pages. Draft content never reaches this class. */
@Component
class FounderHtml(
    private val founder: FounderPublicService,
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
) {
    private val placeIds: Map<String, UUID> by lazy { catalogue.places.associate { it.slug to ExploreIdentity.sightId(it.slug) } }
    private val placeSlugs: Map<String, String> by lazy { placeIds.entries.associate { it.value.toString() to it.key } }

    fun place(slug: String, loc: PublicLocale): FounderPlaceDto? =
        placeIds[slug]?.let { founder.place(it, loc.code) }?.takeUnless { it.isEmpty }

    fun airport(iata: String, loc: PublicLocale): FounderPlaceDto? = founder.airport(iata, loc.code)

    fun introduction(loc: PublicLocale): FounderProfileDto? = founder.introduction(loc.code)

    /** The strongest few texts first, the rest behind a native disclosure. Never repeats the score. */
    fun panel(content: FounderPlaceDto, loc: PublicLocale): String {
        val texts = content.texts.associate { it.field to it.body }
        val lead = FounderTextField.lead(texts.keys)
        val rest = content.texts.map { it.field }.filter { it !in lead }
        return """
        <section class="founder-take" aria-labelledby="founder-take-title"${lang(content.locale, loc)}>
          <header>${monogram()}<div lang="${loc.code}"><h2 id="founder-take-title">${t(loc, "founder.take.title")}</h2><p class="small muted">${t(loc, "founder.role")}</p></div></header>
          ${marks(content.marks, loc)}
          ${lead.joinToString("") { text(it, texts.getValue(it), loc, hideLabel = it == lead.first() && FounderTextField.opens(it)) }}
          ${if (rest.isEmpty()) "" else """<details><summary lang="${loc.code}">${t(loc, "founder.take.more")}</summary>${rest.joinToString("") { text(it, texts.getValue(it), loc) }}</details>"""}
          ${facts(content.facts, loc)}
        </section>
        """.trimIndent()
    }

    fun band(profile: FounderProfileDto, loc: PublicLocale): String {
        // The landing page has its own two lines when the founder approved them, so the profile headline is not repeated word for word.
        val headline = body(profile.texts, FounderTextField.LANDING_LEAD) ?: body(profile.texts, FounderTextField.HEADLINE).orEmpty()
        val closing = (body(profile.texts, FounderTextField.LANDING_BODY) ?: body(profile.texts, FounderTextField.INTRO))?.let { """<p class="muted"${lang(profile.locale, loc)}>${esc(it)}</p>""" }.orEmpty()
        val count = profile.stats.countries?.let { """<p class="founder-figure tnum">${t(loc, "founder.band.countries", it)}</p>""" }.orEmpty()
        return """
        <section class="founder-band" aria-labelledby="founder-band-title">
          ${monogram()}
          <div>
            <p class="kicker">${esc(FounderIdentity.NAME)} · ${t(loc, "founder.role")}</p>
            <h2 id="founder-band-title"${lang(profile.locale, loc)}>${esc(headline)}</h2>
            $closing
            $count
            <a class="btn-secondary" href="${loc.pathPrefix}${FounderIdentity.PUBLIC_PATH}">${t(loc, "founder.meet")}</a>
          </div>
        </section>
        """.trimIndent()
    }

    fun monogram(): String = """<span class="founder-monogram" aria-hidden="true">MK</span>"""

    fun marks(marks: List<FounderMarkDto>, loc: PublicLocale): String = if (marks.isEmpty()) "" else
        """<ul class="founder-marks" lang="${loc.code}">""" + marks.joinToString("") { mark ->
            val label = t(loc, if (mark.transit) "founder.mark.transit" else "founder.mark.${mark.kind.lowercase()}")
            val more = listOfNotNull(mark.detail?.let(::esc), mark.month?.let { month(it, loc) }, t(loc, "founder.mark.editorial").takeIf { mark.editorial })
            """<li class="mark-${mark.kind.lowercase()}">${(listOf(label) + more).joinToString(" · ")}</li>"""
        } + "</ul>" + if (marks.any { it.kind == FounderMarkKind.DRONE_TESTED.name }) """<p class="micro muted" lang="${loc.code}">${t(loc, "founder.mark.drone_note")}</p>""" else ""

    /** "2025-06" or a full day as "June 2025", without the day. */
    private fun month(value: String, loc: PublicLocale): String =
        YearMonth.parse(value.take(7)).format(DateTimeFormatter.ofPattern("LLLL yyyy", Locale.forLanguageTag(loc.code)))

    private fun facts(facts: List<FounderFactDto>, loc: PublicLocale): String = if (facts.isEmpty()) "" else
        """<div class="founder-facts${if (facts.all { it.verified }) " is-verified" else ""}" lang="${loc.code}"><h3>${t(loc, if (facts.all { it.verified }) "founder.facts.title" else "founder.facts.observed")}</h3><dl>""" + facts.joinToString("") { fact ->
            val scope = fact.scope.takeIf { it.isNotBlank() }?.let { " · ${esc(it)}" }.orEmpty()
            """<div><dt>${t(loc, "founder.fact.${fact.fact.lowercase()}")}$scope</dt><dd>${esc(fact.value)}<span class="micro muted">${if (fact.verified) t(loc, "founder.fact.checked", fact.checkedOn, fact.source) else t(loc, "founder.fact.observed", month(fact.checkedOn, loc), fact.source)}</span></dd></div>"""
        } + "</dl></div>"

    fun text(field: String, body: String, loc: PublicLocale, hideLabel: Boolean = false): String {
        val label = if (hideLabel) "" else """<h3 lang="${loc.code}">${t(loc, "founder.field.${field.lowercase()}")}</h3>"""
        val cls = if (hideLabel) " class=\"founder-verdict\"" else ""
        return label + paragraphs(body, cls)
    }

    fun paragraphs(body: String, cls: String = ""): String =
        body.split("\n\n").joinToString("") { "<p$cls>${esc(it).replace("\n", "<br>")}</p>" }

    fun body(texts: List<FounderTextDto>, field: FounderTextField): String? = texts.firstOrNull { it.field == field.name }?.body

    /** A place on a list: the catalogue drawing, a link to its page and a quiet arrow. Plain when the public atlas has no page for it. */
    fun stopRow(stop: FounderStopDto, loc: PublicLocale): String {
        val place = placeSlugs[stop.geoEntityId]?.let(catalogue.placesBySlug::get)
            ?: return """<span class="founder-stop"><span class="founder-stop-art" aria-hidden="true"></span><strong>${esc(stop.name)}</strong></span>"""
        return """<a class="founder-stop" href="${loc.pathPrefix}/places/${place.slug}"><span class="founder-stop-art" aria-hidden="true">${destinationArt(place)}</span><strong>${esc(stop.name)}</strong></a>"""
    }

    /** A still map of the page's places: a route when [connected], points otherwise. The list beside it carries the same content. */
    fun atlas(points: List<FounderPointDto>, connected: Boolean): String {
        if (points.isEmpty()) return ""
        val at = points.map { catalogue.mapGeometry.projectLonLat(it.longitude, it.latitude) }
        val middleX = (at.minOf { it.first } + at.maxOf { it.first }) / 2
        val middleY = (at.minOf { it.second } + at.maxOf { it.second }) / 2
        val width = maxOf((at.maxOf { it.first } - at.minOf { it.first }) * 1.5, (at.maxOf { it.second } - at.minOf { it.second }) * 1.5 * ATLAS_RATIO, 46.0)
        val height = width / ATLAS_RATIO
        val left = middleX - width / 2
        val top = middleY - height / 2
        val land = catalogue.mapGeometry.payload.let { map ->
            // Micro-territories are drawn as enlarged markers for the clickable world map. Here they would look like places.
            map.paths.filterKeys { key ->
                !catalogue.mapGeometry.isMicro(key) && map.bboxes[key]?.let { it[2] >= left && it[0] <= left + width && it[3] >= top && it[1] <= top + height } ?: false
            }.values.joinToString("") { """<path class="map-land-static" d="$it"/>""" }
        }
        val line = if (connected && at.size > 1) """<path class="route" d="M${at.joinToString("L") { num(it.first) + "," + num(it.second) }}"/>""" else ""
        val dots = at.joinToString("") { (x, y) ->
            """<circle class="halo" cx="${num(x)}" cy="${num(y)}" r="${num(width * 0.014)}"/><circle class="stop" cx="${num(x)}" cy="${num(y)}" r="${num(width * 0.0065)}"/>"""
        }
        return """<svg class="founder-atlas${if (width < CLOSE_WIDTH) " is-close" else ""}" viewBox="${num(left)} ${num(top)} ${num(width)} ${num(height)}" preserveAspectRatio="xMidYMid slice" aria-hidden="true">$land$line$dots</svg>"""
    }

    private fun num(value: Double): String = "%.2f".format(Locale.ROOT, value)

    /** Marks a text shown in its other language, so a screen reader pronounces it correctly. */
    fun lang(actual: String?, page: PublicLocale): String = if (actual == null || actual == page.code) "" else """ lang="$actual""""

    fun t(loc: PublicLocale, key: String, vararg args: Any): String = esc(i18n.get(loc, key, *args))
    fun esc(text: String): String = layout.escapeHtml(text)

    companion object {
        private const val ATLAS_RATIO = 2.4

        /** Below this width the simplified borders no longer meet, so the land is drawn as one shape. */
        private const val CLOSE_WIDTH = 160.0

        /** Authorship of the one Tripventory score. Shown for unvisited places too, so it says nothing about a visit. */
        fun byline(layout: PublicHtmlLayout, i18n: PublicWebI18n, loc: PublicLocale): String =
            """<p class="score-byline"><a href="${loc.pathPrefix}/methodology#author">${layout.escapeHtml(i18n.get(loc, "founder.byline", FounderIdentity.NAME))}</a></p>"""

        /** Pages that carry founder content revalidate on every view, so a withdrawal shows at once. */
        fun fresh(response: ResponseEntity<String>, hasFounderContent: Boolean): ResponseEntity<String> =
            if (!hasFounderContent) response else ResponseEntity.status(response.statusCode).headers { headers ->
                headers.addAll(response.headers)
                headers.setCacheControl(CacheControl.noCache())
            }.body(response.body)
    }
}
