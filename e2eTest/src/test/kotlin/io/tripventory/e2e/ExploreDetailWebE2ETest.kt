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

@Order(1)
class ExploreDetailWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `definitive authorization failure on reconnect clears private entity snapshot`() = withFailureArtifact {
        val placeId = "d6347f0c-a9dc-8e1b-dc49-837ce4a3035e"
        val visit = httpClient.send(
            backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                    """{"geoEntityId":"$placeId","precision":"UNKNOWN"}""",
                )).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(201, visit.statusCode(), visit.body())
        page.navigate("$webBaseUrl/#/explore/$placeId")
        val edit = page.locator("[id^='entity-visit-edit-']")
        assertThat(edit).hasCount(1)
        // Finish the ordinary online checklist asset load before deliberately cutting
        // connectivity; this scenario tests private-history revocation, not font/art download.
        val artwork = page.locator("#sightach-art-five-lakes-walk")
        artwork.waitFor()
        artwork.scrollComposeInMainList()
        edit.scrollComposeInMainList()
        var offlineSnapshotRequests = 0
        var offlineFlightHistoryRequests = 0
        var auditingOffline = true
        var auditingReconnect = false
        val expectedHistoryReads = setOf("/api/v1/flights", "/api/v1/flights/date-only")
        val reconnectHistory = mutableSetOf<String>()
        val reconnectRequests = java.util.Collections.newSetFromMap(
            java.util.IdentityHashMap<com.microsoft.playwright.Request, Boolean>())
        page.onRequestFinished { request ->
            if (auditingReconnect && reconnectRequests.remove(request)) {
                val path = java.net.URI.create(request.url()).path
                if (path in expectedHistoryReads && request.response()?.ok() == true) reconnectHistory += path
            }
        }
        page.onRequest { request ->
            if (request.method() == "GET") {
                val path = java.net.URI.create(request.url()).path
                if (auditingReconnect && path in expectedHistoryReads) reconnectRequests += request
                if (auditingOffline) {
                    if (path == "/api/v1/places/snapshot") offlineSnapshotRequests++
                    if (path in expectedHistoryReads) offlineFlightHistoryRequests++
                }
            }
        }
        context.setOffline(true)
        try {
            assertThat(page.locator("#offline-mode")).isVisible()
            assertThat(edit).hasCount(1)
            page.route("**/api/v1/entities/$placeId") { route ->
                if (route.request().method() == "GET") {
                    expectedForbiddenResourceUrls += route.request().url()
                    route.fulfill(Route.FulfillOptions().setStatus(403)
                        .setContentType("application/json").setBody("{}"))
                } else route.resume()
            }
            val response = page.waitForResponse(
                { it.url().endsWith("/api/v1/entities/$placeId") && it.status() == 403 },
                { auditingOffline = false; auditingReconnect = true; context.setOffline(false) },
            )
            assertEquals(403, response.status())
            assertThat(edit).hasCount(0)
            assertThat(page.locator("[id^='entity-visit-delete-']")).hasCount(0)
            // Both current reconnect GETs must have completed successfully, not
            // just received headers or a previous request's cached response.
            page.waitForCondition { reconnectHistory == expectedHistoryReads && reconnectRequests.isEmpty() }
            auditingReconnect = false
            auditingOffline = true
            context.setOffline(true)
            assertThat(page.locator("#offline-mode")).isVisible()
            page.evaluate("location.hash='#/explore'")
            assertThat(page.locator("#entity-page")).hasCount(0)
            assertThat(page.locator("#explore-sight-map")).isVisible()
            page.evaluate("location.hash='#/explore/$placeId'")
            assertThat(page.locator("#entity-page")).isVisible()
            assertThat(edit).hasCount(0)
            assertThat(page.locator("[id^='entity-visit-delete-']")).hasCount(0)
            assertEquals(0, offlineSnapshotRequests, "Known offline Explore must not request the place snapshot")
            assertEquals(0, offlineFlightHistoryRequests, "Known offline Explore must not request flight history")
            auditingOffline = false
            page.unroute("**/api/v1/entities/$placeId")
            val restored = page.waitForResponse(
                { it.url().endsWith("/api/v1/entities/$placeId") && it.status() == 200 },
                { context.setOffline(false) },
            )
            assertEquals(200, restored.status())
            assertThat(edit).hasCount(1)
        } finally {
            context.setOffline(false)
        }
    }

    @Test
    @Tag("smoke")
    fun `opening a sight from Explore search shows its card and one tap marks it visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        // A transient suggestion and the settled map result share a tag prefix.
        // On desktop, wait until the result is in the pane beside the rendered map.
        // The result semantics can materialize below that pane during search relayout.
        // The curated catalogue fixture's canonical UUID stays the same when PlaceArt changes the row tag.
        val (expectedSightId, open) = page.catalogueExploreAction("Colosseum", "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c")
        val map = page.locator("#explore-sight-map")
        page.waitForCondition {
            val viewport = map.boundingBox() ?: return@waitForCondition false
            val target = open.boundingBox() ?: return@waitForCondition false
            viewport.width > 0 && viewport.height > 0 && target.width > 0 && target.height > 0 &&
                target.x >= viewport.x + viewport.width &&
                target.y >= viewport.y && target.y + target.height <= viewport.y + viewport.height
        }
        open.clickPaintedControl("main-scroll-list", reframeOnShift = true)
        page.waitForCondition { page.url().endsWith("#/explore/$expectedSightId") }
        page.locator("#entity-name").waitFor()
        page.locator("#entity-no-visits").waitFor()
        // The asynchronous guide sits above the set controls and changes their scroll offset.
        page.locator("#place-experience-card").waitFor()
        page.locator("#entity-set-world_icons_250").clickComposeInMainList()
        page.locator("#entity-set-panel").waitFor()
        // The All and Missing pages reuse the same More button. Wait for the
        // edition counts and the new page before scrolling to its pagination control.
        val missing = page.locator("#entity-set-filter-missing")
        missing.filter(Locator.FilterOptions().setHasText("·")).clickComposeInMainList()
        page.locator("#entity-set-filter-missing[aria-selected=true]").waitFor()
        page.locator("#entity-set-more:not([aria-disabled=true])").clickComposeInMainList()
        page.locator("#entity-set-member-list").waitFor()
        page.locator("#entity-set-member-missing").first().waitFor()
        page.locator("#entity-set-close").clickComposeInMainList()

        page.locator("#entity-mark-visited").clickComposeInMainList()
        page.locator("#checkin-sheet").waitFor()
        // Date pickers refine step by step (year, then month, then day); with nothing picked it saves "some time in the past".
        page.getByText("Some time in the past").waitFor()
        page.locator("[id^='checkin-year-']").first().clickComposeInMainList()
        page.locator("#checkin-month-1").clickComposeInMainList()
        page.locator("#checkin-day-1").clickComposeInMainList()
        page.getByText(Pattern.compile("^1 Jan \\d{4}$")).waitFor()
        page.locator("#checkin-confirm").clickComposeInMainList()
        page.getByText("Marked as visited").waitFor()
        page.locator("#entity-mark-visited").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-mark-visited")).containsText("Log another visit")
        page.locator("#entity-set-world_icons_250").clickComposeInMainList()
        page.locator("#entity-set-filter-collected").clickComposeInMainList()
        page.locator("#entity-set-member-collected").filter(Locator.FilterOptions().setHasText("Colosseum")).first().waitFor()
        page.locator("#entity-set-close").clickComposeInMainList()

        val sightId = page.url().substringAfterLast("/")
        var detailRequests = 0
        page.onRequest { request ->
            if (request.method() == "GET" && request.url().endsWith("/api/v1/entities/$sightId")) detailRequests++
        }
        val refreshedSights = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/sights/top-1000") },
        ) { page.locator("#navigation-overview").clickCompose() }
        assertTrue(refreshedSights.ok(), "Overview must read current sight progress after the saved visit")
        val rows = com.google.gson.JsonParser.parseString(refreshedSights.text()).asJsonArray
        val collected = rows.map { it.asJsonObject }.filter { it.get("visited").asBoolean }
        assertEquals(listOf(sightId), collected.map { it.get("geoEntityId").asString },
            "The actual fresh catalogue response must contain the saved canonical sight")
        // The clickable collection row merges its child title/progress into the accessible name.
        val sights = page.locator("#home-sights-browse-all")
        val expectedSightsName = Pattern.compile("^Top Sights Collection\\s+1 / ${rows.size()} visited$")
        val layers = page.locator("#atlas-layers")
        val landmarks = page.locator("#atlas-layer-SIGHTS")
        assertThat(sights).isVisible()
        assertThat(sights).hasAccessibleName(expectedSightsName)
        val canvas = page.locator("#country-map-canvas")
        val popup = page.locator("#collected-landmark-popup")
        fun checkLandmarks(visible: Boolean, toggle: Boolean = false) {
            assertThat(landmarks).hasCount(0)
            layers.clickPaintedAtlasLayers()
            assertThat(landmarks).containsText("Collected landmarks")
            if (toggle) landmarks.clickComposeInMainList(minimumStableMillis = 350L)
            assertThat(landmarks).hasAttribute("aria-selected", visible.toString())
            layers.clickPaintedAtlasLayers()
            assertThat(landmarks).hasCount(0)
        }
        fun tapColosseum() {
            canvas.scrollComposeInMainList()
            val box = checkNotNull(canvas.boundingBox())
            val viewport = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            val x = box.x + box.width * 0.531
            val y = box.y + box.height * 0.253
            assertTrue(x >= viewport.x && x <= viewport.x + viewport.width &&
                y >= viewport.y && y <= viewport.y + viewport.height, "Rome must be inside the actual scroll viewport")
            // Rome at zoom 1, normalized Robinson projection; the pin hit target is 7 dp.
            page.mouse().click(x, y)
        }
        checkLandmarks(true)
        tapColosseum()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(popup).containsText("Colosseum")
        checkLandmarks(false, toggle = true)
        popup.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        tapColosseum()
        // Single taps resolve after the double-tap window. Wait for the underlying
        // geography to respond before checking that the hidden pin did not open.
        assertThat(page.locator("#atlas-country")).isVisible()
        popup.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        checkLandmarks(true, toggle = true)
        tapColosseum()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(popup).containsText("Colosseum")
        assertEquals(0, detailRequests, "Collected pins must not request individual entity details")

        // Recreate the screen from persisted catalogue data while its network endpoint is unavailable.
        val simulatedFailures = mutableListOf<String>()
        page.route("**/api/v1/sights/top-1000") { route ->
            simulatedFailures += "503 GET ${route.request().url()}"
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
        }
        page.reload()
        page.waitForCondition {
            simulatedFailures.isNotEmpty() && simulatedFailures.all { it in serverErrorResponses }
        }
        assertThat(sights).isVisible()
        assertThat(sights).hasAccessibleName(expectedSightsName)
        checkLandmarks(true)
        assertEquals(0, detailRequests)
        // The deliberately injected response is not a production error. Remove only matching
        // diagnostics, once per intercepted response; all other errors still fail teardown.
        assertEquals(1, simulatedFailures.size, "One catalogue refresh should be attempted")
        simulatedFailures.forEach { detail ->
            assertTrue(serverErrorResponses.remove(detail), "Expected simulated catalogue response: $detail")
            consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")
        }
    }

    private fun openCollectedCountryFixtureSight() {
        // These scenarios exercise real visit and country flows, not a second map-toggle
        // test. Resolve the visit-capable UNESCO identity from the real catalogue API;
        // the transient local-copy receipt can move the toolbar during fixture setup.
        val response = httpClient.send(backendRequest("/api/v1/sights/unesco")
            .header("Accept-Language", "en").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        val site = com.google.gson.JsonParser.parseString(response.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("unescoRef")?.takeUnless { value -> value.isJsonNull }?.asString == "91" }
        assertTrue(site.get("name").asString.contains("Colosseum"))
        assertEquals(1, site.get("countryCount").asInt, "Colosseum is an Italy-only visit fixture")
        assertTrue(site.get("unescoKind")?.isJsonNull == false, "Expected a UNESCO category")
        val id = java.util.UUID.fromString(site.get("geoEntityId").asString).toString()
        page.navigate("$webBaseUrl/#/explore/$id")
        assertThat(page.locator("#entity-name")).containsText("Colosseum")
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
    }

    @Test
    @Tag("smoke")
    fun `first recorded attraction shows the ink-in moment at both viewport sizes`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        // Use the canonical curated fixture with a shipped, owner-approved SVG;
        // the Colosseum scenarios below exercise the bundled illustration.
        val matterhornId = "d6347f0c-a9dc-8e1b-dc49-837ce4a3035e"
        page.navigate("$webBaseUrl/#/explore/$matterhornId")
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        page.locator("#entity-no-visits").waitFor()
        page.locator("#entity-mark-visited").clickComposeInMainList()
        // The curated Matterhorn is transboundary. Record the real Swiss side rather
        // than bypassing the required choice merely to produce the art capture.
        val swissSide = page.locator("[id^='checkin-side-']").filter(Locator.FilterOptions().setHasText("Switzerland"))
        assertThat(swissSide).hasCount(1)
        swissSide.clickComposeInMainList()
        val saveVisit = page.locator("#checkin-confirm")
        assertThat(saveVisit).isEnabled()
        val firstVisit = page.waitForResponse(
            { it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/api/v1/visits") },
        ) { saveVisit.clickComposeInMainList() }
        assertEquals(201, firstVisit.status())
        val firstIntent = requireManualVisitMutationId(firstVisit.request().url())
        val firstEpisode = com.google.gson.JsonParser.parseString(firstVisit.text()).asJsonObject.get("id").asString

        val moment = page.locator("#ink-in-moment")
        val continueButton = moment.locator("#ink-in-continue")
        val art = moment.locator("#ink-in-art-tile")
        fun artworkCentered(): Boolean {
            val card = moment.boundingBox() ?: return false
            val tile = art.boundingBox() ?: return false
            return kotlin.math.abs(card.x + card.width / 2.0 - tile.x - tile.width / 2.0) <= 2.0
        }
        assertThat(moment).isVisible()
        assertThat(art).isVisible()
        val actualArtwork = moment.locator("#ink-in-art-$matterhornId-inked")
        assertThat(actualArtwork).isVisible()
        page.waitForCondition { artworkCentered() }
        assertThat(continueButton).isEnabled()
        assertThat(moment.locator("#ink-in-postcard")).hasCount(0)
        val wideCard = checkNotNull(moment.boundingBox())
        val wideViewport = requireNotNull(page.viewportSize())
        assertTrue(wideCard.width < wideViewport.width / 2.0, "Ink-in must not fill the desktop viewport")
        captureEvidence("ink-in-first-visit-wide")

        page.setViewportSize(390, 844)
        val bottomNavigation = page.locator("#main-bottom-navigation")
        assertThat(bottomNavigation).hasCount(0)
        page.waitForCondition {
            val viewport = requireNotNull(page.viewportSize())
            val card = moment.boundingBox()
            val action = continueButton.boundingBox()
            card != null && action != null && card.x >= 0 && card.y >= 0 &&
                card.x + card.width <= viewport.width + 1 &&
                card.y + card.height <= viewport.height + 1 &&
                action.y + action.height <= viewport.height + 1 && continueButton.isEnabled() && artworkCentered()
        }
        assertThat(actualArtwork).isVisible()
        assertThat(moment.locator("#ink-in-postcard")).hasCount(0)
        captureEvidence("ink-in-first-visit-phone")
        continueButton.clickCompose()
        assertThat(moment).hasCount(0)
        val visits = page.locator("#entity-visit")
        assertThat(visits).hasCount(1)

        // Go again intentionally records a separate visit. The first-visit ink
        // must not replay, and retrying an immutable write must not add another stay.
        page.setViewportSize(1440, 1000)
        page.reload()
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        assertThat(visits).hasCount(1)
        assertThat(moment).hasCount(0)
        page.locator("#entity-mark-visited").clickComposeInMainList()
        assertThat(swissSide).hasCount(1)
        swissSide.clickComposeInMainList()
        page.locator("[id^='checkin-year-']").first().clickComposeInMainList()
        page.locator("#checkin-month-1").clickComposeInMainList()
        page.locator("#checkin-day-1").clickComposeInMainList()
        assertThat(page.locator("#checkin-summary")).containsText(Pattern.compile("^1 Jan \\d{4}$"))
        assertThat(saveVisit).isEnabled()
        val repeatedVisit = page.waitForResponse(
            { it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/api/v1/visits") },
        ) { saveVisit.clickComposeInMainList() }
        assertEquals(201, repeatedVisit.status(), "Go again is an intentional separate visit")
        val secondIntent = requireManualVisitMutationId(repeatedVisit.request().url())
        val second = com.google.gson.JsonParser.parseString(repeatedVisit.text()).asJsonObject
        val secondEpisode = second.get("id").asString
        assertTrue(firstIntent != secondIntent && firstEpisode != secondEpisode)
        assertTrue(second.get("stayGroupId")?.asString?.isNotBlank() == true)
        assertThat(page.locator("#checkin-sheet")).hasCount(0)
        assertThat(moment).hasCount(0)
        assertThat(visits).hasCount(2)

        val submitted = checkNotNull(repeatedVisit.request().postData())
        fun retrySameIntent(body: String): HttpResponse<String> = httpClient.send(
            backendRequest("/api/v1/visits?clientMutationId=$secondIntent").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        val replay = retrySameIntent(submitted)
        assertEquals(201, replay.statusCode(), replay.body())
        assertEquals(secondEpisode, com.google.gson.JsonParser.parseString(replay.body()).asJsonObject.get("id").asString,
            "The same exact durable intent returns its existing visit")
        val conflicting = com.google.gson.JsonParser.parseString(submitted).asJsonObject.apply {
            addProperty("notes", "A different intent must not reuse this mutation ID")
        }
        val refused = retrySameIntent(conflicting.toString())
        assertEquals(409, refused.statusCode(), "Changed payload with the same mutation ID must be refused")
        page.reload()
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")
        assertThat(visits).hasCount(2)
        assertThat(moment).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `undoing the first ink removes the visit from the same detail page and after reload`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        openCollectedCountryFixtureSight()
        assertThat(page.locator("#entity-no-visits")).isVisible()
        page.locator("#entity-mark-visited").clickComposeInMainList()
        page.locator("#checkin-confirm").clickComposeInMainList()

        val moment = page.locator("#ink-in-moment")
        val undo = moment.locator("#ink-in-undo")
        assertThat(page.locator("#entity-visit").first()).isVisible()
        assertThat(undo).isEnabled()

        // Reject the first real delete request; a failed Undo must keep the saved visit and controls.
        var rejectFirstDelete = true
        page.route("**/api/v1/visits/*") { route ->
            if (route.request().method() == "DELETE" && rejectFirstDelete) {
                rejectFirstDelete = false
                route.fulfill(Route.FulfillOptions().setStatus(409).setContentType("application/json").setBody("{}"))
            } else {
                route.resume()
            }
        }
        val denied = page.waitForResponse(
            { it.request().method() == "DELETE" && it.url().contains("/api/v1/visits/") && it.status() == 409 },
        ) { undo.clickCompose() }
        assertEquals(409, denied.status())
        assertThat(moment.locator("#ink-in-undo-error")).isVisible()
        assertThat(page.locator("#entity-visit").first()).isVisible()
        assertThat(undo).isEnabled()
        consoleErrors.remove("Failed to load resource: the server responded with a status of 409 (Conflict)")

        // Hold one real state refresh after the retry. The overlay's coroutine
        // must stay mounted until the refresh reaches the browser.
        val stateRoute = "**/api/v1/explore/state"
        var holdNextRefresh = true
        var heldRefresh: Route? = null
        page.route(stateRoute) { route ->
            if (holdNextRefresh && route.request().method() == "GET") {
                holdNextRefresh = false
                heldRefresh = route
            } else {
                route.resume()
            }
        }
        try {
            undo.clickCompose()
            page.waitForCondition { heldRefresh != null }
            assertThat(moment).isVisible()
            assertThat(undo).isDisabled()
            val refresh = checkNotNull(heldRefresh)
            heldRefresh = null
            page.waitForResponse(
                { it.url() == refresh.request().url() && it.request().method() == "GET" },
            ) { refresh.resume() }
        } finally {
            heldRefresh?.resume()
            page.unroute(stateRoute)
        }

        // Prove the real delete remains reflected both now and after reload.
        assertThat(moment).hasCount(0)
        assertThat(page.locator("#entity-no-visits")).isVisible()
        assertThat(page.locator("#entity-visit")).hasCount(0)

        page.reload()
        assertThat(page.locator("#entity-no-visits")).isVisible()
    }

    private fun continueInkInMoment() {
        val moment = page.locator("#ink-in-moment")
        val button = moment.locator("#ink-in-continue")
        assertThat(button).isEnabled()
        button.clickCompose()
        assertThat(moment).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `memory hunt on a collected country skips for now and saves one place without resetting the list`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        openCollectedCountryFixtureSight()
        // Nothing is offered before the destination is collected.
        page.locator("#entity-no-visits").waitFor()
        page.locator("#entity-mark-visited").clickCompose()
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        continueInkInMoment()

        // The sight's country is now collected (read-time, nothing written for it): open its card from the parents.
        page.locator("#entity-parents").getByText("Italy", Locator.GetByTextOptions().setExact(true))
            .first().clickComposeInMainList()
        assertThat(page.locator("#cp-name")).hasText("Italy")
        page.locator("#cp-tab-my-story").clickComposeInMainList()
        page.locator("#memory-hunt-start").clickComposeInMainList()
        page.locator("#memory-hunt-list").waitFor()
        val rows = page.locator("[id^='memory-hunt-mark-']")
        rows.first().waitFor()
        val before = rows.count()
        assertTrue(before >= 2, "expected several unmarked places in Italy, got $before")
        assertTrue(page.locator("#memory-hunt-category").count() <= before, "Secondary categories belong on the detail page")
        // The place that was just marked is never offered again.
        assertEquals(0, page.locator("#memory-hunt-name").filter(Locator.FilterOptions().setHasText("Colosseum")).count())
        captureEvidence("memory-hunt-wide-dark")

        // Skip is only a hide: one row fewer, nothing saved.
        val skip = page.locator("[id^='memory-hunt-skip-']").first()
        val skippedId = checkNotNull(skip.getAttribute("id")).removePrefix("memory-hunt-skip-")
        val skippedRow = page.locator("#memory-hunt-mark-$skippedId")
        skip.clickCompose()
        assertThat(skippedRow).hasCount(0)
        assertThat(rows).hasCount(before - 1)

        val savedId = checkNotNull(rows.first().getAttribute("id"))
        val savedRow = page.locator("[id='$savedId']")
        fun saveSelectedPlace() {
            savedRow.clickCompose()
            page.locator("#checkin-sheet").waitFor()
            val sides = page.locator("[id^='checkin-side-']")
            if (sides.count() > 0) sides.first().clickCompose()
            val created = page.waitForResponse(
                { it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/api/v1/visits") },
            ) { page.locator("#checkin-confirm").clickCompose() }
            assertTrue(created.ok(), "Memory Hunt save returned ${created.status()}")
            assertThat(page.locator("#memory-hunt-notice")).isVisible()
            assertThat(page.locator("#ink-in-moment")).isVisible()
            assertThat(savedRow).hasCount(0)
            assertThat(rows).hasCount(before - 2)
        }

        // Real Undo must restore only this place, keep the skip and clear the save notice.
        saveSelectedPlace()
        val moment = page.locator("#ink-in-moment")
        val undo = moment.locator("#ink-in-undo")
        assertThat(undo).isEnabled()
        val deleted = page.waitForResponse(
            { it.request().method() == "DELETE" && it.url().contains("/api/v1/visits/") && it.ok() },
        ) { undo.clickCompose() }
        assertTrue(deleted.ok())
        assertThat(moment).hasCount(0)
        assertThat(savedRow).hasCount(1)
        assertThat(skippedRow).hasCount(0)
        assertThat(rows).hasCount(before - 1)
        assertThat(page.locator("#memory-hunt-notice")).hasCount(0)

        // The same first-visit-only save can succeed after Undo, and stays saved when reopened.
        saveSelectedPlace()
        continueInkInMoment()
        page.locator("#memory-hunt-close").clickCompose()
        page.locator("#memory-hunt-start").clickCompose()
        assertThat(page.locator("#memory-hunt-list")).isVisible()
        assertThat(skippedRow).hasCount(1)
        assertThat(savedRow).hasCount(0)

        // Evidence for the phone layout in the dark theme, taken last so the flow above is unaffected.
        page.setViewportSize(390, 844)
        page.locator("#memory-hunt-list").waitFor()
        rows.first().waitFor()
        captureEvidence("memory-hunt-phone-dark")
    }

    /** Compose accessibility DOM nodes may be replaced during resize or check-in recomposition.
     * Scroll the actual canvas, then re-resolve the locator after layout; never retain an element handle.
     */
    private fun prepareSignatureEvidence(target: Locator) {
        target.waitFor()
        target.scrollComposeIntoView()
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        target.waitFor()
        val viewport = checkNotNull(page.viewportSize())
        if (viewport.width < 840) {
            // Compose processes wheel input asynchronously. Re-read both boxes
            // until the artwork settles inside the current list after a resize/check-in.
            // Unlike pointer targets, art can legitimately touch a scroll boundary.
            target.scrollComposeInMainList(verticalInset = -1.0)
            val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            val box = checkNotNull(target.boundingBox())
            assertTrue(box.y >= list.y - 1.0 && box.y + box.height <= list.y + list.height + 1.0,
                "Signature artwork must fit inside the scroll viewport")
            val capture = page.locator("#global-quick-capture")
            if (capture.count() > 0) capture.boundingBox()?.let { action ->
                assertTrue(box.x + box.width <= action.x + 1.0 || action.x + action.width <= box.x + 1.0 ||
                    box.y + box.height <= action.y + 1.0 || action.y + action.height <= box.y + 1.0,
                    "Signature artwork must not overlap Quick Capture")
            }
        }
        val box = checkNotNull(target.boundingBox())
        assertTrue(box.y >= -1.0 && box.y + box.height <= viewport.height + 1.0,
            "Signature artwork must be in the viewport before capturing evidence")
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `Explore shows the selected marker and serial parent in wide and phone layouts`() = withFailureArtifact {
        resetDemoTravelData()
        var impactWrites = 0
        page.onRequest { request ->
            if (request.method() == "POST" && (request.url().endsWith("/api/v1/sync/mutations") ||
                    request.url().substringBefore('?').endsWith("/api/v1/visits"))) impactWrites++
        }
        page.setViewportSize(1280, 800)
        val compactWide = openMatterhornMarkerPreview()
        assertMatterhornExperiencePills(compactWide, checkList = true)
        page.locator("[id^='explore-preview-close-']").clickCompose()
        compactWide.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.setViewportSize(1440, 1000)
        val markerPreview = openMatterhornMarkerPreview()
        assertMatterhornExperiencePills(markerPreview, checkList = true)
        captureEvidence("explore-marker-preview-wide-dark")
        page.locator("[id^='explore-preview-close-']").clickCompose()
        markerPreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        openGaudiComponents()
        val wideMap = page.locator("#explore-sight-map")
        val wideSerialPreview = page.locator("[id^='explore-marker-preview-']")
            .filter(Locator.FilterOptions().setHasText("Sagrada"))
        // The large desktop map deliberately uses a compact bottom-left overlay,
        // not the below-map card reserved for short phone maps. Keep every edge
        // inside the viewport and leave enough map exposed for component actions.
        val wideZoom = page.locator("#explore-map-zoom-in")
        page.waitForCondition {
            val map = wideMap.boundingBox() ?: return@waitForCondition false
            val card = wideSerialPreview.boundingBox() ?: return@waitForCondition false
            val zoom = wideZoom.boundingBox() ?: return@waitForCondition false
            card.x >= map.x && card.x + card.width <= map.x + map.width &&
                card.y >= map.y + 100.0 && card.y + card.height <= map.y + map.height + 1.0 &&
                card.width <= 340.0 + 1.0 && card.width <= map.width / 2.0 &&
                card.x + card.width < zoom.x
        }
        captureEvidence("explore-serial-components-wide-dark")
        val choosePoint = wideSerialPreview.locator("[id^='explore-preview-map-link-']")
        val routeBeforeChooser = page.url()
        val wideParentId = checkNotNull(wideSerialPreview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertThat(choosePoint).containsText("Choose a point to navigate")
        // Scroll the actual compact preview, rather than a DOM-only offscreen click.
        val cardBox = checkNotNull(wideSerialPreview.boundingBox())
        page.mouse().move(cardBox.x + cardBox.width / 2.0, cardBox.y + cardBox.height / 2.0)
        for (attempt in 0 until 8) {
            val card = checkNotNull(wideSerialPreview.boundingBox())
            val button = choosePoint.boundingBox()
            if (button != null && button.y >= card.y && button.y + button.height <= card.y + card.height) break
            page.mouse().wheel(0.0, if (button != null && button.y < card.y) -96.0 else 96.0)
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        }
        page.waitForCondition {
            val card = wideSerialPreview.boundingBox() ?: return@waitForCondition false
            val button = choosePoint.boundingBox() ?: return@waitForCondition false
            button.y >= card.y && button.y + button.height <= card.y + card.height
        }
        choosePoint.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val viewer = page.locator("#sight-map-viewer")
        val title = viewer.locator("#sight-point-title")
        val next = viewer.locator("#sight-point-next")
        val openPoint = viewer.locator("#sight-point-open")
        assertThat(viewer).isVisible()
        assertThat(title).hasText("Tap a point on the map to navigate there")
        assertThat(openPoint).hasCount(0)
        next.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(title).hasText("Point 1 of 7")
        assertThat(openPoint).isVisible()
        assertEquals(routeBeforeChooser, page.url())
        // The second pointer can be delivered before the asynchronous semantic
        // mirror publishes its new title. Observe the exact next ordinal, not
        // the immediate value of an outgoing node, and never retry the click.
        next.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(title).hasText("Point 2 of 7")
        assertThat(openPoint).isVisible()
        assertEquals(routeBeforeChooser, page.url())
        viewer.locator("#sight-map-close").clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(viewer).hasCount(0)
        assertEquals(routeBeforeChooser, page.url())
        assertThat(wideSerialPreview).isVisible()
        assertEquals("explore-marker-preview-$wideParentId", wideSerialPreview.getAttribute("id"))

        // Explore intentionally keeps its filters across navigation and viewport changes.
        // Leave the desktop UNESCO-only scope before searching for the Matterhorn on phone.
        // Clicking an already selected kind simply sets that same kind again.
        // Dismiss the serial preview first, then let the main-list controls settle.
        // On this path the Clear node can briefly disappear without clearing the facet.
        wideSerialPreview.locator("[id^='explore-preview-close-']").clickComposeInMainList()
        wideSerialPreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val clearUnesco = page.locator("#unesco-kind-clear")
        clearUnesco.clickComposeInMainList()
        val basilica = page.locator("[id='explore-result-sight:sagrada-familia'], " +
            "[id^='explore-result-sight:sagrada-familia-art-ready-']")
        assertThat(basilica).containsText("Sagrada Família Basilica")
        assertThat(clearUnesco).hasCount(0)
        // The desktop-only facet controls are not part of this phone viewport fixture.
        page.locator("#explore-unesco-filter-toggle").clickComposeInMainList()
        assertThat(page.locator("#unesco-kind-cultural")).hasCount(0)
        page.setViewportSize(390, 844)
        val phonePreview = openMatterhornMarkerPreview(verifyPhoneMapNoMove = true)
        assertMatterhornExperiencePills(phonePreview, checkList = false)
        val zoom = page.locator("#explore-map-zoom-in")
        val phoneMap = page.locator("#explore-sight-map")
        val navigation = page.locator("#navigation-explore")
        // The 390 x 844 search fixture opens HALF, with a short map and a visible
        // list. A floating card would cover the selected marker; the actual card
        // hangs below the map, over the list, without consuming map height.
        page.locator("#explore-sheet-collapse").waitFor()
        page.waitForCondition {
            val card = phonePreview.boundingBox() ?: return@waitForCondition false
            val control = zoom.boundingBox() ?: return@waitForCondition false
            val map = phoneMap.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            val gap = card.y - (map.y + map.height)
            map.height in 150.0..339.0 && gap in -1.0..16.0 &&
                card.y >= control.y + control.height - 1.0 &&
                card.x >= map.x - 1.0 && card.x + card.width <= map.x + map.width + 1.0 &&
                card.width >= map.width - 16.0 && card.height > 0.0 && card.y + card.height <= nav.y + 1.0
        }
        // Browsing the nested card can chain a real wheel into the outer list;
        // sample the actual map and its layout parent together after it settles.
        val selectedMap = stablePhoneMapFrame()
        val placeId = checkNotNull(phonePreview.getAttribute("id")).removePrefix("explore-marker-preview-")
        val disclosure = phonePreview.locator("[id='explore-preview-impact-$placeId']")
        disclosure.waitFor()
        page.waitForCondition {
            val card = phonePreview.boundingBox() ?: return@waitForCondition false
            val button = disclosure.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            button.y >= card.y - 1.0 &&
                button.y + button.height <= minOf(card.y + card.height, nav.y) + 1.0
        }
        captureEvidence("explore-marker-preview-phone-dark")
        val navTop = checkNotNull(navigation.boundingBox()).y
        disclosure.clickCompose(bottomInset = requireNotNull(page.viewportSize()).height - navTop + 1.0, requireWholeBounds = true)
        val impactDialog = page.locator("[id='explore-preview-impact-dialog-$placeId']")
        assertThat(impactDialog).isVisible()
        val sides = impactDialog.locator("[id^='checkin-side-']")
        val italy = sides.filter(Locator.FilterOptions().setHasText("Italy"))
        italy.waitFor()
        assertTrue(sides.count() >= 2, "A transboundary attraction must show individual country sides")
        val sideId = checkNotNull(italy.getAttribute("id")).removePrefix("checkin-side-")
        val prediction = page.waitForResponse({ response ->
            response.ok() && response.request().method() == "POST" &&
                response.url().endsWith("/api/v1/achievements/place-impact") &&
                response.request().postData()?.contains(sideId) == true
        }) { italy.clickCompose(requireWholeBounds = true) }
        val payload = com.google.gson.JsonParser.parseString(prediction.text()).asJsonObject
        val selected = payload.getAsJsonArray("places").single().asJsonObject
        assertEquals(placeId, selected.get("placeId").asString)
        assertEquals(listOf(sideId), selected.getAsJsonArray("selectedCountrySideIds").map { it.asString })
        assertThat(italy).hasAttribute("aria-checked", "true")
        val delta = payload.getAsJsonObject("travelPoints").get("totalDelta")
        if (delta != null && !delta.isJsonNull) {
            assertThat(impactDialog.locator("[id='explore-preview-impact-tp-$placeId']")).hasText("+${delta.asInt} TP")
        } else {
            assertThat(impactDialog).containsText("Some rewards can’t be estimated yet")
            val known = payload.getAsJsonObject("travelPoints").get("entityDelta")
            if (known != null && !known.isJsonNull) {
                assertThat(impactDialog.locator("[id='explore-preview-impact-tp-$placeId']")).hasText("+${known.asInt} TP (without trophies)")
            }
        }
        val trophies = payload.getAsJsonArray("newlyUnlockedTrophyTiers")
        assertTrue(trophies.size() > 0, "The fixture must exercise the unlocked trophy presentation")
        trophies.forEach { entry ->
            val trophy = entry.asJsonObject
            val family = trophy.get("familyId").asString
            val tier = trophy.get("tier").asString
            val row = impactDialog.locator("[id='explore-preview-impact-trophy-$family-$tier']")
            assertThat(row).isVisible()
            assertThat(row.locator("[id='rarity-badge-${tier.lowercase()}']")).hasCount(1)
            assertTrue(!row.innerText().contains(" · "), "Rarity should be represented by its accessible glyph, not a trailing text label")
        }
        captureEvidence("explore-place-impact-phone-dark", stable = true)
        impactDialog.locator("[id='explore-preview-impact-close-$placeId']").clickCompose(requireWholeBounds = true)
        assertThat(impactDialog).hasCount(0)
        assertEquals(0, impactWrites, "Hypothetical impact must never record a visit")
        val beforeClose = stablePhoneMapFrame()
        assertPhoneMapLayoutUnchanged(selectedMap, beforeClose)
        val previewClose = phonePreview.locator("[id^='explore-preview-close-']")
        val closeBounds = checkNotNull(previewClose.boundingBox())
        val dockTop = checkNotNull(navigation.boundingBox()).y
        assertTrue(closeBounds.x >= 0.0 && closeBounds.x + closeBounds.width <= requireNotNull(page.viewportSize()).width &&
            closeBounds.y >= 0.0 && closeBounds.y + closeBounds.height <= dockTop,
            "Close must be physically framed without another list wheel")
        previewClose.clickCompose(bottomInset = requireNotNull(page.viewportSize()).height - dockTop,
            requireWholeBounds = true, minimumStableMillis = 350L)
        phonePreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val plainMap = stablePhoneMapFrame()
        assertPhoneMapLayoutUnchanged(selectedMap, plainMap)
        assertEquals(beforeClose.mapY, plainMap.mapY, 1.0, "Closing a place without a list wheel must not scroll the map")
        assertEquals(beforeClose.mapX, plainMap.mapX, 1.0, "Closing a place without a list wheel must not shift the map")

        // Now explicitly collapse HALF to PEEK through the actual sheet control.
        // The taller map must still support the original floating-card geometry;
        // neither the map nor its controls may be pushed out of the viewport.
        page.locator("#explore-sheet-collapse").clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#explore-sheet-collapse")).hasCount(0)
        phoneMap.requireFramedExploreMap()
        page.waitForCondition { (phoneMap.boundingBox()?.height ?: 0.0) >= 340.0 }
        val tallBefore = checkNotNull(phoneMap.boundingBox())
        page.locator("#explore-map-art-sight-matterhorn").clickCompose(
            requireWholeBounds = true, minimumStableMillis = 350L,
        )
        phonePreview.waitFor()
        page.waitForCondition {
            val card = phonePreview.boundingBox() ?: return@waitForCondition false
            val control = zoom.boundingBox() ?: return@waitForCondition false
            val map = phoneMap.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            map.height >= 340.0 && card.height > 0.0 &&
                card.y >= control.y + control.height - 1.0 && card.y + card.height <= map.y + map.height + 1.0 &&
                card.x >= map.x - 1.0 && card.x + card.width <= map.x + map.width + 1.0 &&
                card.width >= map.width - 16.0 && card.y + card.height <= nav.y + 1.0
        }
        val tallSelected = checkNotNull(phoneMap.boundingBox())
        assertEquals(tallBefore.y, tallSelected.y, 1.0, "The floating card must not move the tall map")
        assertEquals(tallBefore.height, tallSelected.height, 1.0, "The floating card must not resize the tall map")
        phonePreview.locator("[id^='explore-preview-close-']").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        phonePreview.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        val tallAfter = checkNotNull(phoneMap.boundingBox())
        assertEquals(tallBefore.y, tallAfter.y, 1.0)
        assertEquals(tallBefore.height, tallAfter.height, 1.0)
        // The PEEK sheet is deliberately docked flush above bottom navigation.
        // Unlike a scrolling row, its full 48dp button can end exactly at the
        // unobscured list edge; requiring arbitrary extra gutter causes endless
        // wheel events over the map without ever moving this control.
        val expandPeek = page.locator("#explore-sheet-expand")
        val dock = page.locator("#main-bottom-navigation")
        val dockFrame = checkNotNull(dock.boundingBox())
        val expansionFrame = expandPeek.requireStablePaintedBounds(
            verticalInset = 0.0,
            browserBottomInset = requireNotNull(page.viewportSize()).height - dockFrame.y,
            minimumTargetHeight = 48.0,
        )
        assertThat(expandPeek).isEnabled()
        val qualified = page.locator("#explore-sheet-expand, #main-scroll-list, #main-bottom-navigation")
            .evaluateAll("""(nodes, expected) => {
                const rect = id => {
                    const matches = nodes.filter(n => n.id === id && n.isConnected && n.getClientRects().length);
                    return matches.length === 1 ? matches[0].getBoundingClientRect() : null;
                };
                const t = rect('explore-sheet-expand'), p = rect('main-scroll-list'), d = rect('main-bottom-navigation');
                return !!t && !!p && !!d && t.width >= 48 && t.height >= 48 &&
                    [t.x,t.y,t.width,t.height].every((v,i) => Math.abs(v-expected[i]) < 1) &&
                    t.left >= p.left && t.right <= p.right && t.top >= p.top &&
                    t.bottom <= p.bottom && t.bottom <= d.top;
            }""", listOf(expansionFrame.x, expansionFrame.y, expansionFrame.width, expansionFrame.height))
        assertTrue(qualified == true, "The complete painted PEEK button must remain above the actual navigation dock")
        page.mouse().click(expansionFrame.x + expansionFrame.width / 2.0, expansionFrame.y + expansionFrame.height / 2.0)
        page.locator("#explore-sheet-collapse").waitFor()
        page.waitForCondition { (phoneMap.boundingBox()?.height ?: 0.0) in 150.0..339.0 }
        openGaudiComponents()
        val serialPreview = page.locator("[id^='explore-marker-preview-']").filter(
            Locator.FilterOptions().setHasText("Sagrada"),
        )
        serialPreview.scrollComposeInMainList()
        val openDetails = serialPreview.locator("[id^='explore-preview-open-']")
        val components = serialPreview.locator("[id^='explore-preview-components-']")
        page.waitForCondition {
            val card = serialPreview.boundingBox() ?: return@waitForCondition false
            val button = openDetails.boundingBox() ?: return@waitForCondition false
            val label = components.boundingBox() ?: return@waitForCondition false
            val nav = navigation.boundingBox() ?: return@waitForCondition false
            button.width >= 47.0 && button.height >= 47.0 && button.y >= card.y - 1.0 &&
                button.y + button.height <= card.y + card.height + 1.0 &&
                label.y >= card.y - 1.0 && label.y + label.height <= card.y + card.height + 1.0 &&
                card.y + card.height <= nav.y + 1.0
        }
        captureEvidence("explore-serial-components-phone-dark")

        val parentId = checkNotNull(serialPreview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertEquals(wideParentId, parentId, "Wide and phone selection must expose the same canonical serial parent")
        assertEquals("explore-preview-open-$parentId", openDetails.getAttribute("id"))
        // The text itself opens the card. Other flows exercise the dedicated arrow.
        components.tapCompose(bottomInset = 88.0)
        page.waitForCondition { page.url().endsWith("#/explore/$parentId") }
        page.locator("#entity-name").filter(Locator.FilterOptions().setHasText("Sagrada")).waitFor()
        page.locator("#entity-back").tapCompose(bottomInset = 88.0)
        page.waitForCondition { page.url().endsWith("#/explore") }
        serialPreview.waitFor()
        assertEquals("explore-marker-preview-$parentId", serialPreview.getAttribute("id"))
    }

    @Test
    @Tag("smoke")
    fun `responsive Explore keeps one native search owner across repeated layout changes`() = withFailureArtifact {
        resetDemoTravelData()
        val search = page.locator("#explore-omni-search")
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore")
        var previousQuery: String? = null
        var previousViewportWidth: Int? = null
        var previousLayout: List<Double>? = null
        for ((width, height, query) in listOf(
            Triple(1440, 1000, "Sagrada"),
            Triple(390, 844, "Matterhorn"),
            Triple(1100, 900, "Sagrada"),
            Triple(1440, 1000, "Matterhorn"),
            Triple(390, 844, "Sagrada"),
        )) {
            page.setViewportSize(width, height)
            val phoneToolbar = page.locator("#explore-phone-toolbar")
            // Compose's accessibility mirror can briefly retain the retired toolbar during resize.
            // Wait for the actual new layout and exactly one native owner, not a first/nth match.
            var lastFrame: List<Double>? = null
            var stableFrames = 0
            page.waitForCondition({
                val frame = (page.evaluate("""() => new Promise(resolve => requestAnimationFrame(() => {
                    const roots = [document], search = [], toolbars = [], lists = [], owners = [], labelled = [];
                    for (let i = 0; i < roots.length; i++) {
                        for (const node of roots[i].querySelectorAll('*')) {
                            if (node.shadowRoot) roots.push(node.shadowRoot);
                            if (node.id === 'explore-omni-search') search.push(node);
                            if (node.id === 'explore-phone-toolbar') toolbars.push(node);
                            if (node.id === 'main-scroll-list') lists.push(node);
                            if (node instanceof HTMLInputElement && node.getAttribute('aria-label') === 'Search sights and UNESCO places') {
                                labelled.push(node);
                                if (!node.disabled && node.getAttribute('aria-hidden') !== 'true') owners.push(node);
                            }
                        }
                    }
                    const nativeIds = search.filter(node => node instanceof HTMLInputElement);
                    const result = [nativeIds.length, owners.length, toolbars.length, labelled.length];
                    const box = node => { const r = node.getBoundingClientRect(); return [r.x, r.y, r.width, r.height]; };
                    const valid = rect => rect[2] > 0 && rect[3] > 0;
                    if (innerWidth === $width && innerHeight === $height && search.length === 1 && owners.length === 1
                        && labelled.length === 1 && search[0] === owners[0] && lists.length === 1 && toolbars.length <= 1) {
                        const layout = box(lists[0]), editor = box(search[0]);
                        const toolbar = toolbars.length === 1 ? box(toolbars[0]) : [];
                        if (valid(layout) && valid(editor) && (!toolbar.length || valid(toolbar))
                            && editor[0] >= 0 && editor[1] >= 0 && editor[0] + editor[2] <= innerWidth + 1
                            && editor[1] + editor[3] <= innerHeight + 1) result.push(...layout, ...editor, ...toolbar);
                    }
                    resolve(result);
                }))""") as List<*>).map { (it as Number).toDouble() }
                assertTrue(frame[0] <= 1 && frame[1] <= 1, "Resize exposed multiple native search owners: $frame")
                // At 1100 CSS px, the 96dp rail and 40dp list padding leave 964dp, still desktop.
                val expectedToolbar = if (width == 390) 1.0 else 0.0
                val geometry = frame.drop(4)
                val newLayout = geometry.take(4)
                fun same(a: List<Double>, b: List<Double>): Boolean =
                    a.size == b.size && a.zip(b).all { (x, y) -> kotlin.math.abs(x - y) < 1.0 }
                val remeasured = previousViewportWidth == null || previousViewportWidth == width ||
                    previousLayout?.let { !same(it, newLayout) } == true
                val settled = geometry.size >= 8 && frame[2] == expectedToolbar && frame[3] == 1.0 && remeasured
                stableFrames = if (settled && lastFrame?.let { same(it, geometry) } == true) stableFrames + 1 else if (settled) 1 else 0
                lastFrame = geometry.takeIf { settled }
                if (stableFrames >= 3) {
                    previousLayout = newLayout
                    previousViewportWidth = width
                    true
                } else false
            }, Page.WaitForConditionOptions().setTimeout(5000.0))
            if (width == 390) {
                assertThat(phoneToolbar).hasCount(1)
                assertThat(phoneToolbar).isVisible()
            }
            if (width != 390) assertThat(phoneToolbar).hasCount(0)
            assertThat(page.locator("input[aria-label='Search sights and UNESCO places']")).hasCount(1)
            assertThat(search).hasCount(1)
            assertThat(search).isVisible()
            assertThat(search).isEnabled()
            assertThat(search).hasAttribute("aria-label", "Search sights and UNESCO places")
            previousQuery?.let { assertThat(search).hasValue(it) }
            // No .first(), retry or arbitrary delay: the actual pointer/keyboard
            // helper must always resolve exactly one native editor during resize.
            page.fillCompose("Search sights and UNESCO places", query)
            assertThat(search).hasCount(1)
            assertThat(search).hasValue(query)
            previousQuery = query
            if (query == "Matterhorn") {
                // The curated catalogue has a canonical entity ID; use the already
                // proven art marker rather than inventing a list-row identity.
                assertThat(page.locator("#explore-map-art-sight-matterhorn")).isVisible()
            } else {
                val basilica = page.locator("[id='explore-result-sight:sagrada-familia'], " +
                    "[id^='explore-result-sight:sagrada-familia-art-ready-']")
                assertThat(basilica).containsText("Sagrada Família Basilica")
            }
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone expanded Explore results expose the first place above navigation and open it`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")

        val list = page.locator("#explore-place-list")
        val row = list.locator("[id^='explore-result-']").first()
        val map = page.locator("#explore-sight-map")
        val expand = page.locator("#explore-sheet-expand")
        val nav = page.locator("#navigation-explore")
        // The real phone starts in HALF, with both a map and the first search result in the list.
        map.waitFor()
        page.locator("#explore-sheet-collapse").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(row).containsText("Matterhorn")
        expand.clickComposeInMainList()
        map.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        expand.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))

        val open = row.locator("[id^='explore-place-open-']")
        val id = java.util.UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-"))
        val viewport = page.locator("#main-scroll-list")
        val navBounds = checkNotNull(nav.boundingBox())
        // Scroll using the ordinary canvas interaction, not a DOM override. Assert
        // full actual row bounds, not only visibility of the mirrored semantics node.
        val inset = checkNotNull(page.viewportSize()).height - navBounds.y
        row.scrollComposeIntoView(bottomInset = inset)
        val frame = checkNotNull(viewport.boundingBox())
        val bounds = checkNotNull(row.boundingBox())
        val navTop = checkNotNull(nav.boundingBox()).y
        assertTrue(bounds.height > 0 && bounds.y >= frame.y - 1 &&
            bounds.y + bounds.height <= minOf(frame.y + frame.height, navTop) + 1,
            "The complete first result must fit in the scroll viewport above navigation")
        captureEvidence("explore-expanded-results-phone-dark")

        // Tap the existing Open place affordance without another scroll which could
        // hide a clipped or obscured button after the measured layout.
        val button = checkNotNull(open.boundingBox())
        val currentRow = checkNotNull(row.boundingBox())
        assertTrue(button.height >= 47 && button.y >= currentRow.y - 1 &&
            button.y + button.height <= currentRow.y + currentRow.height + 1 &&
            button.y + button.height <= checkNotNull(nav.boundingBox()).y + 1,
            "Open place must be a complete, unobscured touch target")
        page.mouse().click(button.x + button.width / 2, button.y + button.height / 2)
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val destination = page.locator("#entity-name")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(destination).hasText("Matterhorn")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-back")).isVisible()
        page.waitForCondition {
            val title = destination.boundingBox() ?: return@waitForCondition false
            val viewportHeight = requireNotNull(page.viewportSize()).height.toDouble()
            title.height > 0 && title.y >= 0 && title.y + title.height <= viewportHeight + 1
        }
        captureEvidence("explore-expanded-result-detail-phone-dark")
    }

    @Test
    @Tag("smoke")
    fun `Explore retries a failed marker detail without leaving the selected preview`() = withFailureArtifact {
        resetDemoTravelData()
        val detailRoute = "**/api/v1/entities/*"
        var detailRequests = 0
        var injectedFailure: String? = null
        page.route(detailRoute) { route ->
            if (++detailRequests == 1) {
                injectedFailure = "503 GET ${route.request().url()}"
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
            } else {
                route.resume()
            }
        }
        try {
            val preview = openMatterhornMarkerPreview()
            val retry = preview.locator("[id^='explore-preview-retry-']")
            retry.waitFor()
            assertEquals(1, detailRequests)
            val failure = checkNotNull(injectedFailure)
            page.waitForCondition { failure in serverErrorResponses }
            assertTrue(serverErrorResponses.remove(failure))
            consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")

            page.waitForResponse({ response -> response.ok() && "503 GET ${response.url()}" == failure }) {
                retry.clickCompose()
            }
            retry.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            preview.waitFor()
            assertEquals(2, detailRequests)
            assertTrue(page.url().endsWith("#/explore"))
        } finally {
            page.unroute(detailRoute)
        }
    }

    private fun assertMatterhornExperiencePills(preview: Locator, checkList: Boolean) {
        // The real catalogue uses the canonical GeoEntity ID, not the artwork key
        // (e.g. sight:matterhorn). Match the selected preview and list row by identity.
        val id = checkNotNull(preview.getAttribute("id")).removePrefix("explore-marker-preview-")
        assertTrue(id.isNotBlank())
        val pills = preview.locator("[id^='explore-preview-experience-$id-pill-']")
        val journey = preview.locator("[id='explore-preview-experience-$id-pill-world_journey']")
        if (!checkList) {
            // The new impact disclosure is intentionally above supplementary
            // pills in the bounded phone marker card. Scroll its actual content,
            // not the map or outer list, then return to the disclosure.
            val card = checkNotNull(preview.boundingBox())
            page.mouse().move(card.x + card.width / 2.0, card.y + card.height * 0.75)
            page.mouse().wheel(0.0, 180.0)
            page.waitForCondition {
                val box = if (journey.count() > 0) journey.boundingBox() else null
                val frame = preview.boundingBox()
                box != null && frame != null && box.y >= frame.y - 1.0 &&
                    box.y + box.height <= frame.y + frame.height + 1.0
            }
        }
        assertThat(journey).isVisible()
        assertTrue(pills.count() in 1..2)
        if (checkList) {
            val row = page.locator("#explore-place-list [id='explore-result-$id'], #explore-place-list [id^='explore-result-$id-art-ready-']")
            assertThat(row).containsText("Matterhorn")
            // The clickable result row merges its descendants into one accessible node.
            // Compare the actual rendered pill vocabulary with the independently tagged marker pills.
            val labels = listOf("Worth a journey", "Major detour", "Book ahead", "Crowded peak", "Best now")
            val markerCopy = listOfNotNull(preview.textContent(), preview.getAttribute("aria-label")).joinToString(" ")
            val rowCopy = listOfNotNull(row.textContent(), row.getAttribute("aria-label")).joinToString(" ")
            val markerLabels = labels.filter { it in markerCopy }
            assertTrue(markerLabels.size in 1..2 && "Worth a journey" in markerLabels)
            assertEquals(markerLabels, labels.filter { it in rowCopy }, "List and marker must expose identical compact experience pills")
        } else {
            val frame = checkNotNull(preview.boundingBox())
            page.mouse().move(frame.x + frame.width / 2.0, frame.y + frame.height * 0.75)
            page.mouse().wheel(0.0, -600.0)
        }
    }

    private data class PhoneMapFrame(
        val mapX: Double, val mapY: Double, val mapWidth: Double, val mapHeight: Double,
        val hostX: Double, val hostY: Double,
    )

    /** The real phone sheet and its map are measured in a single browser layout snapshot. */
    private fun stablePhoneMapFrame(): PhoneMapFrame {
        val nodes = page.locator("#explore-sight-map, #explore-phone-sheet-host")
        var anchor: PhoneMapFrame? = null
        var stableSince = 0L
        var result: PhoneMapFrame? = null
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val values = nodes.evaluateAll("""nodes => {
                const maps = nodes.filter(n => n.id === 'explore-sight-map');
                const hosts = nodes.filter(n => n.id === 'explore-phone-sheet-host');
                if (maps.length !== 1 || hosts.length !== 1 || !maps[0].isConnected || !hosts[0].isConnected) return null;
                const m = maps[0].getBoundingClientRect(), h = hosts[0].getBoundingClientRect();
                const values = [m.x,m.y,m.width,m.height,h.x,h.y];
                return m.width > 0 && m.height > 0 && h.width > 0 && h.height > 0 &&
                    values.every(Number.isFinite) ? values : null;
            }""") as? List<*>
            if (values == null || values.size != 6) {
                anchor = null
                return@waitForCondition false
            }
            val (mx, my, mw, mh, hx) = values.map { (it as Number).toDouble() }
            val frame = PhoneMapFrame(mx, my, mw, mh, hx, (values[5] as Number).toDouble())
            val before = anchor
            if (before == null || listOf(
                    frame.mapX - before.mapX, frame.mapY - before.mapY,
                    frame.mapWidth - before.mapWidth, frame.mapHeight - before.mapHeight,
                    frame.hostX - before.hostX, frame.hostY - before.hostY,
                ).any { kotlin.math.abs(it) >= 1.0 }) {
                anchor = frame
                stableSince = System.nanoTime()
                return@waitForCondition false
            }
            result = frame
            System.nanoTime() - stableSince >= 350_000_000L
        }
        return checkNotNull(result)
    }

    private fun assertPhoneMapLayoutUnchanged(before: PhoneMapFrame, after: PhoneMapFrame) {
        assertEquals(before.mapWidth, after.mapWidth, 1.0, "Selecting a place must not resize the phone map width")
        assertEquals(before.mapHeight, after.mapHeight, 1.0, "Selecting a place must not resize the phone map height")
        assertEquals(before.mapX - before.hostX, after.mapX - after.hostX, 1.0, "Selecting a place must not move the phone map horizontally in its sheet")
        assertEquals(before.mapY - before.hostY, after.mapY - after.hostY, 1.0, "Selecting a place must not move the phone map vertically in its sheet")
    }

    private fun openMatterhornMarkerPreview(verifyPhoneMapNoMove: Boolean = false): Locator {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        val map = page.locator("#explore-sight-map")
        if (checkNotNull(page.viewportSize()).width >= 840) {
            // The normal desktop map and list must fit without scrolling inside
            // the interactive map, at both compact-wide and regular desktop sizes.
            val main = page.locator("#main-scroll-list")
            val list = page.locator("#explore-place-list")
            page.waitForCondition {
                val frame = main.boundingBox() ?: return@waitForCondition false
                val m = map.boundingBox() ?: return@waitForCondition false
                val l = list.boundingBox() ?: return@waitForCondition false
                val bottom = minOf(frame.y + frame.height, checkNotNull(page.viewportSize()).height.toDouble()) - 8.0
                m.height >= 320 && m.y >= frame.y + 8.0 && m.y + m.height <= bottom &&
                    m.x >= frame.x && m.x + m.width <= frame.x + frame.width &&
                    l.y >= frame.y && l.y + l.height <= bottom && l.x >= frame.x && l.x + l.width <= frame.x + frame.width
            }
        } else map.requireFramedExploreMap()
        val before = if (verifyPhoneMapNoMove) stablePhoneMapFrame() else null
        page.locator("#explore-map-art-sight-matterhorn").clickCompose(
            requireWholeBounds = true, minimumStableMillis = 350L,
        )
        val preview = page.locator("[id^='explore-marker-preview-']").filter(
            Locator.FilterOptions().setHasText("Matterhorn"),
        )
        preview.waitFor()
        if (before != null) {
            val after = stablePhoneMapFrame()
            assertPhoneMapLayoutUnchanged(before, after)
            assertEquals(before.mapX, after.mapX, 1.0, "Physical marker selection must not scroll the map horizontally")
            assertEquals(before.mapY, after.mapY, 1.0, "Physical marker selection must not scroll the map vertically")
        }
        assertTrue(page.url().endsWith("#/explore"))
        return preview
    }

    private fun openGaudiComponents() {
        // The curated Sagrada Família row owns UNESCO property 320 and its component points.
        // Search the published catalogue label, not a secondary UNESCO source title.
        page.fillCompose("Search countries, cities, sights or airports", "Sagrada")
        val exactBasilica = page.locator("[id^='explore-result-sight:sagrada-familia']")
        assertThat(exactBasilica).containsText("Sagrada Família Basilica")
        // The scored basilica and the seven-part World Heritage property can share a cluster.
        // Narrow by UNESCO before clicking the original serial-property marker on the map.
        val unescoToggle = page.locator("#explore-unesco-filter-toggle")
        val openedPhoneFilters = unescoToggle.count() == 0
        if (openedPhoneFilters) {
            page.locator("#explore-filter-toggle").clickComposeInMainList()
        }
        unescoToggle.clickComposeInMainList()
        if (openedPhoneFilters) {
            page.locator("#explore-filter-toggle").clickComposeInMainList()
        }
        page.locator("#unesco-kind-cultural").clickComposeInMainList()
        assertThat(exactBasilica).hasCount(0)
        val item = page.locator("#explore-map-art-sight-sagrada-familia, #explore-map-art-unesco-0320, " +
            "#explore-map-art-unesco-320, [id^='explore-map-node-'][aria-label^='Sagrada']").first()
        item.clickCompose()
        val preview = page.locator("[id^='explore-marker-preview-']").filter(
            Locator.FilterOptions().setHasText("Sagrada"),
        )
        preview.waitFor()
        assertThat(preview.locator("[id^='explore-preview-meta-']")).hasCount(0)
        val pins = page.locator("[id^='explore-component-']")
        val zoom = page.locator("#explore-map-zoom-in")
        // A single search result normally arrives at close zoom; cover a wider initial camera too.
        for (step in 0 until 8) {
            if (pins.count() > 0) break
            zoom.clickCompose()
        }
        pins.first().waitFor()
        val map = page.locator("#explore-sight-map")
        map.requireFramedExploreMap()
        val phone = checkNotNull(page.viewportSize()).width < 520
        val selectedPhoneMap = if (phone) {
            // The caller has physically expanded PEEK back to HALF. On this short map
            // the serial parent must hang BELOW the map, exactly like the Matterhorn
            // card: floating here would cover both the parent and its component pins.
            // The taller PEEK floating-card contract is independently asserted above.
            val navigation = page.locator("#navigation-explore")
            assertThat(page.locator("#explore-sheet-collapse")).isVisible()
            page.waitForCondition {
                val mapBox = map.boundingBox() ?: return@waitForCondition false
                val cardBox = preview.boundingBox() ?: return@waitForCondition false
                val control = zoom.boundingBox() ?: return@waitForCondition false
                val nav = navigation.boundingBox() ?: return@waitForCondition false
                val gap = cardBox.y - (mapBox.y + mapBox.height)
                mapBox.height in 150.0..339.0 && gap in -1.0..16.0 &&
                    cardBox.y >= control.y + control.height - 1.0 &&
                    cardBox.x >= mapBox.x - 1.0 && cardBox.x + cardBox.width <= mapBox.x + mapBox.width + 1.0 &&
                    cardBox.width >= mapBox.width - 16.0 && cardBox.height > 0.0 &&
                    cardBox.y + cardBox.height <= nav.y + 1.0
            }
            stablePhoneMapFrame()
        } else null

        // A settling camera can dispose a previously visible Compose node. Resolve
        // the exposed pin and its actual pointer coordinates together on each frame.
        data class ExposedPin(val id: String, val x: Double, val y: Double, val label: String?)
        fun exposedPin(): ExposedPin? {
            val card = preview.boundingBox() ?: return null
            val frame = map.boundingBox() ?: return null
            val hit = pins.evaluateAll(
                """(nodes, bounds) => {
                    const [left, top, right, bottom, mapLeft, mapTop, mapRight, mapBottom] = bounds;
                    for (const pin of nodes) {
                        const box = pin.getBoundingClientRect();
                        const x = box.x + box.width / 2, y = box.y + box.height / 2;
                        if (box.width > 0 && box.height > 0 && x > 0 && x < innerWidth &&
                            y > 0 && y < innerHeight &&
                            x > mapLeft && x < mapRight && y > mapTop && y < mapBottom &&
                            (x < left || x > right || y < top || y > bottom)) return [pin.id, x, y, pin.getAttribute('aria-label')];
                    }
                    return null;
                }""".trimIndent(),
                listOf(card.x, card.y, card.x + card.width, card.y + card.height,
                    // Phone map controls occupy the top row and would take the pointer first.
                    frame.x, frame.y + if (phone) 54.0 else 0.0, frame.x + frame.width, frame.y + frame.height),
            ) as? List<*> ?: return null
            return ExposedPin(hit[0] as String, (hit[1] as Number).toDouble(), (hit[2] as Number).toDouble(), hit[3] as? String)
        }
        if (!phone && exposedPin() == null) {
            // The desktop card remains an overlay; retain the real drag if a point is hidden there.
            val box = checkNotNull(map.boundingBox())
            val x = box.x + box.width * 0.4
            val y = box.y + box.height * 0.18
            page.mouse().move(x, y)
            page.mouse().down()
            page.mouse().move(x, y - 45)
            page.mouse().up()
        }
        val expectedParent = checkNotNull(preview.getAttribute("id"))
        var previous: ExposedPin? = null
        var stableFrames = 0
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
            val current = exposedPin()
            val old = previous
            stableFrames = if (current != null && old != null && current.id == old.id && current.label == old.label &&
                kotlin.math.abs(current.x - old.x) < 1.0 && kotlin.math.abs(current.y - old.y) < 1.0
            ) stableFrames + 1 else 0
            previous = current
            stableFrames >= 3
        }
        val point = checkNotNull(previous)
        // Pins preserve the parent preview. Tapping the card opens the parent detail.
        val parentId = expectedParent.removePrefix("explore-marker-preview-")
        assertTrue(point.id.startsWith("explore-component-$parentId-"))
        val componentNumber = point.id.substringAfterLast('-').toInt() + 1
        val componentLabel = checkNotNull(point.label) { "Sampled component ${point.id} must have an accessible label" }
        assertTrue(
            componentLabel.startsWith("Sagrada") && componentLabel.endsWith("location $componentNumber of 7"),
            "The screen reader must distinguish the selected component: $componentLabel",
        )
        if (phone) {
            page.touchscreen().tap(point.x, point.y)
        } else {
            page.mouse().click(point.x, point.y)
        }
        preview.waitFor()
        assertEquals(expectedParent, preview.getAttribute("id"))
        assertEquals(1, page.locator("[id^='explore-marker-preview-']").count())
        assertTrue(page.url().endsWith("#/explore"))
        if (selectedPhoneMap != null) {
            val after = stablePhoneMapFrame()
            assertPhoneMapLayoutUnchanged(selectedPhoneMap, after)
            assertEquals(selectedPhoneMap.mapX, after.mapX, 1.0, "A serial component tap must not scroll the map horizontally")
            assertEquals(selectedPhoneMap.mapY, after.mapY, 1.0, "A serial component tap must not scroll the map vertically")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `tapping a drawn Explore cluster drills down without losing the map artwork on a phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        val map = page.locator("#explore-sight-map")
        map.waitFor()
        val viewport = requireNotNull(page.viewportSize())
        assertEquals(390, viewport.width)
        assertEquals(844, viewport.height)
        val nav = page.locator("#main-bottom-navigation")
        val list = page.locator("#explore-place-list")
        val rows = list.locator("[id^='explore-result-']")
        assertThat(nav).isVisible()
        rows.first().waitFor()
        fun assertTenCompactRows() {
            // The accessibility DOM can lag the Compose layout. Wait for actual full
            // row geometry, not just mounted/visible nodes; do not scroll to pass.
            page.waitForCondition {
                val n = nav.boundingBox() ?: return@waitForCondition false
                val pane = list.boundingBox() ?: return@waitForCondition false
                if (rows.count() < 10) return@waitForCondition false
                (0 until 10).all { index ->
                    rows.nth(index).boundingBox()?.let { b ->
                        b.height >= 39.5 && b.width >= viewport.width * .8 &&
                            b.y >= pane.y - .5 && b.y + b.height <= minOf(n.y, pane.y + pane.height) + .5
                    } == true
                }
            }
        }
        assertTenCompactRows()
        prepareSignatureEvidence(map)
        assertThat(page.locator("#explore-pins-visited")).isVisible()
        page.locator("#explore-pins-all").clickComposeInMainList()
        assertTenCompactRows()
        val readyClusters = page.locator("[id^='explore-map-cluster-art-']")
        fun targetCluster(wantedId: String? = null): Locator? {
            val viewport = requireNotNull(page.viewportSize())
            val m = map.boundingBox() ?: return null
            val obstruction = page.locator(
                "#explore-pins-all, #explore-pins-visited, #explore-flight-mode, " +
                    "#explore-map-zoom-in, #explore-map-zoom-out, #explore-map-reset"
            ).all().mapNotNull { it.boundingBox() }
            return readyClusters.all().firstOrNull { candidate ->
                if (wantedId != null && candidate.getAttribute("id") != wantedId) return@firstOrNull false
                val b = candidate.boundingBox() ?: return@firstOrNull false
                val x = b.x + b.width / 2
                val y = b.y + b.height / 2
                // Require the full accessible marker inside the actual drawn map
                // and exclude the real controls, not an arbitrary top strip.
                b.width >= 42 && b.height >= 42 && b.x >= m.x && b.x + b.width <= m.x + m.width &&
                    b.y >= m.y && b.y + b.height <= m.y + m.height &&
                    y > 0 && y < viewport.height - 100 &&
                    obstruction.none { c -> x >= c.x - 4 && x <= c.x + c.width + 4 &&
                        y >= c.y - 4 && y <= c.y + c.height + 4 }
            }
        }
        // A geometry failure must identify what was actually mounted before any touch.
        try {
            page.waitForCondition { targetCluster() != null }
        } catch (failure: com.microsoft.playwright.TimeoutError) {
            System.err.println("Cluster candidates: map=${map.boundingBox()}, " +
                readyClusters.all().take(12).map { it.getAttribute("id") to it.boundingBox() })
            throw failure
        }
        val clusterId = checkNotNull(checkNotNull(targetCluster()).getAttribute("id"))
        val cluster = page.locator("[id='$clusterId']")
        val key = clusterId.removePrefix("explore-map-cluster-art-")
        val previousZoom = key.substringBefore('/').toInt()
        val topArtwork = key.substringAfter(':')
        assertTrue(cluster.getAttribute("aria-label")?.startsWith("Cluster of ") == true)
        captureEvidence("explore-miniature-cluster-phone-dark", stable = true)

        val target = checkNotNull(targetCluster(clusterId)?.boundingBox()) {
            "The original cluster must still be physically touchable after capturing evidence."
        }
        page.touchscreen().tap(target.x + target.width / 2, target.y + target.height / 2)
        cluster.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.waitForCondition {
            page.locator("[id='explore-map-art-$topArtwork']").count() != 0 ||
                (page.locator("[id^='explore-map-cluster-art-'], [id^='explore-map-overlap-art-']")
                    .evaluateAll("nodes => nodes.map(n => n.id)") as List<*>).any { value ->
                    val id = value.toString()
                    val child = id.removePrefix("explore-map-cluster-art-").removePrefix("explore-map-overlap-art-")
                    (child.substringBefore('/').toIntOrNull() ?: -1) > previousZoom
                }
        }
        captureEvidence("explore-miniature-cluster-drilldown-phone-dark", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `Explore map draws signature glyphs and opens the actual attraction`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        val marker = page.locator("#explore-map-art-sight-matterhorn")
        marker.waitFor()
        page.locator("#explore-sight-map").requireFramedExploreMap()
        captureEvidence("signature-explore-matterhorn-map-wide-dark")
        page.setViewportSize(390, 844)
        marker.waitFor()
        prepareSignatureEvidence(page.locator("#explore-sight-map"))
        captureEvidence("signature-explore-matterhorn-map-phone-dark")
        page.locator("#explore-sheet-expand").clickComposeAndDismiss()
        page.locator("#explore-sight-map").waitFor(
            Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        )
        page.locator("#explore-sheet-collapse").clickCompose()
        page.locator("#explore-sheet-expand").waitFor()
        page.locator("#explore-sight-map").waitFor()
        marker.waitFor()
        marker.clickCompose()
        page.locator("[id^='explore-preview-open-']").clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        page.locator("#entity-place-art-ready-ghost").waitFor()
        page.locator("#entity-name").filter(Locator.FilterOptions().setHasText("Matterhorn")).waitFor()
        // Verify map-to-detail return independently of deep screenshot scrolling.
        page.locator("#entity-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/explore") }
        page.locator("#explore-omni-search").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-omni-search"))
            .hasValue("Matterhorn")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone bulk Want undo keeps place action state and detail consistent`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        // The header can mount and then move as the catalogue inserts the map controls.
        // Establish a real result before targeting the final mobile layout.
        page.locator("[id^='explore-result-']").first().waitFor()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        val fullList = page.locator("#explore-toggle-map")
        fullList.clickComposeInMainList()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()
        page.fillCompose("Search sights and UNESCO places", "Machu Picchu")
        // The native editor accepts the keyboard input before the projected Compose list moves.
        assertThat(page.locator("#explore-counter-line")).containsText("of 2 everywhere")
        // The curated row may gain an art-ready suffix. Require both actual results
        // and no retained rows from the pre-search list before touching the sanctuary.
        val resultRows = page.locator("#explore-place-list [id^='explore-result-']")
        assertThat(resultRows).hasCount(2)
        assertThat(resultRows.filter(Locator.FilterOptions().setHasText("Machu Picchu"))).hasCount(2)
        assertThat(page.locator("#explore-place-list $CURATED_MACHU_PICCHU_RESULT")).containsText("Machu Picchu Citadel")
        val row = page.locator("#explore-place-list [id^='explore-result-']:not($CURATED_MACHU_PICCHU_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Machu Picchu"))
        assertThat(row.locator("[id^=explore-unesco-kind-]")).hasAccessibleName(java.util.regex.Pattern.compile("UNESCO · .+"))
        row.waitFor()
        val id = checkNotNull(row.getAttribute("id")).removePrefix("explore-result-").take(36)
        val want = page.locator("#explore-want-$id")
        want.waitFor()
        val before = want.getAttribute("aria-selected") == "true"
        fun captureWanted() {
            want.scrollComposeIntoView(bottomInset = 90.0)
            captureEvidence("explore-want-phone")
        }
        if (before) captureWanted()

        val select = page.locator("#explore-bulk-select")
        select.clickComposeInMainList()
        // The header toggle replaces the action row and inserts the selection toolbar.
        // Wait for that new layout before targeting the now-shorter checkbox row.
        val count = page.locator("#explore-bulk-count")
        count.waitFor()
        want.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(count).containsText("0")
        row.scrollComposeIntoView(bottomInset = 90.0)
        row.clickCompose(bottomInset = 90.0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(count).containsText("1")
        page.waitForCondition {
            row.getAttribute("aria-checked") == "true" || row.getAttribute("aria-selected") == "true"
        }
        assertTrue(want.isHidden(), "Individual actions must not compete with bulk selection")
        captureEvidence("explore-bulk-phone")
        val apply = page.locator(if (before) "#explore-bulk-clear" else "#explore-bulk-want")
        page.waitForCondition { apply.isEnabled() }
        apply.clickCompose(bottomInset = 90.0)
        val undo = page.locator("#explore-bulk-undo")
        undo.waitFor()
        page.waitForCondition { undo.isEnabled() && select.isEnabled() }
        select.clickComposeInMainList()
        count.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        want.waitFor()
        page.waitForCondition { want.isEnabled() && (want.getAttribute("aria-selected") == "true") != before }
        if (!before) captureWanted()
        // The Want marker changes optimistically. Verify the actual undo was accepted
        // before opening the detail and reloading the document to check persistence.
        val undoResponse = page.waitForResponse(
            { response ->
                val request = response.request()
                val body = request.postData().orEmpty()
                request.method() == "POST" && response.url().endsWith("/api/v1/sync/mutations") &&
                    body.contains("WANT_MUTATE") && body.contains(id) && body.contains("UNDO")
            },
            { undo.clickCompose(bottomInset = 90.0) },
        )
        assertTrue(undoResponse.ok(), "The server must accept the Undo request before reload")
        page.waitForCondition { want.isEnabled() && (want.getAttribute("aria-selected") == "true") == before }

        row.clickCompose(bottomInset = 90.0)
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        page.locator("#entity-mark-visited").waitFor()
        want.waitFor()
        page.waitForCondition { (want.getAttribute("aria-selected") == "true") == before }
        // Geographic context must be available even when no single art anchor exists.
        val countryContext = page.locator("#entity-map-country-context")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(countryContext).containsText("Peru")
        // D6: Place detail shows a region line and "Open in maps" instead of raw coordinates.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-region-line")).containsText("Peru")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#entity-location")).containsText("Open in maps")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.getByText("Location:")).hasCount(0)
        want.scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("explore-place-phone")
        page.reload()
        want.waitFor()
        page.waitForCondition { (want.getAttribute("aria-selected") == "true") == before }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone repeat Want and conflicting change are clear and recoverable`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        val map = page.locator("#explore-sight-map")
        map.waitFor()
        // The first catalogue result must mount before the phone toolbar is actionable:
        // the map shell alone can precede the actual responsive catalogue layout.
        page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Machu Picchu")).first().waitFor()
        // The global Full list toggle is folded into the phone filter sheet (TV-1022 D3).
        // Unlike its semantic mirror, the painted Tune icon must be present and settled.
        fun clickPhoneFilters() {
            val toggle = page.locator("#explore-filter-toggle")
            fun painted() = toggle.requireStablePaintedBounds(
                minimumTargetHeight = 47.5, minimumColors = 3, paintReady = ::hasPaintedPhoneTune,
            )
            val before = painted()
            val x = before.x + before.width / 2.0
            val y = before.y + before.height / 2.0
            page.mouse().move(x, y)
            val seated = painted()
            assertTrue(kotlin.math.abs(seated.x + seated.width / 2.0 - x) < 1.0 &&
                kotlin.math.abs(seated.y + seated.height / 2.0 - y) < 1.0,
                "The actual painted Filters button must not move under the pointer")
            assertThat(toggle).isEnabled()
            page.mouse().click(x, y, com.microsoft.playwright.Mouse.ClickOptions().setDelay(100.0))
        }
        clickPhoneFilters()
        val sheet = page.locator("#explore-phone-filter-sheet-controls")
        sheet.waitFor()
        val fullListToggle = sheet.locator("#explore-toggle-map")
        fullListToggle.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        fullListToggle.clickPaintedControl("main-scroll-list")
        map.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        clickPhoneFilters()
        page.locator("#explore-full-list-mode").waitFor()
        page.fillCompose("Search sights and UNESCO places", "Machu Picchu")
        val row = page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Machu Picchu")).first()
        // The freshly filtered list can relocate while the search keyboard closes.
        // Open the explicit detail action only when its real viewport position settles.
        val open = row.locator("[id^='explore-place-open-']")
        val id = java.util.UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-")).toString()
        open.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page).hasURL("$webBaseUrl/#/explore/$id")
        val want = page.locator("#explore-want-$id")
        want.waitFor()
        if (want.getAttribute("aria-selected") == "true") {
            want.clickComposeInMainList()
            page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") != "true" }
        }
        page.locator("#entity-mark-visited").clickComposeInMainList()
        page.locator("#checkin-confirm").clickComposeInMainList()
        page.locator("#checkin-confirm").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.getByText("Marked as visited").waitFor()
        // A separate first-visit animation owns the bottom of the viewport.
        // Finish it through the real Continue control before assessing Go again.
        val firstMoment = page.locator("#ink-in-moment")
        val continueMoment = firstMoment.locator("#ink-in-continue")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(firstMoment).isVisible()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(continueMoment).isEnabled()
        continueMoment.clickCompose()
        firstMoment.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        // Check-in replaces the inline form and reloads the detail card. Wait for the
        // persisted visit and the single Go again action before clicking inside the actual main viewport.
        page.locator("#entity-visit").first().waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(want).containsText("Go again")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-actions-$id").getByText("Log another visit")).hasCount(0)
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") != "true" }
        // Selection is optimistic. Let the server accept Go again before installing
        // the conflict route, so the first edit cannot consume the injected 409.
        fun isWantAction(request: com.microsoft.playwright.Request, action: String): Boolean {
            if (request.method() != "POST" || !request.url().endsWith("/api/v1/sync/mutations")) return false
            return runCatching {
                val command = com.google.gson.JsonParser.parseString(request.postData().orEmpty()).asJsonObject
                val wantMutation = command.getAsJsonObject("wantMutation")
                command.get("mutationType").asString == "WANT_MUTATE" &&
                    wantMutation.get("geoEntityId").asString == id && wantMutation.get("action").asString == action
            }.getOrDefault(false)
        }
        val goAgain = page.waitForResponse(
            { response -> isWantAction(response.request(), "SET") },
            { want.clickComposeInMainList() },
        )
        assertTrue(goAgain.ok(), "The server must accept Go again before testing a conflict")
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") == "true" }
        want.scrollComposeIntoView(bottomInset = 90.0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(firstMoment).hasCount(0)
        captureEvidence("explore-go-again-phone", stable = true)
        // A deterministic server conflict exercises the real queue, blocked action and discard UI.
        val mutationRoute = "**/api/v1/sync/mutations"
        var injected = 0
        page.route(mutationRoute) { route ->
            if (isWantAction(route.request(), "CLEAR")) {
                injected++
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                    .setStatus(409).setContentType("application/json")
                    .setBody("""{"detail":"Want intent changed. Refresh Explore state before retrying."}"""))
            } else route.resume()
        }
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") == "true" }
        want.clickComposeInMainList()
        val conflict = page.locator("#explore-want-conflict-$id")
        conflict.waitFor()
        assertTrue(!want.isEnabled(), "A conflicting edit must block another Want edit")
        conflict.scrollComposeIntoView(bottomInset = 90.0)
        captureEvidence("explore-conflict-phone")
        page.unroute(mutationRoute)
        val discard = page.locator("[id^='explore-want-discard-']").first()
        page.waitForCondition { discard.isEnabled() }
        discard.clickComposeInMainList()
        page.waitForCondition { conflict.isHidden() && want.isEnabled() && want.getAttribute("aria-selected") == "true" }
        assertEquals(1, injected)
        // The expected 409 is the only browser diagnostic allowed for this deliberate injection.
        consoleErrors.remove("Failed to load resource: the server responded with a status of 409 (Conflict)")
        want.clickComposeInMainList()
        page.waitForCondition { want.isEnabled() && want.getAttribute("aria-selected") != "true" }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Show map from Full list restores the map and frames a query entered in full list`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-map-screen").waitFor()
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-counter-line").waitFor()
        page.locator("[id^=explore-result-]").first().waitFor()

        // Frame Rome first, expand phone sheet to FULL, then switch to Full list and search Machu Picchu (Peru).
        page.fillCompose("Search sights and UNESCO places", "Colosseum")
        val colosseumPoint = page.locator("$CURATED_COLOSSEUM_RESULT")
        assertThat(colosseumPoint).containsText("Colosseum Amphitheatre")
        val colosseumCatalogue = page.locator("[id^='explore-result-']:not($CURATED_COLOSSEUM_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(colosseumCatalogue.locator("[id^=explore-unesco-kind-]")).hasAccessibleName(java.util.regex.Pattern.compile("UNESCO · .+"))
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-counter-line"))
            .containsText("0 of 2 here")

        page.locator("#explore-sheet-expand").clickComposeAndDismiss()
        page.locator("#explore-sight-map").waitFor(
            Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
        )
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()

        // Full list shares the Compose text state across modes. Use actual editor input
        // and require the precise visible row, rather than a hidden copy in the old sheet.
        val fullListSearch = page.locator("#explore-omni-search")
        fullListSearch.clickComposeInMainList()
        page.keyboard().press("ControlOrMeta+A")
        page.keyboard().type("Machu Picchu")
        assertThat(fullListSearch).hasValue("Machu Picchu")
        val exactFullListResult = page.locator("#explore-place-list $CURATED_MACHU_PICCHU_RESULT")
        assertThat(exactFullListResult).isVisible()

        // The native editor is removed while a Compose popup may overlap it.
        page.locator("#explore-sort-toggle").clickCompose()
        assertThat(fullListSearch).hasCount(0)
        page.keyboard().press("Escape")
        assertThat(fullListSearch).hasValue("Machu Picchu")

        // A dismissed menu must not intercept this real click and switch the sort mode.
        // Returning via Show map also exits FULL and frames the filtered result.
        page.locator("#explore-toggle-map").clickCompose()
        assertThat(page.locator("#explore-sort-toggle")).containsText("Prominence")
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-sheet-expand").waitFor()
        val citadel = page.locator(CURATED_MACHU_PICCHU_RESULT)
        assertThat(citadel).containsText("Machu Picchu Citadel")
        val sanctuary = page.locator("[id^='explore-result-']:not($CURATED_MACHU_PICCHU_RESULT)")
            .filter(Locator.FilterOptions().setHasText("Machu Picchu"))
        assertThat(sanctuary.locator("[id^=explore-unesco-kind-]")).hasAccessibleName(java.util.regex.Pattern.compile("UNESCO · .+"))
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#explore-counter-line"))
            .containsText("0 of 2 here")
    }

    @Test
    @Tag("smoke")
    fun `signature art is visible for the three approved sights`() = withFailureArtifact {
        for ((name, key) in listOf("Eiffel Tower" to "eiffel", "Taj Mahal" to "taj-mahal")) {
            // Each artwork scenario starts on the canonical hub at a known viewport.
            page.setViewportSize(1440, 1000)
            page.navigate("$webBaseUrl/#/explore")
            page.waitForCondition { page.url().endsWith("#/explore") }
            page.locator("#explore-omni-search").waitFor()
            val oldRow = page.locator(CURATED_MACHU_PICCHU_RESULT)
            page.fillCompose("Search countries, cities, sights or airports", "Machu Picchu")
            assertThat(oldRow).isVisible()
            // Change the query in place so the new result must replace an already visible row.
            page.fillCompose("Search countries, cities, sights or airports", name)
            val row = page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText(name)).first()
            row.waitFor()
            assertThat(oldRow).hasCount(0)
            page.locator("[id^='explore-result-'][id$='-art-ready-ghost']")
                .filter(Locator.FilterOptions().setHasText(name)).first().waitFor()
            if (key == "eiffel") captureEvidence("signature-eiffel-search-dark")
            else captureEvidence("signature-taj-mahal-search-dark")
            val mapMarker = page.locator(
                if (key == "eiffel") "#explore-map-art-sight-eiffel-tower"
                else "#explore-map-art-sight-taj-mahal, #explore-map-art-unesco-252, #explore-map-art-unesco-0252"
            ).first()
            mapMarker.waitFor()
            page.locator("#explore-sight-map").requireFramedExploreMap()
            if (key == "eiffel") captureEvidence("signature-explore-eiffel-map-dark")
            else captureEvidence("signature-explore-taj-mahal-map-dark")
            page.setViewportSize(390, 844)
            mapMarker.waitFor()
            prepareSignatureEvidence(page.locator("#explore-sight-map"))
            if (key == "eiffel") captureEvidence("signature-explore-eiffel-map-phone-dark")
            else captureEvidence("signature-explore-taj-mahal-map-phone-dark")
            // Open from the visible phone map before resizing: a desktop row can move
            // under the pointer while the responsive Compose tree is being rebuilt.
            // Leaving the preview cancels its request. Wait for the real result first.
            val impact = page.waitForResponse({ response ->
                response.url().endsWith("/api/v1/achievements/place-impact") && response.request().method() == "POST"
            }) { mapMarker.clickCompose() }
            assertTrue(impact.ok(), "Place impact failed for $name: ${impact.status()}")
            val open = page.locator("[id^='explore-preview-open-']")
            val placeId = checkNotNull(open.getAttribute("id")).removePrefix("explore-preview-open-")
            assertThat(page.locator("[id='explore-preview-impact-$placeId']")).isEnabled()
            open.clickCompose()
            page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
            page.setViewportSize(1440, 1000)
            page.locator("#entity-name").filter(Locator.FilterOptions().setHasText(name)).waitFor()
            page.locator("#entity-place-art-ready-ghost").waitFor()
            page.locator("#entity-no-visits").waitFor()
            // The async sharing row shifts the vertically centered visit button.
            // Wait for either sharing state before capturing the header and clicking it.
            page.locator("#entity-setup-live-sharing, #entity-live-capture-bar").waitFor()
            if (key == "eiffel") captureEvidence("signature-eiffel-ghost-detail-dark")
            else captureEvidence("signature-taj-mahal-ghost-detail-dark")
            page.locator("#entity-mark-visited").clickComposeInMainList(minimumStableMillis = 350L)
            page.locator("#checkin-confirm").clickCompose()
            page.getByText("Marked as visited").waitFor()
            page.locator("#entity-place-art-ready-inked").waitFor()
            // The first-visit animation is separately evidenced. A detail screenshot
            // must show the finished, interactive card, not a blocking mid-animation overlay.
            val inkMoment = page.locator("#ink-in-moment")
            val continueButton = inkMoment.locator("#ink-in-continue")
            assertThat(inkMoment).isVisible()
            assertThat(continueButton).isEnabled()
            continueButton.clickCompose()
            inkMoment.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            prepareSignatureEvidence(page.locator("#entity-place-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-inked-detail-dark", stable = true)
            else captureEvidence("signature-taj-mahal-inked-detail-dark", stable = true)
            prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-map-dark")
            else captureEvidence("signature-taj-mahal-map-dark")
            page.setViewportSize(390, 844)
            prepareSignatureEvidence(page.locator("#entity-place-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-phone-dark")
            else captureEvidence("signature-taj-mahal-phone-dark")
            prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
            if (key == "eiffel") captureEvidence("signature-eiffel-detail-map-phone-dark")
            else captureEvidence("signature-taj-mahal-detail-map-phone-dark")
        }
    }

    @Test
    @Tag("smoke")
    fun `a border sight can be marked visited in both countries as one visit that can be edited`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        val (borderRow, borderId) = page.catalogueExploreResult("Matterhorn")
        val borderOpen = borderRow.exploreOpenButton(borderId)
        borderOpen.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page).hasURL("$webBaseUrl/#/explore/$borderId")
        page.locator("#entity-no-visits").waitFor()
        page.locator("#entity-place-art-ready-ghost").waitFor()
        captureEvidence("signature-matterhorn-ghost-detail-dark")
        val context = page.locator("#entity-map-country-context")
        context.waitFor()
        assertTrue(context.innerText().contains("Switzerland") && context.innerText().contains("Italy"))
        // Rarity provenance is still accessible, but must not clutter the default card.
        // The centered header shifts when live sharing becomes available.
        assertEquals(0, page.locator("#entity-because").count())
        page.locator("#entity-rarity-details").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#entity-because").waitFor()
        page.locator("#entity-rarity-details").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#entity-because").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))

        page.locator("#entity-mark-visited").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#checkin-sheet").waitFor()
        // Both country sides can be ticked; confirming stays disabled until at least one is.
        val sides = page.locator("[id^='checkin-side-']")
        assertThat(sides).hasCount(2)
        val selectedSideIds = (0..1).map { index ->
            val side = sides.nth(index)
            side.clickCompose()
            assertThat(side).hasAttribute("aria-checked", "true")
            checkNotNull(side.getAttribute("id")).removePrefix("checkin-side-")
        }.toSet()
        assertEquals(2, selectedSideIds.size)
        val created = page.waitForResponse(
            { it.request().method() == "POST" && it.url().substringBefore('?').endsWith("/api/v1/visits") },
        ) { page.locator("#checkin-confirm").clickCompose() }
        assertEquals(201, created.status(), "Marking both sides must create one visit")
        val receipt = com.google.gson.JsonParser.parseString(created.text()).asJsonObject
        val visitId = receipt.get("id").asString
        val entityId = receipt.get("geoEntityId").asString
        page.getByText("Marked as visited").waitFor()
        page.locator("#entity-place-art-ready-inked").waitFor()
        continueInkInMoment()
        captureEvidence("signature-matterhorn-inked-detail-dark")
        prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
        captureEvidence("signature-matterhorn-map-dark")
        page.setViewportSize(390, 844)
        prepareSignatureEvidence(page.locator("#entity-place-art-ready-inked"))
        captureEvidence("signature-matterhorn-phone-dark")
        prepareSignatureEvidence(page.locator("#entity-geometry-art-ready-inked"))
        captureEvidence("signature-matterhorn-detail-map-phone-dark")
        page.setViewportSize(1440, 1000)
        // The narrow-to-wide composition briefly replaces the accessibility tree. Wait for the
        // exact saved row to settle in the actual canvas list before asserting its count/content.
        val editVisit = page.locator("#entity-visit-edit-$visitId")
        editVisit.scrollComposeInMainList(minimumStableMillis = 250L)
        assertThat(page.locator("#entity-visit")).hasCount(1)
        val visitSides = page.locator("#entity-visit-sides")
        assertThat(visitSides).containsText("Italy")
        assertThat(visitSides).containsText("Switzerland")
        assertThat(visitSides).containsText(" · ")

        // Editing opens inline (a dialog broke Compose Web's focus restore after the reload) and saving leaves no page error.
        editVisit.clickComposeInMainList(minimumStableMillis = 250L)
        page.locator("#visit-edit-sheet").waitFor()
        // The visit and its countries load asynchronously; the pre-ticked country list means everything is ready to save.
        page.getByText("Tick every country this visit counts for.").waitFor()
        // Picking a date and then "Not sure when" removes the chip and the button that hold focus; that must not crash Compose Web.
        page.locator("[id^='visit-edit-year-']").first().clickCompose()
        page.locator("#visit-edit-month-1").clickCompose()
        page.locator("#visit-edit-clear-date").clickCompose()
        page.getByText("No date will be recorded for this visit.").waitFor()
        page.locator("#visit-edit-save").clickCompose()
        page.getByText("Visit updated").waitFor()
        // Verify persisted, account-scoped detail (not a transient DOM count or optimistic overlay).
        val detail = httpClient.send(
            backendRequest("/api/v1/entities/$entityId").timeout(Duration.ofSeconds(10)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, detail.statusCode())
        val persisted = com.google.gson.JsonParser.parseString(detail.body()).asJsonObject.getAsJsonArray("visits")
        assertEquals(1, persisted.size(), "A border sight must remain one visit after editing")
        val stored = persisted.single().asJsonObject
        assertEquals(visitId, stored.get("id").asString)
        assertEquals(selectedSideIds, stored.getAsJsonArray("countrySideIds").map { it.asString }.toSet())
    }

    @Test
    @Tag("smoke")
    fun `attraction card shows a separate achievement checklist that survives reload and can be undone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        // Wait for the settled catalogue card rather than a transient search result.
        val (result, expectedSightId) = page.catalogueExploreResult("Matterhorn")
        val open = result.exploreOpenButton(expectedSightId)
        val map = page.locator("#explore-sight-map")
        page.waitForCondition {
            val viewport = map.boundingBox() ?: return@waitForCondition false
            val target = open.boundingBox() ?: return@waitForCondition false
            viewport.width > 0 && viewport.height > 0 && target.width > 0 && target.height > 0 &&
                target.x >= viewport.x + viewport.width &&
                target.y >= viewport.y && target.y + target.height <= viewport.y + viewport.height
        }
        open.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore/$expectedSightId") }
        page.locator("#sightach-checklist").waitFor()
        page.locator("#sightach-art-summit").waitFor()
        page.locator("#sightach-art-riffelsee-reflection").waitFor()
        page.getByText("0 of 8 confirmed").waitFor()
        // Every Matterhorn milestone has an exact point, so each offers a Navigate button.
        page.locator("#sightach-navigate-summit").waitFor()
        page.locator("#sightach-navigate-riffelsee-reflection").waitFor()

        page.locator("#sightach-confirm-summit").clickCompose()
        page.locator("#sightach-confirmed-summit").waitFor()
        page.getByText("1 of 8 confirmed").waitFor()
        // A confirmation is not a visit.
        page.locator("#entity-no-visits").waitFor()

        page.reload()
        page.locator("#sightach-confirmed-summit").waitFor()
        page.getByText("1 of 8 confirmed").waitFor()

        page.locator("#sightach-undo-summit").clickCompose()
        page.locator("#sightach-confirm-summit").waitFor()
        page.getByText("0 of 8 confirmed").waitFor()
    }

    /** The phone Tune glyph has three distinct centered horizontal bars separated by dark gaps. */
    private fun hasPaintedPhoneTune(image: java.awt.image.BufferedImage): Boolean {
        val w = image.width
        val h = image.height
        if (w < 40 || h < 40) return false
        val rows = (h / 4 until h * 3 / 4).map { y ->
            (w / 4 until w * 3 / 4).count { x ->
                val rgb = image.getRGB(x, y)
                listOf(0, 8, 16).all { shift -> ((rgb shr shift) and 255) >= 110 }
            }
        }
        val bars = mutableListOf<IntRange>()
        var start = -1
        for (i in 0..rows.size) {
            val bar = i < rows.size && rows[i] >= w * 0.20
            if (bar && start < 0) start = i
            if (!bar && start >= 0) {
                bars += start until i
                start = -1
            }
        }
        return bars.size == 3 && bars.all { it.count() in 1..3 } &&
            bars.zipWithNext().all { (a, b) -> b.first - a.last in 3..6 } &&
            kotlin.math.abs((bars[1].first + bars[1].last) / 2.0 - rows.size / 2.0) <= 2.0
    }

    private fun hasPaintedItalianFlag(image: java.awt.image.BufferedImage): Boolean {
        val w = image.width
        val h = image.height
        if (w < 24 || h < 24) return false
        fun near(rgb: Int, expected: Int) = listOf(0, 8, 16).all { shift ->
            kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 28
        }
        // The actual flag occupies the centered 40×28 part of a 48 dp target.
        // All three vertical bands must be present in their own interior, not
        // incidental red/green UI elsewhere or an emoji fallback.
        val ys = h * 2 / 5 until h * 3 / 5
        fun band(start: Int, end: Int, color: Int): Boolean {
            val xs = w * start / 100 until w * end / 100
            return ys.sumOf { y -> xs.count { x -> near(image.getRGB(x, y), color) } } * 100 >= xs.count() * ys.count() * 85
        }
        return band(19, 30, 0x009246) && band(44, 56, 0xFFFFFF) && band(70, 81, 0xCE2B37)
    }

    @Test
    @Tag("smoke")
    fun `country card compares the saved definition with every category on and changes nothing`() = withFailureArtifact {
        // A collected country is what the Overview shows flags for: mark one sight in Italy first (as the memory hunt test does).
        page.navigate("$webBaseUrl/#/explore")
        openCollectedCountryFixtureSight()
        page.locator("#entity-mark-visited").clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#checkin-confirm").clickCompose()
        page.getByText("Marked as visited").waitFor()
        assertThat(page.locator("#ink-in-moment")).isVisible()

        // A same-document route change must discard the previous attraction's popup.
        page.navigate("$webBaseUrl/#/overview")
        page.getByText("Your travel in numbers").waitFor()
        assertThat(page.locator("#ink-in-moment")).hasCount(0)
        val flag = page.locator("#overview-flag-IT")
        val evidence = listOf("overview-flag-shelf-filter-wide" to (1440 to 1000), "overview-flag-shelf-filter-phone" to (390 to 844))
        for ((view, viewport) in evidence) {
            if (!evidenceRequested(view)) continue
            val original = checkNotNull(page.viewportSize())
            val phone = viewport.first < 520
            val safeInset = if (phone) 104.0 else 10.0
            page.setViewportSize(viewport.first, viewport.second)
            val shelf = page.locator("#overview-flag-collection")
            val tier = shelf.locator("#overview-flag-tier-common")
            // This is a multi-viewport capture in the same desktop context.
            // Keep real pointer input; changing its size does not enable touchscreen.
            fun selectTier() = tier.clickComposeInMainList()
            fun selected() = tier.getAttribute("aria-selected") == "true" || tier.getAttribute("aria-checked") == "true"
            shelf.scrollComposeIntoView(safeInset)
            selectTier()
            page.waitForCondition { selected() && flag.count() == 1 }
            flag.scrollComposeIntoView(safeInset)
            page.waitForCondition {
                val shelfBox = shelf.boundingBox() ?: return@waitForCondition false
                val flagBox = flag.boundingBox() ?: return@waitForCondition false
                shelfBox.y >= 0.0 && flagBox.y + flagBox.height <= viewport.second - safeInset
            }
            if (phone) captureEvidence("overview-flag-shelf-filter-phone") else captureEvidence("overview-flag-shelf-filter-wide")
            selectTier()
            page.waitForCondition { !selected() && flag.count() == 1 }
            page.setViewportSize(original.width, original.height)
        }
        assertThat(page.locator("#overview-flag-hover-name")).hasCount(0)
        assertThat(flag).hasAccessibleName(java.util.regex.Pattern.compile("\\bItaly\\b"))
        assertThat(flag).isEnabled()
        // The actual flag has an entrance and hover spring; wait for its painted
        // three bands, then seat the pointer and wait for the hovered frame too.
        fun paintedFlag() = flag.requireStablePaintedBounds(minimumTargetHeight = 47.5,
            minimumColors = 3, reframeOnShift = true, paintReady = ::hasPaintedItalianFlag)
        val firstFlag = paintedFlag()
        val flagX = firstFlag.x + firstFlag.width / 2.0
        val flagY = firstFlag.y + firstFlag.height / 2.0
        page.mouse().move(flagX, flagY)
        val settledFlag = paintedFlag()
        check(kotlin.math.abs(settledFlag.x + settledFlag.width / 2.0 - flagX) < 1.0 &&
            kotlin.math.abs(settledFlag.y + settledFlag.height / 2.0 - flagY) < 1.0) { "Flag moved after pointer seating" }
        page.mouse().click(flagX, flagY, com.microsoft.playwright.Mouse.ClickOptions().setDelay(100.0))
        assertThat(page.locator("#country-profile-screen")).containsText("Italy")
        page.navigate("$webBaseUrl/#/overview")
        val canvas = page.locator("#country-map-canvas")
        val card = page.locator("#overview-country-panel")
        fun tapCountry(x: Double, y: Double, name: String) {
            // The fixed Robinson coordinates only mean anything at 1x. A wheel
            // in the map's center changes that projection, so frame only via gutters.
            canvas.scrollComposeInMainList(minimumStableMillis = 350L, gutterOnly = true)
            val reset = page.locator("#atlas-reset")
            if (reset.isVisible) reset.clickComposeInMainList(minimumStableMillis = 350L)
            assertThat(reset).hasCount(0)
            val box = canvas.requireStablePaintedBounds(verticalInset = 0.0)
            page.mouse().click(box.x + x * box.width, box.y + y * box.height)
            assertThat(card.locator("#overview-country-open-profile")).containsText(name)
        }
        // Robinson projection at 1×. Reopen the same islands and then change country in place.
        tapCountry(0.365, 0.803, "Falkland")
        assertThat(card.locator("#overview-country-definition-include")).isVisible()
        card.locator("#overview-country-close").clickCompose()
        assertThat(card).hasCount(0)
        tapCountry(0.365, 0.803, "Falkland")
        assertThat(card.locator("#overview-country-population")).containsText("Population")
        assertThat(card.locator("#overview-country-visitors")).containsText("Visitors a year")
        val details = page.locator("#overview-country-definition-toggle")
        fun frameCountryCard(bottomInset: Double) {
            details.scrollComposeIntoView(bottomInset)
            card.scrollComposeIntoView(bottomInset)
            val title = checkNotNull(page.locator("#overview-country-open-profile").boundingBox())
            val bottom = checkNotNull(details.boundingBox())
            assertTrue(title.y >= 0 && bottom.y + bottom.height <= checkNotNull(page.viewportSize()).height - bottomInset,
                "Country screenshot must include both identity and the final disclosure")
        }
        if (evidenceRequested("country-card-summary-wide")) {
            frameCountryCard(10.0)
            captureEvidence("country-card-summary-wide")
        }
        tapCountry(0.525, 0.234, "Italy")
        assertEquals(0, page.locator("#overview-country-compare-toggle").count(), "Definition tools start collapsed")
        val definitionToggle = page.locator("#overview-country-definition-toggle")
        val definitionContent = page.locator("#overview-country-definition-toggle-content")
        // A DOM .focus() on the semantics overlay does not establish Compose canvas focus.
        // Establish focus via a real pointer activation, then exercise the actual keyboard
        // behavior without moving focus programmatically between keys.
        definitionToggle.clickComposeInMainList()
        definitionContent.waitFor()
        val savedBefore = page.locator("#overview-country-counted").innerText()
        page.keyboard().press("Space")
        definitionContent.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.keyboard().press("Enter")
        definitionContent.waitFor()
        // Italy has no quick definition switches: Tab must enter the read-only comparison.
        assertEquals(0, definitionContent.locator("[id^='overview-country-definition-']").count(),
            "Keyboard fixture must have only the comparison action")
        page.keyboard().press("Tab")
        page.keyboard().press("Enter")
        val compare = page.locator("#overview-country-compare")
        compare.waitFor()
        page.keyboard().press("Space")
        compare.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.keyboard().press("Shift+Tab")
        page.keyboard().press("Space")
        definitionContent.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.keyboard().press("Enter")
        definitionContent.waitFor()
        page.locator("#overview-country-compare-toggle").clickComposeInMainList()
        compare.waitFor()
        assertEquals(0, page.locator("#overview-country-compare-unavailable").count())
        page.locator("#overview-country-compare-saved").waitFor()
        page.locator("#overview-country-compare-other").waitFor()
        // Read only: opening the comparison leaves the saved status exactly as it was.
        assertEquals(savedBefore, page.locator("#overview-country-counted").innerText())
        // Bring the open panel to the top of the view so the evidence shows the panel, not only its toggle. The toggle is
        // scrolled to, not a tile: the tiles are recreated when the layout switches between side by side and stacked.
        if (evidenceRequested("country-compare-wide-dark")) {
            page.locator("#overview-country-compare-toggle").evaluate("el => el.scrollIntoView({ block: 'start' })")
            captureEvidence("country-compare-wide-dark")
        }

        // Phone width in the dark theme, the same open panel; wait for the stacked tiles to attach again before capturing.
        page.setViewportSize(390, 844)
        page.locator("#overview-country-compare-other").waitFor()
        if (evidenceRequested("country-compare-phone-dark")) {
            page.locator("#overview-country-compare-toggle").evaluate("el => el.scrollIntoView({ block: 'start' })")
            captureEvidence("country-compare-phone-dark")
        }
    }
}
