package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The private forwarded origin is simulated in the browser; app assets and API reads are real. */
class PreviewControlsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `preview offers native stop without polling or SSE`() = withFailureArtifact {
        val originUrl = "https://tv-managed-8081.app.github.dev"
        val preview = "$originUrl/preview/p235-" + "a".repeat(40) + "-" + "b".repeat(32)
        val api = System.getProperty("tripventory.backend.baseUrl", "http://127.0.0.1:8081")
        var statusRequests = 0
        var eventRequests = 0
        var syncRequests = 0
        var airportSnapshots = 0
        var visitedAirportId: String? = null
        val airportSnapshotStatuses = mutableListOf<Int>()
        var placeSnapshots = 0
        val oldNamespace = "preview-p234-" + "c".repeat(40) + "-" + "d".repeat(32)
        // The two old outboxes live on the same origin; the new session must never send either.
        page.addInitScript(
            """
            if (location.origin === "$originUrl") {
              const stale = JSON.stringify([{clientMutationId:"12345678-1234-4234-8234-123456789abc",
                mutationType:"FLIGHT_MANUAL_CREATE",payloadJson:"{}",createdAtEpochMillis:1}]);
              localStorage.setItem("tripventory.offline.outbox.v1.local", stale);
              localStorage.setItem("tripventory.offline.outbox.v1.$oldNamespace", stale);
            }
            """.trimIndent()
        )
        var manageRequests = 0
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("WM401", "KRK", "SAB", "2020-05-04T08:00", "2020-05-04T12:15")
        context.route("$originUrl/**") { route ->
            if (!route.request().url().startsWith("$preview/")) {
                route.fulfill(Route.FulfillOptions().setStatus(404).setBody("Expired preview"))
                return@route
            }
            val path = route.request().url().removePrefix(preview)
            when {
                path == "/api/v1/dev/status" -> {
                    statusRequests++
                    // Even a server advertising reload must not enable it in a static preview.
                    route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody(
                        """{"branch":"PR #235","revision":"1234567890abcdef1234567890abcdef12345678","buildId":"test","liveReloadEnabled":true}"""
                    ))
                }
                path == "/api/v1/sync/mutations" -> {
                    syncRequests++
                    route.fulfill(Route.FulfillOptions().setStatus(400).setContentType("application/json").setBody("{}"))
                }
                path == "/api/v1/dev/events" -> {
                    eventRequests++
                    route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("text/event-stream").setBody(""))
                }
                else -> {
                    val origin = if (path.startsWith("/api/")) api else webBaseUrl
                    val options = Route.FetchOptions().setUrl(origin + path)
                    if (path.startsWith("/api/")) {
                        fixtureOrigin?.let { options.setHeaders(route.request().headers() + ("origin" to it)) }
                    }
                    val response = route.fetch(options)
                    if (path == "/api/v1/places/snapshot") placeSnapshots++
                    if (path == "/api/v1/airports/snapshot") airportSnapshotStatuses += response.status()
                    if (path == "/api/v1/airports/snapshot" && response.ok()) {
                        airportSnapshots++
                        // Keep the real fixture identity; synthetic traffic makes one collection deterministic.
                        val snapshot = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
                        val airports = snapshot.getAsJsonArray("airports").map { it.asJsonObject }
                        // The tiny fixture has fewer than 30 airports. Omit Saba's traffic
                        // here so this short runway cannot appear as a major hub as well.
                        val saba = airports.single { it.get("iataCode").asString == "SAB" }
                        saba.remove("annualPassengers")
                        saba.remove("passengersYear")
                        val krakow = airports
                            .single { it.get("iataCode").asString == "KRK" && it.get("lifecycleStatus").asString == "ACTIVE" }
                        visitedAirportId = krakow.get("geoEntityId").asString
                        krakow.addProperty("annualPassengers", 1_000_000)
                        krakow.addProperty("passengersYear", 2025)
                        krakow.addProperty("isVaulted", false)
                        val headers = response.headers().filterKeys {
                            it.lowercase() !in setOf("etag", "content-length", "content-encoding")
                        }
                        route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(snapshot.toString()))
                    } else {
                        route.fulfill(Route.FulfillOptions().setResponse(response))
                    }
                }
            }
        }
        // Verify the exact authenticated native destination, without actually navigating to GitHub.
        context.route("https://github.com/codespaces") { route ->
            manageRequests++
            route.fulfill(Route.FulfillOptions().setContentType("text/html").setBody("<p>Manage Codespaces</p>"))
        }
        page.clock().install()
        page.navigate("$preview/")
        page.getByText("Your travel in numbers").waitFor()
        page.locator("#manage-preview").waitFor()
        page.locator("#dev-build-badge").waitFor()
        captureEvidence("preview-controls-wide-light")
        // Virtual browser time exercises the ordinary 1.5s polling interval without a wall-clock sleep.
        page.clock().fastForward(5000L)
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        assertEquals(1, statusRequests)
        assertEquals(0, eventRequests)
        assertEquals(0, syncRequests, "An old PR/local outbox must never be synchronized into a replacement preview")
        val expectedStore = "tripventory-offline-preview-p235-" + "a".repeat(40) + "-" + "b".repeat(32)
        assertEquals(true, page.evaluate("async () => (await indexedDB.databases()).some(db => db.name === '$expectedStore')"),
            "Preview must open only its own blob database, not load every old preview into memory")

        page.setViewportSize(390, 844)
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        page.locator("#manage-preview").waitFor()
        captureEvidence("preview-controls-phone-dark")
        // A fresh preview must load Airport Sets from Overview without first visiting Flights.
        page.clock().fastForward(9_000L)
        try {
            page.waitForCondition { airportSnapshots >= 1 }
        } catch (failure: com.microsoft.playwright.TimeoutError) {
            throw AssertionError("Expected an airport snapshot after fresh Overview demand; HTTP statuses=$airportSnapshotStatuses, successes=$airportSnapshots, placeSnapshots=$placeSnapshots", failure)
        }
        assertEquals(1, airportSnapshots, "Airport snapshot must run exactly once; HTTP statuses=$airportSnapshotStatuses")
        val airportSets = page.locator("#overview-band-world-sets")
        val megaHubs = airportSets.locator("#overview-world-set-mega_hubs")
        megaHubs.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
        assertEquals(1, airportSnapshots)
        assertEquals(0, placeSnapshots, "Airport Sets must not eagerly refresh the place catalogue")
        if (evidenceRequested("preview-airport-collections-phone")) {
            megaHubs.scrollComposeInMainList(verticalInset = 104.0)
            megaHubs.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE))
            captureEvidence("preview-airport-collections-phone", stable = true)
        }
        val jewel = airportSets.locator("#overview-world-set-crown_jewels")
        assertThat(jewel).containsText("SAB")
        assertThat(megaHubs).containsText("KRK")
        assertThat(megaHubs).not().containsText("SAB")
        if (evidenceRequested("overview-airport-highlights-wide")) {
            page.setViewportSize(1440, 1000)
            megaHubs.scrollComposeInMainList(minimumStableMillis = 350L)
            captureEvidence("overview-airport-highlights-wide", stable = true)
            page.setViewportSize(390, 844)
        }
        if (evidenceRequested("overview-airport-highlights-phone")) {
            megaHubs.scrollComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
            captureEvidence("overview-airport-highlights-phone", stable = true)
        }
        val catalogueCount = "Airports in this catalogue category:"
        assertEquals(0, airportSets.getByText(catalogueCount).count())
        megaHubs.clickComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
        val details = page.locator("#overview-airport-highlight")
        val visitedAirport = details.locator("#overview-airport-${checkNotNull(visitedAirportId)}")
        visitedAirport.waitFor()
        details.getByText("KRK").waitFor()
        details.getByText(catalogueCount).waitFor()
        if (evidenceRequested("overview-airport-category-wide")) {
            page.setViewportSize(1440, 1000)
            details.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE))
            captureEvidence("overview-airport-category-wide", stable = true)
            page.setViewportSize(390, 844)
        }
        captureEvidence("overview-airport-category-phone", stable = true)
        visitedAirport.clickCompose()
        val selectedAirport = page.locator("#discovery-airport-card")
        selectedAirport.getByText("KRK", Locator.GetByTextOptions().setExact(true)).waitFor()
        details.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals(1, page.locator("#discovery-card-close").count())
        captureEvidence("overview-airport-selected-phone", stable = true)
        selectedAirport.locator("#discovery-card-close").clickCompose()
        visitedAirport.waitFor()
        assertEquals(1, page.locator("#discovery-card-close").count())
        details.locator("#discovery-card-close").clickCompose()
        details.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        if (evidenceRequested("airport-jewel-shelf-phone")) {
            page.locator("#navigation-flights").clickCompose()
            page.openAirportTools()
            val flightJewel = page.locator("#airport-world-sets #airport-set-crown_jewels")
            // Records and manual entry can put this lazy item beyond the mounted rows.
            val mainList = page.locator("#main-scroll-list")
            for (step in 1..24) {
                if (flightJewel.count() == 1) break
                val pane = checkNotNull(mainList.boundingBox())
                page.mouse().move(pane.x + 8.0, pane.y + pane.height / 2.0)
                page.mouse().wheel(0.0, pane.height * 0.4)
                try {
                    flightJewel.waitFor(Locator.WaitForOptions().setTimeout(750.0))
                } catch (_: com.microsoft.playwright.TimeoutError) {
                    // Scroll to the next real viewport, then require the card and all facts below.
                }
            }
            flightJewel.getByText("Airport Crown Jewels").waitFor()
            flightJewel.getByText("SAB").waitFor()
            flightJewel.getByText(java.util.regex.Pattern.compile("^1( known)? of 14$")).waitFor()
            flightJewel.scrollComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
            page.waitForCondition {
                val card = flightJewel.boundingBox() ?: return@waitForCondition false
                val nav = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
                val list = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
                card.y >= list.y && card.height > 0 && card.y + card.height <= nav.y - 8
            }
            captureEvidence("airport-jewel-shelf-phone", stable = true)
        }
        page.locator("#manage-preview").clickCompose()
        page.waitForCondition { manageRequests == 1 }
        // Explicit progress navigation must still demand the place catalogue.
        page.navigate("$preview/#/explore/ledger")
        page.waitForCondition { placeSnapshots >= 1 }
        page.locator("#explore-ledger-header").waitFor()
    }
}
