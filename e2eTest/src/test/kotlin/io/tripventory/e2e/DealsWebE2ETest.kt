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
        frameDetails("#deal-expanded-fixture", "#deal-leg-outbound-fixture", "#deal-leg-return-fixture")
        captureEvidence("deals-details-wide", stable = true)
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
        frameDetails("#deal-expanded-fixture", "#deal-leg-outbound-fixture", "#deal-leg-return-fixture")
        assertThat(page.getByText("Outbound · 5h")).isVisible()
        assertThat(page.getByText("Return · 5h")).isVisible()
        captureEvidence("deals-details-phone", stable = true)
        frameDetails("#deal-expanded-price-fixture")
        assertThat(page.getByText("Save 34.78 PLN with WDC")).isVisible()
        captureEvidence("deals-details-price-phone", stable = true)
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
    @Tag("smoke")
    fun phoneManualAvailability() = withFailureArtifact {
        openOffers()
        aboveNavigation("#deals-manual")
        page.locator("#deals-manual").clickCompose()
        assertThat(page.locator("#deals-fortnight")).isVisible()
        aboveNavigation("#deals-fortnight")
        captureEvidence("deals-manual-phone")
    }

    private fun calendarFixture(busyDay: String, fresh: Boolean = true) {
        val checked = java.time.Instant.now().minusSeconds(60)
        fixture("settings/calendar", """{"connected":true,"selected":true,"fresh":$fresh,"checked":"$checked",
            "window":{"from":"2030-01-01T00:00:00Z","to":"2030-03-01T00:00:00Z",
            "spans":[{"start":"${busyDay}T09:00:00Z","end":"${busyDay}T10:00:00Z","flexible":false}]}}""")
    }

    @Test
    @Tag("smoke")
    fun windowSelectionAndCalendarChoices() = withFailureArtifact {
        calendarFixture("2030-01-26")
        fixture("settings/calendar/list","""{"options":{"primary":"TEST A","other":"TEST B"},
            "modes":{"primary":"BLOCK","other":"FLEXIBLE"},"version":{"id":"TEST"}}""")
        openOffers(connected=true)
        page.locator("#deals-windows").clickCompose()
        assertThat(page.locator("#deals-window-1")).isVisible()
        captureEvidence("deals-windows-wide", stable=true)
        page.locator("#deals-window-1").clickCompose()
        assertThat(page.locator("#deal-fixture2")).hasCount(0)
        assertThat(page.locator("#deal-fixture")).isVisible()
        page.locator("#deals-window-reset").clickCompose()
        assertThat(page.locator("#deal-fixture2")).isVisible()
        page.locator("#deals-google").clickCompose()
        page.locator("#deals-calendar-list").clickCompose()
        assertThat(page.getByText("TEST B")).isVisible()
        captureEvidence("deals-calendars-wide", stable=true)
    }

    @Test
    @Tag("smoke")
    fun blockedStayRequiresExplicitReveal() = withFailureArtifact {
        calendarFixture("2030-01-20")
        openOffers(connected=true)
        assertThat(page.locator("#deal-fixture2")).hasCount(0)
        page.locator("#deals-reveal").clickCompose()
        assertThat(page.locator("#deal-fixture2")).isVisible()
        captureEvidence("deals-conflict-wide",stable=true)
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun staleDatesKeepTheLastBlocks() = withFailureArtifact {
        calendarFixture("2030-01-20",fresh=false)
        openOffers(connected=true)
        assertThat(page.locator("#deals-reveal")).isVisible()
        assertThat(page.locator("#deal-fixture2")).hasCount(0)
        assertThat(page.locator("#deals-windows")).hasCount(0)
        captureEvidence("deals-stale-phone",stable=true)
    }

    private fun openOffers(connected: Boolean = false) {
        fixture("deals/page","""{"status":"AVAILABLE","calendarEnabled":$connected,"rows":[{"id":"fixture","source":"TEST",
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

    private data class DealsRect(val x: Double, val y: Double, val width: Double, val height: Double) {
        val right get() = x + width
        val bottom get() = y + height
        fun same(other: DealsRect) = listOf(x - other.x, y - other.y, width - other.width, height - other.height)
            .all { kotlin.math.abs(it) < 1.0 }
    }

    /**
     * Frame the complete route disclosure (title AND both legs) in the actual nested
     * scroll pane. The title alone may settle while the expanded, lazy item is still
     * moving. Read every box and the real navigation in one browser operation.
     */
    private fun frameDetails(vararg ids: String) {
        val keys = ids.map { it.removePrefix("#") } + listOf("deals-results", "main-scroll-list", "navigation-explore")
        val all = page.locator(keys.joinToString(",") { "#$it" })
        ids.forEach { page.locator(it).waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED)) }
        fun frame(): List<DealsRect>? {
            val raw = all.evaluateAll(
                """(nodes, keys) => {
                    const groups = keys.map(id => nodes.filter(n => n.id === id));
                    if (groups.some(g => g.length !== 1)) return [];
                    const chosen = groups.map(g => g[0]);
                    if (chosen.some(n => !n.isConnected || !n.getClientRects().length ||
                        getComputedStyle(n).visibility !== 'visible')) return [];
                    return chosen.flatMap(n => {
                        const r = n.getBoundingClientRect();
                        return [r.x,r.y,r.width,r.height];
                    });
                }""", keys,
            ) as? List<*> ?: return null
            if (raw.size != keys.size * 4) return null
            return raw.chunked(4).map { values ->
                val b = values.map { (it as? Number)?.toDouble() ?: return null }
                DealsRect(b[0], b[1], b[2], b[3])
            }
        }
        fun same(a: List<DealsRect>?, b: List<DealsRect>) =
            a != null && a.size == b.size && a.zip(b).all { (left, right) -> left.same(right) }
        var anchor: List<DealsRect>? = null
        var stableSince = 0L
        var samples = 0
        var lastWheel = 0L
        var diagnostic = "unavailable"
        try {
            page.waitForCondition {
                val first = frame() ?: run {
                    anchor = null
                    return@waitForCondition false
                }
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                val actual = frame() ?: run {
                    anchor = null
                    return@waitForCondition false
                }
                val viewport = requireNotNull(page.viewportSize())
                val pane = actual[ids.size]
                val outer = actual[ids.size + 1]
                val navigation = actual[ids.size + 2]
                val navTop = if (navigation.y > viewport.height / 2) navigation.y else viewport.height - 10.0
                val left = maxOf(0.0, pane.x, outer.x)
                val right = minOf(viewport.width.toDouble(), pane.right, outer.right)
                val top = maxOf(0.0, pane.y, outer.y) + 8
                val bottom = minOf(pane.bottom, outer.bottom, navTop) - 8
                val targets = actual.take(ids.size)
                val groupTop = targets.minOf { it.y }
                val groupBottom = targets.maxOf { it.bottom }
                diagnostic = "targets=${ids.zip(targets)}, pane=$pane, outer=$outer, nav=$navigation, usable=$left..$right/$top..$bottom"
                if (!same(first, actual)) {
                    anchor = null
                    return@waitForCondition false
                }
                val inside = targets.all { it.width > 0 && it.height > 0 && it.x >= left && it.right <= right &&
                    it.y >= top && it.bottom <= bottom }
                if (inside) {
                    if (!same(anchor, actual)) {
                        anchor = actual
                        stableSince = System.nanoTime()
                        samples = 1
                        return@waitForCondition false
                    }
                    samples++
                    if (samples < 4 || System.nanoTime() - stableSince < 350_000_000L) return@waitForCondition false
                    // The canvas can visibly lag its semantics mirror. Require actual
                    // painted card surfaces and readable text for every leg / price.
                    val image = javax.imageio.ImageIO.read(page.screenshot().inputStream()) ?: return@waitForCondition false
                    if (!targets.zip(ids).all { (box, id) ->
                            !id.startsWith("#deal-leg-") && !id.startsWith("#deal-expanded-price-") ||
                                hasPaintedDealDetail(image, box, viewport.width, viewport.height)
                        }) return@waitForCondition false
                    val afterPaint = frame()
                    if (afterPaint == null || !same(actual, afterPaint)) {
                        anchor = null
                        return@waitForCondition false
                    }
                    return@waitForCondition true
                }
                anchor = null
                samples = 0
                val spare = (bottom - top) - (groupBottom - groupTop)
                if (spare < 0.0) return@waitForCondition false
                if (System.nanoTime() - lastWheel >= 300_000_000L) {
                    // Scroll the real inner pane toward the whole disclosure, not
                    // a fixed title rectangle or the outer page.
                    val delta = (groupTop - (top + minOf(12.0, spare / 2))).coerceIn(-100.0,100.0)
                    page.mouse().move(pane.x + pane.width / 2, (top + bottom) / 2)
                    page.mouse().wheel(0.0, delta)
                    lastWheel = System.nanoTime()
                }
                false
            }
        } catch (failure: com.microsoft.playwright.TimeoutError) {
            throw IllegalStateException("Deal detail did not settle fully inside its pane: $diagnostic", failure)
        }
        ids.forEach { assertThat(page.locator(it)).isVisible() }
    }

    /** Actual Surface fill plus distinct title and body text; blank/stale canvas fails. */
    private fun hasPaintedDealDetail(image: java.awt.image.BufferedImage, box: DealsRect, width: Int, height: Int): Boolean {
        val sx = image.width.toDouble() / width
        val sy = image.height.toDouble() / height
        val x0 = ((box.x + 8) * sx).toInt()
        val x1 = ((box.right - 8) * sx).toInt()
        val y0 = ((box.y + 8) * sy).toInt()
        val y1 = ((box.bottom - 8) * sy).toInt()
        if (x0 < 0 || y0 < 0 || x1 > image.width || y1 > image.height || x1 <= x0 || y1 <= y0) return false
        var surface = 0
        var titleInk = 0
        var bodyInk = 0
        val split = y0 + ((y1 - y0) * 0.30).toInt()
        for (y in y0 until y1) for (x in x0 until x1) {
            val rgb = image.getRGB(x,y)
            val r = rgb shr 16 and 255
            val g = rgb shr 8 and 255
            val b = rgb and 255
            if (kotlin.math.abs(r - 23) <= 12 && kotlin.math.abs(g - 30) <= 12 && kotlin.math.abs(b - 45) <= 12) surface++
            if (minOf(r,g,b) > 175 && maxOf(r,g,b)-minOf(r,g,b) < 60) {
                if (y < split) titleInk++ else bodyInk++
            }
        }
        return surface > (x1-x0)*(y1-y0)/2 &&
            titleInk >= (24*sx*sy).toInt().coerceAtLeast(1) &&
            bodyInk >= (80*sx*sy).toInt().coerceAtLeast(1)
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
