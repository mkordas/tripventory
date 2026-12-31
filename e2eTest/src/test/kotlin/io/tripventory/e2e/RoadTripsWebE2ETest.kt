package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.file.Files
import java.util.regex.Pattern

class RoadTripsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("polish")
    fun `trip dates and mixed search keep the first action in reach`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        val dates = page.locator("#road-trip-dates")
        dates.clickComposeInMainList()
        val year = page.locator("#road-trip-dates-year-2025")
        year.waitFor()
        captureResponsiveEvidence("trips-dates-wide", "trips-dates-phone", year, phoneBottomInset = 156.0)
        year.clickComposeInMainList()
        page.locator("#road-trip-dates-month-5").clickComposeInMainList()
        page.locator("#road-trip-dates-day-8").clickComposeInMainList()
        page.locator("#road-trip-dates-end-2025-05-12").clickComposeInMainList()
        page.fillCompose("Szukaj miejsca", "Paris", testTagOverride = "road-trip-city-search")
        val results = page.locator("[id^='road-trip-city-option-']")
        val first = results.first()
        first.waitFor()
        assertThat(first).containsText("Paryż")
        assertThat(results.filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Lotnisko")).first()).isVisible()
        assertThat(results.filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Atrakcja")).first()).isVisible()
        captureResponsiveEvidence("trips-search-wide", "trips-search-phone", first, phoneBottomInset = 156.0)
        page.fillCompose("Szukaj miejsca", "KRK", testTagOverride = "road-trip-city-search")
        assertThat(first).containsText("Lotnisko")
        assertThat(first).containsText("KRK")
        val created = page.waitForResponse({ response ->
            response.request().method() == "POST" && response.url().endsWith("/road-trips/historical")
        }) { first.clickComposeAndDismiss() }
        assertTrue(created.ok())
        page.fillCompose("Szukaj miejsca", "Colosseum", testTagOverride = "road-trip-city-search")
        val attraction = results.filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Atrakcja")).first()
        attraction.waitFor()
        val saved = page.waitForResponse({ response ->
            response.request().method() == "PUT" && response.url().endsWith("/historical")
        }) { attraction.clickComposeAndDismiss() }
        assertTrue(saved.ok())
        val route = com.google.gson.JsonParser.parseString(saved.text()).asJsonObject
        assertTrue(route.get("distanceKm").asDouble in 1060.0..1080.0)
        assertEquals(1, route.getAsJsonArray("countriesVisited").size())
        val stops = route.getAsJsonArray("cityStops")
        assertEquals(listOf("AIRPORT", "ATTRACTION"), stops.map { it.asJsonObject.get("entityType").asString })
        val done = page.locator("#road-trip-done")
        assertThat(done).isEnabled()
        captureResponsiveEvidence("trips-route-wide", "trips-route-phone", done, phoneTripsWithoutDock = true)
        page.locator("#road-trip-stop-options-1").clickComposeInMainList()
        assertThat(page.locator("#road-trip-stop-transit")).isVisible()
        assertThat(page.locator("#road-trip-stop-remove")).isVisible()
        val reordered = page.waitForResponse({ response ->
            response.request().method() == "PUT" && response.url().endsWith("/historical")
        }) { page.locator("#road-trip-stop-up").clickCompose() }
        assertTrue(reordered.ok())
        val ordered = com.google.gson.JsonParser.parseString(reordered.text()).asJsonObject.getAsJsonArray("cityStops")
        assertEquals(listOf("ATTRACTION", "AIRPORT"), ordered.map { it.asJsonObject.get("entityType").asString })
    }

    @Test
    fun `user adds a historical road trip by choosing cities in the order visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        val stats = page.locator("#road-trip-stats")
        assertEquals(0, stats.count(), "An empty history has no distance to summarize")
        page.locator("#trip-mode").clickCompose()
        page.locator("#trip-mode-FERRY").clickCompose()
        page.selectDate("road-trip-dates", "2026-07-01", until = "2026-07-04", closesOnEndSelection = true)
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.fillCompose("Find a place", "Frankfurt")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Frankfurt · Germany")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        // Done moves the trip out of the editor and into the saved list, named after its stops.
        assertThat(page.locator("#road-trip-done")).isEnabled()
        page.locator("#road-trip-done").clickComposeInMainList()
        val card = page.locator("[id^='road-trip-item-']").first()
        assertThat(card).containsText("Paris → Frankfurt")
        assertThat(card).containsText("Ferry · July 1, 2026 – July 4, 2026")
        assertThat(card).containsText(Pattern.compile("France,.*Germany", Pattern.DOTALL))
        assertThat(card).containsText("477.9 km")
        stats.waitFor()
        page.getByText("Countries: 2 · 478 km").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `reviewed road trip stop preserves route city and explicit credited place`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.waitForCondition { page.url().endsWith("#/trips") }
        assertThat(page.getByText("Offline copy not updated. Retry to save a fresh copy.")).hasCount(0)
        page.selectDate("road-trip-dates", "2025-03-08", openFromMainList = true, openingStableMillis = 700L)
        var tripId: String? = null
        val expected = mutableListOf<Pair<String, String>>()
        for ((city, justTown) in listOf("Siena" to false, "Assisi" to true)) {
            val result = httpClient.send(backendRequest("/api/v1/places?query=$city&type=CITY").GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString())
            assertEquals(200, result.statusCode())
            val cityId = com.google.gson.JsonParser.parseString(result.body()).asJsonArray
                .map { it.asJsonObject }.single { it.get("name").asString == city }.get("geoEntityId").asString
            page.fillCompose("Find a place", city)
            val previousId = tripId
            val persisted = page.waitForResponse({ response ->
                response.request().method() == (if (previousId == null) "POST" else "PUT") &&
                    URI.create(response.url()).path == (if (previousId == null) "/api/v1/road-trips/historical"
                        else "/api/v1/road-trips/$previousId/historical")
            }) {
                // Capture the real city choice and allow lookup before the automatic save.
                page.locator("#road-trip-city-option-$cityId").clickComposeAndDismiss()
            }
            assertTrue(persisted.ok())
            val saved = com.google.gson.JsonParser.parseString(persisted.text()).asJsonObject
            tripId = saved.get("id").asString
            val banner = page.locator("[id^='city-equivalent-$cityId-']")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(banner).containsText("Just the town")
            val actualStop = saved.getAsJsonArray("cityStops").last().asJsonObject
            assertEquals(cityId, actualStop.get("geoEntityId").asString)
            val target = actualStop.get("visitTargetId").asString
            assertTrue(target != cityId, "A reviewed equivalent must be credited instead of the route city")
            if (!justTown) {
                expected += cityId to target
                // Capture the credited place and Done together, not an expanded calendar.
                // Trips uses the real main list above navigation without a capture dock.
                val dateDone = page.locator("#road-trip-dates-done")
                if (dateDone.count() > 0) {
                    dateDone.clickComposeInMainList(minimumStableMillis = 200L)
                    dateDone.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
                        com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
                }
                assertThat(page.locator("#road-trip-stats-toggle")).hasCount(0)
                captureResponsiveEvidence("road-trip-equivalent-wide", "road-trip-equivalent-phone", banner,
                    phoneFrame = page.locator("#road-trip-done"), phoneTripsWithoutDock = true)
            } else {
                val changed = page.waitForResponse({ response ->
                    response.request().method() == "PUT" &&
                        URI.create(response.url()).path == "/api/v1/road-trips/$tripId/historical"
                }) { banner.locator("[id^='city-equivalent-toggle-$cityId-']").clickComposeInMainList() }
                assertTrue(changed.ok())
                expected += cityId to cityId
            }
        }
        val savedId = checkNotNull(tripId)
        val finished = page.waitForResponse({ response ->
            response.request().method() == "PUT" && URI.create(response.url()).path == "/api/v1/road-trips/$savedId/historical"
        }) { page.locator("#road-trip-done").clickComposeInMainList(minimumStableMillis = 350L) }
        assertTrue(finished.ok())
        val persisted = com.google.gson.JsonParser.parseString(finished.text()).asJsonObject.getAsJsonArray("cityStops")
        assertEquals(expected, persisted.map { row ->
            val stop = row.asJsonObject
            val cityId = stop.get("geoEntityId").asString
            cityId to (stop.get("visitTargetId")?.takeUnless { it.isJsonNull }?.asString ?: cityId)
        })
    }

    @Test
    fun `GPX city choices preserve exact route and credited attraction only on explicit save`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/trips")
        val writeRequests = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && (request.url().endsWith("/api/v1/road-trips/historical") ||
                    request.url().substringBefore('?').endsWith("/api/v1/visits"))) writeRequests += request.postData().orEmpty()
        }
        // Real local GPX chooser and server catalogue lookup, no provider calls.
        val gpx = Files.createTempFile("reviewed-route-", ".gpx")
        try {
            Files.writeString(gpx, """<gpx version="1.1" creator="Tripventory test" xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg><trkpt lat="43.3188" lon="11.3308"/><trkpt lat="43.0707" lon="12.6196"/></trkseg></trk></gpx>""")
            val choose = page.locator("#road-trip-gpx-pick-file")
            val picker = page.waitForFileChooser { choose.clickComposeInMainList() }
            val preview = page.waitForResponse({ response -> response.request().method() == "POST" &&
                URI.create(response.url()).path == "/api/v1/road-trips/gpx/preview" }) { picker.setFiles(gpx) }
            assertTrue(preview.ok(), "GPX preview failed: ${preview.status()} ${preview.text()}")
            val suggestions = com.google.gson.JsonParser.parseString(preview.text()).asJsonObject.getAsJsonArray("suggestions")
            val expected = mutableListOf<Pair<String, String>>()
            for ((city, justTown) in listOf("Siena" to false, "Assisi" to true)) {
                val index = suggestions.indexOfFirst { row ->
                    row.asJsonObject.getAsJsonArray("candidateCities").any { it.asJsonObject.get("name").asString == city }
                }
                assertTrue(index >= 0, "Real GPX preview must include $city")
                val match = suggestions[index].asJsonObject.getAsJsonArray("candidateCities").single {
                    it.asJsonObject.get("name").asString == city
                }.asJsonObject
                val cityId = match.get("geoEntityId").asString
                val equivalents = page.waitForResponse({ response -> response.url().contains("/api/v1/places/city-equivalents") &&
                    response.url().contains(cityId) }) {
                    page.locator("#road-trip-gpx-candidate-$index-$cityId").clickComposeInMainList()
                }
                assertTrue(equivalents.ok())
                val equivalent = com.google.gson.JsonParser.parseString(equivalents.text()).asJsonArray.single().asJsonObject
                assertEquals(if (city == "Siena") "717" else "990", equivalent.get("unescoRef").asString)
                val attractionId = equivalent.get("attractionGeoEntityId").asString
                val banner = page.locator("#city-equivalent-$cityId-gpx-$index")
                com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(banner).containsText(equivalent.get("attractionName").asString)
                if (justTown) {
                    banner.locator("#city-equivalent-toggle-$cityId-gpx-$index").clickComposeInMainList()
                    com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(banner).containsText("Show attraction")
                }
                expected += cityId to (if (justTown) cityId else attractionId)
            }
            assertTrue(writeRequests.isEmpty(), "Preview and choices must not create visits or trips")
            val saved = page.waitForResponse({ response -> response.request().method() == "POST" &&
                URI.create(response.url()).path == "/api/v1/road-trips/historical" }) {
                page.locator("#road-trip-gpx-create").clickComposeInMainList()
            }
            assertTrue(saved.ok(), "GPX save failed: ${saved.status()} ${saved.text()}")
            val data = com.google.gson.JsonParser.parseString(saved.text()).asJsonObject
            assertEquals(expected, data.getAsJsonArray("cityStops").map { row ->
                val stop = row.asJsonObject
                val cityId = stop.get("geoEntityId").asString
                cityId to (stop.get("visitTargetId")?.takeUnless { it.isJsonNull }?.asString ?: cityId)
            })
            assertEquals(1, writeRequests.size, "One historical trip, no extra explicit visit")
            val tripId = data.get("id").asString
            page.waitForCondition { page.url().contains(tripId) }
            page.reload()
            page.waitForCondition { page.url().contains(tripId) }
            page.getByText("Siena", Page.GetByTextOptions().setExact(true)).first().waitFor()
        } finally {
            Files.deleteIfExists(gpx)
        }
    }

    @Test
    @Tag("smoke")
    fun `a past trip added while the server is unreachable waits to sync and can be discarded`() = withFailureArtifact {
        page.route("**/api/v1/road-trips/historical") { route ->
            if (route.request().method() == "POST") route.fulfill(Route.FulfillOptions().setStatus(503).setBody("unavailable"))
            else route.resume()
        }
        page.route("**/api/v1/sync/mutations") { route ->
            if (route.request().method() == "POST") route.fulfill(Route.FulfillOptions().setStatus(503).setBody("unavailable"))
            else route.resume()
        }
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2026-08-01", openFromMainList = true)
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Trip saved on this device. It will sync when the connection returns.").waitFor()
        page.locator("#road-trip-done").clickComposeInMainList()
        page.getByText("Waiting to sync", Page.GetByTextOptions().setExact(true)).waitFor()
        // The historical form collapses and the queue moves inside the main list.
        // Settle against the real list frame before capturing evidence or clicking discard.
        val discard = page.locator("#road-trip-queued-discard")
        discard.waitFor()
        captureResponsiveEvidence(
            "road-trip-queued-wide",
            "road-trip-queued-phone",
            discard,
            phoneBottomInset = 156.0,
            phoneFrame = page.locator("#road-trip-queued-status"),
        )
        discard.clickComposeInMainList()
        discard.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.DETACHED,
        ))
        page.getByText("Waiting to sync", Page.GetByTextOptions().setExact(true)).waitFor(
            com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED)
        )
        // The injected 503 is the scenario under test: drop only its console/response diagnostics, any later error still fails.
        consoleErrors.clear(); serverErrorResponses.clear(); failedApiRequests.clear()
    }

    @Test
    fun `hiking is a selectable mode and is retained for a historical trip`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.locator("#trip-mode").clickCompose()
        page.locator("#trip-mode-HIKING").clickCompose()
        // Pick only a departure date, leaving the end open.
        page.selectDate("road-trip-dates", "2026-10-10")
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        assertThat(page.locator("#road-trip-done")).isEnabled()
        page.locator("#road-trip-done").clickComposeInMainList()
        assertThat(page.locator("[id^='road-trip-item-']")).containsText("Hiking · From October 10, 2026")
        page.getByText("Countries: 1 · Distance unavailable", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#road-trip-stats-toggle").clickComposeInMainList()
        page.getByText("Most used", Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    @Tag("smoke")
    fun `a trip opens on its own page with a map and a shareable summary`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        // Dated far before every other E2E trip: the first-time chip is server-side and counts the whole history.
        // Stops without their own dates inherit only a bounded trip interval (stopFactDate).
        page.waitForCondition { page.url().endsWith("#/trips") }
        assertThat(page.getByText("Offline copy not updated. Retry to save a fresh copy.")).hasCount(0)
        page.selectDate("road-trip-dates", "2000-07-01", until = "2000-07-04", closesOnEndSelection = true,
            openFromMainList = true, openingStableMillis = 700L)
        page.locator("#road-trip-city-search").waitFor()
        for ((query, label) in listOf("Paris" to "+ Paris · France", "Frankfurt" to "+ Frankfurt · Germany")) {
            page.fillCompose("Find a place", query)
            page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName(label)).clickComposeAndDismiss()
        }
        page.getByText("Past trip saved").waitFor()
        assertThat(page.locator("#road-trip-done")).isEnabled()
        page.locator("#road-trip-done").clickComposeInMainList()
        val saved = page.locator("[id^='road-trip-item-']").filter(
            com.microsoft.playwright.Locator.FilterOptions().setHasText("Paris → Frankfurt"))
        fun assertFranceFirstVisit() {
            assertThat(saved).containsText("★")
            assertThat(saved).containsText("France")
            // The first-visit group may be merged into the clickable card or
            // exposed as a labelled descendant; require the actual country label.
            val franceFirst = Pattern.compile("\\bFirst recorded visit: France\\b")
            val labelled = saved.and(page.getByLabel(franceFirst)).or(saved.getByLabel(franceFirst))
            assertThat(labelled.first()).isVisible()
        }
        assertFranceFirstVisit()
        captureResponsiveEvidence("first-road-visit-wide", "first-road-visit-phone",
            saved, phoneBottomInset = 88.0)
        val originalViewport = requireNotNull(page.viewportSize())
        val mainList = page.locator("#main-scroll-list")
        val originalList = requireNotNull(mainList.boundingBox())
        val originalCard = requireNotNull(saved.boundingBox())
        // The viewport can resize before Compose has replaced its canvas/semantics layout.
        // Require the phone card geometry, then the original wide geometry before clicking.
        page.setViewportSize(390, 844)
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
            val list = mainList.boundingBox()
            val card = saved.boundingBox()
            list != null && card != null && list.width <= 391.0 &&
                card.width <= 390.0 && card.x >= 0.0 && card.x + card.width <= 391.0
        }
        saved.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        assertFranceFirstVisit()
        page.setViewportSize(originalViewport.width, originalViewport.height)
        var stableWideFrames = 0
        page.waitForCondition {
            page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
            val list = mainList.boundingBox()
            val card = saved.boundingBox()
            val restored = list != null && card != null &&
                kotlin.math.abs(list.x - originalList.x) < 1.0 &&
                kotlin.math.abs(list.width - originalList.width) < 1.0 &&
                kotlin.math.abs(card.x - originalCard.x) < 1.0 &&
                kotlin.math.abs(card.width - originalCard.width) < 1.0
            stableWideFrames = if (restored) stableWideFrames + 1 else 0
            stableWideFrames >= 3
        }
        // The responsive layout reflows after restoring the desktop viewport.
        // Click the stable painted card itself, away from the action menu.
        saved.scrollComposeInMainList(minimumStableMillis = 350L)
        val savedBounds = saved.requireStablePaintedBounds()
        assertThat(saved).isEnabled()
        page.mouse().click(savedBounds.x + savedBounds.width * 0.25, savedBounds.y + savedBounds.height / 2.0)
        page.locator("#road-trip-detail-page").waitFor()
        page.locator("#road-trip-detail-map").waitFor()
        assertThat(page.locator("#road-trip-detail-first-time")).containsText("First recorded visit")
        // The actual dated city trip has no attraction-bound experience summary.
        // Unknown timing must not invent a warning or recommendation.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-timing-strip")
        ).hasCount(0)
        page.locator("#road-trip-detail-share").clickCompose()
        page.locator("#road-trip-detail-share-text").waitFor()
        page.getByText("1. Paris (France)").waitFor()
        page.getByText("Close", Page.GetByTextOptions().setExact(true)).clickCompose()
        assertThat(page.locator("#road-trip-detail-share-text")).hasCount(0)
        page.locator("#road-trip-detail-back").clickComposeInMainList()
        assertThat(saved).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `a completed trip shows places only that trip added`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        // This identity is in LocalReferenceDataSeeder even without the full catalogue.
        page.selectDate("road-trip-dates", "1998-04-12", until = "1998-04-14", closesOnEndSelection = true)
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.locator("#road-trip-done").clickComposeInMainList()
        val saved = page.locator("[id^='road-trip-item-']").filter(
            com.microsoft.playwright.Locator.FilterOptions().setHasText("Paris"))
        saved.clickComposeInMainList(horizontalFraction = 0.25)
        page.locator("#road-trip-detail-page").waitFor()
        val card = page.locator("#road-trip-unique-contribution")
        card.waitFor()
        page.getByText("Only this trip", Page.GetByTextOptions().setExact(true)).waitFor()
        val country = page.locator("[id^='road-trip-unique-country-']")
        val city = page.locator("[id^='road-trip-unique-city-']").first()
        assertThat(country).containsText("France")
        assertThat(country).containsText("From Paris")
        assertThat(city).containsText("Paris")
        assertThat(city).containsText("Trip stop")
        assertThat(city).not().containsText("From Paris")
        captureResponsiveEvidence("road-trip-unique-wide", "road-trip-unique-phone", card, phoneBottomInset = 112.0)
        // The real row opens the credited entity, not its stop or a guessed city identity.
        val creditedCountry = page.locator("[id^='road-trip-unique-country-']").first()
        val creditedId = requireNotNull(creditedCountry.getAttribute("id")).removePrefix("road-trip-unique-country-")
        val stopCityId = requireNotNull(page.locator("[id^='road-trip-unique-city-']").first().getAttribute("id"))
            .removePrefix("road-trip-unique-city-")
        assertTrue(creditedId.isNotBlank() && creditedId != stopCityId)
        creditedCountry.clickComposeInMainList()
        page.waitForURL(Pattern.compile(".*#/explore/" + Pattern.quote(creditedId) + "$"))
        page.goBack()
        page.locator("#road-trip-detail-page").waitFor()
        page.locator("#road-trip-detail-back").clickComposeInMainList()
        assertThat(saved).isVisible()
    }

    @Test
    fun `a trip can be named, and a deleted trip comes back with undo`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.locator("#road-trip-add-name").clickComposeInMainList()
        page.fillCompose("Trip name (optional)", "Weekend away")
        assertThat(page.locator("#road-trip-done")).isEnabled()
        page.locator("#road-trip-done").clickComposeInMainList()
        val named = page.locator("[id^='road-trip-item-']").filter(
            com.microsoft.playwright.Locator.FilterOptions().setHasText("Weekend away"))
        assertThat(named).isVisible()

        page.locator("[id^=road-trip-options-]").first().clickComposeInMainList()
        page.locator("[id^=road-trip-delete-]").first().clickCompose()
        page.getByText("Trip deleted").waitFor()
        assertThat(named).isHidden()
        page.locator("#road-trip-undo-delete").clickComposeInMainList()
        assertThat(named).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `exported GPX uses the explicit trip name for its download`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2025-03-08", openFromMainList = true)
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        // Wait for this exact name's debounced save; Done is disabled while it is in flight.
        page.locator("#road-trip-add-name").clickComposeInMainList()
        val titled = page.waitForResponse(
            { response ->
                response.request().method() == "PUT" &&
                    response.url().contains("/api/v1/road-trips/") &&
                    response.url().endsWith("/historical") &&
                    response.request().postData().orEmpty().contains("Weekend / test GPX")
            },
            { page.fillCompose("Trip name (optional)", "Weekend / test GPX") }
        )
        assertTrue(titled.ok(), "The named trip must be persisted before leaving the editor")
        val done = page.locator("#road-trip-done")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(done).isEnabled()
        done.clickComposeInMainList()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(done).isHidden()
        page.locator("[id^='road-trip-item-']").filter(
            com.microsoft.playwright.Locator.FilterOptions().setHasText("Weekend / test GPX")
        ).clickComposeInMainList(horizontalFraction = 0.25)
        page.locator("#road-trip-detail-page").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-detail-title")
        ).hasText("Weekend / test GPX")
        // A valid single city has no route distance, but its coordinates are not missing.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-detail-distance-note")
        ).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-map-note")
        ).hasCount(0)

        val download = page.waitForDownload { page.locator("#road-trip-detail-gpx-export").clickComposeInMainList() }
        assertEquals("tripventory-Weekend-test-GPX.gpx", download.suggestedFilename())
        val gpx = Files.readString(download.path())
        assertTrue(gpx.contains("<name>Weekend / test GPX</name>"), "Filename sanitation must not change the GPX track title")
        assertTrue(gpx.contains("<trkpt "), "The GPX still contains the original trip coordinates")
        val notice = page.locator("#road-trip-detail-notice")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(notice).hasText("GPX file ready.")
        if (evidenceRequested("road-trip-named-gpx-ready")) {
            notice.scrollComposeInMainList()
            captureEvidence("road-trip-named-gpx-ready")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("cross-browser")
    fun `road trip web surface offers travel log and GPX without a recording notice`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-record-mobile-only")
        ).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#open-logbook")).isEnabled()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#road-trip-record-card")).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#road-trip-gpx-pick-file")).isEnabled()
        page.getByText("Add a past trip").waitFor()
        page.locator("#road-trip-city-search").waitFor()
        val choose = page.locator("#road-trip-gpx-pick-file")
        if (evidenceRequested("road-trip-web-gpx-choice-wide")) {
            choose.scrollComposeIntoView()
            captureEvidence("road-trip-web-gpx-choice-wide")
        }
        if (evidenceRequested("road-trip-web-gpx-choice-phone")) {
            page.setViewportSize(390, 844)
            page.waitForCondition { (page.locator("#main-scroll-list").boundingBox()?.width ?: Double.MAX_VALUE) <= 391.0 }
            choose.scrollComposeInMainList(browserBottomInset = 156.0)
            assertThat(page.locator("#global-header #global-quick-capture")).hasCount(1)
            assertThat(page.locator("#global-action-dock")).hasCount(0)
            page.waitForCondition {
                val control = choose.boundingBox() ?: return@waitForCondition false
                val nav = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
                control.y >= 0.0 && control.y + control.height <= nav.y - 8.0
            }
            captureEvidence("road-trip-web-gpx-choice-phone", stable = true)
        }
        page.setViewportSize(390, 844)
        choose.scrollComposeInMainList(browserBottomInset = 156.0)
        val picker = page.waitForFileChooser {
            choose.clickComposeInMainList()
        }
        org.junit.jupiter.api.Assertions.assertFalse(picker.isMultiple(), "The real GPX chooser selects one track")
        picker.setFiles(emptyArray<java.nio.file.Path>())
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(choose).isEnabled()
    }

    @Test
    fun `tab adds the first suggested place and keeps typing in the search field`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.fillCompose("Find a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName("+ Paris · France")).waitFor()
        page.keyboard().press("Tab")
        page.getByText("1. Paris").waitFor()
        page.keyboard().type("Frankfurt")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName("+ Frankfurt · Germany")).waitFor()
        page.keyboard().press("Tab")
        page.getByText("2. Frankfurt").waitFor()
    }

    @Test
    @Tag("mobile")
    @Tag("touch")
    fun `empty trip editor opens on demand and keeps a started search visible`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        val editor = page.locator("#road-trip-editor")
        editor.waitFor()
        val compact = checkNotNull(editor.boundingBox())
        val journal = checkNotNull(page.locator("#open-logbook").boundingBox())
        val gpx = checkNotNull(page.locator("#road-trip-gpx-pick-file").boundingBox())
        assertTrue(compact.height in 40.0..48.0 && compact.width in 80.0..160.0 &&
            compact.x + compact.width <= journal.x && journal.x + journal.width <= gpx.x &&
            kotlin.math.abs(compact.y + compact.height / 2 - gpx.y - gpx.height / 2) <= 4.0,
            "The primary action, journal and GPX must fit on one phone toolbar")
        val search = page.locator("#road-trip-city-search")
        assertEquals(0, search.count())
        editor.tapComposeInMainList()
        search.waitFor()
        page.locator("#road-trip-collapse").tapComposeInMainList()
        page.waitForCondition { search.count() == 0 }
        editor.tapComposeInMainList()
        search.waitFor()
        page.fillCompose("Find a place", "Paris")
        page.waitForCondition { page.locator("#road-trip-collapse").count() == 0 }
        assertTrue(search.isVisible)
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    @Tag("mobile")
    fun `a saved city trip retains localized route labels after refresh`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").waitFor()
        if (URI.create(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        page.locator("#navigation-road_trips").clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/trips") }
        val editor = page.locator("#road-trip-editor")
        editor.waitFor()
        assertThat(page.getByText("Kopia offline nie została zaktualizowana")).hasCount(0)
        editor.clickPaintedControl("main-scroll-list")
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2026-07-01", until = "2026-07-04", closesOnEndSelection = true)
        val cities = listOf(
            Triple("Paris", "Paryż", "20000000-0000-4000-8000-000000000003"),
            Triple("Frankfurt", "Frankfurt", "20000000-0000-4000-8000-000000000002"),
        )
        val expectedStops = cities.map { (_, localized, cityId) -> cityId to localized }
        fun orderedStops(trip: com.google.gson.JsonObject) = trip.getAsJsonArray("cityStops").map { stop ->
            val savedStop = stop.asJsonObject
            savedStop.get("geoEntityId").asString to savedStop.get("cityName").asString
        }
        var tripId: String? = null
        for ((index, city) in cities.withIndex()) {
            val (query, localized, cityId) = city
            val results = page.waitForResponse({ response ->
                val uri = URI.create(response.url())
                val parameters = uri.query.orEmpty().split('&')
                response.request().method() == "GET" && uri.path == "/api/v1/places" &&
                    "query=$query" in parameters && "type=CITY" in parameters
            }, {
                page.fillCompose("Szukaj miejsca", query, testTagOverride = "road-trip-city-search")
            })
            assertTrue(results.ok(), "City search for $query failed: HTTP ${results.status()}")
            val places = com.google.gson.JsonParser.parseString(results.text()).asJsonArray
            assertTrue(places.any {
                val place = it.asJsonObject
                place.get("geoEntityId")?.asString == cityId && place.get("name")?.asString == localized
            }, "City search must return the localized reference city $localized for $query")
            val option = page.locator("#road-trip-city-option-$cityId")
            // Playwright evaluates patterns in the browser, where Java's Pattern.quote escapes are literal.
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(option)
                .hasAccessibleName(Pattern.compile("^\\+ $localized(?:\\s|$)"))
            val alreadySaved = tripId
            // The autosave response triggers a second list refresh that can shift the
            // editor. Observe both responses before using the next canvas position.
            val refreshed = page.waitForResponse({ response ->
                response.request().method() == "GET" && URI.create(response.url()).path == "/api/v1/road-trips"
            }, {
                val save = page.waitForResponse({ response ->
                    val expectedPath = if (alreadySaved == null) "/api/v1/road-trips/historical"
                        else "/api/v1/road-trips/$alreadySaved/historical"
                    val expectedMethod = if (alreadySaved == null) "POST" else "PUT"
                    response.request().method() == expectedMethod && URI.create(response.url()).path == expectedPath
                }, { option.clickComposeAndDismiss() })
                assertTrue(save.ok(), "Autosave after adding $localized failed: HTTP ${save.status()}")
                val savedId = com.google.gson.JsonParser.parseString(save.text()).asJsonObject.get("id").asString
                if (alreadySaved == null) tripId = savedId else assertEquals(alreadySaved, savedId)
            })
            assertTrue(refreshed.ok(), "Autosave list refresh failed: HTTP ${refreshed.status()}")
            val refreshedTrip = com.google.gson.JsonParser.parseString(refreshed.text()).asJsonArray
                .map { it.asJsonObject }.single { it.get("id").asString == tripId }
            assertEquals(expectedStops.take(index + 1), orderedStops(refreshedTrip))
        }
        page.getByText("Zapisano odbytą podróż").waitFor()
        val savedId = checkNotNull(tripId)
        val done = page.locator("#road-trip-done")
        // Done performs a final async PUT even if the autosave already put the route in the list.
        val finished = page.waitForResponse({ response ->
            response.request().method() == "PUT" &&
                URI.create(response.url()).path == "/api/v1/road-trips/$savedId/historical"
        }, { done.clickComposeInMainList(minimumStableMillis = 350L) })
        assertTrue(finished.ok(), "Finishing the saved trip failed: HTTP ${finished.status()}")
        done.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
            com.microsoft.playwright.options.WaitForSelectorState.HIDDEN
        ))
        val finishedTrip = com.google.gson.JsonParser.parseString(finished.text()).asJsonObject
        assertEquals(savedId, finishedTrip.get("id").asString)
        assertEquals(expectedStops, orderedStops(finishedTrip), "Final save persisted the localized ordered city identities")
        val trip = page.locator("#road-trip-item-$savedId")
        fun assertLocalizedRouteVisible() {
            // Closing the editor collapses its height and can leave the card outside the phone viewport.
            trip.scrollComposeInMainList()
            val card = com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(trip)
            card.isVisible()
            // Compose merges the title into this clickable card's accessible name.
            card.hasAccessibleName(Pattern.compile("^Paryż → Frankfurt\\s+Samochód\\b"))
        }
        assertLocalizedRouteVisible()
        val loaded = page.waitForResponse(
            { it.request().method() == "GET" && URI.create(it.url()).path == "/api/v1/road-trips" },
            { page.reload() },
        )
        assertTrue(loaded.ok(), "The saved route must reload from the server: HTTP ${loaded.status()}")
        val persisted = com.google.gson.JsonParser.parseString(loaded.text()).asJsonArray
            .map { it.asJsonObject }.single { it.get("id").asString == savedId }
        assertEquals(expectedStops, orderedStops(persisted), "Reload preserved localized ordered city identities")
        assertLocalizedRouteVisible()

        val sort = page.locator("#road-trip-sort")
        fun assertSortHeader() {
            val heading = page.locator("#road-trip-list-heading")
            heading.scrollComposeInMainList()
            assertThat(sort).containsText("Ostatnio dodane")
            page.waitForCondition {
                val title = heading.boundingBox()
                val choice = sort.boundingBox()
                val list = page.locator("#main-scroll-list").boundingBox()
                title != null && choice != null && list != null &&
                    choice.width >= 85.0 && choice.height in 32.0..64.0 &&
                    choice.x >= title.x + title.width && choice.x + choice.width <= list.x + list.width + 1 &&
                    kotlin.math.abs(choice.y + choice.height / 2 - title.y - title.height / 2) <= 8.0
            }
        }
        assertSortHeader()
        sort.clickComposeInMainList()
        page.locator("#road-trip-sort-date").clickCompose()
        assertThat(sort).containsText("Data podróży")
        sort.clickComposeInMainList()
        page.locator("#road-trip-sort-added").clickCompose()
        assertSortHeader()
        trip.scrollComposeInMainList(browserBottomInset = 152.0, minimumStableMillis = 350L)
        assertThat(trip).containsText("Francja")
        assertThat(trip).containsText("Niemcy")
        val phoneCard = checkNotNull(trip.boundingBox())
        assertTrue(phoneCard.height <= 120, "Compact phone itinerary height: ${phoneCard.height}")
        assertTrue(phoneCard.y + phoneCard.height < 692, "Phone itinerary must clear fixed navigation: $phoneCard")
        page.setViewportSize(360, 844)
        page.waitForCondition { (page.locator("#main-scroll-list").boundingBox()?.width ?: 0.0) in 240.0..360.0 }
        assertSortHeader()
        page.setViewportSize(320, 844)
        assertSortHeader()
        page.setViewportSize(1440, 1000)
        page.waitForCondition { (page.locator("#main-scroll-list").boundingBox()?.width ?: 0.0) > 600.0 }
        assertSortHeader()
        captureResponsiveEvidence("trips-wide", "trips-phone", trip, phoneBottomInset = 152.0, restoreListGeometry = false)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("mobile-pinch")
    fun `a recorded antimeridian route keeps its endpoints while zooming`() = withFailureArtifact {
        val client = java.net.http.HttpClient.newHttpClient()
        fun post(path: String, data: String, expected: Int): String {
            val result = client.send(
                backendRequest(path).timeout(java.time.Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(java.net.http.HttpRequest.BodyPublishers.ofString(data)).build(),
                java.net.http.HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(expected, result.statusCode(), "Synthetic GPS fixture request failed: $path")
            return result.body()
        }
        val trip = com.google.gson.JsonParser.parseString(
            post("/api/v1/road-trips/recordings", """{"title":"Antimeridian GPS fixture","travelMode":"CAR"}""", 201)
        ).asJsonObject.get("id").asString
        val started = java.time.Instant.now().minusSeconds(10)
        val points = listOf(9.8 to 179.1, 10.1 to 179.8, 10.3 to -179.1)
            .mapIndexed { i, (lat, lon) ->
                """{"clientSampleId":"${java.util.UUID.randomUUID()}","sequenceNo":$i,"recordedAt":"${started.plusSeconds(i.toLong())}","latitude":$lat,"longitude":$lon,"accuracyMeters":8}"""
            }.joinToString(",")
        post("/api/v1/road-trips/$trip/points", """{"points":[$points]}""", 200)
        post("/api/v1/road-trips/$trip/stop", "{}", 200)
        val browserMutations = mutableListOf<String>()
        page.onRequest { request ->
            val path = request.url().substringBefore('?')
            if (request.method() in setOf("POST", "PUT", "PATCH", "DELETE") &&
                (path.contains("/api/v1/road-trips") || path.contains("/api/v1/flights") || path.contains("/api/v1/visits"))) {
                browserMutations += request.method() + " " + path
            }
        }
        val tripUrl = "$webBaseUrl/#/trips/$trip"
        page.navigate(tripUrl)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#road-trip-detail-title"))
            .hasText("Antimeridian GPS fixture")
        val capture = page.locator("#global-header #global-quick-capture")
        assertThat(capture).hasCount(1)
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        captureEvidence("road-trip-detail-capture-phone", stable = true)
        // The detail header remains functional; it must not require a fixed dock.
        // Quick Capture's real parser-status read may insert an extra card while
        // the modal is entering. Let that actual layout input settle before the
        // Close action: an early bottom-edge click can hit Import flights instead.
        val parserStatus = page.waitForResponse({ it.request().method() == "GET" &&
            it.url().substringBefore('?').endsWith("/api/v1/proposals/travel-text/status") }) {
            capture.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        }
        assertTrue(parserStatus.ok(), "Quick Capture's actual capability read must succeed")
        val pasteAvailable = com.google.gson.JsonParser.parseString(parserStatus.text()).asJsonObject.get("available").asBoolean
        val sheet = page.locator("#quick-capture-sheet")
        assertThat(sheet).isVisible()
        assertThat(sheet.locator("#quick-capture-paste-text")).hasCount(if (pasteAvailable) 1 else 0)
        val close = sheet.locator("#quick-capture-close")
        val importAction = sheet.locator("#quick-capture-import")
        // Observe actual separate controls, not merely a visible dialog node.
        var lastControlGeometry = "not yet measured"
        try {
            page.waitForCondition {
                val c = close.boundingBox()
                val i = importAction.boundingBox()
                val viewport = requireNotNull(page.viewportSize())
                lastControlGeometry = "close=${c?.let { "${it.x},${it.y},${it.width},${it.height}" }} " +
                    "import=${i?.let { "${it.x},${it.y},${it.width},${it.height}" }} " +
                    "viewport=${viewport.width}×${viewport.height}"
                c != null && i != null && c.width >= 44 && c.height >= 44 &&
                    c.x >= 0 && c.x + c.width <= viewport.width &&
                    c.y >= 0 && c.y + c.height < i.y && c.y + c.height <= viewport.height && i.y < viewport.height
            }
        } catch (timeout: com.microsoft.playwright.TimeoutError) {
            println("Quick Capture Close/Import geometry: $lastControlGeometry")
            throw timeout
        }
        close.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(sheet).isHidden()
        assertThat(page.locator("#flight-import-back")).hasCount(0)
        assertThat(page.locator("#road-trip-detail-title")).hasText("Antimeridian GPS fixture")
        assertEquals(tripUrl, page.url(), "Closing Quick Capture must retain the exact recorded trip route")
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        val map = page.locator("#road-trip-detail-map")
        map.scrollComposeInMainList()

        fun horizontalEndpointDistance(): Double? {
            val image = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(map.screenshot()))
            fun centerX(rgb: Int): Double? {
                var count = 0
                var sumX = 0L
                val row = IntArray(image.width)
                for (y in 0 until image.height) {
                    image.getRGB(0, y, image.width, 1, row, 0, image.width)
                    for (x in row.indices) if ((row[x] and 0xffffff) == rgb) {
                        count++
                        sumX += x
                    }
                }
                return if (count < 4) null else sumX.toDouble() / count
            }
            val start = centerX(0x2e7d32) ?: return null
            val end = centerX(0xc62828) ?: return null
            return kotlin.math.abs(end - start)
        }

        page.waitForCondition { (horizontalEndpointDistance() ?: 0.0) > 20.0 }
        val before = requireNotNull(horizontalEndpointDistance())
        captureEvidence("road-trip-gps-antimeridian-phone")
        page.locator("#road-trip-map-zoom-out").clickComposeInMainList()
        page.waitForCondition { horizontalEndpointDistance()?.let { it in 10.0..(before * 0.8) } == true }
        captureEvidence("road-trip-gps-antimeridian-zoom-phone")
        val zoomedOut = requireNotNull(horizontalEndpointDistance())
        fun browserScale() = (page.evaluate("() => window.visualViewport?.scale ?? 1") as Number).toDouble()
        val pageScale = browserScale()
        assertTrue((page.evaluate("() => navigator.maxTouchPoints") as Number).toInt() > 0,
            "This regression needs actual browser mobile touch emulation")
        fun pinch(cx: Double, cy: Double, start: Double, end: Double) {
            val touch = context.newCDPSession(page)
            fun send(type: String, radius: Double?) = touch.send("Input.dispatchTouchEvent", com.google.gson.JsonObject().apply {
                addProperty("type", type)
                add("touchPoints", com.google.gson.JsonArray().apply {
                    if (radius != null) for ((id, sign) in listOf(0 to -1, 1 to 1)) {
                        add(com.google.gson.JsonObject().apply {
                            addProperty("id", id); addProperty("x", cx + sign * radius); addProperty("y", cy)
                        })
                    }
                })
            })
            try {
                send("touchStart", start)
                try {
                    for (step in 1..8) {
                        send("touchMove", start + (end - start) * step / 8.0)
                        page.evaluate("() => new Promise(resolve => requestAnimationFrame(resolve))")
                    }
                } finally { send("touchEnd", null) }
            } finally { touch.detach() }
        }
        fun pinchMap(start: Double, end: Double) {
            val frame = requireNotNull(map.boundingBox())
            pinch(frame.x + frame.width / 2.0, frame.y + frame.height / 2.0, start, end)
        }
        pinchMap(36.0, 60.0)
        page.waitForCondition { (horizontalEndpointDistance() ?: 0.0) > zoomedOut * 1.25 }
        assertTrue(kotlin.math.abs(browserScale() - pageScale) < 0.01, "Map pinch must not scale the browser viewport")
        captureEvidence("road-trip-pinch-phone", stable = true)
        pinchMap(60.0, 36.0)
        page.waitForCondition { horizontalEndpointDistance()?.let { it in zoomedOut * 0.8..zoomedOut * 1.2 } == true }
        assertTrue(kotlin.math.abs(browserScale() - pageScale) < 0.01, "Reverse pinch must keep the browser viewport unchanged")
        page.locator("#next-trip-road").clickComposeInMainList(browserBottomInset = 112.0)
        val area = page.locator("#next-trip-area")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(area).containsText("recorded track")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#next-trip-title"))
            .hasText("Antimeridian GPS fixture")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#next-trip-map")).isVisible()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#next-trip-scale")).isVisible()
        val bounds = checkNotNull(area.boundingBox())
        check(bounds.y >= 0 && bounds.y + bounds.height <= checkNotNull(page.viewportSize()).height - 112.0)
        val tripDialog = page.locator("#next-trip-dialog")
        val trackMap = page.locator("#next-trip-map")
        val empty = page.locator("#next-trip-empty")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(empty).hasText("No places in this area.")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("[id^='next-trip-place-']")).hasCount(0)
        var stableGeometry: List<Double>? = null
        var stableSince = 0L
        page.waitForCondition {
            val panel = tripDialog.boundingBox()
            val mapBounds = trackMap.boundingBox()
            val caption = empty.boundingBox()
            if (panel == null || mapBounds == null || caption == null) {
                stableGeometry = null
                return@waitForCondition false
            }
            val bottom = panel.y + panel.height
            val viewport = requireNotNull(page.viewportSize())
            val right = panel.x + panel.width
            val fits = mapBounds.height >= panel.height * 0.60 &&
                panel.y >= 0 && bottom <= viewport.height &&
                mapBounds.x >= panel.x - 1 && mapBounds.x + mapBounds.width <= right + 1 &&
                caption.x >= panel.x - 1 && caption.x + caption.width <= right + 1 &&
                mapBounds.y >= panel.y && caption.y >= mapBounds.y + mapBounds.height &&
                caption.y + caption.height <= bottom && bottom - (caption.y + caption.height) <= panel.height * 0.16
            if (!fits) {
                stableGeometry = null
                return@waitForCondition false
            }
            val geometry = listOf(panel, mapBounds, caption).flatMap { listOf(it.x, it.y, it.width, it.height) }
            val now = System.nanoTime()
            if (stableGeometry?.zip(geometry)?.all { (before, after) -> kotlin.math.abs(before - after) <= 1 } != true) {
                stableGeometry = geometry
                stableSince = now
            }
            now - stableSince >= 350_000_000L
        }
        captureEvidence("next-trip-track-phone")
        page.locator("#next-trip-close").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(area).hasCount(0)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#road-trip-detail-title"))
            .hasText("Antimeridian GPS fixture")

        // Positive control in the same mobile browser after leaving the map: a
        // no-op browser zoom configuration must not make the map assertion pass.
        page.navigate("$webBaseUrl/#/trips")
        assertThat(page.locator("#road-trip-list-heading")).isVisible()
        assertThat(map).hasCount(0)
        val list = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        val outsideScale = browserScale()
        val cx = list.x + list.width / 2.0
        val cy = list.y + list.height / 2.0
        assertTrue(list.width > 220.0, "The control gesture must fit entirely inside Trips")
        pinch(cx, cy, 36.0, 105.0)
        page.waitForCondition { browserScale() > outsideScale * 1.10 }
        assertTrue(browserMutations.isEmpty(), "Opening, closing and zooming the recorded trip must not alter history: $browserMutations")
    }

}
