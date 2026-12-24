package io.tripventory.e2e

import com.microsoft.playwright.Page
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
    fun `user adds a historical road trip by choosing cities in the order visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        val stats = page.locator("#road-trip-stats")
        assertEquals(0, stats.count(), "An empty history has no distance to summarize")
        page.locator("#trip-mode").clickCompose()
        page.locator("#trip-mode-FERRY").clickCompose()
        page.selectDate("road-trip-dates", "2026-07-01", until = "2026-07-04", closesOnEndSelection = true)
        page.fillCompose("Search a place you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.fillCompose("Search a place you visited", "Frankfurt")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Frankfurt · Germany")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        // Done moves the trip out of the editor and into the saved list, named after its stops.
        page.locator("#road-trip-done").clickCompose()
        page.getByText("Paris → Frankfurt", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Ferry · July 1, 2026 – July 4, 2026").waitFor()
        page.getByText("France, Germany", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("477.9 km", Page.GetByTextOptions().setExact(true)).waitFor()
        stats.waitFor()
        page.getByText("Countries: 2 · 478 km").waitFor()
    }

    @Test
    @Tag("smoke")
    fun `reviewed road trip stop preserves route city and explicit credited place`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2025-03-08")
        var tripId: String? = null
        val expected = mutableListOf<Pair<String, String>>()
        for ((city, justTown) in listOf("Siena" to false, "Assisi" to true)) {
            val result = httpClient.send(backendRequest("/api/v1/places?query=$city&type=CITY").GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString())
            assertEquals(200, result.statusCode())
            val cityId = com.google.gson.JsonParser.parseString(result.body()).asJsonArray
                .map { it.asJsonObject }.single { it.get("name").asString == city }.get("geoEntityId").asString
            page.fillCompose("Search a place you visited", city)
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
                // Capture the credited place, not an expanded calendar above it. The mobile
                // capture dock and bottom navigation occupy 152 px on the proof viewport.
                val dateDone = page.locator("#road-trip-dates-done")
                if (dateDone.count() > 0) {
                    dateDone.clickComposeInMainList(minimumStableMillis = 200L)
                    dateDone.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(
                        com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
                }
                page.getByText("Countries: 1 · Distance unavailable", Page.GetByTextOptions().setExact(true)).waitFor()
                page.getByText("Most used", Page.GetByTextOptions().setExact(true)).waitFor()
                captureResponsiveEvidence("road-trip-equivalent-wide", "road-trip-equivalent-phone", banner,
                    phoneBottomInset = 156.0, phoneFrame = page.locator("#road-trip-done"))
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
                    request.url().endsWith("/api/v1/visits"))) writeRequests += request.postData().orEmpty()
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
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2026-08-01")
        page.fillCompose("Search a place you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Trip saved on this device. It will sync when the connection returns.").waitFor()
        page.locator("#road-trip-done").clickComposeInMainList()
        page.getByText("Waiting to sync", Page.GetByTextOptions().setExact(true)).waitFor()
        // The historical form collapses and the queue moves inside the main list.
        // Settle against the real list frame before sending a single pointer click.
        val discard = page.locator("#road-trip-queued-discard")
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
        // The end date follows the start date, so a one-day trip needs one pick.
        page.selectDate("road-trip-dates", "2026-10-10")
        page.fillCompose("Search a place you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.locator("#road-trip-done").clickCompose()
        page.getByText("Hiking · October 10, 2026").waitFor()
    }

    @Test
    fun `a trip opens on its own page with a map and a shareable summary`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        // Dated far before every other E2E trip: the first-time chip is server-side and counts the whole history.
        page.selectDate("road-trip-dates", "2000-07-01")
        page.locator("#road-trip-city-search").waitFor()
        for ((query, label) in listOf("Paris" to "+ Paris · France", "Frankfurt" to "+ Frankfurt · Germany")) {
            page.fillCompose("Search a place you visited", query)
            page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName(label)).clickComposeAndDismiss()
        }
        page.getByText("Past trip saved").waitFor()
        page.locator("#road-trip-done").clickCompose()
        page.locator("[id^='road-trip-first-time-']").first().waitFor()
        page.getByText("Paris → Frankfurt", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.locator("#road-trip-detail-page").waitFor()
        page.locator("#road-trip-detail-map").waitFor()
        // The actual dated city trip has no attraction-bound experience summary.
        // Unknown timing must not invent a warning or recommendation.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-timing-strip")
        ).hasCount(0)
        page.locator("#road-trip-detail-share").clickCompose()
        page.locator("#road-trip-detail-share-text").waitFor()
        page.getByText("1. Paris (France)").waitFor()
        page.locator("#road-trip-detail-back").clickCompose()
        page.getByText("Paris → Frankfurt", Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    fun `a trip can be named, and a deleted trip comes back with undo`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.fillCompose("Search a place you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.fillCompose("Trip name (optional)", "Weekend away")
        page.locator("#road-trip-done").clickCompose()
        page.getByText("Weekend away", Page.GetByTextOptions().setExact(true)).waitFor()

        page.locator("[id^=road-trip-delete-]").first().clickCompose()
        page.getByText("Trip deleted").waitFor()
        page.getByText("Weekend away", Page.GetByTextOptions().setExact(true)).waitFor(
            com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#road-trip-undo-delete").clickCompose()
        page.getByText("Weekend away", Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    @Tag("smoke")
    fun `exported GPX uses the explicit trip name for its download`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2025-03-08")
        page.fillCompose("Search a place you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        // Wait for this exact name's debounced save; Done is disabled while it is in flight.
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
    fun `road trip web surface explains recording and keeps GPX import available`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#road-trip-record-mobile-only")
        ).hasText("Record trips in the mobile app")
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
            choose.scrollComposeInMainList(verticalInset = 88.0)
            val quickCapture = page.locator("#global-quick-capture")
            page.waitForCondition {
                val control = choose.boundingBox() ?: return@waitForCondition false
                val dock = quickCapture.boundingBox() ?: return@waitForCondition false
                control.y >= 0.0 && control.y + control.height <= dock.y - 8.0
            }
            captureEvidence("road-trip-web-gpx-choice-phone", stable = true)
        }
        page.setViewportSize(390, 844)
        choose.scrollComposeInMainList(verticalInset = 88.0)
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
        page.fillCompose("Search a place you visited", "Paris")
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
        assertTrue(compact.height >= 48.0 && compact.width <= 250.0,
            "The collapsed trip add action must remain a compact secondary control")
        val search = page.locator("#road-trip-city-search")
        assertEquals(0, search.count())
        editor.tapComposeInMainList()
        search.waitFor()
        page.locator("#road-trip-collapse").tapComposeInMainList()
        page.waitForCondition { search.count() == 0 }
        editor.tapComposeInMainList()
        search.waitFor()
        page.fillCompose("Search a place you visited", "Paris")
        page.waitForCondition { page.locator("#road-trip-collapse").count() == 0 }
        assertTrue(search.isVisible)
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    @Tag("mobile")
    fun `a saved city trip retains localized route labels after refresh`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#first-atlas-entry").waitFor()
        if (URI.create(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        page.locator("#navigation-road_trips").clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/trips") }
        val editor = page.locator("#road-trip-editor")
        editor.waitFor()
        editor.clickComposeInMainList()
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
                page.fillCompose("Wyszukaj odwiedzone miejsce", query, testTagOverride = "road-trip-city-search")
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

        fun assertSortHeader(compact: Boolean) {
            val heading = page.locator("#road-trip-list-heading")
            val added = page.locator("#road-trip-sort-added")
            val date = page.locator("#road-trip-sort-date")
            heading.scrollComposeInMainList()
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(added).containsText("Ostatnio dodane")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(date).containsText("Data podróży")
            page.waitForCondition {
                val title = heading.boundingBox()
                val a = added.boundingBox()
                val b = date.boundingBox()
                val list = page.locator("#main-scroll-list").boundingBox()
                title != null && a != null && b != null && list != null &&
                    a.width >= 85.0 && b.width >= 76.0 && a.height in 24.0..64.0 && b.height in 24.0..64.0 &&
                    listOf(a, b).all { it.x >= list.x - 1.0 && it.x + it.width <= list.x + list.width + 1.0 } &&
                    if (compact) {
                        a.y >= title.y + title.height - 2.0 && b.y >= title.y + title.height - 2.0
                    } else {
                        kotlin.math.abs(a.y + a.height / 2.0 - title.y - title.height / 2.0) <= 8.0 &&
                            kotlin.math.abs(b.y + b.height / 2.0 - title.y - title.height / 2.0) <= 8.0
                    }
            }
        }
        assertSortHeader(compact = true)
        page.setViewportSize(360, 844)
        page.waitForCondition { (page.locator("#main-scroll-list").boundingBox()?.width ?: 0.0) in 240.0..360.0 }
        assertSortHeader(compact = true)
        page.setViewportSize(1440, 1000)
        page.waitForCondition { (page.locator("#main-scroll-list").boundingBox()?.width ?: 0.0) > 600.0 }
        assertSortHeader(compact = false)
        captureResponsiveEvidence("trips-wide", "trips-phone", trip, restoreListGeometry = false)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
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
        page.navigate("$webBaseUrl/#/trips/$trip")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#road-trip-detail-title"))
            .hasText("Antimeridian GPS fixture")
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
    }

}
