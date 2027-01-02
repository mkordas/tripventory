package io.tripventory.publicweb

import io.tripventory.privacy.application.PrivacyService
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
import io.tripventory.publicweb.web.PublicRootController
import io.tripventory.publicweb.web.PublicHtmlLayout
import io.tripventory.publicweb.web.PublicProductController
import io.tripventory.publicweb.web.PublicSharePageController
import io.tripventory.publicweb.web.PublicToolsController
import io.tripventory.publicweb.web.PublicWebApiController
import io.tripventory.publicweb.web.PublicWebHeadersFilter
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import io.tripventory.shared.api.WrappedSnapshotSummaryDto
import org.mockito.Mockito
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.test.context.runner.ApplicationContextRunner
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
import kotlin.test.assertNotEquals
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

    private fun emptyPrivacyProvider(): ObjectProvider<PrivacyService> =
        org.springframework.beans.factory.support.StaticListableBeanFactory().let {
            org.springframework.beans.factory.support.DefaultListableBeanFactory().getBeanProvider(PrivacyService::class.java)
        }

    private fun mockPrivacyProvider(service: PrivacyService): ObjectProvider<PrivacyService> =
        org.springframework.beans.factory.support.DefaultListableBeanFactory().apply {
            registerSingleton("privacyService", service)
        }.getBeanProvider(PrivacyService::class.java)

    @Test
    fun `private app preview reserves only the root from public SSR`() {
        val runner = ApplicationContextRunner()
            .withUserConfiguration(PublicHomeController::class.java, PublicRootController::class.java)
            .withBean(PublicCatalogueFacade::class.java, { catalogue })
            .withBean(PublicHtmlLayout::class.java, { layout })
            .withBean(PublicWebI18n::class.java, { i18n })
            .withBean(PublicWebProperties::class.java, { prodProps })
        runner.run { context ->
            assertNull(context.startupFailure)
            assertEquals(HttpStatus.OK, context.getBean(PublicRootController::class.java).homeEn().statusCode)
            assertEquals(HttpStatus.OK, context.getBean(PublicHomeController::class.java).homePl().statusCode)
        }
        runner.withPropertyValues("tripventory.local.preview-app-root=true").run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.getBeansOfType(PublicRootController::class.java).isEmpty())
            assertEquals(HttpStatus.OK, context.getBean(PublicHomeController::class.java).homePl().statusCode)
        }
        runner.withPropertyValues("tripventory.local.preview-app-root=false").run { context ->
            assertNull(context.startupFailure)
            assertEquals(HttpStatus.OK, context.getBean(PublicRootController::class.java).homeEn().statusCode)
        }
    }

    @Test
    fun `canonical catalogue loads 270 territories and exact country definitions`() {
        assertEquals(270, mapGeometry.payload.paths.size)
        assertEquals(270, catalogue.countries.size)
        assertEquals(193, catalogue.countriesInDefinition(CountryDefinition.UN_193).size)
        assertEquals(195, catalogue.countriesInDefinition(CountryDefinition.UN_195).size)
        assertEquals(249, catalogue.countriesInDefinition(CountryDefinition.ISO_249).size)
        assertTrue(catalogue.places.size >= 300)
        assertTrue(catalogue.airports.size >= 150)
        assertTrue(catalogue.airlines.size >= 150)
        assertTrue(catalogue.aircraft.size >= 150)
        assertTrue(catalogue.collections.size >= 7)
        assertTrue(catalogue.achievements.size >= 50)
        // A4.2: snapshotVersion comes from real catalogue reviewedAt, never hardcoded 2026-12-30.
        assertNotEquals("2026-12-30", catalogue.snapshotVersion)
    }

    @Test
    fun `R1 share resolver serves authorised redacted snapshot, revokes immediately, handles 503`() {
        val service = Mockito.mock(PrivacyService::class.java)
        val synthDto = PublicRedactedSnapshotDto(
            scope = PrivacyScopeDto.WRAPPED_SUMMARY,
            title = "Synthetic Atlas 2026",
            periodYear = 2026,
            generatedDate = "2026-12-09",
            wrappedSummary = WrappedSnapshotSummaryDto(
                year = 2026,
                visitedCountries = 42,
                totalCountries = 193,
                worldPercent = 21.8,
                flights = 18,
                distanceKm = 34500,
                airports = 22,
                hoursInAir = 51,
                airlines = 7,
            ),
        )
        Mockito.`when`(service.resolvePublicSnapshot("tvs_snap_VALID_SYNTH")).thenReturn(synthDto)
        Mockito.`when`(service.resolvePublicSnapshot("tvs_snap_REVOKED_SYNTH")).thenReturn(null)
        Mockito.`when`(service.resolvePublicSnapshot("tvs_snap_ERROR_SYNTH")).thenThrow(RuntimeException("transient db"))

        val shares = PublicSharePageController(layout, i18n, mockPrivacyProvider(service))

        val okEn = shares.snapshotEn("tvs_snap_VALID_SYNTH")
        assertEquals(HttpStatus.OK, okEn.statusCode)
        assertTrue(okEn.body!!.contains("Synthetic Atlas 2026"))
        assertTrue(okEn.body!!.contains("42 / 193"))
        assertTrue(okEn.body!!.contains("34,500 km"))
        assertTrue(okEn.body!!.contains("brand-fallback.png"))
        assertTrue(okEn.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("noindex, nofollow", okEn.headers.getFirst("X-Robots-Tag"))
        assertEquals("no-referrer", okEn.headers.getFirst("Referrer-Policy"))
        assertFalse(okEn.body!!.contains("tvs_snap_VALID_SYNTH"))

        val okPl = shares.snapshotPl("tvs_snap_VALID_SYNTH")
        assertEquals(HttpStatus.OK, okPl.statusCode)
        assertTrue(okPl.body!!.contains("Stwórz własną mapę"))

        val revoked = shares.snapshotEn("tvs_snap_REVOKED_SYNTH")
        assertEquals(HttpStatus.NOT_FOUND, revoked.statusCode)
        assertFalse(revoked.body!!.contains("Synthetic Atlas 2026"))
        assertTrue(revoked.headers.cacheControl.orEmpty().contains("no-store"))

        val transient = shares.snapshotEn("tvs_snap_ERROR_SYNTH")
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, transient.statusCode)
        assertEquals("5", transient.headers.getFirst("Retry-After"))
    }

    @Test
    fun `R2 compare math matches A133 B74 I61 and resolves aliases and unknowns`() {
        val un193 = catalogue.countriesInDefinition(CountryDefinition.UN_193).map { it.mapKey }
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

        val api = PublicWebApiController(catalogue)
        val idxBody = api.countriesIndex().body!!
        assertEquals(catalogue.snapshotVersion, idxBody["version"])
        @Suppress("UNCHECKED_CAST")
        val countries = idxBody["countries"] as List<Map<String, Any?>>
        assertTrue(countries.any { it["mapKey"] == "ISL" && it["isIsland"] == true && it["isNordic"] == true })
        val wnBody = api.whereNextCandidates("en").body!!
        @Suppress("UNCHECKED_CAST")
        val cands = wnBody["candidates"] as List<Map<String, Any?>>
        assertTrue(cands.size in 1..120)
        val geoBody = api.placesGeo("pl").body!!
        @Suppress("UNCHECKED_CAST")
        val geoPlaces = geoBody["places"] as List<Map<String, Any?>>
        assertTrue(geoPlaces.isNotEmpty())
    }

    @Test
    fun `R5 where next respects selected countries, exclusions and exhaustion`() {
        val first = catalogue.whereNext(emptySet(), emptySet(), 0)
        assertTrue(first.all { it.place != null })
        val firstSlug = first.first().place!!.slug
        val afterExclude = catalogue.whereNext(emptySet(), setOf(firstSlug), 0)
        assertNotEquals(firstSlug, afterExclude.first().place?.slug)
        val exhausted = catalogue.whereNext(catalogue.countries.map { it.mapKey }.toSet(), emptySet(), 0)
        assertTrue(exhausted.all { it.exhausted && it.place == null })
    }

    @Test
    fun `where next explanations describe actual destinations after offset and fallback`() {
        val demo = catalogue.whereNext(emptySet(), emptySet(), 1)
        assertTrue(demo.all { it.place != null })
        assertEquals("A starting point from our ranked selection.", demo.first().reasonEn)
        assertEquals("Another destination from our ranked selection.", demo.last().reasonEn)
        val selected = catalogue.countries.groupBy { it.continentCode }.values.map { it.first().mapKey }.toSet()
        val fallback = catalogue.whereNext(selected, emptySet(), 1).single { it.slot == "different" }
        assertNotNull(fallback.place)
        assertEquals("Another direction for your next trip.", fallback.reasonEn)
        assertEquals("Inny pomysł na kolejną podróż.", fallback.reasonPl)
        val different = catalogue.whereNext(setOf("POL"), emptySet(), 0).single { it.slot == "different" }
        assertNotNull(different.place)
        assertTrue(different.place!!.countryKeys.mapNotNull { catalogue.countriesByKey[it]?.continentCode }.all { it != "EU" })
        assertEquals("Discover a continent not yet on your map.", different.reasonEn)
        assertEquals("Odkryj kontynent, którego nie ma jeszcze na Twojej mapie.", different.reasonPl)
    }

    @Test
    fun `R7 travel dna distinguishes equal-size geographically distinct fixtures`() {
        val euSet = setOf("POL", "DEU", "FRA", "ITA", "ESP", "PRT")
        val islandSet = setOf("ISL", "JPN", "PHL", "MDG", "FJI", "CUB")
        val dnaEu = catalogue.evaluateTravelDna(euSet).map { it.id }.toSet()
        val dnaIsl = catalogue.evaluateTravelDna(islandSet).map { it.id }.toSet()
        assertTrue("european-specialist" in dnaEu)
        assertTrue("island-collector" in dnaIsl)
        assertNotEquals(dnaEu, dnaIsl)
        assertTrue(catalogue.evaluateTravelDna(emptySet()).isEmpty())
    }

    @Test
    fun `R9 airport loader uses canonical names, lineages and vaulted non-IATA icons`() {
        val ams = catalogue.airportsBySlug["ams"]
        assertNotNull(ams)
        assertEquals("Amsterdam Airport Schiphol", ams.name)
        assertFalse(ams.name.contains("Schiphol gathers"))

        val hkg = catalogue.airportsBySlug["hkg"]
        assertNotNull(hkg)
        assertTrue(hkg.historicalLineage.any { it.ident == "VHHX" })
        assertTrue(hkg.historicalLineage.any { it.ident == "VHHH" })

        val kaiTak = catalogue.airportsBySlug["vhhx"]
        assertNotNull(kaiTak)
        assertEquals("CLOSED", kaiTak.lifecycle)
        assertEquals("MYTHIC", kaiTak.vaultedTier)
    }

    @Test
    fun `R10 quizzes are deterministic by seed and produce 10 valid verified questions`() {
        val flags1 = catalogue.generateQuiz("flags", PublicLocale.EN, 42L, 10)
        val flags2 = catalogue.generateQuiz("flags", PublicLocale.EN, 42L, 10)
        assertEquals(10, flags1.size)
        assertEquals(flags1, flags2)
        assertTrue(flags1.all { it.choices.size == 4 && it.answerIndex in 0..3 && it.explanation.isNotBlank() })

        val aps = catalogue.generateQuiz("airports", PublicLocale.PL, 99L, 10)
        assertEquals(10, aps.size)
        assertTrue(aps.all { it.choices.size == 4 && it.answerIndex in 0..3 && it.prompt.contains("IATA") })
    }

    @Test
    fun `R4 fingerprint and travel-card have distinct routes, titles, and H1s`() {
        val tools = PublicToolsController(catalogue, layout, i18n)
        val fp = tools.fingerprintEn().body!!
        val tc = tools.travelCardEn().body!!
        assertTrue(fp.contains("""href="https://tripventory.app/fingerprint""""))
        assertTrue(tc.contains("""href="https://tripventory.app/travel-card""""))
        assertNotEquals(
            Regex("<h1[^>]*>(.*?)</h1>").find(fp)?.groupValues?.get(1),
            Regex("<h1[^>]*>(.*?)</h1>").find(tc)?.groupValues?.get(1),
        )
        assertTrue(tc.contains("studio-theme"))
        assertTrue(tc.contains("1080×1920"))
    }

    @Test
    fun `R8 flight-map is distinct from flight-distance with multi-leg editor`() {
        val tools = PublicToolsController(catalogue, layout, i18n)
        val fm = tools.flightMapEn().body!!
        val fd = tools.flightDistEn().body!!
        assertTrue(fm.contains("""href="https://tripventory.app/flight-map""""))
        assertTrue(fd.contains("""href="https://tripventory.app/flight-distance""""))
        assertTrue(fm.contains("fm-reverse"))
        assertTrue(fm.contains("fm-clear"))
    }

    @Test
    fun `R11 embedded i18n script provides localized Polish strings on every page`() {
        val home = PublicHomeController(catalogue, layout, i18n, prodProps)
        val plHtml = home.homePl().body!!
        assertTrue(plHtml.contains("""id="tv-i18n""""))
        assertTrue(plHtml.contains("Twoja mapa"))
        assertTrue(plHtml.contains("Wyeksportowano PNG"))
        assertTrue(plHtml.contains("""\"_prefix\":\"/pl\"""") || plHtml.contains(""""_prefix":"/pl""""))
    }

    @Test
    fun `A4_1 pagination preserves page=2 across canonical, og url, hreflang and language switch`() {
        val geo = PublicGeoController(catalogue, layout, i18n, canonicalizer, prodProps, validator)
        val p1 = geo.placesEn("1")
        assertEquals(HttpStatus.MOVED_PERMANENTLY, p1.statusCode)
        assertEquals("/places", p1.headers.location?.toString())

        val p2 = geo.placesEn("2").body!!
        assertTrue(p2.contains("""<link rel="canonical" href="https://tripventory.app/places?page=2">"""))
        assertTrue(p2.contains("""<meta property="og:url" content="https://tripventory.app/places?page=2">"""))
        assertTrue(p2.contains("""hreflang="en" href="https://tripventory.app/places?page=2""""))
        assertTrue(p2.contains("""hreflang="pl" href="https://tripventory.app/pl/places?page=2""""))
        assertTrue(p2.contains("""hreflang="x-default" href="https://tripventory.app/places?page=2""""))
        assertTrue(p2.contains("""href="/pl/places?page=2""""))

        assertEquals(HttpStatus.NOT_FOUND, geo.placesEn("999").statusCode)
        assertEquals(HttpStatus.NOT_FOUND, geo.placesEn("abc").statusCode)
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
    fun `permanent aliases redirect with 301 and zero chains`() {
        val tools = PublicToolsController(catalogue, layout, i18n)
        val av = PublicAviationController(catalogue, layout, i18n, canonicalizer, prodProps)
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
        assertTrue(RobotsController(prodProps).robots().body!!.contains("Sitemap: https://tripventory.app/sitemap.xml"))
        assertTrue(RobotsController(stagingProps).robots().body!!.contains("Disallow: /"))
    }

    @Test
    fun `sitemaps parse as valid XML, exclude draft legal and share tokens, and support 304 ETag`() {
        val report = validator.buildSnapshot()
        assertTrue(report.eligible.size > 500)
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
        assertTrue(doc.getElementsByTagName("sitemap").length >= 6)
    }

    @Test
    fun `headers filter prevents public caching of authenticated requests and enforces staging noindex`() {
        val stagingFilter = PublicWebHeadersFilter(stagingProps)
        val req = MockHttpServletRequest("GET", "/countries/italy")
        val res = MockHttpServletResponse()
        stagingFilter.doFilter(req, res, MockFilterChain())
        assertEquals("noindex, nofollow", res.getHeader("X-Robots-Tag"))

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
    fun `World Heritage credits are visible on both language versions without login`() {
        val pages = PublicProductController(catalogue, layout, i18n, prodProps)
        assertTrue(pages.methodologyPl().body!!.contains("Metodologia i zasady oceniania"))
        assertFalse(pages.methodologyPl().body!!.contains("Country counting definitions"))
        assertFalse(pages.methodologyEn().body!!.contains("Correction channel not configured"))
        for (page in listOf(pages.aboutEn(), pages.aboutPl(), pages.methodologyEn(), pages.methodologyPl())) {
            val html = page.body!!
            assertTrue(html.contains("UNESCO World Heritage Centre"))
            assertTrue(html.contains("https://data.unesco.org/explore/assets/whc001/"))
            assertTrue(html.contains("https://www.unesco.cc/en/world-heritage-observatory.htm"))
            assertTrue(html.contains("https://creativecommons.org/licenses/by-sa/4.0/"))
            assertTrue(html.contains("Share adaptations") || html.contains("Opracowania udostępniaj"))
        }
    }

    @Test
    fun `legal pages keep unverified mailboxes private and expose the chosen contacts after verification`() {
        val pending = PublicProductController(catalogue, layout, i18n, prodProps)
        assertFalse(pending.privacyEn().body!!.contains("privacy@tripventory.app"))
        assertFalse(pending.termsPl().body!!.contains("contact@tripventory.app"))
        val verified = PublicProductController(catalogue, layout, i18n, prodProps.copy(legalContactsVerified = true))
        for (page in listOf(verified.privacyEn(), verified.privacyPl())) {
            val html = page.body!!
            assertTrue(html.contains("mailto:privacy@tripventory.app"))
            assertTrue(html.contains("Michał Kordas"))
            assertTrue(html.contains("Google"))
            assertTrue(html.contains("16"))
        }
        for (page in listOf(verified.termsEn(), verified.termsPl())) {
            val html = page.body!!
            assertTrue(html.contains("mailto:contact@tripventory.app"))
            assertTrue(html.contains("16"))
            assertTrue(html.contains("noindex, nofollow"))
        }
    }

    @Test
    fun `draft legal, empty search, og images, and countries-index contract`() {
        val prod = PublicProductController(catalogue, layout, i18n, prodProps)
        assertTrue(prod.privacyEn().body!!.contains("noindex, nofollow"))
        assertTrue(prod.searchEn("zzzznonexistentquery999").body!!.contains("noindex, follow"))

        val og = OgImageController(catalogue)
        assertEquals(1200, ImageIO.read(ByteArrayInputStream(og.brandFallback().body!!)).width)
        assertEquals(630, ImageIO.read(ByteArrayInputStream(og.dynamicCard("country", "italy").body!!)).height)
        val rated = assertNotNull(catalogue.airportsBySlug["mxp"])
        assertNotNull(rated.score)
        assertTrue(io.tripventory.publicweb.seo.airportOgSubtitle(rated).contains("score breakdown"))
        for (slug in listOf("prg", "alc")) {
            val unrated = assertNotNull(catalogue.airportsBySlug[slug])
            assertNull(unrated.score)
            val subtitle = io.tripventory.publicweb.seo.airportOgSubtitle(unrated)
            assertEquals("Airport information and available travel guidance.", subtitle)
            assertFalse(subtitle.contains("score", ignoreCase = true))
            val image = ImageIO.read(ByteArrayInputStream(og.dynamicCard("airport", slug).body!!))
            assertEquals(1200, image.width)
            assertEquals(630, image.height)
        }

        val api = PublicWebApiController(catalogue)
        val idx = api.countriesIndex().body!!
        @Suppress("UNCHECKED_CAST")
        val denoms = idx["denominators"] as Map<String, Int>
        assertEquals(193, denoms["UN_193"])
        assertEquals(195, denoms["UN_195"])
        assertEquals(249, denoms["ISO_249"])
        assertEquals(270, denoms["EXPANDED_270"])

        val km = catalogue.greatCircleKm(50.0777, 19.7848, 35.7647, 140.3864)
        assertTrue(km in 8800.0..8870.0)
    }

    @Test
    fun `unconfigured share wrapper fails closed with 404 and no-store in matching locale`() {
        val shares = PublicSharePageController(layout, i18n, emptyPrivacyProvider())
        val resp = shares.snapshotEn("TEST_SYNTH_TOKEN")
        assertEquals(HttpStatus.NOT_FOUND, resp.statusCode)
        assertTrue(resp.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("noindex, nofollow", resp.headers.getFirst("X-Robots-Tag"))
        assertEquals("no-referrer", resp.headers.getFirst("Referrer-Policy"))

        val plFlight = shares.flightSharePl("TEST_SYNTH_TOKEN")
        assertEquals(HttpStatus.NOT_FOUND, plFlight.statusCode)
        assertTrue(plFlight.body!!.contains("""lang="pl""""))
        assertTrue(plFlight.body!!.contains("Udostępniony widok niedostępny"))

        val plTrip = shares.tripSharePl("TEST_SYNTH_TOKEN")
        assertEquals(HttpStatus.NOT_FOUND, plTrip.statusCode)
        assertTrue(plTrip.body!!.contains("""lang="pl""""))

        val plUser = shares.profilePl("synth-user")
        assertEquals(HttpStatus.NOT_FOUND, plUser.statusCode)
        assertTrue(plUser.body!!.contains("""lang="pl""""))
    }

    @Test
    fun `A7 closed airports never misuse closed_on as lastReviewed and sitemap omits invalid dates`() {
        val kaiTak = catalogue.airportsBySlug["vhhx"]
        assertNotNull(kaiTak)
        assertEquals("CLOSED", kaiTak.lifecycle)
        assertNull(kaiTak.lastReviewed)

        val sitemap = SitemapController(validator, prodProps).index(null).body!!
        assertFalse(sitemap.contains("undated"))
    }

    @Test
    fun `R11 EN and PL i18n bundles have complete key parity and no hardcoded controls remain`() {
        val enKeys = i18n.jsBundle(PublicLocale.EN).keys
        val plKeys = i18n.jsBundle(PublicLocale.PL).keys
        assertEquals(enKeys, plKeys, "EN/PL JS i18n keys must match exactly")

        val tools = PublicToolsController(catalogue, layout, i18n)
        val plCompare = tools.comparePl().body!!
        assertTrue(plCompare.contains("Utwórz zaproszenie"))
        assertFalse(plCompare.contains("Copy invite link"))
        assertFalse(plCompare.contains("Clear link"))

        val plCard = tools.travelCardPl().body!!
        assertTrue(plCard.contains("Motyw"))
        assertFalse(plCard.contains("<span>Theme</span>"))

        val plAch = tools.achDetailPl(catalogue.achievements.first().slug).body!!
        assertTrue(plAch.contains("Śledź postęp w aplikacji"))
        assertFalse(plAch.contains("Track progress in app"))
    }

    @Test
    fun `M49 continent counts match canonical 270 territories and drive Explore and Travel DNA`() {
        val counts = catalogue.continents.associate { it.code to catalogue.countriesInContinent(it.code).size }
        assertEquals(mapOf("AF" to 64, "AN" to 1, "AS" to 54, "EU" to 62, "NA" to 44, "OC" to 29, "SA" to 16), counts)
        assertEquals(270, counts.values.sum())
        assertEquals("AS", catalogue.countriesByKey["JPN"]?.continentCode)
        assertEquals("AS", catalogue.countriesByKey["THA"]?.continentCode)
        assertEquals("SA", catalogue.countriesByKey["BRA"]?.continentCode)
        assertEquals("OC", catalogue.countriesByKey["AUS"]?.continentCode)
        assertEquals("EU", catalogue.countriesByKey["POL"]?.continentCode)
        assertEquals("AF", catalogue.countriesByKey["KEN"]?.continentCode)
        assertEquals("NA", catalogue.countriesByKey["USA"]?.continentCode)

        val geo = PublicGeoController(catalogue, layout, i18n, canonicalizer, prodProps, validator)
        val exploreEn = geo.exploreEn().body!!
        assertTrue(exploreEn.contains("Europe <span class=\"muted tnum\">(62)</span>"))
        assertTrue(exploreEn.contains("Asia <span class=\"muted tnum\">(54)</span>"))
        assertTrue(exploreEn.contains("Africa <span class=\"muted tnum\">(64)</span>"))
        assertTrue(exploreEn.contains("North America <span class=\"muted tnum\">(44)</span>"))
        assertTrue(exploreEn.contains("South America <span class=\"muted tnum\">(16)</span>"))
        assertTrue(exploreEn.contains("Oceania <span class=\"muted tnum\">(29)</span>"))
        assertTrue(exploreEn.contains("Antarctica <span class=\"muted tnum\">(1)</span>"))

        val asiaDna = catalogue.evaluateTravelDna(setOf("JPN", "THA", "IND", "VNM", "KOR", "MYS")).map { it.id }.toSet()
        assertTrue("asia-explorer" in asiaDna, "Expected asia-explorer in $asiaDna")
    }

    @Test
    fun `all scored airports have verified OurAirports metadata with zero placeholder names`() {
        val active = catalogue.airports.filter { it.lifecycle == "ACTIVE" }
        assertEquals(168, active.count { it.score != null })
        // Unrated briefing pages are additional physical airports, not new scores.
        val publishedBriefings = setOf(
            "ADD", "AEP", "AES", "AGP", "AKL", "ALC", "AMD", "ARN", "AUS", "BER",
            "BGO", "BGY", "BHX", "BNA", "BNE", "BOO", "BRU", "BSB", "BUD", "BVA",
            "BWI", "BZG", "CCU", "CGH", "CGQ", "CNF", "CRL", "CTS", "DAC", "DAD",
            "DAL", "DCA", "DLC", "DME", "DMM", "DPS", "DUB", "DUS", "EDI", "ESB",
            "FOC", "GDL", "GDN", "GIG", "GMP", "GVA", "HAM", "HEL", "HKT", "HNL",
            "HOU", "IEG", "ITM", "JNB", "KRK", "KRS", "KTW", "KWE", "KWI", "LCA",
            "LCJ", "LED", "LHW", "LIM", "LIN", "LPA", "LTN", "LUZ", "LYS", "MAA",
            "MCT", "MDE", "MDW", "MTY", "NAP", "NCE", "NGB", "NNG", "NYO", "OKA",
            "OPO", "OTP", "PDX", "PER", "PFO", "POZ", "PRG", "PTY", "PUS", "RDO",
            "RDU", "RZE", "SAN", "SCL", "SHE", "SHJ", "SJU", "SMF", "STL", "STR",
            "SUB", "SVG", "SYX", "SZY", "SZZ", "TFS", "THR", "TLS", "TLV", "TNA",
            "TOS", "TPA", "TRD", "TRF", "TSN", "TYN", "VCP", "VKO", "WAW", "WMI",
            "WNZ", "WRO", "YUL", "YVR", "YYC", "ZUH",
        )
        assertEquals(publishedBriefings, active.filter { it.score == null }.map { it.iata }.toSet())
        val briefingSource = io.tripventory.briefing.AirportBriefingCatalogueSource()
        active.filter { it.score == null }.forEach { airport ->
            val ident = airport.briefingSourceIdent ?: assertNotNull(airport.icao)
            val exact = briefingSource.briefingFor(airport.iata, io.tripventory.geography.domain.ourAirportsEntityId(ident))
            assertTrue(exact != null && exact.iata == airport.iata && exact.claims.isNotEmpty())
        }
        val lima = assertNotNull(catalogue.airportsBySlug["lim"])
        assertEquals("SPJC", lima.icao)
        assertEquals("SPIM", lima.briefingSourceIdent)
        assertEquals("d1c4000f-c021-3179-8ce2-c1be22dd3623", briefingSource.airportIdFor("LIM").toString())
        val placeholders = active.filter { !it.nameIsVerified || it.name.startsWith("Airport ") }
        assertTrue(placeholders.isEmpty(), "Placeholder airport names found: ${placeholders.map { it.iata to it.name }}")
        val missingMeta = active.filter { it.icao.isNullOrBlank() || it.countryKey.isNullOrBlank() || it.latitude == null || it.longitude == null }
        assertTrue(missingMeta.isEmpty(), "Airports missing ICAO/country/coords: ${missingMeta.map { it.iata }}")

        val sbh = catalogue.airportsBySlug["sbh"]
        assertNotNull(sbh)
        assertEquals("Gustaf III Airport", sbh.name)
        assertEquals("TFFJ", sbh.icao)
        assertEquals("BLM", sbh.countryKey)
        assertNotNull(sbh.latitude)
        assertNotNull(sbh.longitude)
    }
}
