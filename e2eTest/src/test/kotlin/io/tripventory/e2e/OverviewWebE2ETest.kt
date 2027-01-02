package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.regex.Pattern

// The same curated row gains an art-ready suffix when its miniature resolves.
private const val CURATED_COLOSSEUM_RESULT = ":is([id='explore-result-sight:colosseum'],[id^='explore-result-sight:colosseum-art-ready-'])"
private const val CURATED_MACHU_PICCHU_RESULT = ":is([id='explore-result-sight:machu-picchu'],[id^='explore-result-sight:machu-picchu-art-ready-'])"

@Order(2)
class OverviewWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    fun `overview previews three unvisited airports and opens a ranked airport`() = withFailureArtifact {
        val panel = openRankedAirports()
        panel.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("overview-unvisited-airports-wide")
        page.locator("#unvisited-toggle").clickComposeInMainList(minimumStableMillis = 350L)
        assertRankedPreview(panel, listOf("CDG", "SIN", "KRK", "FRA", "QZZ"))
        if (evidenceRequested("overview-ranked-expanded-wide")) {
            panel.scrollComposeInMainList(minimumStableMillis = 350L)
            captureEvidence("overview-ranked-expanded-wide", stable = true)
        }
        openFourthRankedAirport()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone overview shows the three ranked airports before expanding`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        val panel = openRankedAirports()
        panel.scrollComposeInMainList(browserBottomInset = 90.0, minimumStableMillis = 350L)
        val bounds = requireNotNull(panel.boundingBox())
        val nav = requireNotNull(page.locator("#navigation-overview").boundingBox())
        assertTrue(bounds.y >= 0.0 && bounds.y + bounds.height <= nav.y,
            "The complete three-airport preview must be visible above navigation")
        captureEvidence("overview-unvisited-airports-phone")
        page.locator("#unvisited-toggle").clickComposeInMainList(minimumStableMillis = 350L)
        assertRankedPreview(panel, listOf("CDG", "SIN", "KRK", "FRA", "QZZ"))
        if (evidenceRequested("overview-ranked-expanded-phone")) {
            val fifth = page.locator("#unvisited-rank-5")
            fifth.scrollComposeInMainList(browserBottomInset = 90.0, minimumStableMillis = 350L)
            val actualNav = requireNotNull(page.locator("#navigation-overview").boundingBox())
            val visible = listOf(page.locator("#unvisited-rank-4"), fifth).map { requireNotNull(it.boundingBox()) }
            assertTrue(visible.all { it.y >= 0.0 && it.y + it.height <= actualNav.y })
            captureEvidence("overview-ranked-expanded-phone", stable = true)
        }
        openFourthRankedAirport()
    }

    /** A deterministic, test-only expansion fixture; all ordinary flight/visit reads remain real. */
    private fun installRankingFixture() {
        page.route("**/api/v1/airports/snapshot") { route ->
            val response = route.fetch()
            assertTrue(response.ok(), "Airport fixture source returned ${response.status()}")
            val snapshot = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
            val airports = snapshot.getAsJsonArray("airports")
            val rows = airports.map { it.asJsonObject }
            val realPreview = setOf("CDG", "SIN", "KRK")
            for (code in realPreview) {
                val row = rows.single { it.get("iataCode").asString == code }
                assertTrue((row.get("annualPassengers")?.takeUnless { it.isJsonNull }?.asLong ?: 0L) > 2_000_000L)
            }
            // Keep the real top-three reference figures and identities. The remaining two
            // counts are synthetic UI fixture data, never catalogue assertions.
            val frankfurt = rows.single { it.get("iataCode").asString == "FRA" }
            for (row in rows) {
                if (row.get("iataCode").asString !in realPreview) {
                    row.remove("annualPassengers")
                    row.remove("passengersYear")
                }
            }
            frankfurt.addProperty("annualPassengers", 2_000_000L)
            frankfurt.addProperty("passengersYear", 2025)
            assertTrue(rows.none { it.get("iataCode").asString == "QZZ" })
            airports.add(com.google.gson.JsonParser.parseString(
                """{"geoEntityId":"30000000-0000-4000-8000-000000009064","iataCode":"QZZ",
                    "name":"Ranking fixture airport","lifecycleStatus":"ACTIVE",
                    "annualPassengers":1000000,"passengersYear":2025}"""
            ))
            snapshot.addProperty("version", "ranking-test-fixture-v1")
            val headers = response.headers().filterKeys {
                it.lowercase() !in setOf("etag", "content-length", "content-encoding")
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(snapshot.toString()))
        }
    }

    private fun assertRankedPreview(panel: Locator, codes: List<String>) {
        assertThat(panel.locator("[id^='unvisited-rank-']")).hasCount(codes.size)
        codes.forEachIndexed { index, code ->
            assertThat(panel.locator("#unvisited-rank-${index + 1}")).containsText(code)
        }
    }

    private fun openRealEmptyRankingOverview(requireChooser: Boolean = true): Boolean {
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" &&
                java.net.URI(response.url()).path == "/api/v1/dashboard/summary"
        }) { page.navigate("$webBaseUrl/#/overview") }
        assertTrue(summary.ok(), "Ranking requires the real reset account")
        val body = com.google.gson.JsonParser.parseString(summary.text()).asJsonObject
        for (field in listOf("totalFlights", "visitedPlaces", "visitedCountries", "totalRoadTrips", "activeRecordings")) {
            assertEquals(0, body.get(field).asInt, "Ranking fixture must start with zero $field")
        }
        // A healthy verified empty account must finish first-atlas onboarding.
        // An intentional authorization denial is not proof of empty history;
        // it must allow the ordinary error state without requiring that chooser.
        return dismissFirstAtlasIfShown(requireChooser = requireChooser)
    }

    private data class RankingPane(val x: Double, val y: Double, val width: Double, val height: Double)
    private data class RankingFrame(val pane: RankingPane, val controlAttached: Boolean)

    /**
     * Read the actual Compose root and clipped list in one browser frame. The root
     * need not exist immediately after navigate() returns; absence is a sample,
     * not a nested selector wait that escapes the outer readiness deadline.
     */
    private fun rankingFrame(controlId: String): RankingFrame? {
        val raw = page.evaluate("""
            id => {
                const app = document.getElementById('tripventory-app');
                if (!app || document.getElementById('tripventory-startup') ||
                    (location.hash !== '#/overview' && location.hash !== '')) return null;
                const hosts = Array.from(app.querySelectorAll('compose-component'));
                const roots = [...new Set([app, ...hosts.map(h =>
                    h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
                const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
                const box = node => {
                    if (!node?.isConnected || !node.getClientRects().length) return null;
                    for (let p = node; p; p = p.parentElement ?? p.getRootNode().host ?? null) {
                        const style = getComputedStyle(p);
                        if (p.matches('[inert],[hidden],[aria-hidden="true"]') ||
                            style.display === 'none' || style.visibility !== 'visible') return null;
                    }
                    const r = node.getBoundingClientRect();
                    return r.width > 0 && r.height > 0 && [r.x,r.y,r.width,r.height].every(Number.isFinite)
                        ? [r.x,r.y,r.width,r.height] : null;
                };
                if (['first-atlas-entry','first-atlas-skip','first-atlas-import'].some(id => find(id).length)) return null;
                const lists = find('main-scroll-list'), navs = find('main-bottom-navigation');
                const list = lists.length === 1 ? box(lists[0]) : null;
                const nav = navs.length === 1 ? box(navs[0]) : null;
                if (!list || navs.length > 1 || (navs.length === 1 && !nav)) return null;
                const left = Math.max(0, list[0]), top = Math.max(0, list[1]);
                const right = Math.min(innerWidth, list[0] + list[2]);
                let bottom = Math.min(innerHeight, list[1] + list[3]);
                if (nav && nav[1] > top && nav[0] < right && nav[0] + nav[2] > left)
                    bottom = Math.min(bottom, nav[1]);
                if (right - left <= 16 || bottom <= top) return null;
                const controls = find(id);
                return { pane: [left,top,right-left,bottom-top],
                    controlAttached: controls.length === 1 && !!box(controls[0]) };
            }
        """.trimIndent(), controlId) as? Map<*, *> ?: return null
        val pane = (raw["pane"] as? List<*>)?.takeIf { it.size == 4 }
            ?.map { (it as Number).toDouble() } ?: return null
        return RankingFrame(RankingPane(pane[0], pane[1], pane[2], pane[3]), raw["controlAttached"] == true)
    }

    /** One physical gutter gesture at a time; a lazy target and even its list may not be composed yet. */
    private fun revealRankingControl(controlId: String, allowLateChooser: Boolean = false) {
        val deadline = System.nanoTime() + 30_000_000_000L
        var lastWheel = 0L
        var steps = 0
        var anchor: RankingPane? = null
        var stableSince = 0L
        var samples = 0
        var chooserRevealed = false
        page.waitForCondition({
            if (System.nanoTime() >= deadline) return@waitForCondition false
            // A confirmed empty summary may commit after provisional Overview semantics.
            // Recognize a newly presented chooser instead of spinning behind it.
            if (allowLateChooser && page.locator("#first-atlas-skip").count() == 1) {
                chooserRevealed = true
                return@waitForCondition true
            }
            val frame = rankingFrame(controlId)
            if (frame == null) {
                anchor = null; samples = 0
                return@waitForCondition false
            }
            if (frame.controlAttached) return@waitForCondition true
            val viewport = frame.pane
            val now = System.nanoTime()
            val old = anchor
            if (old == null || kotlin.math.abs(old.x - viewport.x) >= 1.0 ||
                kotlin.math.abs(old.y - viewport.y) >= 1.0 || kotlin.math.abs(old.width - viewport.width) >= 1.0 ||
                kotlin.math.abs(old.height - viewport.height) >= 1.0) {
                anchor = viewport; stableSince = now; samples = 0
            } else samples++
            if (samples < 2 || now - stableSince < 350_000_000L ||
                (lastWheel != 0L && now - lastWheel < 650_000_000L)) return@waitForCondition false
            check(steps < 20) { "Ranking control was not composed after 20 real gutter gestures: #$controlId" }
            val x = if (steps++ % 2 == 0) viewport.x + 8.0 else viewport.x + viewport.width - 8.0
            page.mouse().move(x, viewport.y + viewport.height / 2.0)
            if (System.nanoTime() >= deadline) return@waitForCondition false
            page.mouse().wheel(0.0, viewport.height * 0.7)
            lastWheel = System.nanoTime()
            anchor = null; samples = 0
            false
        }, com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(30_000.0))
        if (chooserRevealed) {
            check(dismissFirstAtlasIfShown(requireChooser = true)) { "The late chooser must receive one actual skip" }
            revealRankingControl(controlId, allowLateChooser = false)
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop opens and closes relocated flights only map on Overview`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/overview")
        revealRankingControl("flight-routes-toggle")
        val toggle = page.locator("#flight-routes-toggle")
        val routes = page.locator("#flight-route-map")
        toggle.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(toggle).containsText("Show flights-only map")
        assertThat(routes).hasCount(0)
        captureEvidence("overview-flight-map-closed-wide", stable = true)
        toggle.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(routes).containsText("Routes: 1 · Airports: 2")
        assertThat(toggle).containsText("Hide flights-only map")
        routes.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("overview-flight-map-open-wide", stable = true)
        toggle.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(routes).hasCount(0)
        assertThat(toggle).containsText("Show flights-only map")
        assertTrue(page.url().endsWith("#/overview"))
    }

    private fun openRankedAirports(): Locator {
        installRankingFixture()
        openRealEmptyRankingOverview()
        revealRankingControl("unvisited-toggle")
        val panel = page.locator("#unvisited-airports")
        // A lazy semantics row can exist before its painted card is on screen.
        // Frame the actual panel before reading its rows, not afterwards.
        val bottomInset = if (requireNotNull(page.viewportSize()).width < 840) 90.0 else 0.0
        panel.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 700L)
        assertThat(panel).containsText("Largest unvisited airports")
        assertRankedPreview(panel, listOf("CDG", "SIN", "KRK"))
        return panel
    }

    private fun openFourthRankedAirport() {
        val fourth = page.locator("#unvisited-rank-4")
        fourth.clickComposeInMainList(minimumStableMillis = 350L)
        val card = page.locator("#discovery-airport-card")
        assertThat(card).isVisible()
        assertThat(card).containsText("FRA")
    }

    @Test
    @Tag("smoke")
    fun `unvisited airport ranking hides denied visits until an explicit fresh retry`() = withFailureArtifact {
        installRankingFixture()
        val timelineRoute = "**/api/v1/visits/timeline"
        var rejectedUrl: String? = null
        var rejectedReads = 0
        page.route(timelineRoute) { route ->
            if (route.request().method() == "GET") {
                rejectedUrl = route.request().url()
                expectedForbiddenResourceUrls += requireNotNull(rejectedUrl)
                rejectedReads++
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            } else route.resume()
        }
        val chooserDismissed = openRealEmptyRankingOverview(requireChooser = false)
        val retry = page.locator("#unvisited-history-retry")
        revealRankingControl("unvisited-history-retry", allowLateChooser = !chooserDismissed)
        val panel = page.locator("#unvisited-airports")
        assertThat(panel).containsText("Your flight and visit history is incomplete")
        assertThat(panel.locator("[id^='unvisited-rank-']")).hasCount(0)
        val actualUrl = checkNotNull(rejectedUrl) { "Expected the actual denied timeline read" }
        assertEquals(1, rejectedReads, "a definitive refusal cannot trigger an automatic retry")
        retry.scrollComposeInMainList(minimumStableMillis = 350L)
        assertEquals(1, rejectedReads, "Settling the retry must not issue another request")
        if (evidenceRequested("overview-ranked-denied-wide")) {
            panel.scrollComposeInMainList(minimumStableMillis = 350L)
            assertThat(panel.locator("[id^='unvisited-rank-']")).hasCount(0)
            captureEvidence("overview-ranked-denied-wide", stable = true)
            assertEquals(1, rejectedReads, "Evidence capture cannot retry denied history")
        }
        page.unroute(timelineRoute)
        val recovered = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url() == actualUrl && response.ok()
        }) {
            retry.clickComposeInMainList()
        }
        assertTrue(recovered.ok(), "the explicit retry must read the real authorized timeline")
        panel.scrollComposeInMainList(minimumStableMillis = 350L)
        assertRankedPreview(panel, listOf("CDG", "SIN", "KRK"))
        assertThat(panel.locator("#unvisited-history-retry")).hasCount(0)
        captureEvidence("overview-ranked-recovered-wide", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `unvisited airport ranking waits for both flight histories and retries`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        installRankingFixture()
        val historicalRoute = "**/api/v1/flights/date-only"
        val abortMessage = "Failed to load resource: net::ERR_FAILED"
        var abortedUrl: String? = null
        var expectedConsoleErrors = 0
        page.onConsoleMessage { message ->
            val source = message.location().replace(Regex(":\\d+:\\d+$"), "")
            if (message.type() == "error" && message.text() == abortMessage && source == abortedUrl) {
                expectedConsoleErrors++
            }
        }
        page.route(historicalRoute) { route ->
            if (route.request().method() == "GET" && abortedUrl == null) {
                abortedUrl = route.request().url()
                route.abort()
            } else {
                route.resume()
            }
        }
        // The actual test page is still unmounted: the same sampler used by
        // reveal must return absence immediately, never throw a selector timeout.
        assertTrue(rankingFrame("unvisited-history-retry") == null)
        page.navigate("$webBaseUrl/#/overview")
        val retry = page.locator("#unvisited-history-retry")
        revealRankingControl("unvisited-history-retry")
        val panel = page.locator("#unvisited-airports")
        assertThat(panel).containsText("Your flight and visit history is incomplete")
        assertThat(panel.locator("[id^='unvisited-rank-']")).hasCount(0)
        panel.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("overview-unvisited-history-incomplete-wide")
        val rejectedUrl = checkNotNull(abortedUrl)
        val expectedFailure = "GET $rejectedUrl: net::ERR_FAILED"
        page.waitForCondition { expectedFailure in failedApiRequests }
        page.unroute(historicalRoute)
        val recovered = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url() == rejectedUrl && response.ok()
        }) {
            retry.clickComposeInMainList()
        }
        assertTrue(recovered.ok(), "The real historical flight retry must succeed")
        panel.scrollComposeInMainList(minimumStableMillis = 350L)
        assertRankedPreview(panel, listOf("CDG", "SIN", "QZZ"))
        assertThat(panel).not().containsText("KRK")
        assertThat(panel).not().containsText("FRA")
        // Consume only the single intentionally aborted GET and console message
        // attributed to that exact observed URL; all other errors stay fatal.
        assertEquals(1, failedApiRequests.count { it == expectedFailure })
        assertTrue(failedApiRequests.remove(expectedFailure))
        assertTrue(expectedConsoleErrors in 0..1, "Unexpected repeated console failure for $rejectedUrl")
        repeat(expectedConsoleErrors) { assertTrue(consoleErrors.remove(abortMessage)) }
    }

    @Test
    @Tag("smoke")
    fun `quick city check in saves one explicitly reviewed attraction`() = withFailureArtifact {
        verifyReviewedCityCheckIn { banner ->
            banner.scrollComposeInMainList()
            captureEvidence("manual-checkin-equivalent-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone quick city check in saves one explicitly reviewed attraction`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        verifyReviewedCityCheckIn { banner ->
            banner.scrollComposeInMainList(browserBottomInset = 10.0, minimumStableMillis = 300)
            captureEvidence("manual-checkin-equivalent-phone")
        }
    }

    private fun verifyReviewedCityCheckIn(capture: (Locator) -> Unit) {
        val lookup = httpClient.send(backendRequest("/api/v1/places?query=Siena&type=CITY").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, lookup.statusCode())
        val cityId = com.google.gson.JsonParser.parseString(lookup.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("name").asString == "Siena" }.get("geoEntityId").asString
        page.navigate("$webBaseUrl/#/explore/$cityId")
        assertThat(page.locator("#entity-name")).hasText("Siena")
        val writes = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().substringBefore('?').endsWith("/api/v1/visits")) writes += request.postData().orEmpty()
        }
        val equivalentResponse = page.waitForResponse({ response ->
            response.url().contains("/api/v1/places/city-equivalents") && response.url().contains(cityId)
        }) { page.locator("#entity-mark-visited").clickComposeInMainList() }
        assertTrue(equivalentResponse.ok())
        val equivalent = com.google.gson.JsonParser.parseString(equivalentResponse.text()).asJsonArray.single().asJsonObject
        assertEquals("717", equivalent.get("unescoRef").asString)
        val attractionId = equivalent.get("attractionGeoEntityId").asString
        val sheet = page.locator("#checkin-sheet")
        assertThat(sheet).containsText(equivalent.get("attractionName").asString)
        val toggle = sheet.locator("#city-equivalent-toggle-$cityId")
        toggle.clickComposeInMainList()
        assertThat(toggle).containsText("Show attraction")
        toggle.clickComposeInMainList()
        assertThat(toggle).containsText("Just the town")
        assertTrue(writes.isEmpty(), "Preview and opt-out changes must not save any visit")
        capture(sheet.locator("#city-equivalent-$cityId"))
        val response = page.waitForResponse({ it.url().substringBefore('?').endsWith("/api/v1/visits") && it.request().method() == "POST" }) {
            sheet.locator("#checkin-confirm").clickComposeInMainList()
        }
        assertTrue(response.ok(), "Visit create failed: ${response.status()} ${response.text()}")
        requireManualVisitMutationId(response.request().url())
        val body = com.google.gson.JsonParser.parseString(response.request().postData()).asJsonObject
        assertEquals(attractionId, body.get("geoEntityId").asString)
        assertEquals("UNKNOWN", body.get("precision").asString)
        page.getByText("Marked as visited").waitFor()
        assertEquals(1, writes.size, "One exact attraction visit, never a second explicit city visit")
    }

    private fun openSightLinks(id: String, tag: String, label: String, inset: Double) {
        page.navigate("$webBaseUrl/#/explore/$id")
        val links = page.locator("#$tag")
        assertThat(links).containsText(label)
        links.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
    }

    private fun followSightLink(tag: String, label: String, id: String, inset: Double) {
        page.locator("#$tag").getByText(label, Locator.GetByTextOptions().setExact(true))
            .clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
        page.waitForCondition { page.url().contains("#/explore/$id") }
        assertThat(page.locator("#entity-name")).hasText(label)
    }

    @Test
    @Tag("smoke")
    fun `sight links open independent visitor cards on wide`() = withFailureArtifact {
        val inset = 32.0
        openSightLinks("22f15065-3bc4-97bd-2b76-040f298ada45", "entity-children", "Upper Antelope Canyon", inset)
        captureEvidence("sight-parts-wide")
        assertThat(page.locator("#entity-hero-score")).hasCount(0)
        page.locator("#entity-mark-visited").clickCompose(bottomInset = inset)
        assertThat(page.locator("#entity-visit-choice")).containsText("Lower Antelope Canyon")
        followSightLink("entity-visit-parts", "Upper Antelope Canyon", "77331bbe-47d2-a72f-362f-925a2e4af3d1", inset)
        assertThat(page.locator("#entity-hero-score")).containsText("8.2")
        val sibling = page.locator("#entity-related-sights")
        assertThat(sibling).containsText("Lower Antelope Canyon")
        sibling.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
        captureEvidence("sight-sibling-wide")
        followSightLink("entity-related-sights", "Lower Antelope Canyon", "27efa3fa-b0fb-229e-efaa-4f854e54770b", inset)
        assertThat(page.locator("#entity-hero-score")).hasCount(0)
        assertThat(page.locator("#entity-parents")).containsText("Antelope Canyon")
        openSightLinks("e449ff28-babc-b6e6-c98b-e74fa75afa26", "entity-related-sights", "Jungfrau", inset)
        captureEvidence("sight-summit-wide")
        followSightLink("entity-related-sights", "Jungfrau", "d990a8b4-894d-5b38-4fec-9b49dd6c3c81", inset)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `sight links open independent visitor cards on phone`() = withFailureArtifact {
        val inset = 104.0
        openSightLinks("22f15065-3bc4-97bd-2b76-040f298ada45", "entity-children", "Upper Antelope Canyon", inset)
        captureEvidence("sight-parts-phone")
        followSightLink("entity-children", "Upper Antelope Canyon", "77331bbe-47d2-a72f-362f-925a2e4af3d1", inset)
        val sibling = page.locator("#entity-related-sights")
        assertThat(sibling).containsText("Lower Antelope Canyon")
        sibling.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 300)
        captureEvidence("sight-sibling-phone")
        followSightLink("entity-related-sights", "Lower Antelope Canyon", "27efa3fa-b0fb-229e-efaa-4f854e54770b", inset)
        assertThat(page.locator("#entity-parents")).containsText("Antelope Canyon")
        openSightLinks("e449ff28-babc-b6e6-c98b-e74fa75afa26", "entity-related-sights", "Jungfrau", inset)
        captureEvidence("sight-summit-phone")
        followSightLink("entity-related-sights", "Jungfrau", "d990a8b4-894d-5b38-4fec-9b49dd6c3c81", inset)
    }

    @Test
    @Tag("mobile")
    fun `airport collections collapse and restore without a permanent filter panel`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate(webBaseUrl)
        val hide = page.locator("#overview-hide-world-sets")
        hide.waitFor()
        assertEquals(0, page.locator("#overview-toggle-world-sets").count())
        hide.clickComposeInMainList()
        val restore = page.locator("#overview-restore-world-sets")
        restore.waitFor()
        page.locator("#overview-band-world-sets").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        restore.clickComposeInMainList()
        hide.waitFor()
        page.locator("#overview-section-switches").clickComposeInMainList()
        page.locator("#overview-toggle-world-sets").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `unlocked World Icons trophy displays named loaded miniatures after filtering`() = withFailureArtifact {
        page.route(Pattern.compile("""/api/v1/achievements$""")) { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                .setContentType("application/json")
                .setBody("""
                    {"families":[{
                      "familyId":"world_icons","titleKey":"achievement.family.world_icons.title",
                      "setId":"world_icons","resolved":true,"collected":2,"total":3,"highest":"RARE",
                      "tiers":[
                        {"tier":"RARE","threshold":2,"unlocked":true,"evidenceArt":[
                          {"id":"fixture-eiffel","name":"Eiffel Tower","artKey":"sight-eiffel-tower","categoryCode":"LANDMARK"},
                          {"id":"fixture-matterhorn","name":"Matterhorn","artKey":"sight-matterhorn","categoryCode":"MOUNTAIN"}
                        ]},
                        {"tier":"EPIC","threshold":3,"unlocked":false,"evidenceArt":[
                          {"id":"fixture-locked","name":"Eiffel Tower","artKey":"sight-eiffel-tower","categoryCode":"LANDMARK"}
                        ]}
                      ]
                    }]}
                """.trimIndent()))
        }
        page.navigate("$webBaseUrl/#/achievements")
        val trophy = page.locator("#trophy-world_icons-rare")
        val locked = page.locator("#trophy-world_icons-epic")
        val family = page.locator("#trophy-family-world_icons")
        trophy.waitFor()
        assertThat(family.locator("#trophy-world_icons-rare")).hasCount(1)
        assertThat(locked).hasCount(0)
        trophy.locator("#trophy-art-world_icons").waitFor()
        val openTrophy = trophy.locator("#trophy-open-world_icons-rare")
        assertThat(openTrophy).hasAttribute("role", "button")
        openTrophy.clickComposeInMainList(minimumStableMillis = 350L)
        val dialog = page.locator("#trophy-detail-dialog")
        assertThat(dialog).isVisible()
        assertThat(dialog.locator("#trophy-detail-title")).containsText("World icons")
        val milestones = dialog.locator("#trophy-detail-milestones")
        assertThat(milestones).isVisible()
        val earnedMilestone = milestones.locator("#trophy-detail-milestone-rare-earned")
        val lockedMilestone = milestones.locator("#trophy-detail-milestone-epic-locked")
        assertThat(earnedMilestone).containsText("Rare")
        assertThat(earnedMilestone).containsText("2")
        assertThat(lockedMilestone).containsText("Epic")
        assertThat(lockedMilestone).containsText("3")
        dialog.locator("#trophy-detail-close").clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        assertEquals(0, trophy.locator("[id^='trophy-progress-']").count())
        assertEquals(0, page.locator("#cabinet-filter-rare").count(), "Rarity belongs in the secondary disclosure")
        page.locator("#cabinet-filters-toggle").clickComposeInMainList()
        page.locator("#cabinet-filter-in_progress").clickComposeInMainList()
        locked.waitFor()
        locked.locator("#trophy-art-world_icons").waitFor()
        locked.locator("#trophy-progress-world_icons-epic").waitFor()
        assertThat(locked).containsText("2 / 3")
        assertEquals(0, locked.locator("[id^='trophy-member-art-']").count(), "A locked trophy must not show a collected strip")
        trophy.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#cabinet-filter-earned").clickComposeInMainList()
        trophy.waitFor()
        locked.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#cabinet-filter-all").clickComposeInMainList()
        assertThat(locked).hasCount(0)
        val rare = page.locator("#cabinet-filter-rare")
        rare.clickComposeInMainList()
        locked.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val strip = trophy.locator("#trophy-member-art-world_icons-rare")
        fun assertTrophyArtworkVisible() {
            listOf("eiffel" to "Eiffel Tower", "matterhorn" to "Matterhorn").forEach { (key, name) ->
                strip.locator("#trophy-evidence-art-fixture-$key-inked").also {
                    it.waitFor()
                    assertEquals("Collected place: $name", it.getAttribute("aria-label"))
                }
            }
            // The redesigned tile displays a faceted TierEmblem and the current tier
            // label instead of an earned/total numeric pill.
            assertThat(trophy.locator("#trophy-tier-emblem-world_icons")).isVisible()
            assertThat(trophy.locator("#trophy-tier-emblem-world_icons"))
                .hasAttribute("aria-label", "Rare")
            assertThat(trophy.locator("#trophy-current-tier-world_icons")).hasText("Rare")
            assertThat(trophy.locator("#trophy-open-world_icons-rare"))
                .hasAttribute("aria-label", "World icons · Rare")
            assertThat(trophy.locator("#trophy-progress-world_icons-rare")).hasCount(0)
            val viewport = checkNotNull(page.viewportSize())
            // setViewportSize updates Playwright immediately, but the Compose canvas/semantics
            // grid still has to reflow. Await the actual horizontal bounds before scrolling.
            page.waitForCondition {
                trophy.boundingBox()?.let { box ->
                    box.width > 0 && box.x >= 0 && box.x + box.width <= viewport.width
                } == true
            }
            trophy.scrollComposeIntoView(bottomInset = 110.0, minimumStableMillis = 350L)
            page.waitForCondition {
                trophy.boundingBox()?.let { box ->
                    box.x >= 0 && box.y >= 0 && box.x + box.width <= viewport.width &&
                        box.y + box.height <= viewport.height - 110.0
                } == true
            }
            // Sample the actual card and both loaded art nodes in one browser
            // evaluation. Sequential boundingBox() calls can straddle a Compose
            // remeasure; observe stable geometry without waiting for a passing box.
            fun geometry(): List<List<Double>> {
                val boxes = trophy.evaluate("""root => [
                    root,
                    root.querySelector('#trophy-evidence-art-fixture-eiffel-inked'),
                    root.querySelector('#trophy-evidence-art-fixture-matterhorn-inked')
                ].map(node => {
                    if (!node) return [];
                    const b = node.getBoundingClientRect();
                    return [b.x, b.y, b.width, b.height];
                })""".trimIndent()) as List<*>
                return boxes.map { row -> (row as List<*>).map { (it as Number).toDouble() } }
            }
            var boxes = geometry()
            var stableSamples = 0
            page.waitForCondition {
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                val next = geometry()
                stableSamples = if (next == boxes && next.all { it.size == 4 }) stableSamples + 1 else 0
                boxes = next
                stableSamples >= 2
            }
            val (x, y, width, height) = boxes.first()
            assertTrue(width > 0 && height > 0 && x >= 0 && y >= 0 && x + width <= viewport.width &&
                y + height <= viewport.height - 110.0,
                "The entire trophy must be above the bottom navigation before capture: ${boxes.first()}, $viewport")
            for ((index, image) in boxes.drop(1).withIndex()) {
                val (ix, iy, iw, ih) = image
                assertTrue(iw > 0 && ih > 0 &&
                    ix >= x && ix + iw <= x + width &&
                    iy >= y && iy + ih <= y + height,
                    "Loaded artwork #$index must fit inside the actual trophy card: art=$image card=${boxes.first()} viewport=$viewport")
            }
        }
        assertTrophyArtworkVisible()
        captureEvidence("trophy-unlocked-art-wide-dark", stable = true)
        page.setViewportSize(390, 844)
        assertTrophyArtworkVisible()
        captureEvidence("trophy-unlocked-art-phone-dark", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    @Tag("mobile")
    fun `Polish mobile and desktop collections have readable copy and unobstructed controls`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate(webBaseUrl)
        page.getByText("Twoje podróże w liczbach · Cała historia", Page.GetByTextOptions().setExact(true)).waitFor()
        val nav = page.locator("#main-bottom-navigation")
        val list = page.locator("#main-scroll-list")
        val capture = page.locator("#global-header #global-quick-capture")
        nav.waitFor()
        assertEquals(0, page.locator("#global-action-dock").count())
        capture.waitFor()
        capture.requireStablePaintedBounds(verticalInset = 0.0, containerId = "global-header")
        // Read all four rectangles on a single layout, never across banner reflows.
        val rects = capture.evaluate(
            """button => ['main-scroll-list', 'global-quick-capture', 'navigation-options', 'main-bottom-navigation']
                .map(id => {
                    const nodes = button.getRootNode().querySelectorAll('#' + id);
                    if (nodes.length !== 1) throw Error('Expected one ' + id);
                    const b = nodes[0].getBoundingClientRect();
                    if (b.width <= 0 || b.height <= 0) throw Error('Empty bounds: ' + id);
                    return [b.x, b.y, b.width, b.height];
                })"""
        ) as List<*>
        val (listBox, action, settings, bar) = rects.map { row ->
            val values = (row as List<*>).map { (it as Number).toDouble() }
            PaintBounds(values[0], values[1], values[2], values[3])
        }
        assertEquals(bar.y, listBox.y + listBox.height, 1.0, "No gap above compact navigation")
        assertTrue(action.x >= listBox.x + listBox.width * 0.65 && action.y < listBox.y + 80,
            "Quick Capture must be in the top right at ${action.x}, ${action.y}")
        assertTrue(action.x + action.width <= settings.x + 1.0,
            "Quick Capture must sit before Settings: ${action.x}..${action.x + action.width} vs ${settings.x}")
        assertTrue(action.width in 48.0..56.0 && action.height in 48.0..56.0,
            "Quick Capture target is ${action.width} × ${action.height}")
        val period = page.locator("#atlas-period")
        val slider = page.locator("#overview-era-slider")
        period.waitFor()
        slider.waitFor()
        page.waitForCondition {
            val label = period.boundingBox() ?: return@waitForCondition false
            val track = slider.boundingBox() ?: return@waitForCondition false
            val viewport = list.boundingBox() ?: return@waitForCondition false
            track.width >= 80.0 && track.x >= label.x + label.width - 1 &&
                track.y + track.height <= viewport.y + viewport.height && label.y >= viewport.y
        }
        captureEvidence("overview-polish-phone")
        page.locator("#navigation-explore").clickCompose()
        page.locator("#explore-map-screen").waitFor()
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-counter-line").waitFor()
        page.locator("[id^=explore-result-]").first().waitFor()
        page.getByLabel("Szukaj atrakcji i miejsc UNESCO").waitFor()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        assertThat(page.getByText("Kopia offline nie została zaktualizowana")).hasCount(0)
        captureEvidence("explore-polish-phone")
        page.openOverviewDetails()
        page.getByLabel("Szukaj krajów, miast, atrakcji lub lotnisk").waitFor()
        page.locator("#explore-world-collections-title").waitFor()
        val unesco = page.locator("#world-set-unesco-heritage")
        val description = page.locator("#world-set-description-unesco-heritage")
        description.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        assertTrue(description.innerText().contains("kulturowe, przyrodnicze i mieszane"))
        page.setViewportSize(1440, 1000)
        page.waitForCondition {
            val box = unesco.boundingBox() ?: return@waitForCondition false
            box.width >= 900.0
        }
        val cultural = page.locator("#unesco-filter-cultural")
        val natural = page.locator("#unesco-filter-natural")
        assertEquals(0, cultural.count(), "UNESCO breakdown is collapsed by default")
        page.locator("#world-set-toggle-unesco-heritage").clickComposeInMainList()
        page.waitForCondition {
            val first = cultural.boundingBox() ?: return@waitForCondition false
            val second = natural.boundingBox() ?: return@waitForCondition false
            kotlin.math.abs(first.y - second.y) <= 2.0 && first.x < second.x
        }
        captureEvidence("explore-polish-wide")

        // Seed a real collected country; the suggestions remain read-only until confirmed.
        enableManualCountryMarking()
        val client = httpClient
        val countries = client.send(
            backendRequest("/api/v1/countries")
                .timeout(Duration.ofSeconds(10)).header("Accept-Language", "pl").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, countries.statusCode(), countries.body())
        val italy = page.evaluate("raw => JSON.parse(raw).countries.find(c => c.isoAlpha2 === 'IT').geoEntityId", countries.body()) as String
        val visit = client.send(
            backendRequest("/api/v1/visits")
                .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$italy","precision":"UNKNOWN"}""")).build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(201, visit.statusCode(), visit.body())
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/explore/$italy")
        val rarityDetails = page.locator("#entity-rarity-details")
        rarityDetails.waitFor()
        val because = page.locator("#entity-because")
        assertEquals(0, because.count(), "Rarity explanation is collapsed by default in Polish too")
        rarityDetails.clickComposeInMainList()
        because.waitFor()
        assertTrue(because.innerText().contains("szacunek katalogowy"))
        assertTrue(!because.innerText().contains("leisure visitors"))
        rarityDetails.clickComposeInMainList()
        because.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#cp-tab-my-story").clickComposeInMainList()
        page.locator("#memory-hunt-start").clickComposeInMainList()
        val mark = page.locator("[id^='memory-hunt-mark-']").first()
        mark.waitFor()
        mark.scrollComposeIntoView()
        assertTrue(page.locator("#memory-hunt-category").count() <= page.locator("#memory-hunt-name").count(),
            "Show at most one contextual category per suggestion")
        captureEvidence("memory-hunt-polish-phone")
    }

    @Test
    @Tag("smoke")
    fun `rarest finds use actual lifetime visits and preserve overview history navigation`() = withFailureArtifact {
        // The minimal local profile seeds all ISO countries, but only KRK/FRA/CDG airports.
        // Resolve canonical IDs from the real country catalogue; do not assume optional demo airport imports.
        enableManualCountryMarking()
        val client = httpClient
        val countries = client.send(
            backendRequest("/api/v1/countries")
                .timeout(Duration.ofSeconds(10)).header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, countries.statusCode(), countries.body())
        val countryIds = page.evaluate(
            """raw => JSON.parse(raw).countries.filter(c => ['NR','TV','KI'].includes(c.isoAlpha2))
                .map(c => c.geoEntityId)""", countries.body()
        ) as List<*>
        assertEquals(3, countryIds.size, "The local ISO catalogue must include Nauru, Tuvalu and Kiribati")
        countryIds.forEach { id ->
            val body = """{"geoEntityId":"$id","precision":"UNKNOWN"}"""
            val visit = client.send(
                backendRequest("/api/v1/visits")
                    .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(201, visit.statusCode(), visit.body())
        }
        val shelf = client.send(
            backendRequest("/api/v1/dashboard/rarest-finds")
                .timeout(Duration.ofSeconds(10)).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, shelf.statusCode(), shelf.body())
        val expectedIds = page.evaluate("raw => JSON.parse(raw).items.map(x => x.geoEntityId)", shelf.body()) as List<*>
        assertEquals(countryIds.toSet(), expectedIds.toSet(), shelf.body())
        // Lay out the populated dashboard before measuring its wide and phone headers.
        page.setViewportSize(1280, 900)
        page.navigate(webBaseUrl)
        page.locator("#overview-stats").waitFor()
        // The stats shell precedes the country progress used by the Worldmark.
        // Resize only after the atlas renders all three actual seeded visits.
        for (iso in listOf("NR", "TV", "KI")) {
            page.locator("#overview-flag-$iso").waitFor()
        }
        // Country flags can paint before the asynchronous Worldmark projection.
        // Require the three seeded visits on both sides of the layout change.
        val worldmark = page.locator("#overview-worldmark")
        val visitedCountries = Pattern.compile("""Countries visited:\s*3\s*/\s*[1-9][0-9]*(?=\.|$)""")
        fun requirePopulatedWorldmark() {
            worldmark.waitFor()
            page.waitForCondition { visitedCountries.matcher(worldmark.getAttribute("aria-label").orEmpty()).find() }
            assertThat(worldmark).hasAttribute("aria-label", visitedCountries)
        }
        requirePopulatedWorldmark()
        page.setViewportSize(1440, 1000)
        page.getByText("Your travel in numbers").waitFor()
        requirePopulatedWorldmark()
        val sightsAction = page.locator("#home-sights-browse-all")
        sightsAction.waitFor()
        val mapCanvas = page.locator("#country-map-canvas")
        // A responsive Compose semantics node survives resize; sample both controls
        // in one layout instead of comparing two measurements from different frames.
        val alignment = sightsAction.or(mapCanvas)
        fun compactAligned(): Boolean = alignment.evaluateAll("""
            nodes => {
                if (nodes.length !== 2) return false;
                const action = nodes.find(n => n.id === 'home-sights-browse-all')?.getBoundingClientRect();
                const map = nodes.find(n => n.id === 'country-map-canvas')?.getBoundingClientRect();
                return !!action && !!map && map.width > 0 && action.height >= 40 && action.height <= 64 &&
                    action.x >= map.x && action.x + action.width <= map.x + map.width && action.width >= map.width * 0.9;
            }
        """.trimIndent()) == true
        var alignedSince = 0L
        page.waitForCondition {
            if (!compactAligned()) { alignedSince = 0L; false }
            else {
                if (alignedSince == 0L) alignedSince = System.nanoTime()
                System.nanoTime() - alignedSince >= 350_000_000L
            }
        }
        assertTrue(compactAligned(), "Sights progress must stay in one compact row aligned with the desktop atlas")
        val wideWidth = checkNotNull(worldmark.boundingBox()).width
        captureEvidence("atlas-header-wide-dark")
        page.setViewportSize(390, 844)
        page.waitForCondition {
            val box = worldmark.boundingBox()
            box != null && box.width < wideWidth - 1.0 && box.x >= 0.0 && box.x + box.width <= 390.0
        }
        requirePopulatedWorldmark()
        captureEvidence("atlas-header-phone-dark")
        page.setViewportSize(1440, 1000)
        // The semantic node survives resizing. Wait for its wide layout rather than clicking stale mobile coordinates.
        page.waitForCondition {
            val box = worldmark.boundingBox()
            box != null && kotlin.math.abs(box.width - wideWidth) <= 2.0 &&
                box.x >= 0.0 && box.x + box.width <= 1440.0 && box.y >= 0.0 && box.y + box.height <= 1000.0
        }
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        val rows = page.locator("[id^='overview-rarest-find-']")
        // The first currently attached DOM row could be the second or third
        // trophy when the canvas has retained a scroll position across resize.
        val first = page.locator("#overview-rarest-find-${expectedIds.first()}")
        val band = page.locator("#overview-band-rarity-vault")
        val nextBand = page.locator("#unvisited-airports")
        val list = page.locator("#main-scroll-list")
        // Read-only geometry diagnostics: capture the real semantic scroll ancestry
        // before navigation and after a failed return. Do not repair DOM or scroll.
        fun rarityGeometryDiagnostic(): Any? = page.evaluate("""
            id => {
                const app = document.getElementById('tripventory-app');
                const roots = [app, ...Array.from(app?.querySelectorAll('compose-component') ?? [])
                    .map(h => h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean);
                const rect = n => { const r = n.getBoundingClientRect(); return [r.x,r.y,r.width,r.height]; };
                const measure = n => {
                    const css = getComputedStyle(n);
                    return { tag:n.localName, id:n.id || '', box:rect(n), offset:[n.offsetLeft,n.offsetTop],
                        scroll:[n.scrollLeft,n.scrollTop,n.scrollWidth,n.scrollHeight],
                        position:css.position, transform:css.transform, translate:css.translate,
                        top:css.top, left:css.left, overflowY:css.overflowY };
                };
                const chain = n => {
                    const result = [];
                    for (; n && result.length < 20; n=n.parentElement ?? n.getRootNode().host ?? null)
                        result.push(measure(n));
                    return result;
                };
                return { windowScroll:[scrollX,scrollY], viewport:[innerWidth,innerHeight],
                    nodes:['main-scroll-list','overview-band-rarity-vault',id,'overview-stats']
                        .map(key => ({ key, chains:roots.flatMap(root => Array.from(root.querySelectorAll('#'+key)).map(chain)) })),
                    canvases:roots.flatMap(root => Array.from(root.querySelectorAll('canvas')).slice(0,4).map(measure)) };
            }
        """.trimIndent(), "overview-rarest-find-${expectedIds.first()}")
        var beforeOverviewReturn: Any? = null
        fun revealShelf(retained: Boolean = false) {
            list.waitFor()
            // The central map consumes wheel events. Scroll the outer list gutter, not the map or the DOM overlay.
            // The accessibility mirror can lag the painted canvas after Back. Observe
            // all three geometry witnesses in one actual browser frame; never combine
            // stale bounding boxes from independent selector RPCs.
            var lastShelfFrame: List<Double>? = null
            fun shelfFrame(): List<Double>? {
                val value = page.evaluate("""
                    id => {
                        const app = document.getElementById('tripventory-app');
                        const hosts = Array.from(app?.querySelectorAll('compose-component') ?? []);
                        const roots = [...new Set([app, ...hosts.map(h =>
                            h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
                        const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
                        const box = id => {
                            const nodes = find(id);
                            if (nodes.length !== 1 || !nodes[0].isConnected || !nodes[0].getClientRects().length) return null;
                            for (let n = nodes[0]; n; n = n.parentElement ?? n.getRootNode().host ?? null) {
                                const style = getComputedStyle(n);
                                if (n.matches('[inert],[hidden],[aria-hidden="true"]') ||
                                    style.display === 'none' || style.visibility !== 'visible') return null;
                            }
                            const r = nodes[0].getBoundingClientRect();
                            return r.width > 0 && r.height > 0 && [r.x,r.y,r.width,r.height].every(Number.isFinite)
                                ? [r.x,r.y,r.width,r.height] : null;
                        };
                        const pane = box('main-scroll-list'), section = box('overview-band-rarity-vault'), row = box(id);
                        if (!pane || !section || !row) return null;
                        const nav = box('main-bottom-navigation');
                        const top = Math.max(0, pane[1]), bottom = Math.min(innerHeight, pane[1]+pane[3], nav ? nav[1] : innerHeight);
                        return [...pane, ...section, ...row, top, bottom];
                    }
                """.trimIndent(), "overview-rarest-find-${expectedIds.first()}") as? List<*> ?: return null
                val frame = value.map { (it as? Number)?.toDouble()?.takeIf(Double::isFinite) ?: return null }
                return frame.takeIf { it.size == 14 }
            }
            fun shelfInViewport(frame: List<Double>? = shelfFrame()): Boolean {
                lastShelfFrame = frame
                if (frame == null) return false
                val top = frame[12]; val bottom = frame[13]
                val sectionY = frame[5]; val sectionHeight = frame[7]
                val rowY = frame[9]; val rowHeight = frame[11]
                return bottom > top && rowHeight >= 87.0 && rowY >= top && rowY + rowHeight <= bottom &&
                    (sectionHeight > bottom - top || (sectionY >= top && sectionY + sectionHeight <= bottom))
            }
            fun shelfSettled(): Boolean {
                if (page.locator("#overview-rarity-predecessors-settled").count() != 1) return false
                val before = shelfFrame()
                if (!shelfInViewport(before)) return false
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                val after = shelfFrame()
                return shelfInViewport(after) && before != null && after != null &&
                    before.zip(after).all { (x, y) -> kotlin.math.abs(x - y) < 1.0 }
            }
            if (retained) {
                try {
                    // Both return routes must restore the actual shelf without hidden scroll.
                    // Keep witnessing all three real cards inside one viewport for the
                    // full reflow window, not merely one transient frame.
                    var stableSince = 0L
                    val nodes = page.locator("#main-scroll-list, [id^='overview-rarest-find-']")
                    page.waitForCondition({
                        val allVisible = nodes.evaluateAll("""nodes => {
                            const pane = nodes.filter(n => n.id === 'main-scroll-list');
                            const cards = nodes.filter(n => n.id.startsWith('overview-rarest-find-'));
                            if (pane.length !== 1 || cards.length !== 3) return false;
                            const p = pane[0].getBoundingClientRect();
                            return cards.every(n => {
                                const r = n.getBoundingClientRect();
                                return r.width > 0 && r.height >= 87 && r.left >= p.left &&
                                    r.right <= p.right && r.top >= p.top && r.bottom <= p.bottom;
                            });
                        }""") == true && shelfSettled()
                        if (!allVisible) { stableSince = 0L; false }
                        else {
                            if (stableSince == 0L) stableSince = System.nanoTime()
                            System.nanoTime() - stableSince >= 900_000_000L
                        }
                    }, Page.WaitForConditionOptions().setTimeout(10000.0))
                } catch (failure: com.microsoft.playwright.TimeoutError) {
                    val afterReturn = runCatching { rarityGeometryDiagnostic() }.getOrNull()
                    throw AssertionError("Returning Overview did not restore the fully framed shelf: $lastShelfFrame; " +
                        "before=$beforeOverviewReturn; after=$afterReturn", failure)
                }
                return
            }
            if (shelfSettled()) return
            for (step in 1..35) {
                if (shelfSettled()) return
                if (shelfInViewport()) {
                    page.locator("#overview-rarity-predecessors-settled").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
                    if (shelfSettled()) return
                }
                val viewport = checkNotNull(list.boundingBox()) { "Overview list is not laid out" }
                val middle = viewport.y + viewport.height / 2.0
                val row = if (first.count() > 0) first.boundingBox() else null
                val section = if (band.count() > 0) band.boundingBox() else null
                val after = if (nextBand.count() > 0) nextBand.boundingBox() else null
                // Compose reports only the visible piece of a clipped semantic
                // node. A short first trophy at the upper edge is ABOVE us.
                // If it is no longer composed, the next real band is a
                // similarly reliable sign that we have overshot.
                val delta = when {
                    row != null && row.height < 87.0 && row.y <= viewport.y + 1.0 -> -viewport.height * 0.35
                    row != null -> {
                        val target = section?.takeIf { it.height > 0.0 && it.height <= viewport.height } ?: row
                        (target.y + target.height / 2.0 - middle).coerceIn(-viewport.height * 0.6, viewport.height * 0.6)
                    }
                    section != null && section.y > middle -> viewport.height * 0.35
                    after != null && after.y < viewport.y + viewport.height && after.y + after.height > viewport.y -> -viewport.height * 0.45
                    section != null -> -viewport.height * 0.35
                    else -> viewport.height * 0.55
                }
                page.mouse().move(viewport.x + 8.0, middle)
                page.mouse().wheel(0.0, delta)
                val revealed = runCatching {
                    page.waitForCondition({ shelfInViewport() }, Page.WaitForConditionOptions().setTimeout(1000.0))
                }.isSuccess
                if (revealed && shelfSettled()) return
            }
            assertTrue(shelfSettled(), "Rarest finds must be in the actual Overview viewport before clicking or capturing evidence")
        }
        data class ShelfBounds(val id: String, val x: Double, val y: Double, val width: Double, val height: Double) {
            val right get() = x + width
            val bottom get() = y + height
        }
        // One browser evaluation samples the actual list, all cards in DOM order and
        // the navigation bar from the same layout frame. Sequential boundingBox calls
        // can straddle the Compose canvas wheel animation and invent a non-aligned row.
        fun shelfFrame(): List<ShelfBounds> = (page.locator(
            "#main-scroll-list, [id^='overview-rarest-find-'], #main-bottom-navigation"
        ).evaluateAll("""nodes => nodes.map(n => {
            const r = n.getBoundingClientRect();
            return { id: n.id, x: r.x, y: r.y, width: r.width, height: r.height };
        })""") as List<*>).map { raw ->
            val box = raw as Map<*, *>
            ShelfBounds(box["id"] as String, (box["x"] as Number).toDouble(),
                (box["y"] as Number).toDouble(), (box["width"] as Number).toDouble(),
                (box["height"] as Number).toDouble())
        }
        fun cards(frame: List<ShelfBounds>) = frame.filter { it.id.startsWith("overview-rarest-find-") }

        // Open a saveable disclosure before leaving Overview. The route-specific browser
        // scroller must not discard the user's expanded collections state.
        page.openOverviewDetails()
        page.locator("#explore-omni-search").waitFor()
        // The disclosure is below the shelf. Return toward it with actual wheel input.
        for (step in 1..12) {
            if (first.count() > 0) break
            val viewport = checkNotNull(list.boundingBox())
            page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
            page.mouse().wheel(0.0, -viewport.height * 0.35)
            runCatching { first.waitFor(Locator.WaitForOptions()
                .setState(WaitForSelectorState.ATTACHED).setTimeout(1000.0)) }
        }
        revealShelf()
        first.scrollComposeInMainList(verticalInset = 0.0, minimumStableMillis = 350L, minimumTargetHeight = 87.0)
        val wideFrame = shelfFrame()
        val wideCards = cards(wideFrame)
        val ids = wideCards.map { it.id.removePrefix("overview-rarest-find-") }
        assertEquals(expectedIds, ids, "All three lifetime finds must be rendered in server rank order: $wideFrame")
        assertEquals(3, wideCards.size, "Desktop trophy geometry: $wideFrame")
        val wideViewport = wideFrame.single { it.id == "main-scroll-list" }
        assertTrue(wideCards.all { kotlin.math.abs(it.y - wideCards.first().y) <= 1.0 }, "Desktop trophies must share a row: $wideFrame")
        assertTrue(wideCards.all { kotlin.math.abs(it.height - wideCards.first().height) <= 1.0 }, "Desktop trophies must have equal heights: $wideFrame")
        assertTrue(wideCards.all { it.height >= 87.0 && it.width > 0.0 && it.x >= wideViewport.x &&
            it.right <= wideViewport.right && it.y >= wideViewport.y && it.bottom <= wideViewport.bottom },
            "Desktop trophies must be fully visible inside the actual list: $wideFrame")
        val id = ids.first()
        captureEvidence("rarest-finds-wide-dark")
        // Click the real canvas centre from the verified settled frame, never force
        // the accessibility overlay to scroll or require extra space past list end.
        val firstBounds = wideCards.first()
        beforeOverviewReturn = rarityGeometryDiagnostic()
        page.mouse().click(firstBounds.x + firstBounds.width / 2.0, firstBounds.y + firstBounds.height / 2.0)
        page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
        page.locator("#cp-back-button").waitFor()
        // The app, not native history, owns scroll restoration for the Compose route.
        assertEquals("manual", page.evaluate("() => history.scrollRestoration"))
        // Wait for the destination to replace the outgoing canvas before Browser Back.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#cp-back-button"))
            .hasText("Overview")
        page.locator("#overview-band-rarity-vault").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        page.goBack()
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.locator("#cp-back-button").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        revealShelf(retained = true)
        assertEquals("manual", page.evaluate("() => history.scrollRestoration"))
        assertEquals(expectedIds, rows.evaluateAll("nodes => nodes.map(n => n.id.slice('overview-rarest-find-'.length))"))
        beforeOverviewReturn = rarityGeometryDiagnostic()
        page.goForward()
        page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#cp-back-button"))
            .hasText("Overview")
        page.locator("#overview-band-rarity-vault").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        page.locator("#cp-back-button").clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.locator("#cp-back-button").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        // The explicit Overview link has the same restoration contract as Browser Back.
        // Confirm it before the responsive transition or any user scroll can mask a stale mirror.
        revealShelf(retained = true)
        assertEquals(expectedIds, rows.evaluateAll("nodes => nodes.map(n => n.id.slice('overview-rarest-find-'.length))"))
        page.setViewportSize(390, 844)
        // Do not scroll the desktop list's retained accessibility coordinates during resize.
        // Wait for the compact navigation bar to meet the scroll viewport.
        val navigation = page.locator("#main-bottom-navigation")
        page.waitForCondition {
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val bar = navigation.boundingBox() ?: return@waitForCondition false
            viewport.width in 1.0..390.0 && kotlin.math.abs(viewport.y + viewport.height - bar.y) <= 1.0
        }
        revealShelf()
        // A partially clipped Compose semantics node can report only its visible rectangle.
        // The artwork is 64 dp with 12 dp padding on each side, so a phone trophy
        // cannot genuinely be fully visible with a height below 88 px in this fixture.
        // Send a real canvas wheel gesture after the responsive layout is confirmed.
        val phoneViewport = checkNotNull(list.boundingBox())
        page.mouse().move(phoneViewport.x + 8.0, phoneViewport.y + phoneViewport.height / 2.0)
        page.mouse().wheel(0.0, phoneViewport.height * 0.6)
        val navigationInset = requireNotNull(page.viewportSize()).height - checkNotNull(navigation.boundingBox()).y + 8.0
        rows.last().scrollComposeInMainList(verticalInset = 12.0, browserBottomInset = navigationInset, minimumStableMillis = 350L, minimumTargetHeight = 87.0)
        // A wheel gesture can take the first trophy above the viewport. Frame the
        // entire column, leaving room for its heading above the first card.
        first.scrollComposeInMainList(verticalInset = 64.0, browserBottomInset = navigationInset,
            minimumStableMillis = 350L, minimumTargetHeight = 87.0)
        val phoneFrame = shelfFrame()
        val phoneCards = cards(phoneFrame)
        assertEquals(3, phoneCards.size, "Phone trophy geometry: $phoneFrame")
        assertEquals(expectedIds, phoneCards.map { it.id.removePrefix("overview-rarest-find-") }, "Phone lifetime finds retain server rank order: $phoneFrame")
        assertTrue(phoneCards.all { kotlin.math.abs(it.x - phoneCards.first().x) <= 1.0 && it.width >= 300.0 }, "Phone trophies must occupy a full-width column: $phoneFrame")
        assertTrue(phoneCards.zipWithNext().all { (above, below) -> below.y >= above.bottom - 1.0 }, "Phone trophies must not overlap: $phoneFrame")
        val navBounds = phoneFrame.single { it.id == "main-bottom-navigation" }
        val viewportBounds = phoneFrame.single { it.id == "main-scroll-list" }
        assertTrue(phoneCards.all { it.height >= 87.0 && it.y >= viewportBounds.y && it.bottom <= viewportBounds.bottom },
            "Every phone trophy must be fully visible: $phoneFrame")
        val lastCard = phoneCards.last()
        assertTrue(lastCard.height >= 87.0 && lastCard.y >= viewportBounds.y && lastCard.bottom <= viewportBounds.bottom,
            "The last trophy must be fully visible after scrolling: $phoneFrame")
        assertTrue(lastCard.bottom <= navBounds.y - 8.0,
            "The last trophy must clear the bottom navigation by at least 8 px: $phoneFrame")
        captureEvidence("rarest-finds-phone-dark")
        // Only after both no-scroll return checks, scroll toward the original disclosure.
        // Never press it again: the already-expanded search UI must survive both round trips.
        val setsToggle = page.locator("#overview-sets")
        for (step in 1..12) {
            if (setsToggle.count() > 0) break
            val viewport = checkNotNull(list.boundingBox())
            page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
            page.mouse().wheel(0.0, viewport.height * 0.35)
            runCatching { setsToggle.waitFor(Locator.WaitForOptions()
                .setState(WaitForSelectorState.ATTACHED).setTimeout(1000.0)) }
        }
        setsToggle.scrollComposeInMainList(minimumStableMillis = 350L)
        page.locator("#explore-omni-search").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `personal records include completed date-only history`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2019-06-02", "2019-06-02", timePrecision = "DATE_ONLY")
        seedManualFlight("LH1365", "KRK", "FRA", "2019-06-03", "2019-06-03", timePrecision = "DATE_ONLY")
        // A flight is not a collected attraction. Seed one real canonical sight
        // before opening Overview so the rarity badge has qualifying evidence.
        val catalogue = httpClient.send(
            backendRequest("/api/v1/sights/top-1000").header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, catalogue.statusCode())
        val sight = com.google.gson.JsonParser.parseString(catalogue.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("geoEntityId").asString == "feb9e266-fcc5-88e6-e0a6-0403282e5f6e" }
        val sightId = sight.get("geoEntityId").asString
        assertEquals("Stonehenge", sight.get("name").asString)
        val expectedTier = requireNotNull(sight.get("rarityTier")?.takeUnless { it.isJsonNull }) {
            "Stonehenge fixture must have a qualifying catalogue rarity"
        }.asString.lowercase()
        val visit = httpClient.send(
            backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$sightId","precision":"UNKNOWN"}""")).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(201, visit.statusCode(), visit.body())
        val timeline = httpClient.send(
            backendRequest("/api/v1/visits/timeline").header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, timeline.statusCode())
        val attraction = com.google.gson.JsonParser.parseString(timeline.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("geoEntityId").asString == sightId && it.get("entityType").asString == "ATTRACTION" }
        assertEquals("Stonehenge", attraction.get("placeName").asString)
        assertEquals(expectedTier, attraction.get("rarityTier").asString.lowercase())
        page.navigate("$webBaseUrl/#/overview")
        // The lifetime Records item is lazy; reveal its parent before waiting for its own data.
        val records = page.locator("#personal-records")
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        val revealDeadline = System.nanoTime() + Duration.ofSeconds(15).toNanos()
        while (records.count() == 0 && System.nanoTime() < revealDeadline) {
            val viewport = checkNotNull(list.boundingBox()) { "Overview list is not laid out" }
            page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                page.waitForCondition({ records.count() == 1 }, Page.WaitForConditionOptions().setTimeout(1000.0))
            } catch (_: com.microsoft.playwright.TimeoutError) {
                // The next bounded physical wheel may be needed to compose the lazy item.
            }
        }
        assertThat(records).hasCount(1)
        page.locator("#personal-records-data-settled").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        val average = page.locator("#overview-stat-average")
        average.scrollComposeIntoView()
        assertThat(average).containsText("Timed flights: 1h 40m avg.")
        assertThat(average).containsText("Flights without times: 2")
        val airTime = page.locator("#overview-stats-air-time")
        airTime.scrollComposeIntoView()
        assertThat(airTime).containsText("At least 1h 40m")
        assertThat(airTime).containsText("Flights without times: 2")
        val rarestPlace = page.locator("#record-rarest-place")
        rarestPlace.scrollComposeIntoView()
        assertThat(rarestPlace).containsText("Stonehenge")
        val badge = rarestPlace.locator("[id^=rarity-badge-]")
        assertThat(badge).hasCount(1)
        // The real catalogue tier may change; its accessible name must still match its visual-tier identity.
        val tier = requireNotNull(badge.getAttribute("id")).removePrefix("rarity-badge-")
        assertTrue(tier in setOf("common","uncommon","rare","epic","legendary","mythic"))
        assertEquals(expectedTier, tier, "The visited canonical sight's catalogue rarity must match its rendered badge")
        val tierLabel = tier.replaceFirstChar { it.uppercase() }
        assertThat(badge).hasAccessibleName(tierLabel)
        assertThat(rarestPlace.getByText(tierLabel, Locator.GetByTextOptions().setExact(true))).hasCount(0)
        val month = page.locator("#record-busiest-month")
        val year = page.locator("#record-busiest-year")
        month.scrollComposeIntoView()
        assertThat(month).containsText("Jun 2019")
        assertThat(month).containsText("Flights: 2")
        year.scrollComposeIntoView()
        assertThat(year).containsText("2019")
        assertThat(year).containsText("Flights: 2")
        captureResponsiveEvidence("personal-records-history-wide", "personal-records-history-phone",
            year, phoneBottomInset = 88.0)
    }

    private fun rarityTargetSettled(target: Locator): Boolean {
        fun visible() = target.count() == 1 && target.isVisible
        if (!visible()) return false
        // Late atlas and history content can move the shelf out of the lazy list.
        // Resume scrolling if Compose disposes it before the readiness tag appears.
        val ready = page.locator("#overview-rarity-predecessors-settled")
        page.waitForCondition { ready.count() == 1 || !visible() }
        return ready.count() == 1 && visible()
    }

    @Test
    @Tag("smoke")
    fun `rarest find airport shows its country not traffic and opens the real profile`() = withFailureArtifact {
        // Only a synthetic manual visit is seeded; no live provider call. KRK and SAB are present in the E2E fixture.
        seedManualFlight("WM401", "KRK", "SAB", "2020-05-01T08:00", "2020-05-01T12:15")
        val response = httpClient.send(
            backendRequest("/api/v1/dashboard/rarest-finds").header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, response.statusCode(), response.body())
        val airport = page.evaluate(
            "raw => JSON.parse(raw).items.find(x => x.airportCode === 'SAB')", response.body()
        ) as Map<*, *>
        val id = airport["geoEntityId"] as String
        val name = airport["name"] as String
        assertEquals("Saba · Netherlands", airport["airportCountryName"])
        assertEquals(32400.0, (airport["annualVolume"] as Number).toDouble())
        val row = page.locator("#overview-rarest-find-$id")
        for ((width, height) in listOf(1440 to 1000, 390 to 844)) {
            page.setViewportSize(width, height)
            page.navigate("$webBaseUrl/#/overview")
            val list = page.locator("#main-scroll-list")
            list.waitFor()
            page.waitForCondition {
                val b = list.boundingBox() ?: return@waitForCondition false
                if (width == 390) b.width <= 391 else b.width > 390
            }
            val bottomInset = if (width == 390) {
                val navigation = page.locator("#main-bottom-navigation")
                navigation.waitFor()
                page.waitForCondition {
                    val viewport = list.boundingBox() ?: return@waitForCondition false
                    val bar = navigation.boundingBox() ?: return@waitForCondition false
                    viewport.width in 1.0..390.0 && kotlin.math.abs(viewport.y + viewport.height - bar.y) <= 1.0
                }
                height - checkNotNull(navigation.boundingBox()).y + 8.0
            } else 0.0
            // Overview's atlas consumes wheel gestures; use the actual outer list gutter.
            for (step in 1..35) {
                if (rarityTargetSettled(row)) break
                val b = checkNotNull(list.boundingBox())
                page.mouse().move(b.x + 8.0, b.y + b.height / 2.0)
                page.mouse().wheel(0.0, 800.0)
                runCatching { page.waitForCondition({ row.count() == 1 && row.isVisible },
                    Page.WaitForConditionOptions().setTimeout(1000.0)) }
            }
            page.locator("#overview-rarity-predecessors-settled").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
            row.scrollComposeInMainList(verticalInset = 12.0, browserBottomInset = bottomInset,
                minimumStableMillis = 350L, minimumTargetHeight = 87.0)
            assertThat(row).containsText("SAB")
            assertThat(row).containsText(name)
            assertThat(row).containsText("Saba · Netherlands")
            assertTrue(!row.innerText().contains("passenger", ignoreCase = true))
            assertTrue("32,400" !in row.innerText() && "2025" !in row.innerText())
            val box = checkNotNull(row.boundingBox())
            assertTrue(box.y >= 0.0 && box.y + box.height <= height - bottomInset,
                "The full card must clear the navigation")
            if (width == 390) captureEvidence("rarest-airport-country-phone", stable = true)
            else captureEvidence("rarest-airport-country-wide", stable = true)
            // Revalidate the actual painted geometry before the one physical
            // click. A fully framed card does not need a forced list move that
            // can fail at the end of the scroll range.
            row.scrollComposeInMainList(verticalInset = 12.0, browserBottomInset = bottomInset,
                minimumStableMillis = 350L, minimumTargetHeight = 87.0)
            val hit = row.requireStablePaintedBounds(browserBottomInset = bottomInset, verticalInset = 12.0,
                minimumTargetHeight = 87.0)
            assertTrue(row.isEnabled())
            page.mouse().click(hit.x + hit.width / 2.0, hit.y + hit.height / 2.0)
            page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
            page.locator("#entity-back").waitFor()
        }
    }

    @Test
    @Tag("smoke")
    fun `denied rarest finds stay unavailable after route return until explicit retry`() = withFailureArtifact {
        seedManualFlight("WM401", "KRK", "SAB", "2020-05-01T08:00", "2020-05-01T12:15")
        val pattern = "**/api/v1/dashboard/rarest-finds"
        var reads = 0
        var allow = false
        page.route(pattern) { route ->
            if (route.request().method() != "GET") route.resume() else {
                reads++
                if (allow) route.resume() else {
                    expectedForbiddenResourceUrls += route.request().url()
                    route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                        .setBody("""{"title":"Forbidden","status":403}"""))
                }
            }
        }
        page.navigate("$webBaseUrl/#/overview")
        val retryId = "overview-rarest-finds-retry"
        val retry = page.locator("#$retryId")
        val list = page.locator("#main-scroll-list")
        val cards = page.locator("[id^='overview-rarest-find-']")
        var deniedReads: Int? = null
        fun assertDenied() {
            if (!allow) {
                deniedReads?.let { assertEquals(it, reads, "Ordinary route return must not retry the denied history") }
                assertEquals(0, cards.count(), "Denied rarest finds must not expose any trophy")
            }
        }
        fun rememberOutgoingList() {
            list.evaluate("node => { window.__tvDeniedOutgoingList = node; }")
        }
        fun awaitFreshList(route: String, navId: String) {
            page.waitForCondition { page.url().endsWith(route) }
            assertThat(page.locator("#$navId")).hasAttribute("aria-selected", "true")
            // Hash navigation can complete before the old Compose semantics list has
            // detached. Observe the new real list atomically rather than dereferencing
            // an element handle between the outgoing and incoming composition.
            page.waitForCondition {
                assertDenied()
                list.evaluateAll("""nodes => {
                    const old = window.__tvDeniedOutgoingList;
                    if (nodes.length !== 1 || !old || old.isConnected || nodes[0] === old || !nodes[0].isConnected) return false;
                    const box = nodes[0].getBoundingClientRect();
                    return box.width > 0 && box.height > 0;
                }""") == true
            }
        }
        data class RevealBox(val x: Double, val y: Double, val width: Double, val height: Double) {
            val bottom get() = y + height
            val right get() = x + width
        }
        fun reveal(targetId: String): RevealBox {
            val target = page.locator("#$targetId")
            val nodes = page.locator("#main-scroll-list, #$targetId, #overview-band-rarity-vault, " +
                "#overview-rarity-predecessors-settled, #unvisited-airports")
            var previous: Map<String, RevealBox>? = null
            var stableSince = 0L
            var lastWheel = 0L
            var steps = 0
            var settled: RevealBox? = null
            page.waitForCondition {
                assertTrue(page.url().endsWith("#/overview"), "Reveal must stay on Overview")
                assertDenied()
                // One browser read snapshots connected rectangles, not independent
                // locator RPCs that can race a LazyColumn or accessibility root remount.
                val raw = nodes.evaluateAll("""nodes => {
                    const result = {};
                    for (const n of nodes) {
                        if (!n.isConnected || Object.hasOwn(result,n.id) || !n.getClientRects().length) return {};
                        for (let p = n; p; p = p.parentElement ?? p.getRootNode()?.host ?? null) {
                            const css = getComputedStyle(p);
                            if (p.matches('[inert],[hidden],[aria-hidden=true]') || css.display === 'none' || css.visibility !== 'visible') return {};
                        }
                        const r = n.getBoundingClientRect();
                        if (r.width > 0 && r.height > 0 && [r.x,r.y,r.width,r.height].every(Number.isFinite)) {
                            result[n.id] = [r.x,r.y,r.width,r.height];
                        }
                    }
                    return result;
                }""") as Map<*, *>
                val geometry = raw.mapNotNull { (id, value) ->
                    val box = (value as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() } ?: return@mapNotNull null
                    if (id !is String || box.size != 4) null else id to RevealBox(box[0], box[1], box[2], box[3])
                }.toMap()
                val pane = geometry["main-scroll-list"]
                if (pane == null) {
                    previous = null
                    return@waitForCondition false // Incoming list has not laid out yet; no wheel.
                }
                val now = System.nanoTime()
                val old = previous
                fun same(a: RevealBox, b: RevealBox) = listOf(a.x-b.x, a.y-b.y, a.width-b.width, a.height-b.height)
                    .all { kotlin.math.abs(it) < 1.0 }
                if (old == null || old.keys != geometry.keys || geometry.any { (id, box) -> !same(old.getValue(id), box) }) {
                    previous = geometry
                    stableSince = now
                    return@waitForCondition false
                }
                val targetBox = geometry[targetId]
                val section = geometry["overview-band-rarity-vault"]
                val nextBand = geometry["unvisited-airports"]
                val minimumHeight = if (targetId == retryId) 44.0 else 87.0
                val fullyVisible = targetBox != null && targetBox.height >= minimumHeight &&
                    targetBox.x >= pane.x && targetBox.right <= pane.right &&
                    targetBox.y >= pane.y + 8.0 && targetBox.bottom <= pane.bottom - 8.0
                val ready = "overview-rarity-predecessors-settled" in geometry
                if (fullyVisible) {
                    if (!ready || now - stableSince < 350_000_000L) return@waitForCondition false
                    settled = targetBox
                    return@waitForCondition true
                }
                // When the shelf is already physically framed, wait for its current
                // state/tag instead of scrolling past it during disclosure hydration.
                if (section != null && section.y >= pane.y && section.bottom <= pane.bottom && targetBox == null) return@waitForCondition false
                if (now - stableSince < 350_000_000L || now - lastWheel < 650_000_000L) return@waitForCondition false
                check(steps++ < 35) { "Rarest finds did not settle in the actual Overview list" }
                val middle = pane.y + pane.height / 2.0
                val delta = when {
                    targetBox != null && targetBox.height < minimumHeight && targetBox.y <= pane.y + 2.0 -> -pane.height * 0.35
                    targetBox != null -> (targetBox.y + targetBox.height / 2.0 - middle).coerceIn(-pane.height * 0.55, pane.height * 0.55)
                    section != null -> if (section.y > middle) pane.height * 0.35 else -pane.height * 0.35
                    nextBand != null && nextBand.y < pane.bottom && nextBand.bottom > pane.y -> -pane.height * 0.45
                    else -> pane.height * 0.55
                }
                page.mouse().move(pane.x + 8.0, middle)
                page.mouse().wheel(0.0, delta)
                lastWheel = now
                previous = null
                false
            }
            assertThat(target).isVisible()
            assertDenied()
            return checkNotNull(settled)
        }
        page.locator("#overview-stats").waitFor()
        reveal(retryId)
        assertTrue(reads > 0)
        assertThat(retry).hasText("Retry")
        assertThat(page.locator("#overview-band-rarity-vault")).containsText("Rarest finds are unavailable. Try again.")
        assertThat(cards).hasCount(0)
        val beforeReturn = reads
        deniedReads = beforeReturn
        rememberOutgoingList()
        page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
        awaitFreshList("#/flights", "navigation-flights")
        rememberOutgoingList()
        page.locator("#navigation-overview").clickCompose(minimumStableMillis = 350L)
        awaitFreshList("#/overview", "navigation-overview")
        reveal(retryId)
        assertEquals(beforeReturn, reads, "Ordinary Overview re-entry must not re-read denied history")
        assertThat(cards).hasCount(0)
        assertThat(page.locator("#overview-band-rarity-vault")).containsText("Rarest finds are unavailable. Try again.")
        assertThat(retry).isEnabled()
        captureEvidence("overview-rarest-denied-wide", stable = true)
        assertDenied()
        val recovered = page.waitForResponse({ response -> response.request().method() == "GET" &&
            response.url().substringBefore('?').endsWith("/api/v1/dashboard/rarest-finds") && response.ok() }) {
            // Sample the settled current frame again before arming the one retry.
            val frame = reveal(retryId)
            assertDenied()
            allow = true
            page.mouse().click(frame.x + frame.width / 2, frame.y + frame.height / 2)
        }
        assertTrue(recovered.ok())
        val actual = com.google.gson.JsonParser.parseString(recovered.text()).asJsonObject.getAsJsonArray("items")
        val airport = actual.map { it.asJsonObject }.single { it.get("airportCode")?.takeUnless { v -> v.isJsonNull }?.asString == "SAB" }
        val rowId = "overview-rarest-find-${airport.get("geoEntityId").asString}"
        val row = page.locator("#$rowId")
        reveal(rowId)
        assertThat(row).containsText("SAB")
        assertEquals(beforeReturn + 1, reads, "One physical retry issues exactly one new authorized read")
        assertThat(retry).hasCount(0)
        captureEvidence("overview-rarest-recovered-wide", stable = true)
        assertEquals(beforeReturn + 1, reads, "Evidence capture cannot make a second authorized retry")
    }

    @Test
    @Tag("smoke")
    fun `country trophy returns to its anchor even when the flight shelf is unavailable`() = withFailureArtifact {
        enableManualCountryMarking()
        val countries = httpClient.send(backendRequest("/api/v1/countries")
            .header("Accept-Language", "en").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, countries.statusCode())
        val country = com.google.gson.JsonParser.parseString(countries.body()).asJsonObject.getAsJsonArray("countries")
            .map { it.asJsonObject }.single { it.get("isoAlpha2")?.takeUnless { value -> value.isJsonNull }?.asString == "NR" }
        val id = country.get("geoEntityId").asString
        // The UN-standard short name changed on 26 June 2026; preserve the canonical identity.
        val countryName = "Naoero"
        assertEquals(countryName, country.get("name").asString)
        val visit = httpClient.send(backendRequest("/api/v1/visits").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$id","precision":"UNKNOWN"}""")).build(),
            HttpResponse.BodyHandlers.ofString())
        assertEquals(201, visit.statusCode())
        var refused = 0
        page.route("**/api/v1/flights/date-only") { route ->
            if (route.request().method() != "GET") route.resume() else {
                refused++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            }
        }
        page.navigate("$webBaseUrl/#/overview")
        val row = page.locator("#overview-rarest-find-$id")
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        page.waitForCondition { refused > 0 }
        for (step in 1..35) {
            if (rarityTargetSettled(row)) break
            val viewport = checkNotNull(list.boundingBox())
            page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
            page.mouse().wheel(0.0, viewport.height * 0.55)
            runCatching { page.waitForCondition({ row.count() == 1 && row.isVisible },
                Page.WaitForConditionOptions().setTimeout(1000.0)) }
        }
        page.locator("#overview-rarity-predecessors-settled").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        assertThat(page.locator("#personal-fleet")).hasCount(0)
        row.scrollComposeInMainList(verticalInset = 12.0, minimumStableMillis = 350L, minimumTargetHeight = 87.0)
        assertThat(row).containsText(countryName)
        // Retain a diagnostic reference to the actual browser semantics element;
        // it must not be re-used by the detail route or the returning Overview.
        list.evaluate("node => { window.__tvTestOverviewList = node; }")
        row.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
        assertThat(page.locator("#country-profile-screen")).isVisible()
        assertThat(page.locator("#cp-name")).containsText(countryName)
        assertThat(page.locator("#cp-back-button")).hasText("Overview")
        page.locator("#overview-band-rarity-vault").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        page.goBack()
        page.waitForCondition { page.url().endsWith("#/overview") }
        page.locator("#country-profile-screen").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        // A terminal unavailable predecessor is not a reason to wait for a later permission grant.
        // No post-Back scroll helper: the real saved anchor must already be restored.
        fun retainedCountry() {
            // A newly mounted native semantics tree must not retain the old
            // route's scroll origin. This reads the real DOM, never scrolls it.
            page.waitForCondition {
                list.count() == 1 && list.evaluate("node => node !== window.__tvTestOverviewList && window.__tvTestOverviewList?.isConnected === false") == true
            }
            var stableSince = 0L
            var previous: List<Double>? = null
            val nodes = page.locator("#main-scroll-list, #overview-rarest-find-$id")
            try {
            page.waitForCondition {
                val geometry = (nodes.evaluateAll("""nodes => {
                    const p = nodes.find(n => n.id === 'main-scroll-list')?.getBoundingClientRect();
                    const r = nodes.find(n => n.id.startsWith('overview-rarest-find-'))?.getBoundingClientRect();
                    // The requirement is a complete, actionable card after Back,
                    // not one exact fractional CSS height after re-layout.
                    if (nodes.length !== 2 || !p || !r || r.width < 48 || r.height < 48 ||
                        r.left < p.left - 1 || r.right > p.right + 1 ||
                        r.top < p.top - 1 || r.bottom > p.bottom + 1) return [];
                    return [p.x,p.y,p.width,p.height,r.x,r.y,r.width,r.height];
                }""") as? List<*>)?.takeIf { it.size == 8 }?.map { (it as Number).toDouble() }
                val old = previous
                previous = geometry
                if (geometry == null || old == null ||
                    geometry.indices.any { kotlin.math.abs(geometry[it] - old[it]) >= 1.0 }) {
                    stableSince = 0L
                    false
                } else {
                    if (stableSince == 0L) stableSince = System.nanoTime()
                    System.nanoTime() - stableSince >= 900_000_000L
                }
            }
            } catch (failure: com.microsoft.playwright.TimeoutError) {
                val diagnostic = page.locator("#main-scroll-list, #overview-band-rarity-vault, #overview-rarest-find-$id")
                    .evaluateAll("""nodes => nodes.map(n => {
                        const r = n.getBoundingClientRect();
                        return {id: n.id.startsWith('overview-rarest-find-') ? 'rarity-card' : n.id,
                            rect: [r.x,r.y,r.width,r.height], scrollTop: n.scrollTop,
                            scrollHeight: n.scrollHeight, clientHeight: n.clientHeight,
                            history: history.scrollRestoration};
                    })""")
                println("RARITY_MIRROR_FAILURE " + diagnostic)
                throw failure
            }
        }
        retainedCountry()
        list.evaluate("node => { window.__tvTestOverviewList = node; }")
        page.goForward()
        page.waitForCondition { page.url().endsWith("#/explore/$id?overviewRoot=$id") }
        val back = page.locator("#cp-back-button")
        assertThat(back).hasText("Overview")
        page.locator("#overview-band-rarity-vault").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        back.clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/overview") }
        back.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        retainedCountry()
        assertThat(row).containsText(countryName)
        assertThat(page.locator("#personal-fleet")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `overview shows partial air time for flights with and without times`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-02", "2020-05-02", timePrecision = "DATE_ONLY")

        page.navigate("$webBaseUrl/#/overview")
        val tile = page.locator("#overview-stats-air-time")
        tile.scrollComposeIntoView()
        assertThat(tile.getByText(Pattern.compile("^At least .+"))).isVisible()
        assertThat(tile.getByText("Flights without times: 1", Locator.GetByTextOptions().setExact(true))).isVisible()
        captureResponsiveEvidence("overview-air-time-partial-wide", "overview-air-time-partial-phone", tile)
    }

    @Test
    @Tag("smoke")
    fun `overview is the default screen and each section keeps its address after a refresh`() = withFailureArtifact {
        // Route persistence and dark canvas are not first-run onboarding. Keep
        // Visits empty, while establishing a real nonempty dashboard with one flight.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
        }) {
            page.navigate(webBaseUrl)
        }
        check(summary.ok()) { "Expected live dashboard summary" }
        assertEquals(1, com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt)
        page.locator("#overview-stats").waitFor()
        page.getByText("Your travel in numbers").waitFor()
        page.waitForCondition { page.url().endsWith("#/overview") }
        fun requireHydratedOverview() {
            // The seeded flight must reach the actual Worldmark, not just the stats
            // shell. The same receipt must settle without dismissing any banner.
            requireSeededAirportEmblem()
            assertThat(page.locator("#offline-copy-notice")).hasCount(0)
            assertThat(page.locator("#error-banner-message")).hasCount(0)
        }
        requireHydratedOverview()
        // WebE2ESupport deliberately starts with a light system preference.
        assertDarkCanvas()
        captureEvidence("dark-only-overview-wide")
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        page.setViewportSize(390, 844)
        page.getByText("Your travel in numbers").waitFor()
        assertDarkCanvas()
        page.getByText("Awards", Page.GetByTextOptions().setExact(true)).waitFor()
        requireHydratedOverview()
        captureEvidence("dark-only-overview-phone")
        page.setViewportSize(1440, 1000)
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.LIGHT))

        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.waitForCondition { page.url().endsWith("#/trips") }
        page.reload()
        page.locator("#road-trip-city-search").waitFor()

        page.navigate("$webBaseUrl/#/places/visits")
        page.getByText("Visits", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.waitForCondition { page.url().endsWith("#/explore/visits") }
        page.reload()
        page.locator("#visit-place-search").waitFor()
        page.getByText("Visits", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertTrue(page.url().endsWith("#/explore/visits"), page.url())
        if (evidenceRequested("visits-wide") || evidenceRequested("visits-phone")) {
            page.locator("#visit-empty-hero").waitFor()
        }
        captureResponsiveEvidence("visits-wide", "visits-phone", page.locator("#visit-place-search"))

        // Screenshot review temporarily changes the responsive layout and may
        // scroll the content. Reacquire the tab inside the actual main list.
        assertTrue(page.url().endsWith("#/explore/visits"), page.url())
        page.locator("#navigation-explore").clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("#explore-map-screen").waitFor()
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-counter-line").waitFor()
        page.locator("#explore-place-list").waitFor()
        page.locator("#explore-toggle-map").waitFor()
        page.locator("#explore-omni-search").waitFor()
        page.getByLabel("Search sights and UNESCO places").waitFor()
        page.locator("[id^=explore-result-]").first().waitFor()
        captureResponsiveEvidence("explore-wide", "explore-phone", page.locator("#explore-counter-line"))

        // The layout can wrap the tool bar without changing the route. The
        // main-list click helper waits for stable canvas bounds after resize.
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-counter-line"))
            .containsText("everywhere")
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-sight-map").waitFor()

        val firstRow = page.locator("[id^=explore-result-]").first()
        firstRow.clickCompose()
        page.waitForCondition { page.locator("[id^=explore-result-][aria-selected=true]").count() >= 1 }
        page.locator("[id^=explore-result-][aria-selected=true]").first().clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#entity-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("[id^=explore-result-][aria-selected=true]").waitFor()

        page.openOverviewDetails()
        page.locator("#explore-omni-search").waitFor()
        page.getByText("Filter by rarity", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#explore-world-collections-title").waitFor()
    }

    private fun assertDarkCanvas() {
        val image = javax.imageio.ImageIO.read(page.screenshot().inputStream())
        // The HTML startup background alone is insufficient: require the actual Compose card too.
        val background = 0x101522
        val card = 0x202A3C
        var matching = 0
        var cardMatching = 0
        var sampled = 0
        for (y in 0 until image.height step 4) {
            for (x in 0 until image.width step 4) {
                when (image.getRGB(x, y) and 0xFFFFFF) {
                    background -> matching++
                    card -> cardMatching++
                }
                sampled++
            }
        }
        assertTrue(matching > sampled / 100, "Expected the dark app canvas independently of system preference")
        assertTrue(cardMatching > sampled / 100, "Expected the rendered dark Overview card, not only the HTML background")
    }

    @Test
    fun `overview shows travel figures for all time and narrows them to a chosen year`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate(webBaseUrl)
        page.getByText("Your travel in numbers").waitFor()
        page.getByText("All time", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("Time in the air").waitFor()
        page.getByText("Airlines", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.locator("#overview-period-more").clickComposeInMainList()
        page.locator("#overview-period-sheet").waitFor()
        page.locator("#overview-stats-year-2020").clickCompose()
        page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
        page.getByText("Flights by month · 2020").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `departure year follows local travel dates in Warsaw`() = checkDepartureYear("Europe/Warsaw")

    @Test
    @Tag("smoke")
    @Tag("honolulu")
    fun `departure year follows local travel dates in Honolulu`() = checkDepartureYear("Pacific/Honolulu")

    private fun checkDepartureYear(zone: String) = withFailureArtifact {
        assertEquals(zone, page.evaluate("Intl.DateTimeFormat().resolvedOptions().timeZone"))
        // Midnight in Kraków is still the previous calendar year in Honolulu.
        seedManualFlight("LH1363", "KRK", "FRA", "2024-01-01T00:15", "2024-01-01T01:55")
        seedManualFlight("LO331", "KRK", "CDG", "2023-07-01T08:00", "2023-07-01T10:30")
        page.navigate(webBaseUrl)
        val flights = page.locator("#overview-stats-flights")
        assertThat(flights).hasAttribute("aria-label", "Flights flown, All time: 2")
        val more = page.locator("#overview-period-more")
        assertThat(more).containsText("More")
        // A late layout shift can leave the semantic mirror below the real period chip.
        // At the top of the list an upward rebind cannot move any painted pixels;
        // scroll down into the list first, then let the existing shelf gate reframe
        // the exact More chip. Never click the stale rectangle or retry the selection.
        val box = more.requirePaintedShelfAction(labelColor = 0xC2C9DA, outlined = true,
            fillColor = 0x202A3C, scrollTowardShelf = 1.0)
        page.mouse().click(box.x + box.width / 2.0, box.y + box.height / 2.0)
        page.locator("#overview-period-sheet").waitFor()
        val selected = page.waitForResponse({ response ->
            val uri = java.net.URI(response.url())
            response.request().method() == "GET" && uri.path == "/api/v1/dashboard/overview-stats" &&
                uri.query.orEmpty().split('&').contains("year=2024")
        }) { page.locator("#overview-stats-year-2024").clickCompose() }
        assertTrue(selected.ok(), "The selected year must load from the real backend")
        // Wait for the authoritative response to reach the painted period tile,
        // not an arbitrary five seconds from the tap while it still says Unknown.
        page.waitForCondition { flights.getAttribute("aria-label") == "Flights flown, 2024: 1" }
        assertThat(flights).hasAttribute("aria-label", "Flights flown, 2024: 1")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `period sheet, a past year and a month each update the whole travel card`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2023-05-01T08:00", "2023-05-01T09:40")
        seedManualFlight("LO331", "KRK", "CDG", "2024-07-01T08:00", "2024-07-01T10:30")
        page.setViewportSize(390, 844)
        page.navigate(webBaseUrl)
        val flights = page.locator("#overview-stats-flights")
        assertThat(flights).hasAttribute("aria-label", "Flights flown, All time: 2")

        fun openPeriodSheet(chipLabel: String, tileDescription: String, clearVisible: Boolean) {
            // Period selection changes both the card height and the chip layout. The
            // semantic More rectangle can still belong to the previous canvas frame.
            // Verify the exact selected period, then settle the real painted control
            // including any non-overlapping offline-copy banner. Never retry a toggle.
            assertThat(flights).hasAttribute("aria-label", tileDescription)
            val clear = page.locator("#overview-period-clear")
            if (clearVisible) clear.waitFor()
            else clear.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            val more = page.locator("#overview-period-more")
            more.scrollComposeInMainList(minimumStableMillis = 350L)
            assertThat(more).containsText(chipLabel)
            check(more.isEnabled()) { "Overview period chip is disabled" }
            val navTop = checkNotNull(page.locator("#main-bottom-navigation").boundingBox()).y
            val box = more.requireStablePaintedBounds(
                browserBottomInset = checkNotNull(page.viewportSize()).height.toDouble() - navTop,
                verticalInset = 0.0, minimumTargetHeight = 47.5, allowStableNotice = true,
            )
            page.mouse().click(box.x + box.width / 2.0, box.y + box.height / 2.0)
            page.locator("#overview-period-sheet").waitFor()
        }

        val headline = page.locator("#overview-headline")
        assertThat(headline).containsText("Countries: 2")
        assertThat(headline).not().containsText("·")
        openPeriodSheet("More", "Flights flown, All time: 2", clearVisible = false)
        page.locator("#overview-stats-year-2024").waitFor()
        captureEvidence("overview-period-sheet-phone")
        page.locator("#overview-stats-year-2024").clickCompose()
        page.locator("#overview-period-sheet").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#overview-period-comparison").waitFor()
        assertThat(flights).hasAttribute("aria-label", "Flights flown, 2024: 1")
        flights.scrollComposeInMainList(verticalInset = 24.0)
        val comparison = page.locator("#overview-period-comparison")
        assertThat(comparison).containsText("2024 · Compared with 2023")
        assertThat(comparison).containsText("Flights 0")
        assertThat(comparison).containsText("New airports -1")
        val bottom = checkNotNull(page.locator("#main-bottom-navigation").boundingBox()).y
        val summary = page.locator("#overview-period-summary")
        summary.scrollComposeInMainList(verticalInset = 12.0, browserBottomInset = 844.0 - bottom + 12.0,
            minimumStableMillis = 350L, minimumTargetHeight = 320.0)
        val box = checkNotNull(summary.boundingBox())
        check(box.y >= 0 && box.y + box.height <= bottom)
        captureEvidence("overview-year-phone", stable = true)

        // A month takes the place of More, names itself on every tile and can be cleared.
        page.locator("#overview-period-clear").clickComposeInMainList(minimumStableMillis = 350L)
        openPeriodSheet("More", "Flights flown, All time: 2", clearVisible = false)
        page.locator("#overview-period-month").clickCompose()
        page.locator("#overview-period-month-year-2024").clickCompose()
        page.locator("#overview-period-month-month-7").clickCompose()
        page.locator("#overview-period-sheet").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(flights).hasAttribute("aria-label", "Flights flown, July 2024: 1")

        openPeriodSheet("July 2024", "Flights flown, July 2024: 1", clearVisible = true)
        page.locator("#overview-period-range").clickCompose()
        page.locator("#overview-period-range-year-2024").clickCompose()
        page.locator("#overview-period-range-month-7").clickCompose()
        page.locator("#overview-period-range-day-1").clickCompose()
        // One day is a complete range; the apply button sits under the open picker.
        val apply = page.locator("#overview-period-range-apply")
        apply.waitFor()
        apply.scrollComposeIntoView()
        apply.clickCompose()
        page.locator("#overview-period-sheet").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(flights).hasAttribute("aria-label", "Flights flown, July 1, 2024: 1")
        flights.scrollComposeInMainList(verticalInset = 24.0)
        openPeriodSheet("July 1, 2024", "Flights flown, July 1, 2024: 1", clearVisible = true)
        page.locator("#overview-period-range").clickCompose()
        page.locator("#overview-period-range-step-end").clickCompose()
        page.locator("#overview-period-range-end-2024-07-07").clickCompose()
        apply.scrollComposeIntoView()
        apply.clickCompose()
        page.locator("#overview-period-sheet").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(flights).hasAttribute("aria-label", "Flights flown, July 1, 2024 – July 7, 2024: 1")
        page.locator("#overview-period-more").scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("overview-range-phone", stable = true)
    }

    @Test
    fun `overview figures follow completed flights and chart them by month`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-overview").clickCompose()
        page.getByText("Your travel in numbers").waitFor()

        page.locator("#navigation-flights").clickCompose()
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()
        page.getByText("Flight TV1001 added to your travel log").waitFor()

        // Complete the flight and verify flown distance updates in Overview
        page.locator("#navigation-overview").clickCompose()
        page.locator("#navigation-flights").clickCompose()
        page.locator("#flight-actual-toggle").clickCompose()
        for ((end, steps) in listOf(
            "departure" to listOf("local", "hour-6", "tens-30", "minute-35"),
            "arrival" to listOf("local", "hour-8", "tens-10", "minute-10"),
        )) {
            for (step in steps) page.locator("#flight-actual-$end-$step").clickCompose()
        }
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save as completed")).clickCompose()
        page.getByText("Flight correction saved").waitFor()
        // The flight detail summary labels the corrected values with their source.
        page.getByText("Source: Your correction").first().waitFor()

        page.locator("#navigation-overview").clickCompose()
        assertThat(page.locator("#overview-stats-flights")).hasAttribute("aria-label", Pattern.compile("^Flights flown, All time: 1(\\.|$)"))


        // The figures, the all-years month chart and the extra tiles live in the one travel card; the old recap is gone.
        page.getByText("Flights by month · all years").waitFor()
        page.getByText("Longest flight", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertEquals(0, page.getByText("Yearly travel recap", Page.GetByTextOptions().setExact(false)).count())
        assertEquals(0, page.getByText("Optional · Separate from air distance").count())
    }

    @Test
    @Tag("smoke")
    @Tag("cross-browser")
    fun `overview dashboard loads live summary without errors`() = withFailureArtifact {
        // This verifies the live Overview, not empty-account onboarding.
        // Seed an actual flight so the normal dashboard is selected directly.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        installRankingFixture() // Only airport directory figures; history and visit reads remain real.
        // Deliberately hold the real cold flight-list request until the independent catalogue responds.
        val timedHistoryRoute = "**/api/v1/flights"
        var heldTimedHistory: Route? = null
        page.route(timedHistoryRoute) { route ->
            if (route.request().method() == "GET" && heldTimedHistory == null) heldTimedHistory = route
            else route.resume()
        }
        var catalogueRequests = 0
        var catalogueResponses = 0
        var summaryResponses = 0
        page.onRequest { request ->
            if (request.method() == "GET" && request.url().endsWith("/api/v1/sights/top-1000")) catalogueRequests++
        }
        page.onResponse { response ->
            if (response.ok() && response.request().method() == "GET" && response.url().endsWith("/api/v1/sights/top-1000")) {
                catalogueResponses++
            }
            if (response.ok() && response.request().method() == "GET" &&
                java.net.URI.create(response.url()).path == "/api/v1/dashboard/summary") {
                summaryResponses++
            }
        }
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
        }) {
            page.navigate(webBaseUrl)
        }
        check(summary.ok()) { "Expected live dashboard summary" }
        assertEquals(1, com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt)
        page.locator("#overview-stats").waitFor()
        page.getByText("Your travel in numbers").waitFor()
        // The flight tile is inside the mounted, non-lazy Overview stats card.
        // Confirm live responses before framing it with real list scrolling.
        page.locator("#overview-stats").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        page.waitForCondition { catalogueResponses > 0 && summaryResponses > 0 && heldTimedHistory != null }
        assertEquals(1, catalogueRequests, "The catalogue does not wait for or duplicate the cold flight read")
        val held = checkNotNull(heldTimedHistory)
        val heldRequest = held.request()
        val timed = page.waitForResponse({ response -> response.request() === heldRequest }) { held.resume() }
        assertTrue(timed.ok(), "The real seeded flight history must complete after the catalogue")
        page.unroute(timedHistoryRoute)
        val tile = page.locator("#overview-stats-flights")
        tile.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        val browser = checkNotNull(page.viewportSize())
        val bottomInset = if (browser.width < 600) 88.0 else 0.0
        tile.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        // The slow hosted browser resolved this visible tile but timed out in
        // a second independent one-second boundingBox RPC. Recheck the complete
        // real target and clipping pane in one layout read, not stale coordinates.
        page.waitForCondition {
            try {
                tile.evaluate(
                    """
                    (element, bottomInset) => {
                        if (!element.isConnected || element.ownerDocument.defaultView !== window.top) return false;
                        const panes = element.getRootNode().querySelectorAll('#main-scroll-list');
                        if (panes.length !== 1) return false;
                        const visible = n => n.isConnected && n.getClientRects().length > 0 &&
                            getComputedStyle(n).visibility === 'visible' &&
                            !n.closest('[inert], [aria-hidden=true]');
                        if (!visible(element) || !visible(panes[0])) return false;
                        const a = element.getBoundingClientRect(), b = panes[0].getBoundingClientRect();
                        return [a.x,a.y,a.width,a.height,b.x,b.y,b.width,b.height,innerWidth,innerHeight].every(Number.isFinite) &&
                            a.width > 0 && a.height > 0 && b.width > 0 && b.height > 0 &&
                            a.x >= Math.max(0,b.x) && a.y >= Math.max(0,b.y) &&
                            a.right <= Math.min(innerWidth,b.right) && a.bottom <= Math.min(innerHeight-bottomInset,b.bottom);
                    }
                    """.trimIndent(),
                    bottomInset, Locator.EvaluateOptions().setTimeout(3000.0),
                ) == true
            } catch (_: com.microsoft.playwright.TimeoutError) { false }
        }
        assertThat(tile).isVisible()
        assertThat(tile).hasAttribute("aria-label", "Flights flown, All time: 1")
        assertThat(page.locator("#first-atlas-import, #first-atlas-skip")).hasCount(0)
        page.locator("#home-sights-browse-all").waitFor()
        // The ranked shelf is gated on the controller's published current history (READY),
        // not merely HTTP completion. Its three remaining rows prove KRK and FRA were
        // consumed from the real seeded flight, after the date-only lane has settled.
        val listViewport = page.locator("#main-scroll-list")
        val ranking = page.locator("#unvisited-airports")
        page.waitForCondition {
            if (ranking.count() > 0) return@waitForCondition true
            val bounds = listViewport.boundingBox() ?: return@waitForCondition false
            page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
            page.mouse().wheel(0.0, bounds.height * 0.65)
            false
        }
        ranking.locator("#unvisited-rank-3").waitFor()
        ranking.locator("#unvisited-rank-3").scrollComposeInMainList(
            browserBottomInset = bottomInset, minimumStableMillis = 350L)
        assertRankedPreview(ranking, listOf("CDG", "SIN", "QZZ"))
        assertTrue(page.url().endsWith("#/overview"), "History witness must remain on Overview")
        assertEquals(1, catalogueRequests, "Overview should fetch the catalogue once, not once per consumer")
    }

    @Test
    @Tag("smoke")
    fun `full browser storage shows a dismissible warning that clears when the copy saves`() = withFailureArtifact {
        // Start from a real populated, healthy account. First-run route changes
        // can legitimately publish another generation while a warning is open.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.addInitScript(
            """
            window.rejectOfflineOverviewSave = false;
            window.overviewQuotaAudit = { rejected: 0, committedManifests: 0,
                indexPuts: 0, indexCommits: 0, manifestPuts: 0,
                rejectedGenerations: new Set(), committedGenerations: new Set(), recoveryBaseline: new Set() };
            // Refuse the final all-time manifest put once for each armed phase.
            // A generation's chunks may have been queued much earlier; failing
            // the manifest tests one complete publication attempt, not a guessed
            // quiet period between unrelated per-chunk storage errors.
            const originalPut = IDBObjectStore.prototype.put;
            const manifestKey = "tripventory.store.cache.local.overview_stats_v3_all.manifest";
            const indexKey = "tripventory.store.cache.local.overview_period_keys.manifest";
            IDBObjectStore.prototype.put = function (value, key) {
                const targeted = String(key) === manifestKey;
                const index = String(key) === indexKey;
                if (targeted) window.overviewQuotaAudit.manifestPuts++;
                if (index) window.overviewQuotaAudit.indexPuts++;
                const generation = targeted && typeof value === "string" ?
                    value.match(/"generation"\s*:\s*([1-9]\d*)/)?.[1] : null;
                if (targeted && window.rejectOfflineOverviewSave && generation) {
                    window.rejectOfflineOverviewSave = false;
                    window.overviewQuotaAudit.rejected++;
                    window.overviewQuotaAudit.rejectedGenerations.add(generation);
                    // Do not touch the previous manifest or any other stored key.
                    throw new DOMException("Test storage quota exceeded", "QuotaExceededError");
                }
                const request = originalPut.apply(this, arguments);
                if (index) this.transaction.addEventListener("complete", () => {
                    window.overviewQuotaAudit.indexCommits++;
                }, { once: true });
                if (targeted && generation) {
                    this.transaction.addEventListener("complete", () => {
                        window.overviewQuotaAudit.committedManifests++;
                        window.overviewQuotaAudit.committedGenerations.add(generation);
                    }, { once: true });
                }
                return request;
            };
            """.trimIndent()
        )
        val summary = page.waitForResponse({ response -> response.request().method() == "GET" &&
            java.net.URI(response.url()).path == "/api/v1/dashboard/summary" }) {
            page.navigate(webBaseUrl)
        }
        assertTrue(summary.ok(), "Overview must load the real populated account")
        assertEquals(1, com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt)
        page.locator("#overview-stats").waitFor()
        assertThat(page.locator("#first-atlas-skip")).hasCount(0)
        val warning = page.locator("#error-banner-message").filter(Locator.FilterOptions().setHasText(
            "Offline copy not updated: device storage is full. Free up space and retry."
        ))
        val hidden = Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        val exact = Page.GetByTextOptions().setExact(true)

        fun rejectedWrites(): Int =
            (page.evaluate("() => window.overviewQuotaAudit.rejected") as Number).toInt()
        fun committedManifests(): Int =
            (page.evaluate("() => window.overviewQuotaAudit.committedManifests") as Number).toInt()
        fun awaitRejectedCopy(after: Int, priorGeneration: String) {
            // A real rejected final manifest is the batch boundary. No delay
            // guesses how long its preceding chunks take to flush.
            page.waitForCondition { rejectedWrites() == after + 1 }
            assertTrue(page.evaluate(
                """
                () => !window.rejectOfflineOverviewSave &&
                    [...window.overviewQuotaAudit.rejectedGenerations].every(
                        generation => !window.overviewQuotaAudit.committedGenerations.has(generation))
                """.trimIndent(),
            ) == true, "A rejected publication must not count as a committed generation")
            page.waitForCondition {
                page.evaluate(
                    """
                    prior => new Promise(resolve => {
                        const db = globalThis.__tvIdb?.['tripventory-offline'];
                        if (!db) { resolve(false); return; }
                        try {
                            const tx = db.transaction('kv', 'readonly');
                            let valid = false;
                            tx.oncomplete = () => resolve(valid);
                            tx.onerror = tx.onabort = () => resolve(false);
                            const request = tx.objectStore('kv').get('tripventory.store.cache.local.overview_stats_v3_all.manifest');
                            request.onsuccess = () => {
                                // A refused replacement must not commit over the previously
                                // witnessed manifest. This is not a claim that its old chunks
                                // survived the storage failure.
                                const generation = typeof request.result === 'string' &&
                                    request.result.match(/"generation"\s*:\s*([1-9]\d*)/)?.[1];
                                valid = generation === prior && !window.overviewQuotaAudit.rejectedGenerations.has(generation);
                            };
                        } catch (_) { resolve(false); }
                    })
                    """.trimIndent(),
                    priorGeneration,
                ) == true
            }
            warning.waitFor()
        }

        fun awaitCommittedCopy(after: Int, expectedFlights: Int): String {
            try {
                page.waitForFunction("after => window.overviewQuotaAudit.committedManifests > after", after,
                    Page.WaitForFunctionOptions().setTimeout(30000.0)).dispose()
            } catch (failure: com.microsoft.playwright.TimeoutError) {
                // Diagnose which real publication boundary was reached, without
                // logging any payload, generation identifiers, or account data.
                val audit = page.evaluate("""
                    () => {
                        const a = window.overviewQuotaAudit;
                        return {platformOpened: !!globalThis.__tvIdb?.['tripventory-offline'],
                            indexPuts: a.indexPuts, indexCommits: a.indexCommits,
                            manifestPuts: a.manifestPuts, committedManifests: a.committedManifests,
                            rejected: a.rejected, armed: window.rejectOfflineOverviewSave};
                    }
                    """.trimIndent())
                throw AssertionError("Overview durable publication did not commit: $audit", failure)
            }
            // Read the exact current generation's chunks in one read-only transaction.
            // A committed tombstone, rejected/missing chunk, wrong checksum or wrong
            // period/value is not durable evidence of the seeded all-time Overview.
            var confirmed: String? = null
            page.waitForCondition {
                confirmed = page.evaluate(
                    """
                    expectedFlights => new Promise(resolve => {
                        const db = globalThis.__tvIdb?.['tripventory-offline'];
                        if (!db) { resolve(null); return; }
                        const prefix = 'tripventory.store.cache.local.overview_stats_v3_all';
                        try {
                            const tx = db.transaction('kv', 'readonly');
                            const store = tx.objectStore('kv');
                            let valid = false;
                            let confirmedGeneration = null;
                            let parts = [];
                            let received = 0;
                            let size = 0;
                            let expectedChecksum = null;
                            tx.oncomplete = () => {
                                if (!valid || received !== parts.length) { resolve(null); return; }
                                try {
                                    const text = parts.join('');
                                    // Match ChunkedLocalStore FNV-1a over Kotlin/JS UTF-16 Char units.
                                    let checksum = 0xcbf29ce484222325n;
                                    for (let i = 0; i < text.length; i++) {
                                        checksum = BigInt.asUintN(64, (checksum ^ BigInt(text.charCodeAt(i))) * 1099511628211n);
                                    }
                                    const dto = JSON.parse(text);
                                    // A durable retirement tombstone or a wrong period is not
                                    // a saved copy of this real, populated all-time Overview.
                                    resolve(checksum.toString(16) === expectedChecksum && dto &&
                                        typeof dto === 'object' && !Array.isArray(dto) && dto.flights === expectedFlights &&
                                        dto.year == null && dto.through == null && dto.from == null && dto.to == null ? confirmedGeneration : null);
                                } catch (_) { resolve(null); }
                            };
                            tx.onerror = tx.onabort = () => resolve(null);
                            const request = store.get(prefix + '.manifest');
                            request.onsuccess = () => {
                                const raw = request.result;
                                if (typeof raw !== 'string') return;
                                const generation = raw.match(/"generation"\s*:\s*([1-9]\d*)/);
                                let manifest;
                                try { manifest = JSON.parse(raw); } catch (_) { return; }
                                if (!generation || !Number.isInteger(manifest.chunks) || manifest.chunks < 1 ||
                                    manifest.chunks > 10000 || typeof manifest.checksum !== 'string' || !manifest.checksum ||
                                    window.overviewQuotaAudit.rejectedGenerations.has(generation[1]) ||
                                    !window.overviewQuotaAudit.committedGenerations.has(generation[1]) ||
                                    window.overviewQuotaAudit.recoveryBaseline.has(generation[1])) return;
                                confirmedGeneration = generation[1];
                                expectedChecksum = manifest.checksum;
                                parts = new Array(manifest.chunks);
                                valid = true;
                                for (let i = 0; i < manifest.chunks; i++) {
                                    const chunk = store.get(prefix + '.g' + generation[1] + '.c' + i);
                                    chunk.onsuccess = () => {
                                        if (typeof chunk.result !== 'string') { valid = false; return; }
                                        size += chunk.result.length;
                                        if (size > 2000000) { valid = false; return; }
                                        parts[i] = chunk.result;
                                        received++;
                                    };
                                }
                            };
                        } catch (_) { resolve(null); }
                    })
                    """.trimIndent(),
                    expectedFlights,
                ) as? String
                confirmed != null
            }
            return checkNotNull(confirmed)
        }

        fun reopenOverview(rejectNextManifest: Boolean, expectedFlights: Int, beforeOpen: () -> Unit = {}) {
            page.locator("#navigation-road_trips").clickCompose()
            page.locator("#road-trip-city-search").waitFor()
            beforeOpen()
            // Arm only the next deliberate Overview reload, after leaving the
            // original route. Independent later failures are not suppressed.
            page.evaluate("armed => { window.rejectOfflineOverviewSave = armed; }", rejectNextManifest)
            val response = page.waitForResponse({ response ->
                response.request().method() == "GET" &&
                    java.net.URI(response.url()).path == "/api/v1/dashboard/overview-stats"
            }) {
                page.locator("#navigation-overview").clickCompose()
            }
            assertTrue(response.ok(), "Overview must reload from the real backend")
            val body = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
            assertEquals(expectedFlights, body.get("flights").asInt, "The reopened Overview contains the real seeded flights")
            assertTrue(body.get("year")?.isJsonNull != false && body.get("through")?.isJsonNull != false &&
                body.get("from")?.isJsonNull != false && body.get("to")?.isJsonNull != false,
                "The cache key is the real all-time Overview, not a bounded period")
        }

        // Observe an actual complete healthy generation before arming any failure.
        var priorGeneration = awaitCommittedCopy(after = 0, expectedFlights = 1)
        warning.waitFor(hidden)
        reopenOverview(rejectNextManifest = true, expectedFlights = 2) {
            // Recheck the real current healthy manifest after leaving startup.
            priorGeneration = awaitCommittedCopy(after = 0, expectedFlights = 1)
            // An unchanged response intentionally reuses its durable generation. Add a
            // real flight while the Overview is unmounted so the next response must
            // publish changed bytes instead of deduplicating the healthy copy.
            seedManualFlight("LH1364", "FRA", "KRK", "2020-05-02T08:00", "2020-05-02T09:40")
        }
        awaitRejectedCopy(after = 0, priorGeneration = priorGeneration)
        val beforeDismiss = rejectedWrites()
        val commitsBeforeDismiss = committedManifests()
        val dismissRoute = page.url()
        page.getByText("Dismiss", exact).clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        try {
            warning.waitFor(hidden)
            val hiddenSince = System.nanoTime()
            page.waitForCondition {
                assertEquals(dismissRoute, page.url(), "Dismiss must not navigate away from Overview")
                assertTrue(!warning.isVisible, "Dismissed warning must stay hidden on the current Overview")
                assertEquals(beforeDismiss, rejectedWrites(), "The armed manifest refusal must happen exactly once")
                assertEquals(commitsBeforeDismiss, committedManifests(), "Dismiss must hide the warning, not an intervening successful copy")
                System.nanoTime() - hiddenSince >= 700_000_000L
            }
        } catch (failure: Throwable) {
            val afterDismiss = runCatching { rejectedWrites() }.getOrNull()
            println("OVERVIEW-QUOTA dismiss did not stay hidden: rejectedBefore=$beforeDismiss rejectedAfter=$afterDismiss")
            throw failure
        }

        val beforeSecondFailure = rejectedWrites()
        reopenOverview(rejectNextManifest = true, expectedFlights = 3) {
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-03T08:00", "2020-05-03T09:40")
        }
        awaitRejectedCopy(after = beforeSecondFailure, priorGeneration = priorGeneration)
        var beforeRecovery = 0
        reopenOverview(rejectNextManifest = false, expectedFlights = 3) {
            beforeRecovery = committedManifests()
            page.evaluate("window.overviewQuotaAudit.recoveryBaseline = new Set(window.overviewQuotaAudit.committedGenerations)")
        }
        awaitCommittedCopy(beforeRecovery, expectedFlights = 3)
        warning.waitFor(hidden)
    }

    @Test
    @Tag("smoke")
    fun `real dark Atlas cluster displays a partial progress ring after one visit`() = withFailureArtifact {
        resetDemoTravelData()
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore/map")
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        assertThat(page.locator("#explore-place-list $CURATED_COLOSSEUM_RESULT")).isVisible()
        // The precise Amphitheatre point and UNESCO result are distinct; this scenario
        // needs the visit-capable catalogue result and its real detail navigation ID.
        val catalogueRow = page.locator("#explore-place-list [id^='explore-result-']:not($CURATED_COLOSSEUM_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(catalogueRow).hasCount(1)
        assertThat(catalogueRow).containsText("UNESCO")
        // The map and counter had already updated in the regression, while stale
        // unfiltered rows remained on screen. Require exactly the two matching rows.
        assertThat(page.locator("#explore-place-list [id^='explore-result-']")).hasCount(2)
        captureEvidence("explore-colosseum-search-wide")
        val open = catalogueRow.locator("[id^='explore-place-open-']")
        val id = java.util.UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-"))
        open.clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val visit = page.locator("#entity-mark-visited")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(visit).isEnabled()
        // Late content in the centered place header can move Log visit after it becomes enabled.
        visit.clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#checkin-sheet").waitFor()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()

        page.navigate("$webBaseUrl/#/explore/map")
        val results = page.locator("#explore-place-list [id^='explore-result-']")
        results.first().waitFor()
        // The Atlas intentionally preserves the Colosseum query on return from its detail.
        // Reset view only re-frames current filters; clear search explicitly to let places cluster.
        val clearSearch = page.locator("#explore-search-clear")
        if (clearSearch.isVisible) {
            clearSearch.clickComposeInMainList()
            clearSearch.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        }
        page.waitForCondition { results.count() > 1 }
        val filters = page.locator("#explore-filter-toggle")
        filters.clickComposeInMainList()
        page.locator("#explore-facet-country").clickComposeInMainList()
        page.fillCompose("Find an option", "Italy", testTagOverride = "explore-facet-search")
        page.locator("#explore-filter-country-ITA").clickComposeInMainList()
        page.locator("#explore-facet-done").clickComposeInMainList()
        filters.clickComposeInMainList()
        page.locator("#explore-map-reset").clickComposeInMainList()
        // The same cluster receives an artwork tag when its representative drawing loads.
        val partial = page.locator(
            "[id^='explore-map-node-c:'], [id^='explore-map-cluster-art-'], [id^='explore-map-overlap-art-']"
        ).and(
            // Returning from detail can keep the Colosseum cluster selected.
            page.getByLabel(Pattern.compile("^Cluster of (?:[2-9]|[1-9][0-9]+) places(?: including .+)?, 1 visited, [0-9]+ wanted(?:, selected)?$")),
        ).first()
        partial.waitFor()
        page.locator("#explore-sight-map").scrollComposeIntoView()
        val pin = checkNotNull(partial.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        assertTrue(pin.x >= 0 && pin.y >= 0 && pin.x + pin.width <= viewport.width &&
            pin.y + pin.height <= viewport.height, "The partial cluster must be inside the actual captured viewport")
        captureEvidence("atlas-partial-cluster-wide-dark")
    }

    @Test
    @Tag("smoke")
    fun `collected world map category emblem responds outside the old nine dp hit area`() = withFailureArtifact {
        resetDemoTravelData()
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Stonehenge")
        // The curated sight and the catalogue entity share a name and can arrive in either order.
        val id = "feb9e266-fcc5-88e6-e0a6-0403282e5f6e"
        val row = page.locator(
            "#explore-place-list :is([id='explore-result-$id'],[id^='explore-result-$id-art-ready-'])"
        )
        assertThat(row).containsText("Stonehenge")
        row.locator("#explore-place-open-$id").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val visit = page.locator("#entity-mark-visited")
        assertThat(visit).isEnabled()
        // Late content in the centered place header can move Log visit after it becomes enabled.
        visit.clickComposeInMainList(minimumStableMillis = 350L)
        val sheet = page.locator("#checkin-sheet")
        assertThat(sheet).containsText("Stonehenge")
        val response = page.waitForResponse({ it.url().substringBefore('?').endsWith("/api/v1/visits") && it.request().method() == "POST" }) {
            sheet.locator("#checkin-confirm").clickComposeInMainList(minimumStableMillis = 350L)
        }
        assertEquals(201, response.status(), response.text())
        page.getByText("Marked as visited").waitFor()
        page.locator("#navigation-overview").clickCompose()
        page.waitForCondition { page.url().endsWith("#/overview") }
        dismissFirstAtlasIfShown()

        // Await the saved sight before measuring controls that move during hydration.
        assertThat(page.locator("#home-sights-browse-all")).hasAccessibleName(
            Pattern.compile("^Top Sights Collection\\s+1 / [0-9,]+ visited$")
        )
        page.locator("#atlas-layers").clickPaintedAtlasLayers()
        val landmarks = page.locator("#atlas-layer-SIGHTS")
        assertThat(landmarks).containsText("Collected landmarks")
        assertThat(landmarks).hasAttribute("aria-selected", "true")
        val routes = page.locator("#atlas-layer-ROUTES")
        routes.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(routes).hasAttribute("aria-selected", "false")
        routes.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(routes).hasAttribute("aria-selected", "true")
        page.locator("#atlas-layers").clickPaintedAtlasLayers()
        landmarks.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val canvas = page.locator("#country-map-canvas")
        val popup = page.locator("#collected-landmark-popup")
        canvas.scrollComposeInMainList()
        val map = checkNotNull(canvas.boundingBox())
        val viewport = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        // Stonehenge has a bundled drawing. Its built-in catalogue anchor
        // (51.1789, -1.8262) projects to (0.49577, 0.20000) on the Robinson world view.
        // The small world-scale ring opens the landmark popup on selection.
        val x = map.x + map.width * 0.49577
        val y = map.y + map.height * 0.20000
        assertTrue(x in viewport.x..(viewport.x + viewport.width) && y in viewport.y..(viewport.y + viewport.height),
            "Stonehenge must be inside the actual map scroll viewport")
        val overviewUrl = page.url()
        page.mouse().click(x, y)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(popup).containsText("Stonehenge")
        assertEquals(overviewUrl, page.url(), "Collected landmarks name the place without leaving Overview")
        captureEvidence("overview-collected-emblem-wide-dark")
    }
}
