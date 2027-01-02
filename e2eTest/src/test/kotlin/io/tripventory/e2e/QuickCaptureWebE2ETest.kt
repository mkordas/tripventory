package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat

class QuickCaptureWebE2ETest : WebE2ESupport() {
    private fun hasPaintedQuickCapturePlus(image: java.awt.image.BufferedImage): Boolean {
        val w = image.width
        val h = image.height
        if (w < 20 || h < 20) return false
        fun luma(rgb: Int) = ((rgb shr 16 and 255) * 299 + (rgb shr 8 and 255) * 587 + (rgb and 255) * 114) / 1000
        val background = luma(image.getRGB(w / 8, h / 8))
        fun foreground(x: Int, y: Int) = kotlin.math.abs(luma(image.getRGB(x, y)) - background) >= 40
        val xs = (w / 2 - w / 10)..(w / 2 + w / 10)
        val ys = (h / 2 - h / 10)..(h / 2 + h / 10)
        val horizontal = (h / 2 - maxOf(1, h / 20)..h / 2 + maxOf(1, h / 20)).any { y ->
            xs.count { x -> foreground(x, y) } * 100 >= xs.count() * 75
        }
        val vertical = (w / 2 - maxOf(1, w / 20)..w / 2 + maxOf(1, w / 20)).any { x ->
            ys.count { y -> foreground(x, y) } * 100 >= ys.count() * 75
        }
        val corners = listOf(xs.first, xs.last).all { x -> listOf(ys.first, ys.last).none { y -> foreground(x, y) } }
        return horizontal && vertical && corners
    }

    private fun openOverviewCapture(populatedFlightFixture: Boolean = false) {
        if (populatedFlightFixture) {
            // Booking-mode consent is independent of onboarding. A genuine local
            // completed flight makes this fixture use the ordinary Overview header.
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
            val summary = page.waitForResponse({ response -> response.request().method() == "GET" &&
                response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary") }) {
                page.navigate("$webBaseUrl/#/overview")
            }
            org.junit.jupiter.api.Assertions.assertTrue(summary.ok())
            org.junit.jupiter.api.Assertions.assertEquals(1,
                com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt)
        } else {
            page.navigate("$webBaseUrl/#/overview")
        }
        if (java.net.URI(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        if (populatedFlightFixture) assertThat(page.locator("#first-atlas-skip")).hasCount(0)
        else dismissFirstAtlasForEmptyAccount()
        assertThat(page.locator("#overview-stats")).isVisible()
        assertThat(page.locator("#global-quick-capture")).hasCount(1)
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        // A storage notice may persist independently of capture. Keep it visible,
        // but require the actual header target and notice geometry to settle together.
        val capture = page.locator("#global-header #global-quick-capture")
        val box = capture.requireStablePaintedBounds(verticalInset = 0.0,
            containerId = "global-header", allowSettledNotice = true)
        page.mouse().click(box.x + box.width / 2.0, box.y + box.height / 2.0)
        assertThat(page.locator("#quick-capture-sheet")).isVisible()
    }

    private fun typeQuickCheckIn(query: String) {
        page.waitForCondition { page.url().endsWith("#/explore/visits") }
        page.locator("#quick-capture-sheet").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN)
        )
        page.locator("#visit-focus-ready").waitFor()
        val search = page.locator("#visit-place-search")
        assertThat(search).isVisible()
        // Verify real keyboard delivery, without clicking or focusing the input.
        page.keyboard().insertText(query)
        assertThat(search).containsText(query)
    }

    @Test
    @Tag("smoke")
    fun `quick menu explains AI travel stories and returns to manual actions`() = withFailureArtifact {
        page.route("**/api/v1/proposals/travel-text/status") { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(200)
                .setContentType("application/json").setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"available":true,"flightLookupAvailable":false}"""))
        }
        openOverviewCapture(populatedFlightFixture = true)
        val story = page.locator("#quick-capture-paste-text")
        // The story row is mounted only after the asynchronous parser availability check.
        story.waitFor()
        assertThat(story).containsText("Tell your travel story")
        assertThat(page.locator("#quick-capture-import")).containsText("Import flights")
        captureResponsiveEvidence("quick-capture-wide", "quick-capture-phone", story)
        story.clickCompose()
        val input = page.locator("#paste-travel-text-input")
        assertThat(input).isVisible()
        captureResponsiveEvidence("quick-story-wide", "quick-story-phone", input)
        page.locator("#quick-capture-back").clickCompose()
        assertThat(page.locator("#quick-capture-add-flight")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `quick capture remains usable with the offline copy warning visible`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.addInitScript(
            """
            const originalPut = IDBObjectStore.prototype.put;
            window.captureQuotaRejected = 0;
            IDBObjectStore.prototype.put = function (value, key) {
                if (String(key) === 'tripventory.store.cache.local.overview_stats_v3_all.manifest') {
                    window.captureQuotaRejected++;
                    throw new DOMException('Test storage quota exceeded', 'QuotaExceededError');
                }
                return originalPut.apply(this, arguments);
            };
            """.trimIndent()
        )
        page.navigate("$webBaseUrl/#/overview")
        page.waitForCondition { (page.evaluate("window.captureQuotaRejected") as? Number)?.toInt()?.let { it > 0 } == true }
        val warning = page.locator("#offline-copy-notice")
        assertThat(warning).containsText("device storage is full")
        page.locator("#global-header #global-quick-capture").clickPaintedControl("global-header", allowStableNotice = true)
        assertThat(page.locator("#quick-capture-sheet")).isVisible()
        page.locator("#quick-capture-close").clickCompose()
        page.locator("#quick-capture-sheet").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertThat(warning).containsText("device storage is full")
    }

    @Test
    @Tag("smoke")
    fun `paste sends booking mode only after explicit selection`() = withFailureArtifact {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers" to "authorization, content-type",
        )
        page.route("**/api/v1/proposals/travel-text/status") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setHeaders(headers)
                .setContentType("application/json").setBody("""{"available":true,"flightLookupAvailable":false}"""))
        }
        page.route("**/api/v1/proposals/travel-text") { route ->
            if (route.request().method() == "OPTIONS") {
                route.fulfill(Route.FulfillOptions().setStatus(204).setHeaders(headers))
            } else {
                route.fulfill(Route.FulfillOptions().setStatus(201).setHeaders(headers)
                    .setContentType("application/json").setBody("""{"proposals":[],"skipped":0}"""))
            }
        }
        openOverviewCapture(populatedFlightFixture = true)
        val story = page.locator("#quick-capture-paste-text")
        story.waitFor()
        story.clickCompose()
        page.fillCompose("Your travel story or booking", "Synthetic flight note", testTagOverride = "paste-travel-text-input")
        val submit = page.locator("#paste-travel-text-submit")
        val booking = page.locator("#paste-travel-text-booking")
        fun submitAndRead(): String = page.waitForResponse(
            { it.request().method() == "POST" && it.url().endsWith("/api/v1/proposals/travel-text") },
            { submit.clickCompose() },
        ).request().postData().orEmpty()
        val explicitBooking = Regex(""""booking"\s*:\s*true""")
        org.junit.jupiter.api.Assertions.assertFalse(explicitBooking.containsMatchIn(submitAndRead()))
        assertThat(booking).hasCount(0)
        page.locator("#paste-travel-text-info-button").clickCompose()
        assertThat(booking).isEnabled()
        booking.clickCompose()
        org.junit.jupiter.api.Assertions.assertTrue(explicitBooking.containsMatchIn(submitAndRead()))
    }

    @Test
    @Tag("smoke")
    fun `pasted visit confirmations credit reviewed attraction or explicit town through the real API`() = withFailureArtifact {
        fun read(path: String): com.google.gson.JsonArray {
            val response = httpClient.send(backendRequest(path).GET().build(), java.net.http.HttpResponse.BodyHandlers.ofString())
            org.junit.jupiter.api.Assertions.assertEquals(200, response.statusCode())
            return com.google.gson.JsonParser.parseString(response.body()).asJsonArray
        }
        val visitsBefore = read("/api/v1/visits").size()
        val expected = linkedMapOf<String, Pair<String, String>>()
        for ((city, justTown) in listOf("Siena" to false, "Assisi" to true)) {
            val cityId = read("/api/v1/places?query=$city&type=CITY").map { it.asJsonObject }
                .single { it.get("name").asString == city }.get("geoEntityId").asString
            val stage = httpClient.send(backendRequest("/__test/staged-visit?geoEntityId=$cityId&date=2025-03-08")
                .POST(java.net.http.HttpRequest.BodyPublishers.noBody()).build(), java.net.http.HttpResponse.BodyHandlers.ofString())
            org.junit.jupiter.api.Assertions.assertEquals(201, stage.statusCode())
            val id = stage.body().trim().trim('"')
            val proposal = read("/api/v1/proposals").map { it.asJsonObject }.single { it.get("id").asString == id }
            val equivalent = proposal.getAsJsonObject("cityEquivalents").getAsJsonObject("0")
            org.junit.jupiter.api.Assertions.assertEquals(if (city == "Siena") "717" else "990", equivalent.get("unescoRef").asString)
            expected[id] = cityId to if (justTown) cityId else equivalent.get("attractionGeoEntityId").asString
        }
        org.junit.jupiter.api.Assertions.assertEquals(visitsBefore, read("/api/v1/visits").size())
        // Stub only availability, not parsing results, proposal listing, or confirmation writes.
        page.route("**/api/v1/proposals/travel-text/status") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"available":true,"flightLookupAvailable":false}"""))
        }
        openOverviewCapture(populatedFlightFixture = true)
        val story = page.locator("#quick-capture-paste-text")
        story.waitFor()
        story.clickCompose()
        for ((id, targets) in expected) {
            val (cityId, target) = targets
            val card = page.locator("#travel-proposal-$id")
            val banner = card.locator("#city-equivalent-$cityId-$id-0")
            banner.scrollComposeIntoView()
            assertThat(banner).containsText("Just the town")
            if (cityId == target) {
                banner.locator("#city-equivalent-toggle-$cityId-$id-0").clickCompose()
                assertThat(banner).containsText("Show attraction")
            }
            val saved = page.waitForResponse({ response -> response.request().method() == "POST" &&
                java.net.URI.create(response.url()).path == "/api/v1/proposals/$id/confirm" }) {
                card.locator("#travel-proposal-confirm").clickCompose()
            }
            org.junit.jupiter.api.Assertions.assertTrue(saved.ok())
            val sent = com.google.gson.JsonParser.parseString(saved.request().postData()).asJsonObject
            org.junit.jupiter.api.Assertions.assertEquals(target, sent.get("visitTargetId").asString)
            assertThat(card).isHidden()
        }
        val visits = read("/api/v1/visits")
        org.junit.jupiter.api.Assertions.assertEquals(visitsBefore + 2, visits.size())
        for ((_, targets) in expected) {
            org.junit.jupiter.api.Assertions.assertEquals(1, visits.count { it.asJsonObject.get("geoEntityId").asString == targets.second })
        }
        org.junit.jupiter.api.Assertions.assertEquals(0, read("/api/v1/proposals").size())
    }

    @Test
    @Tag("smoke")
    fun `story sheet distinguishes matched passenger and discards another booking`() = withFailureArtifact {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, DELETE, OPTIONS",
            "Access-Control-Allow-Headers" to "authorization, content-type",
        )
        val matchedId = "00000000-0000-4000-8000-000000000001"
        val otherId = "00000000-0000-4000-8000-000000000002"
        val legacyId = "00000000-0000-4000-8000-000000000003"
        page.route("**/api/v1/proposals/travel-text/status") { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(200)
                .setContentType("application/json").setHeaders(headers)
                .setBody("""{"available":true,"flightLookupAvailable":false}"""))
        }
        page.route("**/api/v1/proposals") { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(200)
                .setContentType("application/json").setHeaders(headers)
                .setBody("""
                    [
                      {"id":"$matchedId","type":"FLIGHT_PROPOSAL","source":"AI_PARSE",
                       "placeLabels":["KRK","FRA"],"startsOn":"2025-11-01","flightNumber":"LH1363",
                       "passengerNameVerdict":"MATCH"},
                      {"id":"$otherId","type":"FLIGHT_PROPOSAL","source":"AI_PARSE",
                       "placeLabels":["FRA","CDG"],"startsOn":"2025-11-03","flightNumber":"LH1050",
                       "needsPassengerNameConfirmation":true,"passengerNameVerdict":"OTHER_NAME"},
                      {"id":"$legacyId","type":"FLIGHT_PROPOSAL","source":"AI_PARSE",
                       "placeLabels":["WAW","MAD"],"startsOn":"2025-11-04","flightNumber":"LO433",
                       "needsPassengerNameConfirmation":true,"passengerNameVerdict":null}
                    ]
                """.trimIndent()))
        }
        page.route("**/api/v1/proposals/$otherId") { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(204).setHeaders(headers))
        }

        openOverviewCapture(populatedFlightFixture = true)
        page.locator("#quick-capture-paste-text").clickCompose()
        val matched = page.locator("#travel-proposal-passenger-match")
        val other = page.locator("#travel-proposal-passenger-other")
        assertThat(matched).hasText("Booked for you")
        assertThat(other).hasText("Different passenger name")
        val confirm = page.locator("#travel-proposal-confirm")
        val otherCard = page.locator("#travel-proposal-$otherId")
        val legacyCard = page.locator("#travel-proposal-$legacyId")
        assertThat(legacyCard.locator("#travel-proposal-passenger-unknown")).hasCount(0)
        assertThat(legacyCard.locator("#travel-proposal-passenger-yes")).isEnabled()
        val accept = otherCard.locator("#travel-proposal-passenger-yes")
        val discard = otherCard.getByText("Discard", Locator.GetByTextOptions().setExact(true))
        assertThat(confirm).isEnabled()
        assertThat(accept).isEnabled()
        captureResponsiveEvidence("quick-story-passenger-match-wide", "quick-story-passenger-match-phone", confirm)
        // The desktop frame above contains both verdicts. Only the phone needs a second frame.
        if (evidenceRequested("quick-story-passenger-other-phone")) {
            val viewport = requireNotNull(page.viewportSize())
            val before = otherCard.boundingBox()?.width
            page.setViewportSize(390, 844)
            page.waitForCondition { (otherCard.boundingBox()?.width ?: Double.MAX_VALUE) <= 390.0 }
            discard.scrollComposeIntoView()
            captureEvidence("quick-story-passenger-other-phone")
            page.setViewportSize(viewport.width, viewport.height)
            if (before != null && viewport.width != 390) {
                page.waitForCondition {
                    otherCard.boundingBox()?.width?.let { kotlin.math.abs(it - before) < 1.0 } == true
                }
            }
        }

        val response = page.waitForResponse(
            { it.request().method() == "DELETE" && it.url().endsWith("/api/v1/proposals/$otherId") },
            { discard.clickCompose(requireWholeBounds = true) },
        )
        org.junit.jupiter.api.Assertions.assertEquals(204, response.status())
        assertThat(other).isHidden()
        assertThat(matched).isVisible()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `quick import opens the actual import hub from another destination`() = withFailureArtifact {
        openOverviewCapture()
        page.locator("#quick-capture-import").clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights/import") }
        assertThat(page.locator("#flight-import-pick-file")).isVisible()
        assertThat(page.locator("#flight-import-tab-csv")).isVisible()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `quick flight opens the origin input ready for typing`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        val capture = page.locator("#global-quick-capture")
        assertThat(capture).isEnabled()
        // This icon is intentionally monochrome: the actual 48×48 target can
        // contain just two colors. Require the painted plus, not a generic
        // minimum color count that would reject the healthy control.
        val hit = capture.requireStablePaintedBounds(verticalInset = 0.0, minimumColors = 2,
            paintReady = ::hasPaintedQuickCapturePlus)
        page.mouse().click(hit.x + hit.width / 2.0, hit.y + hit.height / 2.0)
        page.locator("#quick-capture-add-flight").clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights") }
        val origin = page.locator("#origin-airport-field")
        assertThat(origin).isVisible()
        page.locator("#quick-capture-sheet").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        // Wait for Compose's completed focus handoff, not just visible accessibility nodes.
        // Do not click or programmatically focus the input: actual keyboard delivery is the contract.
        page.locator("#flight-origin-focus-ready").waitFor()
        page.keyboard().insertText("KRK")
        assertThat(origin).containsText("KRK")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Trips global capture is in the header without a reserved bottom row`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/trips")
        val capture = page.locator("#global-header #global-quick-capture")
        assertThat(capture).hasCount(1)
        assertThat(page.locator("#global-quick-capture")).hasCount(1)
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        assertThat(page.locator("#road-trip-editor")).isVisible()
        page.waitForCondition {
            val list = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
            val nav = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
            kotlin.math.abs(list.y + list.height - nav.y) <= 2.0
        }
        captureEvidence("trips-compact-capture-phone", stable = true)
        // The header icon is not a map-adjacent rich card. The semantic target
        // need not expose the exact Material touch envelope.
        // Confirm the real header placement, then use the same settled physical
        // pointer action as the other Quick Capture journeys. Opening the sheet
        // proves delivery; the requested actual frame proves the compact paint.
        val header = page.locator("#global-header")
        val settings = page.locator("#navigation-options")
        capture.scrollComposeIntoView(minimumStableMillis = 350L)
        val headerBox = checkNotNull(header.boundingBox())
        val captureBox = checkNotNull(capture.boundingBox())
        val settingsBox = checkNotNull(settings.boundingBox())
        val centerX = captureBox.x + captureBox.width / 2.0
        val centerY = captureBox.y + captureBox.height / 2.0
        check(centerX >= headerBox.x && centerX < headerBox.x + headerBox.width &&
            centerY >= headerBox.y && centerY < headerBox.y + headerBox.height &&
            centerX < settingsBox.x + settingsBox.width / 2.0) {
            "Capture must sit in the header before Settings: header=$headerBox, capture=$captureBox, settings=$settingsBox"
        }
        capture.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val sheet = page.locator("#quick-capture-sheet")
        assertThat(sheet).isVisible()
        assertThat(page.locator("#quick-capture-add-trip")).isVisible()
        page.locator("#quick-capture-close").clickCompose()
        assertThat(sheet).isHidden()
        assertThat(page.locator("#road-trip-editor")).isVisible()
        assertThat(page.locator("#global-header #global-quick-capture")).hasCount(1)
        assertThat(page.locator("#global-action-dock")).hasCount(0)

        // The second tab is still Trips, so it must not resurrect the bottom dock.
        page.locator("#trips-visits").clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore/visits") }
        assertThat(page.locator("#visit-place-search")).isVisible()
        assertThat(capture).hasCount(1)
        assertThat(page.locator("#global-quick-capture")).hasCount(1)
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        page.waitForCondition {
            val list = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
            val nav = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
            kotlin.math.abs(list.y + list.height - nav.y) <= 2.0
        }
        captureEvidence("trips-visits-capture-phone", stable = true)
        capture.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(sheet).isVisible()
        page.locator("#quick-capture-close").clickCompose()
        assertThat(sheet).isHidden()
        assertThat(page.locator("#visit-place-search")).isVisible()
        assertThat(page.locator("#global-action-dock")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `quick trip requires transport selection before typing a city`() = withFailureArtifact {
        openOverviewCapture()
        page.locator("#quick-capture-add-trip").clickCompose()
        page.waitForCondition { page.url().endsWith("#/trips") }
        val mode = page.locator("#trip-mode")
        assertThat(mode).isVisible()
        page.locator("#quick-capture-sheet").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        val city = page.locator("#road-trip-city-search")
        assertThat(city).isDisabled()
        mode.clickCompose()
        val train = page.locator("#trip-mode-TRAIN")
        train.clickComposeAndDismiss()
        assertThat(city).isVisible()
        assertThat(city).isEnabled()
        assertThat(city).isEditable()
        // Wasm accessibility nodes need not be the DOM's activeElement.
        // Verify actual keyboard delivery, without ever clicking/focusing city.
        train.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#road-trip-city-focus-ready").waitFor()
        page.keyboard().insertText("Paris")
        assertThat(city).hasText("Paris")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `quick check in selects a place and opens the confirmation without an extra tap`() = withFailureArtifact {
        openOverviewCapture()
        page.locator("#quick-capture-check-in").clickCompose(minimumStableMillis = 350L)
        typeQuickCheckIn("Colosseum")
        page.locator("[id^='visit-result-']").filter(Locator.FilterOptions().setHasText("Colosseum")).first().clickComposeAndDismiss()
        assertThat(page.locator("#visit-place-search")).hasText("Colosseum")
        assertThat(page.locator("#visit-when")).isVisible()
        assertThat(page.locator("#visit-save")).isVisible()
        assertThat(page).hasURL("$webBaseUrl/#/explore/visits")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `offline check in requires a verified side and syncs only the chosen country`() = withFailureArtifact {
        resetDemoTravelData()
        // Warm both authentic caches through the app; do not mock catalogue data.
        val snapshot = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/places/snapshot") },
            {
                val countries = page.waitForResponse(
                    { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/countries") },
                    { openOverviewCapture() },
                )
                kotlin.test.assertTrue(countries.ok())
            },
        )
        kotlin.test.assertTrue(snapshot.ok() || snapshot.status() == 304)
        // waitForResponse observes headers, not body decode or the ordered IndexedDB
        // writes. Only disconnect after both real cache generations have committed
        // manifests and every referenced chunk key. The actual offline query and
        // selected-country assertion below still verify their readable contents.
        page.waitForCondition {
            page.evaluate(
                """
                () => new Promise(resolve => {
                    const db = globalThis.__tvIdb?.['tripventory-offline'];
                    if (!db) { resolve(false); return; }
                    const prefixes = ['tripventory.places.v1', 'tripventory.store.cache.local.countries_progress'];
                    try {
                        const tx = db.transaction('kv', 'readonly');
                        const store = tx.objectStore('kv');
                        let valid = true;
                        let manifests = 0;
                        tx.oncomplete = () => resolve(valid && manifests === prefixes.length);
                        tx.onerror = tx.onabort = () => resolve(false);
                        for (const prefix of prefixes) {
                            const request = store.get(prefix + '.manifest');
                            request.onsuccess = () => {
                                const raw = request.result;
                                if (typeof raw !== 'string') { valid = false; return; }
                                // Kotlin Long generations exceed JavaScript's exact integer range.
                                const generation = raw.match(/"generation"\s*:\s*([1-9]\d*)/);
                                let manifest;
                                try { manifest = JSON.parse(raw); } catch (_) { valid = false; return; }
                                if (!generation || !Number.isInteger(manifest.chunks) || manifest.chunks < 1 ||
                                    manifest.chunks > 10000 || typeof manifest.checksum !== 'string' || !manifest.checksum) {
                                    valid = false; return;
                                }
                                manifests++;
                                for (let i = 0; i < manifest.chunks; i++) {
                                    const key = prefix + '.g' + generation[1] + '.c' + i;
                                    const chunk = store.getKey(key);
                                    chunk.onsuccess = () => { if (chunk.result === undefined) valid = false; };
                                }
                            };
                        }
                    } catch (_) { resolve(false); }
                })
                """.trimIndent()
            ) == true
        }
        var auditingOffline = true
        val offlineRequests = mutableListOf<String>()
        val sentVisitIds = mutableListOf<String>()
        page.onRequest { request ->
            val path = request.url().substringBefore('?')
            if (auditingOffline && request.method() == "GET" &&
                (path.endsWith("/api/v1/places") || path.endsWith("/api/v1/places/snapshot") ||
                    path.endsWith("/api/v1/countries") || path.contains("/api/v1/entities/") ||
                    path.endsWith("/api/v1/visits/timeline"))) offlineRequests += path
            if (request.method() == "POST" && path.endsWith("/api/v1/sync/mutations") &&
                request.postData().orEmpty().contains("VISIT_CREATE")) {
                if (auditingOffline) offlineRequests += path
                sentVisitIds += com.google.gson.JsonParser.parseString(request.postData()).asJsonObject.get("clientMutationId").asString
            }
        }
        context.setOffline(true)
        try {
            page.locator("#quick-capture-check-in").clickCompose(minimumStableMillis = 350L)
            assertThat(page.locator("#offline-mode")).isVisible()
            typeQuickCheckIn("Matterhorn")
            val result = page.locator("[id^='visit-result-']").filter(Locator.FilterOptions().setHasText("Matterhorn")).first()
            result.waitFor()
            val placeId = checkNotNull(result.getAttribute("id")).removePrefix("visit-result-")
            result.clickComposeAndDismiss()
            val save = page.locator("#visit-save")
            val sides = page.locator("[id^='checkin-side-']")
            val italy = sides.filter(Locator.FilterOptions().setHasText("Italy"))
            italy.waitFor()
            kotlin.test.assertTrue(sides.count() >= 2)
            assertThat(save).isDisabled()
            val sideId = checkNotNull(italy.getAttribute("id")).removePrefix("checkin-side-")
            italy.clickComposeInMainList(minimumStableMillis = 350L)
            assertThat(save).isEnabled()
            save.clickComposeInMainList(minimumStableMillis = 350L)
            assertThat(page.locator("#visit-pending")).isVisible()
            kotlin.test.assertTrue(offlineRequests.isEmpty(), "Known offline must not issue visit reads/writes: $offlineRequests")
            kotlin.test.assertTrue(sentVisitIds.isEmpty())
            val synced = page.waitForResponse(
                { response ->
                    val request = response.request()
                    request.method() == "POST" && response.url().endsWith("/api/v1/sync/mutations") &&
                        request.postData().orEmpty().contains("VISIT_CREATE") && request.postData().orEmpty().contains(placeId)
                },
                { auditingOffline = false; context.setOffline(false) },
            )
            kotlin.test.assertTrue(synced.ok(), synced.text())
            val command = com.google.gson.JsonParser.parseString(synced.request().postData()).asJsonObject
            val visit = command.getAsJsonObject("visit")
            assertThat(page.locator("#visit-pending")).hasCount(0)
            kotlin.test.assertEquals(listOf(command.get("clientMutationId").asString), sentVisitIds)
            kotlin.test.assertEquals(placeId, visit.get("geoEntityId").asString)
            kotlin.test.assertEquals(listOf(sideId), visit.getAsJsonArray("countryGeoEntityIds").map { it.asString })
        } finally {
            auditingOffline = false
            context.setOffline(false)
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `quick check in selects a city inline in Visits`() = withFailureArtifact {
        resetDemoTravelData()
        openOverviewCapture()
        page.locator("#quick-capture-check-in").clickCompose(minimumStableMillis = 350L)
        typeQuickCheckIn("Paris")
        page.locator("[id^='visit-result-']").filter(Locator.FilterOptions().setHasText("Paris · City")).first().clickComposeAndDismiss()
        assertThat(page.locator("#visit-place-search")).hasText("Paris")
        assertThat(page.locator("#visit-when")).isVisible()
        assertThat(page.locator("#visit-save")).isVisible()
        assertThat(page).hasURL("$webBaseUrl/#/explore/visits")
    }
}
