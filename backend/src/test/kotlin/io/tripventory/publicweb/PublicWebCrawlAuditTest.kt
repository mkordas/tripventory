package io.tripventory.publicweb

import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.PublicUrlCanonicalizer
import io.tripventory.publicweb.seo.PublicationValidator
import io.tripventory.publicweb.seo.SitemapController
import io.tripventory.publicweb.web.PublicAviationController
import io.tripventory.publicweb.web.PublicGeoController
import io.tripventory.publicweb.web.PublicHomeController
import io.tripventory.publicweb.web.PublicHtmlLayout
import io.tripventory.publicweb.web.PublicProductController
import io.tripventory.publicweb.web.PublicToolsController
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Local crawl and link-integrity audit verifying internal href targets resolve cleanly,
 * reporting sitemap shard counts, eligible URL counts, and exclusion reasons.
 */
class PublicWebCrawlAuditTest {
    private val mapGeometry = PublicWorldMapGeometry()
    private val catalogue = PublicCatalogueFacade(mapGeometry)
    private val i18n = PublicWebI18n()
    private val props = PublicWebProperties(baseUrl = "https://tripventory.app", indexable = true)
    private val canonicalizer = PublicUrlCanonicalizer(props)
    private val layout = PublicHtmlLayout(i18n, props, canonicalizer)
    private val validator = PublicationValidator(catalogue, canonicalizer, props)

    private val hrefRegex = Regex("""href="(/[^"#?]*)""")

    @Test
    fun `hub pages contain zero broken internal links and print sitemap report`() {
        val home = PublicHomeController(catalogue, layout, i18n, props)
        val geo = PublicGeoController(catalogue, layout, i18n, canonicalizer, props, validator)
        val av = PublicAviationController(catalogue, layout, i18n, canonicalizer, props)
        val tools = PublicToolsController(catalogue, layout, i18n)
        val prod = PublicProductController(catalogue, layout, i18n, props)

        val pages = mapOf(
            "/" to home.homeEn().body.orEmpty(),
            "/pl/" to home.homePl().body.orEmpty(),
            "/explore" to geo.exploreEn().body.orEmpty(),
            "/places" to geo.placesEn(null).body.orEmpty(),
            "/countries" to geo.countriesEn().body.orEmpty(),
            "/collections" to geo.collectionsEn().body.orEmpty(),
            "/airports" to av.airportsEn().body.orEmpty(),
            "/tools" to tools.toolsEn().body.orEmpty(),
            "/visited-countries" to tools.visitedEn().body.orEmpty(),
            "/features" to prod.featuresEn().body.orEmpty(),
            "/methodology" to prod.methodologyEn().body.orEmpty(),
        )

        val snapshot = validator.buildSnapshot()
        val knownPaths = snapshot.eligible.mapTo(HashSet()) { it.fullPath }.apply {
            add("/app/")
            add("/app")
            add("/privacy")
            add("/terms")
            add("/pl/privacy")
            add("/pl/terms")
            add("/demo")
            add("/pl/demo")
            add("/search")
            add("/pl/search")
            add("/public-assets/public-web.css")
            add("/public-assets/og/brand-fallback.png")
            // Non-indexable places under /pl/ still serve 200 (noindex) when browsed directly.
            catalogue.places.forEach {
                add("/places/${it.slug}")
                add("/pl/places/${it.slug}")
            }
        }

        val broken = mutableListOf<String>()
        pages.forEach { (source, html) ->
            hrefRegex.findAll(html).map { it.groupValues[1] }.distinct().forEach { target ->
                val normalized = if (target == "/pl") "/pl/" else target
                if (normalized.startsWith("/public-assets/")) return@forEach
                if (normalized !in knownPaths) {
                    broken += "$source -> $target"
                }
            }
        }

        assertTrue(broken.isEmpty(), "Found broken internal links on hub pages:\n${broken.joinToString("\n")}")

        val sitemaps = SitemapController(validator, props)
        val indexXml = sitemaps.index(null).body.orEmpty()
        val shardCount = Regex("<sitemap>").findAll(indexXml).count()
        println(
            "PUBLIC_WEB_AUDIT: eligible=${snapshot.eligible.size} exclusions=${snapshot.exclusions.size} " +
                "shards=$shardCount byFamily=${snapshot.countByFamily()} exclusionReasons=${snapshot.exclusionReasons()}"
        )
        assertTrue(shardCount >= 6)
    }
}
