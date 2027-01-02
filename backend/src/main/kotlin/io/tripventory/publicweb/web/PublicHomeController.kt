package io.tripventory.publicweb.web

import io.tripventory.backend.isLocalPreviewConfigured
import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.JsonLdBuilder
import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.context.annotation.Conditional
import org.springframework.core.type.AnnotatedTypeMetadata
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.TimeUnit

/**
 * The public root is normally server-rendered, including ordinary local runs.
 * The explicitly configured private Lite runtime is the sole exception: its
 * scoped root must serve the prebuilt Compose app, not an absolute public /app/ link.
 */
class PublicHomeOutsideLocalPreview : Condition {
    override fun matches(context: ConditionContext, metadata: AnnotatedTypeMetadata): Boolean =
        !isLocalPreviewConfigured(context.environment)
}

@RestController
class PublicHomeController(
    private val catalogue: PublicCatalogueFacade,
    private val layout: PublicHtmlLayout,
    private val i18n: PublicWebI18n,
    private val properties: PublicWebProperties,
    private val founder: FounderHtml? = null,
) {
    fun homeEn(): ResponseEntity<String> = renderHome(PublicLocale.EN)

    @GetMapping("/pl", "/pl/", produces = [MediaType.TEXT_HTML_VALUE])
    fun homePl(): ResponseEntity<String> = renderHome(PublicLocale.PL)

    private fun renderHome(loc: PublicLocale): ResponseEntity<String> {
        val pfx = loc.pathPrefix
        val base = properties.normalizedBaseUrl
        val unCount = catalogue.countriesInDefinition(CountryDefinition.UN_193).size
        val previewKeys = setOf("POL", "DEU", "FRA", "ITA", "ESP", "GBR", "NOR", "ISL", "GRC", "JPN", "THA", "USA", "CAN", "BRA", "MAR", "EGY", "AUS")
        val quickPickKeys = previewKeys.toList()

        val mapPaths = catalogue.mapGeometry.payload.paths.entries.joinToString("") { (key, d) ->
            val country = catalogue.countriesByKey[key]
            val name = layout.escapeHtml(country?.name(loc) ?: key)
            val cls = if (key in previewKeys) "map-land is-preview" else "map-land"
            """<path class="$cls" data-key="$key" data-name="$name" d="$d" tabindex="0" role="button" aria-label="$name"/>"""
        }

        // Great-circle arc preview: KRK -> NRT (Warsaw/Krakow to Tokyo visual flourish)
        val (x1, y1) = catalogue.mapGeometry.projectLonLat(19.78, 50.08)
        val (x2, y2) = catalogue.mapGeometry.projectLonLat(140.39, 35.76)
        val mx = (x1 + x2) / 2.0
        val my = minOf(y1, y2) - 70.0
        val arcSvg = """<g class="demo-arcs" aria-hidden="true"><path d="M${x1.toInt()},${y1.toInt()} Q${mx.toInt()},${my.toInt()} ${x2.toInt()},${y2.toInt()}" fill="none" stroke="#78C9F5" stroke-width="1.8" stroke-dasharray="5 4" opacity="0.85"/><circle cx="${x1.toInt()}" cy="${y1.toInt()}" r="3.5" fill="#D9B978"/><circle cx="${x2.toInt()}" cy="${y2.toInt()}" r="3.5" fill="#32C49A"/></g>"""

        val quickChips = quickPickKeys.mapNotNull { key ->
            val c = catalogue.countriesByKey[key] ?: return@mapNotNull null
            """<button type="button" class="chip-select" data-pick-key="${c.mapKey}" aria-pressed="false">${c.flagEmoji()} ${layout.escapeHtml(c.name(loc))}</button>"""
        }.joinToString("")

        val topPlaces = catalogue.places.take(6).joinToString("") { p ->
            val scoreBadge = p.score?.let { """<span class="score-pill">${"%.1f".format(it.totalOutOf100)}</span>""" }.orEmpty()
            val cNames = p.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.name(loc) }.joinToString(", ")
            """
            <a class="atlas-card" href="$pfx/places/${p.slug}">
              ${destinationArt(p)}
              <div class="card-top"><span class="eyebrow">${layout.escapeHtml(p.category)}</span>$scoreBadge</div>
              <h3>${layout.escapeHtml(p.name(loc))}</h3>
              <p class="muted small">${layout.escapeHtml(cNames.ifBlank { p.description(loc).orEmpty().take(90) })}</p>
            </a>
            """.trimIndent()
        }

        val collectionsHtml = catalogue.collections.take(6).joinToString("") { col ->
            """
            <a class="atlas-card" href="$pfx/collections/${col.slug}">
              <div class="card-top"><span class="eyebrow">${layout.escapeHtml(i18n.get(loc, "home.collection_count"))} · ${col.memberCount}</span><span class="gold-dot" aria-hidden="true"></span></div>
              <h3>${layout.escapeHtml(col.name(loc))}</h3>
              <p class="muted small">${layout.escapeHtml(col.description(loc).take(110))}</p>
            </a>
            """.trimIndent()
        }

        val fpSvg = catalogue.mapGeometry.fingerprintPreviewSvg(previewKeys.toList(), i18n.get(loc, "home.story.fingerprint.title"))

        val jsonLd = JsonLdBuilder.graph(
            JsonLdBuilder.webSite(base, "Tripventory", "$base$pfx/search?q={q}"),
            JsonLdBuilder.organization(base, "Tripventory"),
            JsonLdBuilder.softwareApplication(base, "Tripventory", i18n.get(loc, "home.description")),
        )

        val introduction = founder?.introduction(loc)
        val founderBand = introduction?.let { founder.band(it, loc) }.orEmpty()

        val body = """
        <section class="hero-atlas">
          <div class="hero-copy">
            <p class="kicker">${layout.escapeHtml(i18n.get(loc, "site.tagline"))}</p>
            <h1>${layout.escapeHtml(i18n.get(loc, "home.hero.headline"))}</h1>
            <p class="hero-sub">${layout.escapeHtml(i18n.get(loc, "home.hero.sub"))}</p>
            <div class="hero-ctas">
              <a class="btn-primary btn-lg" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_primary"))}</a>
              <a class="btn-secondary btn-lg" href="$pfx/explore">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_secondary"))}</a>
            </div>
            <p class="hero-meta">
              <a class="quiet-link" href="$pfx/demo">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_demo"))}</a>
              <span aria-hidden="true">·</span>
              <span>${layout.escapeHtml(i18n.get(loc, "home.hero.reassurance"))}</span>
            </p>
            <div class="quick-selector" aria-label="${layout.escapeHtml(i18n.get(loc, "home.selector.label"))}">
              <div class="quick-selector-head">
                <span id="hero-map-badge" class="badge-preview">${layout.escapeHtml(i18n.get(loc, "home.preview.badge"))}</span>
                <strong id="hero-counter" class="tnum" aria-live="polite">${previewKeys.size} / $unCount</strong>
                <button type="button" id="hero-undo" class="btn-mini" hidden>${layout.escapeHtml(i18n.get(loc, "home.selected.undo"))}</button>
                <a id="hero-save" class="btn-mini gold" href="$pfx/visited-countries" hidden>${layout.escapeHtml(i18n.get(loc, "home.selected.save"))}</a>
              </div>
              <div class="chip-grid" id="hero-quick-chips">$quickChips</div>
            </div>
          </div>
          <div class="hero-map-frame">
            <svg id="hero-world-map" class="world-svg" viewBox="0 0 1000 500" role="group" aria-label="${layout.escapeHtml(i18n.get(loc, "js.hero.map_aria"))}" data-denominator="$unCount">
              <rect width="1000" height="500" fill="transparent"/>
              <g id="hero-map-land">$mapPaths</g>
              $arcSvg
            </svg>
            <div class="map-caption">
              <span class="small muted">${layout.escapeHtml(i18n.get(loc, "home.selector.label"))}</span>
              <a class="small" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "home.selector.paste"))} →</a>
            </div>
          </div>
        </section>

        $founderBand

        <section class="story-section">
          <div class="section-head">
            <h2>${layout.escapeHtml(i18n.get(loc, "home.story.places.title"))}</h2>
            <p class="muted">${layout.escapeHtml(i18n.get(loc, "home.story.places.sub"))}</p>
            <a class="quiet-link" href="$pfx/places">${layout.escapeHtml(i18n.get(loc, "common.view_all"))} (${catalogue.places.size}) →</a>
          </div>
          <div class="card-grid">$topPlaces</div>
        </section>

        <section class="story-split">
          <div class="split-copy">
            <p class="kicker">Aviation</p>
            <h2>${layout.escapeHtml(i18n.get(loc, "home.story.route.title"))}</h2>
            <p class="muted">${layout.escapeHtml(i18n.get(loc, "home.story.route.sub"))}</p>
            <div class="cta-row">
              <a class="btn-secondary" href="$pfx/flight-distance">${layout.escapeHtml(i18n.get(loc, "footer.tools"))}</a>
              <a class="quiet-link" href="$pfx/airports">${layout.escapeHtml(i18n.get(loc, "nav.aviation"))} (${catalogue.airports.size}) →</a>
            </div>
          </div>
          <div class="split-visual card-surface">
            <div class="flight-demo-row"><strong class="tnum">KRK</strong><span class="arc-line"></span><strong class="tnum">NRT</strong></div>
            <p class="small muted tnum">${"%,.0f".format(catalogue.greatCircleKm(50.0777, 19.7848, 35.7647, 140.3864))} km · ${layout.escapeHtml(i18n.get(loc, "common.straight_line_note"))}</p>
          </div>
        </section>

        <section class="story-section">
          <div class="section-head">
            <h2>${layout.escapeHtml(i18n.get(loc, "home.story.sets.title"))}</h2>
            <p class="muted">${layout.escapeHtml(i18n.get(loc, "home.story.sets.sub"))}</p>
            <a class="quiet-link" href="$pfx/collections">${layout.escapeHtml(i18n.get(loc, "common.view_all"))} →</a>
          </div>
          <div class="card-grid">$collectionsHtml</div>
        </section>

        <section class="story-split reverse">
          <div class="split-copy">
            <p class="kicker">Travel Fingerprint</p>
            <h2>${layout.escapeHtml(i18n.get(loc, "home.story.fingerprint.title"))}</h2>
            <p class="muted">${layout.escapeHtml(i18n.get(loc, "home.story.fingerprint.sub"))}</p>
            <div class="cta-row">
              <a class="btn-primary" href="$pfx/fingerprint">${layout.escapeHtml(i18n.get(loc, "fingerprint.h1"))}</a>
              <a class="quiet-link" href="$pfx/compare">${layout.escapeHtml(i18n.get(loc, "compare.h1"))} →</a>
            </div>
          </div>
          <div class="split-visual fp-frame">$fpSvg</div>
        </section>

        <section class="final-cta">
          <h2>${layout.escapeHtml(i18n.get(loc, "home.story.save.title"))}</h2>
          <p class="muted">${layout.escapeHtml(i18n.get(loc, "home.story.save.sub"))}</p>
          <div class="hero-ctas center">
            <a class="btn-primary btn-lg" href="$pfx/visited-countries">${layout.escapeHtml(i18n.get(loc, "home.hero.cta_primary"))}</a>
            <a class="btn-secondary btn-lg" href="/app/">${layout.escapeHtml(i18n.get(loc, "nav.signin"))}</a>
          </div>
        </section>
        """.trimIndent()

        val html = layout.render(
            PublicPageMeta(
                locale = loc,
                logicalPath = "/",
                title = i18n.get(loc, "home.title"),
                description = i18n.get(loc, "home.description"),
                jsonLd = jsonLd,
                includeLegacyHashBootstrap = (loc == PublicLocale.EN),
                includeMapScript = true,
            ),
            body,
        )
        return FounderHtml.fresh(
            ResponseEntity.ok().cacheControl(CacheControl.maxAge(5, TimeUnit.MINUTES).cachePublic()).body(html),
            hasFounderContent = introduction != null,
        )
    }
}

/** The explicit private static-app preview reserves its scoped root for Boot's welcome page.
 * Public SSR remains the default, and the localized public home is independent of this entry point. */
@RestController
@Conditional(PublicHomeOutsideLocalPreview::class)
@ConditionalOnProperty(name = ["tripventory.local.preview-app-root"], havingValue = "false", matchIfMissing = true)
class PublicRootController(private val home: PublicHomeController) {
    @GetMapping("/", produces = [MediaType.TEXT_HTML_VALUE])
    fun homeEn(): ResponseEntity<String> = home.homeEn()
}
