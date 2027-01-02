package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class DealsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun desktopDeals() = withFailureArtifact {
        openFilters()
        captureEvidence("deals-filters-wide")
        applyFilters()
        captureEvidence("deals-empty-wide")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun phoneDeals() = withFailureArtifact {
        openFilters()
        aboveNavigation("#deals-apply")
        captureEvidence("deals-filters-phone")
        applyFilters()
        aboveNavigation("#deals-empty")
        captureEvidence("deals-empty-phone")
    }

    @Test
    @Tag("smoke")
    fun desktopOffers() = withFailureArtifact {
        openOffers()
        captureEvidence("deals-list-wide")
        saveAction("#deals-wdc")
        assertThat(page.getByText("204.28 PLN · WDC")).isVisible()
        captureEvidence("deals-wdc-wide")
        scrollTo("#deal-hide-fixture")
        saveAction("#deal-hide-fixture")
        assertThat(page.locator("#deal-undo-FNC")).isVisible()
        captureEvidence("deals-hidden-wide")
        saveAction("#deal-undo-FNC")
        assertThat(page.locator("#deal-fixture")).isVisible()
        captureEvidence("deals-undo-wide")
        scrollTo("#deal-details-fixture")
        page.locator("#deal-details-fixture").clickCompose()
        frameDetails("#deal-expanded-fixture")
        withinDealsPane("#deal-expanded-fixture")
        withinDealsPane("#deal-leg-outbound-fixture")
        withinDealsPane("#deal-leg-return-fixture")
        captureEvidence("deals-details-wide")
        page.navigate("$webBaseUrl/#/explore/map")
        page.reload()
        page.locator("#explore-map-zoom-in").first().waitFor()
        page.locator("#explore-deals").waitFor()
        page.locator("#explore-deals").clickCompose(minimumStableMillis=200)
        assertThat(page.getByText("204.28 PLN · WDC")).isVisible()
        assertThat(page.locator("#deal-undo-FNC")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun desktopRadar() = withFailureArtifact {
        openRadar()
        captureEvidence("deals-radar-wide")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun mobileOffers() = withFailureArtifact {
        openOffers()
        aboveNavigation("#deals-wdc")
        captureEvidence("deals-list-phone")
        saveAction("#deals-wdc")
        assertThat(page.getByText("204.28 PLN · WDC")).isVisible()
        captureEvidence("deals-wdc-phone")
        scrollTo("#deal-hide-fixture")
        saveAction("#deal-hide-fixture")
        assertThat(page.locator("#deal-undo-FNC")).isVisible()
        aboveNavigation("#deal-undo-FNC")
        captureEvidence("deals-hidden-phone")
        saveAction("#deal-undo-FNC")
        assertThat(page.locator("#deal-fixture")).isVisible()
        captureEvidence("deals-undo-phone")
        scrollTo("#deal-details-fixture")
        page.locator("#deal-details-fixture").clickCompose()
        frameDetails("#deal-expanded-fixture")
        withinDealsPane("#deal-expanded-fixture")
        withinDealsPane("#deal-leg-outbound-fixture")
        withinDealsPane("#deal-leg-return-fixture")
        assertThat(page.getByText("Outbound · 5h")).isVisible()
        assertThat(page.getByText("Return · 5h")).isVisible()
        captureEvidence("deals-details-phone")
        frameDetails("#deal-expanded-price-fixture")
        withinDealsPane("#deal-expanded-price-fixture")
        assertThat(page.getByText("Save 34.78 PLN with WDC")).isVisible()
        captureEvidence("deals-details-price-phone")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun mobileRadar() = withFailureArtifact {
        openRadar()
        val reason = page.getByText("No verified inventory connection")
        page.mouse().move(200.0,500.0)
        page.mouse().wheel(0.0,165.0)
        page.waitForCondition { reason.boundingBox()?.let { it.y > 95 && it.y + it.height < 830 } == true }
        captureEvidence("deals-radar-phone")
    }

    private fun fixture(path: String, data: String) {
        page.route("**/api/v1/$path") { route ->
            if (route.request().method() == "OPTIONS") route.resume()
            else route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to webBaseUrl)).setBody(data))
        }
    }

    private fun openRadar() {
        fixture("deals/admin-access","true")
        fixture("admin/deals","""{"test":true,"policy":{"version":1,"limits":{"EUROPE":{"ow":5900,"rt":12900}}},
            "next":false,"prompt":"TEST","used":0,"reserved":0,"reset":null,"versions":[1],
            "sources":["TEST"],"rows":[{"id":"fixture","origin":"KRK","destination":"GDN",
            "date":"2030-02-01","back":null,"region":"EUROPE","fare":"REGULAR","minor":6600,
            "currency":"PLN","observed":"2026-12-31T12:00:00Z","expires":"2030-01-01T10:00:00Z",
            "source":"TEST","state":"REVIEW","match":false,"revision":0,"reason":"NO_ADAPTER"}]}""")
        page.navigate("$webBaseUrl/#/settings/account")
        page.locator("#deals-admin").clickCompose(minimumStableMillis=350)
        assertThat(page.locator("#deals-radar-page")).isVisible()
        assertThat(page.getByText("No verified inventory connection")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun calendarInvitation() = withFailureArtifact {
        openOffers()
        page.locator("#deals-google").clickCompose()
        assertThat(page.getByText("Connection unavailable. No calendar access granted.")).isVisible()
        captureEvidence("deals-consent-wide")
        page.locator("#deals-manual").clickCompose()
        assertThat(page.locator("#deals-fortnight")).isVisible()
        captureEvidence("deals-manual-wide")
    }

    @Test
    @Tag("mobile")
    fun phoneManualAvailability() = withFailureArtifact {
        openOffers()
        aboveNavigation("#deals-manual")
        page.locator("#deals-manual").clickCompose()
        assertThat(page.locator("#deals-fortnight")).isVisible()
        aboveNavigation("#deals-fortnight")
        captureEvidence("deals-manual-phone")
    }

    private fun openOffers() {
        fixture("deals/page","""{"status":"AVAILABLE","rows":[{"id":"fixture","source":"TEST",
            "outbound":[{"from":"KTW","to":"FNC","carrier":"W6","departure":"2030-02-01T08:00:00Z",
            "arrival":"2030-02-01T13:00:00Z","fromZone":"UTC+01:00","toZone":"UTC"}],
            "inbound":[{"from":"FNC","to":"KTW","carrier":"W6","departure":"2030-02-04T13:00:00Z",
            "arrival":"2030-02-04T18:00:00Z","fromZone":"UTC","toZone":"UTC+01:00"}],
            "destinationCity":"Funchal","country":"PT","region":"CANARIES_MADEIRA","island":true,"bagKg":10,
            "regular":23906,"club":20428,"checked":"2026-12-31T12:00:00Z","expires":"2030-01-31T09:00:00Z"},
            {"id":"fixture2","source":"TEST","outbound":[{"from":"KRK","to":"TFS","carrier":"FR",
            "departure":"2030-01-17T10:00:00Z","arrival":"2030-01-17T15:00:00Z","fromZone":"UTC+01:00","toZone":"UTC"}],
            "inbound":[{"from":"TFS","to":"KRK","carrier":"FR","departure":"2030-01-24T11:00:00Z",
            "arrival":"2030-01-24T16:00:00Z","fromZone":"UTC","toZone":"UTC+01:00"}],
            "destinationCity":"Tenerife","country":"ES","region":"CANARIES_MADEIRA","island":true,
            "regular":31900,"checked":"2026-12-31T12:00:00Z","expires":"2030-01-16T09:00:00Z"}]}""")
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-map-zoom-in").first().waitFor()
        page.locator("#explore-deals").waitFor()
        page.locator("#explore-deals").clickCompose(minimumStableMillis=200)
        saveAction("#deals-origin-BOTH")
        assertThat(page.locator("#deal-fixture")).isVisible()
        assertThat(page.getByText("239.06 PLN")).isVisible()
    }

    private fun saveAction(id: String) {
        val saved = page.waitForResponse({ response -> response.request().method()=="PUT" &&
            response.url().endsWith("/api/v1/settings/deals") }) {
            page.locator(id).clickCompose(requireWholeBounds=true,minimumStableMillis=350)
        }
        check(saved.status()==200)
    }

    private fun scrollTo(id: String) {
        val bounds = checkNotNull(page.locator("#deals-results").boundingBox())
        page.mouse().move(bounds.x+bounds.width/2,bounds.y+bounds.height/2)
        val target = page.locator(id)
        val bottom = bounds.y + bounds.height - 8
        // Wait for the Compose canvas and its semantics overlay before sending another wheel event.
        page.waitForCondition {
            val before = checkNotNull(target.boundingBox())
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val action = checkNotNull(target.boundingBox())
            when {
                kotlin.math.abs(action.y-before.y) > 0.5 -> false
                action.y >= bounds.y && action.y+action.height <= bottom -> true
                else -> {
                    val distance = action.y - (bounds.y + bottom) / 2
                    page.mouse().wheel(0.0,distance.coerceIn(-80.0,80.0))
                    false
                }
            }
        }
        assertThat(page.locator(id)).isVisible()
    }

    /** Scroll the actual current nested pane, not a stale rectangle or a fixed 310px virtual viewport. */
    private fun frameDetails(id: String) {
        val target = page.locator(id)
        target.waitFor()
        var lastY: Double? = null
        var immobile = 0
        page.waitForCondition {
            val pane = checkNotNull(page.locator("#deals-results").boundingBox())
            val outer = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            val browserBottom = requireNotNull(page.viewportSize()).height - bottomNavigationInset()
            val top = maxOf(pane.y, outer.y) + 8
            val bottom = minOf(pane.y+pane.height, outer.y+outer.height, browserBottom) - 8
            val before = checkNotNull(target.boundingBox())
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val actual = checkNotNull(target.boundingBox())
            if (kotlin.math.abs(actual.y - before.y) > 0.5) return@waitForCondition false
            val visible = actual.y >= top && actual.y+actual.height <= bottom
            val topBand = top + minOf(160.0, (bottom-top)/3)
            immobile = if (lastY?.let { kotlin.math.abs(it-actual.y)<0.5 } == true) immobile+1 else 0
            lastY = actual.y
            if (visible && (actual.y <= topBand || immobile >= 4)) return@waitForCondition true
            val distance = actual.y - (top+12)
            page.mouse().move(pane.x+pane.width/2,(top+bottom)/2)
            page.mouse().wheel(0.0,distance.coerceIn(-100.0,100.0))
            false
        }
        assertThat(target).isVisible()
    }

    private fun withinDealsPane(id: String) {
        val target = page.locator(id)
        assertThat(target).isVisible()
        val pane = checkNotNull(page.locator("#deals-results").boundingBox())
        val outer = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        val action = checkNotNull(target.boundingBox())
        val top = maxOf(pane.y, outer.y)
        val bottom = minOf(pane.y + pane.height, outer.y + outer.height,
            requireNotNull(page.viewportSize()).height - bottomNavigationInset())
        check(action.y >= top && action.y + action.height <= bottom &&
            action.x >= pane.x && action.x + action.width <= pane.x + pane.width) {
            "$id is clipped: target=$action, pane=$pane, usable vertical range=$top..$bottom"
        }
    }

    private fun aboveNavigation(id: String) {
        val action = checkNotNull(page.locator(id).boundingBox())
        val navigation = checkNotNull(page.locator("#navigation-explore").boundingBox())
        check(action.y >= 0 && action.y + action.height <= navigation.y)
    }

    private fun openFilters() {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-map-zoom-in").first().waitFor()
        page.locator("#explore-deals").waitFor()
        page.locator("#explore-deals").clickCompose(minimumStableMillis=200)
        assertThat(page.locator("#deals-no-origin")).isVisible()
        saveAction("#deals-origin-BOTH")
        assertThat(page.locator("#deals-empty")).isVisible()
        saveAction("#deals-wdc")
        page.locator("#deals-filter").clickCompose()
        assertThat(page.locator("#deals-apply")).isVisible()
    }

    private fun applyFilters() {
        page.locator("#deals-apply").clickCompose()
        assertThat(page.locator("#deals-empty")).isVisible()
    }
}
