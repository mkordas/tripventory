package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * TV-1060 mobile browser E2E for live capture actions:
 * - Place detail "Set up live sharing" -> Settings, then "I'm here now" -> 30s Undo snackbar naming circle -> Undo keeps visit.
 * - Flight detail "Departed" and "I've landed" inside the window -> PLANNED becomes COMPLETED -> Undo keeps flight.
 * - Verifies requests carry zero coordinates and zero client origins, and verifies `/__test/reset` clears sharing/live state.
 */
class LiveCaptureWebE2ETest : WebE2ESupport() {

    private fun backendCall(method: String, path: String, body: String? = null): HttpResponse<String> {
        val builder = backendRequest(path)
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
        builder.method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        return httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun createCircleWithConsents(name: String, vararg kinds: String): String {
        val created = backendCall("POST", "/api/v1/sharing/circles", """{"name":"$name"}""")
        assertEquals(201, created.statusCode(), "Creating circle must succeed: ${created.body()}")
        val circleId = JsonParser.parseString(created.body()).asJsonObject.get("id").asString
        for (kind in kinds) {
            val granted = backendCall("PUT", "/api/v1/sharing/circles/$circleId/consents/$kind", "{}")
            assertEquals(200, granted.statusCode(), "Granting $kind consent must succeed: ${granted.body()}")
        }
        return circleId
    }

    private fun findColosseumEntityId(): String {
        val search = backendCall("GET", "/api/v1/places?query=Colosseum&type=ATTRACTION")
        assertEquals(200, search.statusCode(), "Place search must succeed: ${search.body()}")
        val results = JsonParser.parseString(search.body()).asJsonArray
        val colosseum = results.firstOrNull {
            it.asJsonObject.get("name").asString.equals("Colosseum", ignoreCase = true)
        }?.asJsonObject ?: results.firstOrNull {
            it.asJsonObject.get("name").asString.contains("Colosseum", ignoreCase = true)
        }?.asJsonObject
        return requireNotNull(colosseum) { "Colosseum attraction must exist in test catalogue: ${search.body()}" }
            .get("geoEntityId").asString
    }

    private fun findAttractionId(name: String): String {
        val response = backendCall("GET", "/api/v1/places?query=$name&type=ATTRACTION")
        assertEquals(200, response.statusCode())
        return JsonParser.parseString(response.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("name").asString == name }
            .get("geoEntityId").asString
    }

    /** Keep the actual sharing response in flight while the existing hero is actionable. */
    private fun assertSharingHydrationKeepsHeroActions(
        place: String,
        hasConsent: Boolean,
        failSharing: Boolean = false,
        clickRarity: Boolean = false,
    ) {
        val placeId = findAttractionId(place)
        val sharingRoute = "**/api/v1/sharing/circles"
        var held: Route? = null
        var holdFirst = true
        page.route(sharingRoute) { route ->
            if (holdFirst && route.request().method() == "GET") {
                holdFirst = false
                held = route
            } else route.resume()
        }
        try {
            page.navigate("$webBaseUrl/#/explore/$placeId")
            page.waitForCondition { held != null }
            page.locator("#entity-name").waitFor()
            page.locator("#entity-map-country-context").waitFor()
            page.locator("#explore-want-$placeId").waitFor()
            // Both Stonehenge and Matterhorn now load artwork before the final hero layout.
            page.locator("#entity-place-art-ready-ghost, #entity-place-art-ready-inked").waitFor()
            val rarity = page.locator("#entity-rarity-details")
            val visit = page.locator("#entity-mark-visited")
            assertThat(rarity).isEnabled()
            assertThat(visit).isEnabled()
            assertThat(page.locator("#entity-setup-live-sharing")).hasCount(0)
            assertThat(page.locator("#entity-here-now")).hasCount(0)
            // Establish the two real targets against a fixed geometry anchor while the sharing
            // response is still held; independent art/store hydration cannot contaminate this comparison.
            fun sameBounds(a: com.microsoft.playwright.options.BoundingBox, b: com.microsoft.playwright.options.BoundingBox): Boolean =
                kotlin.math.abs(a.x - b.x) < 1.0 && kotlin.math.abs(a.y - b.y) < 1.0 &&
                    kotlin.math.abs(a.width - b.width) < 1.0 && kotlin.math.abs(a.height - b.height) < 1.0
            var anchorRarity = checkNotNull(rarity.boundingBox())
            var anchorVisit = checkNotNull(visit.boundingBox())
            var stableSince = System.nanoTime()
            page.waitForCondition {
                val r = rarity.boundingBox() ?: return@waitForCondition false
                val v = visit.boundingBox() ?: return@waitForCondition false
                if (!sameBounds(anchorRarity, r) || !sameBounds(anchorVisit, v)) {
                    anchorRarity = r
                    anchorVisit = v
                    stableSince = System.nanoTime()
                }
                System.nanoTime() - stableSince >= 350_000_000L
            }
            val beforeRarity = checkNotNull(rarity.boundingBox())
            val beforeVisit = checkNotNull(visit.boundingBox())
            val pending = checkNotNull(held)
            val consoleBaseline = consoleErrors.groupingBy { it }.eachCount()
            val expectedConsoleErrors = mutableListOf<String>()
            if (failSharing) page.onConsoleMessage { message ->
                val source = message.location().replace(Regex(":\\d+:\\d+$"), "")
                if (message.type() == "error" && source == pending.request().url() &&
                    message.text().startsWith("Failed to load resource: the server responded with a status of 503 ")) {
                    expectedConsoleErrors += message.text()
                }
            }
            held = null
            val response = page.waitForResponse({ it.url() == pending.request().url() && it.request().method() == "GET" }) {
                if (failSharing) pending.fulfill(Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
                else pending.resume()
            }
            assertEquals(if (failSharing) 503 else 200, response.status())
            if (failSharing) {
                val injected = "503 GET ${response.url()}"
                page.waitForCondition {
                    serverErrorResponses.count { it == injected } == 1 && expectedConsoleErrors.size == 1 &&
                        expectedConsoleErrors.single().let { message ->
                            consoleErrors.count { it == message } > consoleBaseline.getOrDefault(message, 0)
                        }
                }
                assertTrue(serverErrorResponses.remove(injected))
                val consoleIndex = consoleErrors.indexOfLast { it == expectedConsoleErrors.single() }
                check(consoleIndex >= 0)
                consoleErrors.removeAt(consoleIndex)
            }
            if (hasConsent) {
                assertThat(page.locator("#entity-here-now-circles")).containsText("Family")
                assertThat(page.locator("#entity-here-now")).isEnabled()
                assertThat(page.locator("#entity-setup-live-sharing")).hasCount(0)
            } else {
                assertThat(page.locator("#entity-setup-live-sharing")).isEnabled()
                assertThat(page.locator("#entity-here-now")).hasCount(0)
            }
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            fun unchanged(before: com.microsoft.playwright.options.BoundingBox, control: Locator) {
                val after = checkNotNull(control.boundingBox())
                assertEquals(before.x, after.x, 1.0, "Sharing hydration must not move existing action horizontally")
                assertEquals(before.y, after.y, 1.0, "Sharing hydration must not move existing action vertically")
                assertEquals(before.width, after.width, 1.0)
                assertEquals(before.height, after.height, 1.0)
            }
            unchanged(beforeRarity, rarity)
            unchanged(beforeVisit, visit)
            // Use the physical coordinate captured BEFORE the server response, just as a traveller
            // pressing an already-visible control while live consent loads. No DOM click or retry.
            val prior = if (clickRarity) beforeRarity else beforeVisit
            page.mouse().click(prior.x + prior.width / 2.0, prior.y + prior.height / 2.0)
            page.locator(if (clickRarity) "#entity-because" else "#checkin-sheet").waitFor()
        } finally {
            held?.resume()
            page.unroute(sharingRoute)
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop setup sharing hydration keeps the existing Log visit target stationary`() = withFailureArtifact {
        assertSharingHydrationKeepsHeroActions("Stonehenge", hasConsent = false)
    }

    @Test
    @Tag("smoke")
    fun `desktop consented sharing hydration keeps the existing rarity action stationary`() = withFailureArtifact {
        createCircleWithConsents("Family", "PLACES")
        assertSharingHydrationKeepsHeroActions("Matterhorn", hasConsent = true, clickRarity = true)
        captureEvidence("place-detail-here-now-wide")
    }

    @Test
    @Tag("smoke")
    fun `desktop failed sharing read leaves the existing visit action usable`() = withFailureArtifact {
        assertSharingHydrationKeepsHeroActions("Stonehenge", hasConsent = false, failSharing = true)
    }

    private fun seedLiveWindowPlannedFlight(): String {
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        val depZoned = now.minus(Duration.ofHours(1)).atZone(ZoneId.of("Europe/Warsaw"))
        val arrZoned = now.plus(Duration.ofMinutes(30)).atZone(ZoneId.of("Europe/Berlin"))
        val body = """
            {
              "clientMutationId": "${UUID.randomUUID()}",
              "flight": {
                "flightNumber": "LH1363",
                "originIata": "KRK",
                "destinationIata": "FRA",
                "departure": {"localDateTime": "${depZoned.toLocalDateTime()}", "utcOffset": "${depZoned.offset.id}"},
                "arrival": {"localDateTime": "${arrZoned.toLocalDateTime()}", "utcOffset": "${arrZoned.offset.id}"},
                "status": "PLANNED",
                "timePrecision": "EXACT_INSTANT"
              }
            }
        """.trimIndent()
        val response = backendCall("POST", "/api/v1/flights/manual", body)
        assertEquals(201, response.statusCode(), "Seeding live-window flight must succeed: ${response.body()}")
        return JsonParser.parseString(response.body()).asJsonObject.get("id").asString
    }

    private fun assertFullyInsideViewportAndAboveNav(locator: Locator, label: String) {
        val viewport = requireNotNull(page.viewportSize()) { "Viewport must be configured" }
        val bottomNav = page.locator("#main-bottom-navigation")
        page.waitForCondition {
            val box = locator.boundingBox() ?: return@waitForCondition false
            val navTop = if (bottomNav.count() > 0 && bottomNav.isVisible) {
                bottomNav.boundingBox()?.y ?: viewport.height.toDouble()
            } else {
                viewport.height.toDouble()
            }
            box.width > 0 && box.height > 0 &&
                box.x >= 0.0 && box.y >= 0.0 &&
                box.x + box.width <= viewport.width + 1.0 &&
                box.y + box.height <= navTop + 1.0
        }
        val box = checkNotNull(locator.boundingBox()) { "$label must have bounds" }
        val navTop = if (bottomNav.count() > 0 && bottomNav.isVisible) {
            bottomNav.boundingBox()?.y ?: viewport.height.toDouble()
        } else {
            viewport.height.toDouble()
        }
        assertTrue(
            box.y + box.height <= navTop + 1.0 && box.y >= 0.0,
            "$label must sit fully inside viewport and above navigation (box=$box, navTop=$navTop)",
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone place detail offers setup then I am here now with 30s Undo snackbar keeping the visit`() = withFailureArtifact {
        val placeId = findColosseumEntityId()

        // 1. Without PLACES consent: "Set up live sharing" is shown and opens Settings; "I'm here now" is absent.
        val initialDetail = page.waitForResponse(
            { it.url().endsWith("/api/v1/entities/$placeId") && it.request().method() == "GET" },
            { page.navigate("$webBaseUrl/#/explore/$placeId") },
        )
        assertTrue(initialDetail.ok(), "Entity detail must load")
        page.locator("#entity-name").waitFor()

        val setupButton = page.locator("#entity-setup-live-sharing")
        setupButton.waitFor()
        assertThat(setupButton).containsText("Set up live sharing")
        assertThat(page.locator("#entity-here-now")).hasCount(0)

        setupButton.tapComposeInMainList()
        page.waitForCondition { page.url().contains("#/settings/privacy") }

        // 2. Grant PLACES consent to "Family" and return to the attraction detail.
        createCircleWithConsents("Family", "PLACES")
        val consentedDetail = page.waitForResponse(
            { it.url().endsWith("/api/v1/entities/$placeId") && it.request().method() == "GET" },
            { page.navigate("$webBaseUrl/#/explore/$placeId") },
        )
        assertTrue(consentedDetail.ok())
        val hereNowButton = page.locator("#entity-here-now")
        hereNowButton.waitFor()
        assertThat(hereNowButton).containsText("I'm here now")
        assertThat(page.locator("#entity-here-now-circles")).containsText("Family")
        assertThat(page.locator("#entity-setup-live-sharing")).hasCount(0)
        assertFullyInsideViewportAndAboveNav(hereNowButton, "I'm here now button")

        // 3. Tap "I'm here now", assert coordinate-free / origin-free request, verify 30s Undo snackbar and capture view.
        var capturedRequestBody: String? = null
        val hereNowResponse = page.waitForResponse(
            { it.url().endsWith("/api/v1/live/here-now") && it.request().method() == "POST" },
            {
                hereNowButton.tapComposeInMainList()
            },
        )
        capturedRequestBody = hereNowResponse.request().postData()
        assertEquals(200, hereNowResponse.status(), "here-now must succeed: ${hereNowResponse.text()}")
        val requestKeys = JsonParser.parseString(requireNotNull(capturedRequestBody)).asJsonObject.keySet()
        assertEquals(
            setOf("placeId", "observedAt", "deviceZone", "clientMutationId"),
            requestKeys,
            "here-now request must carry no coordinates and no client origin",
        )

        val snackbar = page.locator("#live-moment-snackbar")
        val sharedText = page.locator("#live-moment-shared-text")
        val undoButton = page.locator("#live-moment-undo")
        snackbar.waitFor()
        assertThat(sharedText).hasText("Shared with Family")
        assertThat(undoButton).hasText("Undo")
        assertFullyInsideViewportAndAboveNav(snackbar, "Live moment snackbar")
        assertFullyInsideViewportAndAboveNav(undoButton, "Live moment Undo button")
        assertFullyInsideViewportAndAboveNav(hereNowButton, "I'm here now button above snackbar")

        captureEvidence("place-detail-here-now-phone")

        // 4. Tap Undo inside 30s -> calls DELETE /api/v1/live/moments/{id}, confirms undo, and keeps today's visit.
        val undoResponse = page.waitForResponse(
            { it.url().contains("/api/v1/live/moments/") && it.request().method() == "DELETE" },
            { undoButton.tapCompose(bottomInset = 10.0) },
        )
        assertEquals(204, undoResponse.status(), "Undo must soft-delete the moment with 204")
        page.locator("#live-moment-undone").waitFor()
        assertThat(page.locator("#live-moment-undone")).containsText("Visit kept")
        assertThat(undoButton).hasCount(0)

        // Confirm today's visit remains persisted on the place card.
        val visitsAfterUndo = backendCall("GET", "/api/v1/visits")
        assertEquals(200, visitsAfterUndo.statusCode())
        assertEquals(1, JsonParser.parseString(visitsAfterUndo.body()).asJsonArray.size(), "Undo must keep the visit")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone flight detail shows Departed and I have landed inside window completes flight once and resets cleanly`() = withFailureArtifact {
        // Prove /__test/reset leaves zero leftover sharing circles from any prior scenario.
        val initialCircles = backendCall("GET", "/api/v1/sharing/circles")
        assertEquals(200, initialCircles.statusCode())
        assertEquals(
            0,
            JsonParser.parseString(initialCircles.body()).asJsonObject.getAsJsonArray("circles")?.size() ?: 0,
            "Fresh scenario after /__test/reset must start with zero sharing circles",
        )

        createCircleWithConsents("Family", "FLIGHTS")
        createCircleWithConsents("Upcoming Friends", "UPCOMING")
        val flightId = seedLiveWindowPlannedFlight()

        page.navigate("$webBaseUrl/#/overview")
        // The loading notice moves the card as history settles. Click only its painted position.
        val next = page.locator("#pulse-next")
        next.waitFor()
        assertThat(next).containsText("LH1363")
        next.clickPaintedControl("main-scroll-list", reframeOnShift = true)
        page.waitForURL("**/#/flights/$flightId")
        page.locator("#flight-detail-header").waitFor()
        assertThat(page.locator("#flight-status-pill")).hasText("SCHEDULED")

        val liveCard = page.locator("#flight-live-state-card")
        val departedButton = page.locator("#flight-live-departed")
        val landedButton = page.locator("#flight-live-landed")
        liveCard.waitFor()
        val departedCircles = page.locator("#flight-live-departed-circles")
        val landedCircles = page.locator("#flight-live-landed-circles")
        assertThat(departedCircles).containsText("Upcoming Friends")
        assertThat(departedCircles).not().containsText("Family")
        assertThat(landedCircles).containsText("Family")
        assertThat(landedCircles).not().containsText("Upcoming Friends")
        assertThat(departedButton).hasText("Departed")
        assertThat(landedButton).hasText("I've landed")
        assertFullyInsideViewportAndAboveNav(liveCard, "Flight live state card")

        // 1. Tap Departed -> no fact change (stays SCHEDULED / PLANNED), request has no coordinates or origin.
        val departedRes = page.waitForResponse(
            { it.url().endsWith("/api/v1/flights/$flightId/live-state") && it.request().method() == "POST" },
            { departedButton.tapComposeInMainList() },
        )
        assertEquals(200, departedRes.status(), "Departed must succeed")
        assertEquals(
            setOf("state", "observedAt", "clientMutationId"),
            JsonParser.parseString(requireNotNull(departedRes.request().postData())).asJsonObject.keySet(),
            "Departed request must carry no coordinates and no client origin",
        )
        assertThat(page.locator("#flight-status-pill")).hasText("SCHEDULED")

        // 2. Tap I've landed -> completes PLANNED flight to ARRIVED (COMPLETED) and shows Shared with Family snackbar.
        val landedRes = page.waitForResponse(
            { it.url().endsWith("/api/v1/flights/$flightId/live-state") && it.request().method() == "POST" },
            { landedButton.tapComposeInMainList() },
        )
        assertEquals(200, landedRes.status(), "Landed must succeed")
        assertEquals(
            setOf("state", "observedAt", "clientMutationId"),
            JsonParser.parseString(requireNotNull(landedRes.request().postData())).asJsonObject.keySet(),
            "Landed request must carry no coordinates and no client origin",
        )
        assertThat(page.locator("#flight-status-pill")).hasText("ARRIVED")

        val snackbar = page.locator("#live-moment-snackbar")
        val sharedText = page.locator("#live-moment-shared-text")
        val undoButton = page.locator("#live-moment-undo")
        snackbar.waitFor()
        assertThat(sharedText).hasText("Shared with Family")
        assertThat(undoButton).hasText("Undo")
        assertFullyInsideViewportAndAboveNav(liveCard, "Flight live state card above snackbar")
        assertFullyInsideViewportAndAboveNav(snackbar, "Flight live moment snackbar")
        assertFullyInsideViewportAndAboveNav(undoButton, "Flight live moment Undo button")

        captureEvidence("flight-detail-live-phone")

        // 3. Tap Undo -> deletes moment outbox row and keeps flight COMPLETED (ARRIVED).
        val undoRes = page.waitForResponse(
            { it.url().contains("/api/v1/live/moments/") && it.request().method() == "DELETE" },
            { undoButton.tapCompose(bottomInset = 10.0) },
        )
        assertEquals(204, undoRes.status())
        page.locator("#live-moment-undone").waitFor()
        assertThat(page.locator("#flight-status-pill")).hasText("ARRIVED")

        // 4. Verify explicit reset removes sharing circles cleanly for a successive scenario.
        resetDemoTravelData()
        val afterReset = backendCall("GET", "/api/v1/sharing/circles")
        assertEquals(200, afterReset.statusCode())
        assertEquals(
            0,
            JsonParser.parseString(afterReset.body()).asJsonObject.getAsJsonArray("circles")?.size() ?: 0,
            "/__test/reset must remove sharing circles across successive scenarios",
        )
    }
}
