package io.tripventory.publicweb.web

import io.tripventory.explore.application.ExploreIdentity
import io.tripventory.founder.application.FounderPublicService
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.shared.api.FounderFactDto
import io.tripventory.shared.api.FounderIdentity
import io.tripventory.shared.api.FounderMarkDto
import io.tripventory.shared.api.FounderPlaceDto
import io.tripventory.shared.api.FounderProfileDto
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderTextDto
import io.tripventory.shared.api.FounderTextField
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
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
        val lead = LEAD.filter { it in texts }.take(LEAD_COUNT)
        val rest = content.texts.map { it.field }.filter { it !in lead }
        return """
        <section class="founder-take" aria-labelledby="founder-take-title"${lang(content.locale, loc)}>
          <h2 id="founder-take-title" lang="${loc.code}">${t(loc, "founder.take.title")}</h2>
          ${marks(content.marks, loc)}
          ${lead.joinToString("") { text(it, texts.getValue(it), loc, hideLabel = it == FounderTextField.VERDICT.name) }}
          ${if (rest.isEmpty()) "" else """<details><summary lang="${loc.code}">${t(loc, "founder.take.more")}</summary>${rest.joinToString("") { text(it, texts.getValue(it), loc) }}</details>"""}
          ${facts(content.facts, loc)}
        </section>
        """.trimIndent()
    }

    fun band(profile: FounderProfileDto, loc: PublicLocale): String {
        val headline = body(profile.texts, FounderTextField.HEADLINE) ?: body(profile.texts, FounderTextField.INTRO).orEmpty()
        val closing = body(profile.texts, FounderTextField.CLOSING)?.let { """<p class="muted"${lang(profile.locale, loc)}>${esc(it)}</p>""" }.orEmpty()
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
            val month = mark.month?.let { " · " + it.takeLast(2) + "/" + it.take(4) }.orEmpty()
            """<li>${t(loc, "founder.mark.${mark.kind.lowercase()}")}<span class="tnum">$month</span></li>"""
        } + "</ul>"

    private fun facts(facts: List<FounderFactDto>, loc: PublicLocale): String = if (facts.isEmpty()) "" else
        """<div class="founder-facts" lang="${loc.code}"><h3>${t(loc, "founder.facts.title")}</h3><dl>""" + facts.joinToString("") { fact ->
            val scope = fact.scope.takeIf { it.isNotBlank() }?.let { " · ${esc(it)}" }.orEmpty()
            """<div><dt>${t(loc, "founder.fact.${fact.fact.lowercase()}")}$scope</dt><dd>${esc(fact.value)}<span class="micro muted">${t(loc, "founder.fact.checked", fact.checkedOn, fact.validUntil, fact.source)}</span></dd></div>"""
        } + "</dl></div>"

    fun text(field: String, body: String, loc: PublicLocale, hideLabel: Boolean = false): String {
        val label = if (hideLabel) "" else """<h3 lang="${loc.code}">${t(loc, "founder.field.${field.lowercase()}")}</h3>"""
        val cls = if (hideLabel) " class=\"founder-verdict\"" else ""
        return label + paragraphs(body, cls)
    }

    fun paragraphs(body: String, cls: String = ""): String =
        body.split("\n\n").joinToString("") { "<p$cls>${esc(it).replace("\n", "<br>")}</p>" }

    fun body(texts: List<FounderTextDto>, field: FounderTextField): String? = texts.firstOrNull { it.field == field.name }?.body

    /** Link to a place page when the public atlas has one. */
    fun stopLink(stop: FounderStopDto, loc: PublicLocale): String =
        placeSlugs[stop.geoEntityId]?.let { """<a href="${loc.pathPrefix}/places/$it">${esc(stop.name)}</a>""" } ?: esc(stop.name)

    /** Marks a text shown in its other language, so a screen reader pronounces it correctly. */
    fun lang(actual: String?, page: PublicLocale): String = if (actual == null || actual == page.code) "" else """ lang="$actual""""

    fun t(loc: PublicLocale, key: String, vararg args: Any): String = esc(i18n.get(loc, key, *args))
    fun esc(text: String): String = layout.escapeHtml(text)

    companion object {
        private const val LEAD_COUNT = 3
        private val LEAD = listOf(
            FounderTextField.VERDICT, FounderTextField.INSIDER_TIP, FounderTextField.VIEWPOINT, FounderTextField.DETOUR, FounderTextField.FIRST_IMPRESSION,
            FounderTextField.SURPRISE, FounderTextField.EXPECTATIONS, FounderTextField.TIME_ALLOWANCE,
        ).map { it.name }

        /** Authorship of the one Tripventory score. Shown for unvisited places too, so it says nothing about a visit. */
        fun byline(layout: PublicHtmlLayout, i18n: PublicWebI18n, loc: PublicLocale): String =
            """<p class="score-byline">${layout.escapeHtml(i18n.get(loc, "founder.byline", FounderIdentity.NAME))} · <a href="${loc.pathPrefix}/methodology#author">${layout.escapeHtml(i18n.get(loc, "founder.byline.more"))}</a></p>"""

        /** Pages that carry founder content revalidate on every view, so a withdrawal shows at once. */
        fun fresh(response: ResponseEntity<String>, hasFounderContent: Boolean): ResponseEntity<String> =
            if (!hasFounderContent) response else ResponseEntity.ok().cacheControl(CacheControl.noCache()).body(response.body)
    }
}
