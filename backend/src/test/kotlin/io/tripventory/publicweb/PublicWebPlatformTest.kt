package io.tripventory.publicweb

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicLocale
import io.tripventory.publicweb.catalogue.PublicWebI18n
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.config.PublicWebProperties
import io.tripventory.publicweb.seo.JsonLdBuilder
import io.tripventory.publicweb.seo.OgImageController
import io.tripventory.publicweb.seo.PublicRouteRegistry
import io.tripventory.publicweb.seo.PublicUrlCanonicalizer
import io.tripventory.publicweb.seo.PublicationValidator
import io.tripventory.publicweb.seo.RobotsController
import io.tripventory.publicweb.seo.SitemapController
import io.tripventory.publicweb.web.PublicAviationController
import io.tripventory.publicweb.web.PublicGeoController
import io.tripventory.publicweb.web.PublicHomeController
import io.tripventory.publicweb.web.PublicHtmlLayout
import io.tripventory.publicweb.web.PublicProductController
import io.tripventory.publicweb.web.PublicSharePageController
import io.tripventory.publicweb.web.PublicToolsController
import io.tripventory.publicweb.web.PublicWebApiController
import io.tripventory.publicweb.web.PublicWebHeadersFilter
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicWebPlatformTest {
    private val mapGeometry = PublicWorldMapGeometry()
    private val catalogue = PublicCatalogueFacade(mapGeometry)
    private val i18n = PublicWebI18n()
    private val prodProps = PublicWebProperties(baseUrl = "https://tripventory.app", indexable = true)
    private val stagingProps = PublicWebProperties(baseUrl = "https://preview.tripventory.app", indexable = false)
    private val canonicalizer = PublicUrlCanonicalizer(prodProps)
    private val layout = PublicHtmlLayout(i18n, prodProps, canonicalizer)
    private val validator = PublicationValidator(catalogue, canonicalizer, prodProps)
    private val registry = PublicRouteRegistry()

    @Test
    fun `canonical catalogue loads 270 territories and exact country definitions`() {
        assertEquals(270, mapGeometry.payload.paths.size)
        assertEquals(270, catalogue.countries.size)
        assertEquals(193, catalogue.countriesInDefinition(CountryDefinition.UN_193).size)
        assertEquals(195, catalogue.countriesInDefinition(CountryDefinition.UN_195).size)
        assertEquals(249, catalogue.countriesInDefinition(CountryDefinition.ISO_249).size)
        assertTrue(catalogue.places.size >= 300, "Expected >=300 places, got ${catalogue.places.size}")
        assertTrue(catalogue.airports.size >= 150, "Expected >=150 airports, got ${catalogue.airports.size}")
        assertTrue(catalogue.airlines.size >= 150, "Expected >=150 airlines, got ${catalogue.airlines.size}")
        assertTrue(catalogue.aircraft.size >= 150, "Expected >=150 aircraft, got ${catalogue.aircraft.size}")
        assertTrue(catalogue.collections.size >= 7, "Expected >=7 collections, got ${catalogue.collections.size}")
        assertTrue(catalogue.achievements.size >= 50, "Expected >=50 achievement families, got ${catalogue.achievements.size}")
    }

    @Test
    fun `compare math matches exact required synthetic test case A133 B74 I61`() {
        val un193 = catalogue.countriesInDefinition(CountryDefinition.UN_193).map { it.mapKey }
        assertEquals(193, un193.size)
        val shared = un193.take(61).toSet()
        val onlyA = un193.drop(61).take(72).toSet()
        val onlyB = un193.drop(61 + 72).take(13).toSet()
        val r = catalogue.compareSets(shared + onlyA, shared + onlyB, CountryDefinition.UN_193)
        assertEquals(133, r.totalA)
        assertEquals(74, r.totalB)
        assertEquals(61, r.intersection.size)
        assertEquals(72, r.onlyA.size)
        assertEquals(13, r.onlyB.size)
        assertEquals(146, r.union.size)
        assertEquals(193, r.definitionDenominator)
    }

    @Test
    fun `travel dna produces deterministic archetypes without percentiles`() {
        val euSample = catalogue.countriesInContinent("EU").take(14).map { it.mapKey }.toSet()
        val dna = catalogue.evaluateTravelDna(euSample)
        assertTrue(dna.any { it.id == "european-specialist" })
        assertTrue(dna.all { !it.explanationEn.contains("%") })
        assertTrue(catalogue.evaluateTravelDna(emptySet()).isEmpty())
    }

    @Test
    fun `canonicalizer strips tracking params and rejects unsafe redirects`() {
        assertEquals("https://tripventory.app/countries/italy", canonicalizer.canonicalUrl("/countries/italy/"))
        assertEquals("https://tripventory.app/pl/", canonicalizer.canonicalUrl("/pl"))
        val stripped = canonicalizer.stripTrackingParams(
            mapOf("utm_source" to arrayOf("google"), "fbclid" to arrayOf("123"), "page" to arrayOf("2"))
        )
        assertEquals(mapOf("page" to "2"), stripped)
        assertNull(canonicalizer.safeLocalReturnTo("https://evil.example/x"))
        assertNull(canonicalizer.safeLocalReturnTo("//evil.example/x"))
        assertNull(canonicalizer.safeLocalReturnTo("javascript:alert(1)"))
        assertEquals("/visited-countries", canonicalizer.safeLocalReturnTo("/visited-countries"))
    }

    @Test
    fun `homepage renders semantic HTML, self canonical, reciprocal hreflang, legacy hash bootstrap and SVG map`() {
        val ctrl = PublicHomeController(catalogue, layout, i18n, prodProps)
        val en = ctrl.homeEn()
        assertEquals(HttpStatus.OK, en.statusCode)
        val html = en.body!!
        assertTrue(html.contains("""<html lang="en""""))
        assertTrue(html.contains("""<link rel="canonical" href="https://tripventory.app/">"""))
        assertTrue(html.contains("""hreflang="en" href="https://tripventory.app/""""))
        assertTrue(html.contains("""hreflang="pl" href="https://tripventory.app/pl/""""))
        assertTrue(html.contains("""hreflang="x-default" href="https://tripventory.app/""""))
        assertTrue(html.contains("How much of the world have you seen?"))
        assertTrue(html.contains("""id="hero-world-map""""))
        assertTrue(html.contains("#/s/"))
        assertFalse(html.contains("composeApp.js"))

        val pl = ctrl.homePl().body!!
        assertTrue(pl.contains("""<html lang="pl""""))
        assertTrue(pl.contains("""<link rel="canonical" href="https://tripventory.app/pl/">"""))
        assertTrue(pl.contains("Ile świata udało się zobaczyć?"))
    }

    @Test
    fun `pagination normalizes page=1, serves page=2, and returns 404 for invalid or out-of-range`() {
        val geo = PublicGeoController(catalogue, layout, i18n, canonicalizer, prodProps)
        val p1 = geo.placesEn("1")
        assertEquals(HttpStatus.MOVED_PERMANENTLY, p1.statusCode)
        assertEquals("/places", p1.headers.location?.toString())

        val p2 = geo.placesEn("2")
        assertEquals(HttpStatus.OK, p2.statusCode)
        assertTrue(p2.body!!.contains("""href="https://tripventory.app/places?page=2""""))

        assertEquals(HttpStatus.NOT_FOUND, geo.placesEn("999").statusCode)
        assertEquals(HttpStatus.NOT_FOUND, geo.placesEn("abc").statusCode)
        assertEquals(HttpStatus.NOT_FOUND, geo.placeEn("does-not-exist-place").statusCode)
    }

    @Test
    fun `permanent aliases redirect with 301 and zero chains`() {
        val tools = PublicToolsController(catalogue, layout, i18n)
        val av = PublicAviationController(catalogue, layout, i18n, canonicalizer, prodProps)
        assertEquals(HttpStatus.MOVED_PERMANENTLY, tools.visitedAliasEn().statusCode)
        assertEquals("/visited-countries", tools.visitedAliasEn().headers.location?.toString())
        assertEquals("/pl/visited-countries", tools.visitedAliasPl().headers.location?.toString())
        assertEquals("/airports", av.mapAlias().headers.location?.toString())
        assertEquals("/visited-countries", registry.aliasTarget("/country-counter"))
    }

    @Test
    fun `json-ld escapes dangerous script breakout strings safely`() {
        val raw = JsonLdBuilder.graph(
            JsonLdBuilder.country("https://tripventory.app/countries/test", """Test</script><script>alert(1)</script>""", "TS")
        )
        assertFalse(raw.contains("</script><script>"))
        assertTrue(raw.contains("\\u003c/script\\u003e"))
    }

    @Test
    fun `robots txt reflects environment indexability safely`() {
        val prodRobots = RobotsController(prodProps).robots().body!!
        assertTrue(prodRobots.contains("Sitemap: https://tripventory.app/sitemap.xml"))
        assertFalse(prodRobots.contains("/s/"))

        val stagingRobots = RobotsController(stagingProps).robots().body!!
        assertTrue(stagingRobots.contains("Disallow: /"))
        assertFalse(stagingRobots.contains("Sitemap:"))
    }

    @Test
    fun `sitemaps parse as valid XML, exclude draft legal and share tokens, and support 304 ETag`() {
        val report = validator.buildSnapshot()
        assertTrue(report.eligible.size > 500, "Expected >500 eligible URLs, got ${report.eligible.size}")
        assertTrue(report.eligible.none { it.fullPath.startsWith("/s/") || it.fullPath.contains("/privacy") || it.fullPath.contains("/terms") })
        assertTrue(report.exclusions.any { it.reason == "draft_legal_pending_tv1009" })

        val ctrl = SitemapController(validator, prodProps)
        val idxResp = ctrl.index(null)
        assertEquals(HttpStatus.OK, idxResp.statusCode)
        val etag = idxResp.headers.eTag
        assertNotNull(etag)
        assertEquals(HttpStatus.NOT_MODIFIED, ctrl.index(etag).statusCode)

        val dbf = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = dbf.newDocumentBuilder().parse(ByteArrayInputStream(idxResp.body!!.toByteArray(Charsets.UTF_8)))
        val sitemapNodes = doc.getElementsByTagName("sitemap")
        assertTrue(sitemapNodes.length >= 6, "Expected >=6 sitemap shards, got ${sitemapNodes.length}")

        val enCore = ctrl.shard("en-core-1", null)
        assertEquals(HttpStatus.OK, enCore.statusCode)
        dbf.newDocumentBuilder().parse(ByteArrayInputStream(enCore.body!!.toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `share routes return fail-closed 404 with no-store, noindex, no-referrer and generic OG fallback`() {
        val shares = PublicSharePageController(layout, i18n)
        val resp = shares.snapshotEn("TEST_SYNTH_TOKEN_12345")
        assertEquals(HttpStatus.NOT_FOUND, resp.statusCode)
        assertTrue(resp.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("noindex, nofollow", resp.headers.getFirst("X-Robots-Tag"))
        assertEquals("no-referrer", resp.headers.getFirst("Referrer-Policy"))
        assertTrue(resp.body!!.contains("brand-fallback.png"))
        assertFalse(resp.body!!.contains("TEST_SYNTH_TOKEN_12345"))
    }

    @Test
    fun `headers filter prevents public caching of authenticated requests and enforces staging noindex`() {
        val stagingFilter = PublicWebHeadersFilter(stagingProps)
        val req = MockHttpServletRequest("GET", "/countries/italy")
        val res = MockHttpServletResponse()
        stagingFilter.doFilter(req, res, MockFilterChain())
        assertEquals("noindex, nofollow", res.getHeader("X-Robots-Tag"))
        assertEquals("nosniff", res.getHeader("X-Content-Type-Options"))

        val authFilter = PublicWebHeadersFilter(prodProps)
        val authReq = MockHttpServletRequest("GET", "/countries/italy").apply {
            addHeader("Authorization", "Bearer synth-token")
        }
        val authRes = MockHttpServletResponse()
        authFilter.doFilter(authReq, authRes, MockFilterChain())
        assertNull(authRes.getHeader("X-Robots-Tag"))
        assertEquals("private, no-store", authRes.getHeader("Cache-Control"))
    }

    @Test
    fun `draft legal and empty search pages return expected robots and status`() {
        val prod = PublicProductController(catalogue, layout, i18n, prodProps)
        val privacy = prod.privacyEn()
        assertEquals(HttpStatus.OK, privacy.statusCode)
        assertTrue(privacy.body!!.contains("noindex, nofollow"))
        assertTrue(privacy.body!!.contains("TV-1009"))

        val emptySearch = prod.searchEn("zzzznonexistentquery999")
        assertEquals(HttpStatus.OK, emptySearch.statusCode)
        assertTrue(emptySearch.body!!.contains("noindex, follow"))
        assertTrue(emptySearch.body!!.contains("No catalogue matches"))
    }

    @Test
    fun `og image generator outputs valid 1200x630 PNGs`() {
        val og = OgImageController(catalogue)
        val fallback = og.brandFallback().body!!
        val img1 = ImageIO.read(ByteArrayInputStream(fallback))
        assertEquals(1200, img1.width)
        assertEquals(630, img1.height)

        val country = og.dynamicCard("country", "italy").body!!
        val img2 = ImageIO.read(ByteArrayInputStream(country))
        assertEquals(1200, img2.width)
        assertEquals(630, img2.height)
    }

    @Test
    fun `public web api returns search results and accurate great circle distance`() {
        val api = PublicWebApiController(catalogue)
        val searchHits = api.search("pol", "pl").body!!
        assertTrue(searchHits.isNotEmpty())
        val dist = api.flightDistance(50.0777, 19.7848, 35.7647, 140.3864).body!!
        val km = dist["km"] as Double
        assertTrue(km in 8800.0..8870.0, "Expected KRK-NRT ~8834 km, got $km")
    }
}
