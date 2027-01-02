package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** TV-385: notes beside the records, from the real private projection, with a redacted share card. */
class MarginaliaWebE2ETest : WebE2ESupport() {
    private fun openNotes() {
        seedManualFlight("SQ325", "FRA", "SIN", "2023-05-01T22:00", "2023-05-02T16:30")
        seedManualFlight("SQ326", "SIN", "FRA", "2023-05-08T23:30", "2023-05-09T06:15")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("[id^='flight-item-']").first().waitFor()
        page.openAirportTools()
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
    }

    /** Lazy Compose rows have no DOM node until they are composed near the viewport. */
    private fun revealBelow(locator: Locator) {
        val viewport = requireNotNull(page.viewportSize())
        page.mouse().move(viewport.width / 2.0, viewport.height / 2.0)
        repeat(30) {
            if (locator.isVisible) return locator.scrollComposeIntoView(bottomInset = 88.0)
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                locator.waitFor(Locator.WaitForOptions().setTimeout(750.0))
            } catch (_: TimeoutError) {
                // The next wheel step composes more of the list.
            }
        }
        locator.waitFor()
        locator.scrollComposeIntoView(bottomInset = 88.0)
    }

    private fun awaitBalancedPair(
        left: Locator,
        right: Locator,
        leftId: String,
        rightId: String,
        requireEqualTouchHeight: Boolean = false,
    ) {
        var last: List<Double> = emptyList()
        page.waitForCondition {
            val raw = left.or(right).evaluateAll(
                """(nodes, ids) => {
                    const pair = ids.map(id => nodes.filter(n => n.id === id));
                    if (pair.some(group => group.length !== 1)) return [];
                    const elements = pair.map(group => group[0]);
                    if (elements.some(n => !n.isConnected || !n.getClientRects().length ||
                        getComputedStyle(n).visibility !== 'visible')) return [];
                    return elements.flatMap(n => {
                        const r = n.getBoundingClientRect();
                        return [r.x, r.y, r.width, r.height];
                    });
                }""", listOf(leftId, rightId),
            ) as? List<*> ?: return@waitForCondition false
            if (raw.size != 8) return@waitForCondition false
            last = raw.map { (it as? Number)?.toDouble() ?: return@waitForCondition false }
            val (lx, ly, lw, lh) = last
            val (rx, ry, rw, rh) = last.drop(4)
            last.all { it.isFinite() } && lw > 0 && lh > 0 && rw > 0 && rh > 0 &&
                kotlin.math.abs(ly - ry) <= 2 && lx + lw <= rx &&
                kotlin.math.abs(lw - rw) <= 2 &&
                (!requireEqualTouchHeight || (kotlin.math.abs(lh - rh) <= 2 && lh >= 48 && rh >= 48))
        }
        assertTrue(last.size == 8, "Balanced row must contain both actual painted controls: $last")
    }

    @Test
    @Tag("smoke")
    fun `a margin note leads with its value and shares a redacted card`() = withFailureArtifact {
        openNotes()
        assertThat(page.locator("#marginalia-note-EARTH_LAPS")).containsText("times around the Earth")
        val clocks = page.locator("#marginalia-note-CLOCK_SHIFT")
        val distance = page.locator("#marginalia-note-EARTH_LAPS")
        assertThat(clocks).isVisible()
        awaitBalancedPair(clocks, distance, "marginalia-note-CLOCK_SHIFT", "marginalia-note-EARTH_LAPS")
        captureEvidence("marginalia-shelf-wide")
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        awaitBalancedPair(page.locator("#marginalia-export-share"), page.locator("#marginalia-export-save"),
            "marginalia-export-share", "marginalia-export-save", requireEqualTouchHeight = true)
        assertTrue(requireNotNull(page.locator("#marginalia-preview").boundingBox()).width >= 320)
        captureEvidence("marginalia-share-wide")
        page.locator("#marginalia-export-save").clickCompose()
        assertThat(page.locator("#marginalia-export-message")).containsText("tripventory-marginalia-1080x1350.png")
        page.locator("#marginalia-close").clickCompose()
        assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `the phone shelf and story card stay readable`() = withFailureArtifact {
        openNotes()
        captureEvidence("marginalia-shelf-phone")
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        page.locator("#marginalia-format-1080x1920").clickCompose()
        page.locator("#marginalia-preview").waitFor()
        captureEvidence("marginalia-share-story-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `route exit and denied read retire the old preview until explicit fresh retry`() = withFailureArtifact {
        val endpoint = "**/api/v1/achievements/marginalia"
        var requests = 0
        var denied = 0
        page.onRequest { if (it.url().endsWith("/api/v1/achievements/marginalia")) requests++ }
        openNotes()
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        val beforeOffline = requests
        // The delayed home FX refresh first reads traveller settings and then
        // the complete home-currency table. The physical network cut may interrupt
        // either sequential GET before Compose observes the offline event. Account
        // only for paired diagnostics from these exact endpoints during this test's
        // deliberate disconnect; Marginalia or any other failed API stays fatal.
        val settingsEndpoint = backendRequest("/api/v1/settings/traveller").build().uri().toString()
        val fxEndpoint = backendRequest("/api/v1/countries/fx/rates").build().uri().toString()
        val disconnectedMessage = "Failed to load resource: net::ERR_INTERNET_DISCONNECTED"
        val disconnectedRefreshRequests = mutableListOf<String>()
        val disconnectedRefreshConsole = mutableListOf<String>()
        var intentionallyOffline = true
        fun isHomeFxRefreshRead(url: String): Boolean {
            if (url == settingsEndpoint) return true
            if (url.substringBefore('?') != fxEndpoint) return false
            val query = java.net.URI.create(url).query.orEmpty().split('&').associate {
                it.substringBefore('=') to it.substringAfter('=', "")
            }
            return query.keys == setOf("base", "quotes") &&
                query["base"].orEmpty().matches(Regex("[A-Z]{3}")) &&
                query["quotes"].orEmpty().split(',').size > 100
        }
        page.onRequestFailed { request ->
            if (intentionallyOffline && request.method() == "GET" && isHomeFxRefreshRead(request.url()) &&
                request.failure() == "net::ERR_INTERNET_DISCONNECTED") {
                disconnectedRefreshRequests += request.url()
            }
        }
        page.onConsoleMessage { message ->
            if (intentionallyOffline && message.type() == "error" && message.text() == disconnectedMessage) {
                val url = message.location().replace(Regex(":\\d+:\\d+$"), "")
                if (isHomeFxRefreshRead(url)) disconnectedRefreshConsole += url
            }
        }
        context.setOffline(true)
        try {
            assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
            assertThat(page.locator("#marginalia-preview")).hasCount(0)
            assertEquals(beforeOffline, requests, "Known disconnected shelf does not fetch a private projection")
            // Reconnection must obtain a fresh authorized projection; merely finding a
            // previously composed row would not prove it belongs to the new online state.
            val reconnected = page.waitForResponse({ response ->
                response.url().endsWith("/api/v1/achievements/marginalia") &&
                    response.request().method() == "GET" && response.ok()
            }) {
                intentionallyOffline = false
                context.setOffline(false)
            }
            assertEquals(200, reconnected.status())
        } finally {
            intentionallyOffline = false
            context.setOffline(false)
        }
        // At most one of the sequential reads can fail in this transition.
        // Match exact URLs and remove only the corresponding diagnostics.
        assertTrue(disconnectedRefreshRequests.size <= 1, "Offline transition must not repeatedly fetch home FX")
        assertEquals(disconnectedRefreshRequests, disconnectedRefreshConsole, "Unpaired offline home FX diagnostics")
        for (url in disconnectedRefreshRequests) {
            assertTrue(failedApiRequests.remove("GET $url: net::ERR_INTERNET_DISCONNECTED"))
            val index = consoleErrors.indexOfLast { it == disconnectedMessage }
            assertTrue(index >= 0, "Missing browser diagnostic for interrupted FX request")
            consoleErrors.removeAt(index)
        }
        // Removing the offline dialog can retain the scroll anchor below the
        // reinserted notes. Start from the real top of Flights, not a series
        // of downwards wheels through the already visible flight history.
        val pane = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        page.mouse().move(pane.x + 12.0, pane.y + pane.height / 2.0)
        page.mouse().wheel(0.0, -pane.height * 12)
        page.locator("#flight-history-header").waitFor()
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        // Real URL navigation retires the captured note even while dialog is open.
        page.navigate("$webBaseUrl/#/overview")
        assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
        page.route(endpoint) { route ->
            if (route.request().method() != "GET") route.resume()
            else {
                denied++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            }
        }
        // Reload after entering Flights so tools start closed and must reopen explicitly.
        page.navigate("$webBaseUrl/#/flights")
        page.reload()
        page.openAirportTools()
        val retry = page.locator("#marginalia-retry")
        revealBelow(retry)
        assertThat(page.locator("#marginalia-note-EARTH_LAPS")).hasCount(0)
        assertThat(page.locator("#marginalia-preview")).hasCount(0)
        assertEquals(1, denied, "A definitive refusal must not automatically retry")
        page.unroute(endpoint)
        val recovered = page.waitForResponse({ response -> response.url().endsWith("/api/v1/achievements/marginalia") &&
            response.request().method() == "GET" && response.ok() }) { retry.clickComposeInMainList() }
        assertEquals(200, recovered.status())
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
        assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        assertThat(page.locator("#marginalia-preview")).isVisible()
    }
}
