package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

class CountriesWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `requested collections preview uses a seeded collection`() = withFailureArtifact {
        if (!evidenceRequested("collections-wide") && !evidenceRequested("collections-phone")) return@withFailureArtifact
        page.navigate("$webBaseUrl/#/explore/collections")
        waitForCollectionsAnchor(page)
        createParisCollection()
        captureResponsiveEvidence("collections-wide", "collections-phone", page.locator("[id^=collection-member-row-]").first())
    }

    @Test
    @Tag("smoke")
    fun `manual visit uses one reviewed attraction or the explicit town`() = withFailureArtifact {
        // Observe actual requests from a fresh page, including first composition
        // of Journeys immediately before the deliberate offline transition.
        val tripGlyphRequests = mutableListOf<String>()
        page.onRequest { request ->
            val path = request.url().substringBefore('?')
            if (path.contains("/composeResources/") &&
                path.substringAfterLast('/').matches(Regex("trip_[a-z]+[.]xml"))) {
                tripGlyphRequests += path
            }
        }
        page.navigate("$webBaseUrl/#/explore/visits")
        val writes = mutableListOf<String>()
        val mutationIds = mutableSetOf<String>()
        val offlineEquivalentReads = mutableListOf<String>()
        var auditOfflineEquivalent = false
        // The immediate Journeys handoff can have one GET already in flight when
        // Chromium cuts the connection, before Compose acknowledges offline. Pair
        // only that exact endpoint's disconnect diagnostics; any later read stays fatal.
        val roadTripsUrl = backendRequest("/api/v1/road-trips").build().uri().toString()
        val disconnectMessage = "Failed to load resource: net::ERR_INTERNET_DISCONNECTED"
        val interruptedRoadTripsRequests = mutableListOf<String>()
        val interruptedRoadTripsConsole = mutableListOf<String>()
        var disconnectingRoadTrips = false
        page.onRequestFailed { request ->
            if (disconnectingRoadTrips && isDisconnectedSnapshotRead(request.method(), request.url(), request.failure(), roadTripsUrl)) {
                interruptedRoadTripsRequests += request.url()
            }
        }
        page.onConsoleMessage { message ->
            val sourceUrl = message.location().replace(Regex(":\\d+:\\d+$"), "")
            if (disconnectingRoadTrips && message.type() == "error" &&
                isDisconnectedSnapshotConsole(sourceUrl, message.text(), roadTripsUrl)) {
                interruptedRoadTripsConsole += sourceUrl
            }
        }
        page.onRequest { request ->
            if (auditOfflineEquivalent && request.method() == "GET" && request.url().substringBefore('?').endsWith("/api/v1/places/city-equivalents")) {
                offlineEquivalentReads += request.url()
            }
            if (request.method() == "POST" && request.url().substringBefore('?').endsWith("/api/v1/visits")) {
                writes += request.postData().orEmpty()
            }
        }
        fun record(city: String, unescoRef: String, justTown: Boolean) {
            val cityResponse = httpClient.send(
                backendRequest("/api/v1/places?query=$city&type=CITY").GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, cityResponse.statusCode())
            val cityId = com.google.gson.JsonParser.parseString(cityResponse.body()).asJsonArray
                .map { it.asJsonObject }.single { it.get("name").asString == city }.get("geoEntityId").asString
            page.fillCompose("Where have you been?", city)
            val actual = page.waitForResponse({ response ->
                response.url().contains("/api/v1/places/city-equivalents") &&
                    response.request().method() == "GET" && response.url().contains(cityId)
            }) {
                page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                    Page.GetByRoleOptions().setName("$city · City").setExact(true)).clickComposeAndDismiss()
            }
            assertTrue(actual.ok())
            val equivalent = com.google.gson.JsonParser.parseString(actual.text()).asJsonArray.single().asJsonObject
            assertEquals(cityId, equivalent.get("cityGeoEntityId").asString)
            assertEquals(unescoRef, equivalent.get("unescoRef").asString)
            val attractionId = equivalent.get("attractionGeoEntityId").asString
            val banner = page.locator("#city-equivalent-$cityId")
            assertThat(banner).containsText(equivalent.get("attractionName").asString)
            assertEquals(if (justTown) 1 else 0, writes.size, "Lookup must not write a visit")
            if (justTown) {
                // An online-selected city is not silently downgraded to town-only when its form remounts offline.
                page.locator("#trips-journeys").clickComposeInMainList()
                assertThat(banner).hasCount(0)
                page.waitForCondition { page.url().endsWith("#/trips") }
                // Do not wait for or prefetch artwork: offline can interrupt this
                // exact route handoff. The static glyphs are in the app bundle.
                auditOfflineEquivalent = true
                disconnectingRoadTrips = true
                try {
                    context.setOffline(true)
                    assertThat(page.locator("#offline-mode")).isVisible()
                    disconnectingRoadTrips = false
                    assertThat(page.locator("#road-trip-gpx-pick-file")).isVisible()
                    assertThat(page.locator("#road-trip-city-search")).isVisible()
                    assertTrue(tripGlyphRequests.isEmpty(), "Trip glyphs must be available without any HTTP request: $tripGlyphRequests")
                    page.locator("#trips-visits").clickComposeInMainList()
                    val town = page.locator("#manual-equivalent-town")
                    assertThat(town).isVisible()
                    assertThat(page.locator("#manual-equivalent-retry")).isDisabled()
                    assertThat(page.locator("#visit-save")).isDisabled()
                    assertTrue(offlineEquivalentReads.isEmpty(), "Known offline must not read city-equivalent authority")
                    town.clickComposeInMainList()
                    assertThat(town).containsText("Show attraction")
                    assertEquals(1, writes.size, "Choosing the town still does not write")
                    val refreshed = page.waitForResponse({ response ->
                        response.request().method() == "GET" &&
                            response.url().contains("/api/v1/places/city-equivalents") && response.url().contains(cityId)
                    }) {
                        auditOfflineEquivalent = false
                        context.setOffline(false)
                    }
                    assertTrue(refreshed.ok())
                    assertThat(banner).containsText(city)
                    assertThat(banner).containsText("Show attraction")
                    assertTrue(offlineEquivalentReads.isEmpty())
                } finally {
                    disconnectingRoadTrips = false
                    auditOfflineEquivalent = false
                    context.setOffline(false)
                }
                assertTrue(interruptedRoadTripsRequests.size <= 1, "One immediate handoff read may be interrupted")
                assertEquals(interruptedRoadTripsRequests, interruptedRoadTripsConsole, "Unpaired road-trip disconnect diagnostics")
                for (url in interruptedRoadTripsRequests) {
                    assertTrue(failedApiRequests.remove("GET $url: net::ERR_INTERNET_DISCONNECTED"))
                    val index = consoleErrors.indexOfLast { it == disconnectMessage }
                    assertTrue(index >= 0, "Missing paired browser console diagnostic")
                    consoleErrors.removeAt(index)
                }
                // The explicit city-only choice belongs to the account draft, not this route's composition.
                page.locator("#trips-journeys").clickComposeInMainList()
                page.locator("#trips-visits").clickComposeInMainList()
                assertThat(banner).containsText(city)
                assertThat(banner).containsText("Show attraction")
            } else {
                captureResponsiveEvidence("manual-equivalent-wide", "manual-equivalent-phone", banner)
            }
            page.locator("#visit-when").clickCompose()
            page.locator("#visit-when-year-2025").clickComposeAndDismiss()
            page.locator("#visit-when-done").clickComposeAndDismiss()
            val save = page.locator("#visit-save")
            assertThat(save).isEnabled()
            val response = page.waitForResponse({ it.url().substringBefore('?').endsWith("/api/v1/visits") && it.request().method() == "POST" }) {
                save.clickComposeInMainList()
            }
            assertTrue(response.ok(), "Visit create failed: ${response.status()} ${response.text()}")
            assertTrue(mutationIds.add(requireManualVisitMutationId(response.request().url())), "Separate visits must have separate intent IDs")
            val body = com.google.gson.JsonParser.parseString(response.request().postData()).asJsonObject
            assertEquals(if (justTown) cityId else attractionId, body.get("geoEntityId").asString)
            assertEquals("YEAR", body.get("precision").asString)
            assertEquals("2025-01-01", body.get("startsOn").asString)
            assertEquals("2025-12-31", body.get("endsOn").asString)
            page.getByText("Visit saved").waitFor()
            save.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
            // Success clears the form before the save coroutine finishes refreshing the shared history.
            // Wait for the real next-entry admission instead of clicking a still-disabled field.
            assertThat(page.locator("#visit-place-search")).isEnabled()
        }
        record("Siena", "717", false)
        record("Assisi", "990", true)
        assertEquals(2, writes.size, "Each explicit save creates one visit; no second city/attraction write")
        assertEquals(2, mutationIds.size)
        assertTrue(tripGlyphRequests.isEmpty(), "Trip glyph HTTP requests: $tripGlyphRequests")
    }

    @Test
    @Tag("smoke")
    fun `visit save survives switching to journeys while the real write is in flight`() = withFailureArtifact {
        var held: com.microsoft.playwright.Route? = null
        var writes = 0
        page.route("**/api/v1/visits*") { route ->
            if (route.request().method() == "POST" && route.request().url().substringBefore('?').endsWith("/api/v1/visits")) {
                writes++
                if (writes == 1) held = route else route.resume()
            } else route.resume()
        }
        page.navigate("$webBaseUrl/#/explore/visits")
        page.fillCompose("Where have you been?", "Colosseum")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Colosseum · Attraction")).clickComposeAndDismiss()
        page.locator("#visit-when").clickCompose()
        page.locator("#visit-when-year-2025").clickComposeAndDismiss()
        page.locator("#visit-when-done").clickComposeAndDismiss()
        val save = page.locator("#visit-save")
        assertThat(save).isEnabled()
        save.clickComposeInMainList()
        page.waitForCondition { held != null }
        assertThat(save).isDisabled()
        try {
            page.locator("#trips-journeys").clickComposeInMainList()
            assertThat(save).hasCount(0)
            val intentId = requireManualVisitMutationId(checkNotNull(held).request().url())
            val response = page.waitForResponse({ it.url().substringBefore('?').endsWith("/api/v1/visits") && it.request().method() == "POST" }) {
                checkNotNull(held).resume()
                held = null
            }
            assertTrue(response.ok(), "Visit write must survive leaving the visit form")
            assertEquals(intentId, requireManualVisitMutationId(response.request().url()))
            val requestBody = com.google.gson.JsonParser.parseString(response.request().postData()).asJsonObject
            assertEquals("YEAR", requestBody.get("precision").asString)
            assertEquals("2025-01-01", requestBody.get("startsOn").asString)
            assertEquals("2025-12-31", requestBody.get("endsOn").asString)
            val visitId = com.google.gson.JsonParser.parseString(response.text()).asJsonObject.get("id").asString
            page.locator("#trips-visits").clickComposeInMainList()
            val entry = page.locator("[id='visit-timeline-entry-visit:$visitId']")
            assertThat(entry).containsText("Colosseum")
            assertThat(save).hasCount(0)
            assertEquals(1, writes, "Returning to Visits must not replay the write")
        } finally {
            held?.resume()
        }
    }

    @Test
    @Tag("smoke")
    fun `visits capture keeps year precision and shows a populated history`() = withFailureArtifact {
        val mutationIds = mutableSetOf<String>()
        var writes = 0
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().substringBefore('?').endsWith("/api/v1/visits")) writes++
        }
        page.navigate("$webBaseUrl/#/explore/visits")
        val search = page.locator("#visit-place-search")
        search.waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-save")).hasCount(0)
        page.fillCompose("Where have you been?", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Paris · City")).clickComposeAndDismiss()
        fun saveVisit(expectedPrecision: String, start: String, end: String) {
            val save = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                Page.GetByRoleOptions().setName("Save visit").setExact(true))
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(save).isEnabled()
            val response = page.waitForResponse(
                { it.url().substringBefore('?').endsWith("/api/v1/visits") && it.request().method() == "POST" },
                { save.clickCompose() }
            )
            assertTrue(response.ok(), "Visit create failed: ${response.status()} ${response.text()}")
            assertTrue(mutationIds.add(requireManualVisitMutationId(response.request().url())), "Separate visits must have separate intent IDs")
            val body = response.request().postData().orEmpty()
            assertTrue(body.contains("\"precision\":\"$expectedPrecision\""), body)
            assertTrue(body.contains("\"startsOn\":\"$start\""), body)
            assertTrue(body.contains("\"endsOn\":\"$end\""), body)
            page.getByText("Visit saved").waitFor()
            save.waitFor(com.microsoft.playwright.Locator.WaitForOptions()
                .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        }

        // Selecting a city collapses the suggestion list. Wait for the date control to
        // settle at its painted position, not its rapidly changing semantic bounds.
        val visitDate = page.locator("#visit-when")
        val dateBounds = visitDate.requireStablePaintedBounds(minimumTargetHeight = 48.0) { crop ->
            // The outlined date field has two horizontal strokes around a plain interior;
            // the stale position over Advanced/Save does not. Sample away from its text.
            val x = crop.width * 2 / 3
            fun luminance(y: Int): Int {
                val rgb = crop.getRGB(x, y)
                return ((rgb shr 16 and 255) * 3 + (rgb shr 8 and 255) * 6 + (rgb and 255)) / 10
            }
            val interior = luminance(crop.height / 2)
            (0 until minOf(4, crop.height)).any { kotlin.math.abs(luminance(it) - interior) >= 30 } &&
                (maxOf(0, crop.height - 4) until crop.height).any { kotlin.math.abs(luminance(it) - interior) >= 30 }
        }
        assertTrue(visitDate.isEnabled())
        page.mouse().click(dateBounds.x + dateBounds.width / 2.0, dateBounds.y + dateBounds.height / 2.0)
        page.locator("#visit-when-year-2025").clickComposeAndDismiss()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-when"))
            .containsText("2025")
        page.locator("#visit-when-done").clickComposeAndDismiss()
        saveVisit("YEAR", "2025-01-01", "2025-12-31")
        val paris = page.locator("[id^='visit-timeline-entry-']").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Paris"))
        paris.waitFor()
        page.getByText("2025", Page.GetByTextOptions().setExact(true)).waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-save")).hasCount(0)
        // Save feedback can precede completion of the timeline refresh; wait for the real editable input.
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(search).isEnabled()
        page.fillCompose("Where have you been?", "Colosseum")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Colosseum · Attraction")).clickComposeAndDismiss()
        page.selectDate("visit-when", "2026-06-15")
        page.locator("#visit-when-done").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        saveVisit("EXACT_DAY", "2026-06-15", "2026-06-15")
        val sight = page.locator("[id^='visit-timeline-entry-']").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Colosseum"))
        sight.waitFor()
        page.getByText("June 15, 2026", Page.GetByTextOptions().setExact(true)).waitFor()
        assertEquals(2, writes, "Each explicit save creates exactly one visit")
        assertEquals(2, mutationIds.size)
        if (evidenceRequested("visits-filled-wide") || evidenceRequested("visits-filled-phone")) {
            // Keep the captured timeline clear of transient success feedback.
            page.locator("#visit-feedback").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
                .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
            captureResponsiveEvidence("visits-filled-wide", "visits-filled-phone", sight)
        }
    }

    @Test
    fun `CSV import visit history and dynamic collection progress form one travel data flow`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-flights").clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Import")).clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights/import") }

        val csv = """flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset
AB777,KRK,FRA,2027-06-18T08:00:00,Europe/Warsaw,+02:00,2027-06-18T09:30:00,Europe/Berlin,+02:00
"""
        page.fillCompose("CSV content", csv)
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Preview CSV")).clickCompose()
        page.getByText("#2 · Ready", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("AB777", Page.GetByTextOptions().setExact(true)).waitFor()
        val commit = page.locator("#flight-csv-commit")
        assertThat(commit).containsText("Import reviewed rows (1)")
        commit.clickComposeInMainList()
        page.getByText("Flight data check", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("Imported", Page.GetByTextOptions().setExact(false)).first().waitFor()

        page.locator("#navigation-explore").clickCompose()
        page.openVisits()
        page.fillCompose("Where have you been?", "Paris")

        page.openOverviewDetails()
        val collectionId = createParisCollection()
        assertParisMembership(collectionId, visited = false)

        page.openVisits()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-place-search")).hasText("Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Paris · City")).clickComposeAndDismiss()
        page.selectDate("visit-when", "2025-11-10")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save visit")).clickCompose()
        page.getByText("Visit saved").waitFor()
        page.locator("[id^='visit-timeline-entry-']").filter(com.microsoft.playwright.Locator.FilterOptions().setHasText("Paris")).waitFor()
        page.getByText("November 10, 2025", Page.GetByTextOptions().setExact(true)).waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-save")).hasCount(0)

        page.openOverviewDetails()
        assertCollectionProgress("1 / 1")
        assertParisMembership(collectionId, visited = true)
    }

    /** The create form is intentionally collapsed until the user opens it. */
    private fun createParisCollection(): String {
        page.locator("#world-set-toggle-unesco-heritage").waitFor()
        page.locator("#collection-select-WORLD_NATIONAL_PARKS").waitFor()
        // On the collections route the world shelf and rarity filter can expand above
        // the personal editor. Frame the actual main list and let its layout settle
        // before one real click; never retry the toggle after a missed transition.
        page.locator("#collection-new-toggle").clickComposeInMainList(minimumStableMillis = 500L)
        val name = page.locator("#collection-name")
        name.waitFor()
        name.scrollComposeInMainList(minimumStableMillis = 350L)
        page.fillCompose("New collection", "Places I loved")
        val created = page.waitForResponse(
            { it.url().endsWith("/api/v1/collections") && it.request().method() == "POST" },
            { page.locator("#collection-create").clickComposeInMainList(minimumStableMillis = 350L) }
        )
        assertTrue(created.ok(), created.text())
        val collectionId = page.evaluate("raw => JSON.parse(raw).id", created.text()) as String
        assertCollectionProgress("0 / 0")
        page.fillCompose("Add a place", "Paris")
        val option = page.locator("[id^=collection-add-]")
            .filter(Locator.FilterOptions().setHasText("+ Paris · City")).first()
        val added = page.waitForResponse(
            { it.url().contains("/api/v1/collections/$collectionId/members/") && it.request().method() == "PUT" },
            { option.clickComposeAndDismiss() }
        )
        assertTrue(added.ok(), added.text())
        assertCollectionProgress("0 / 1")
        assertParisMembership(collectionId, visited = false)
        return collectionId
    }

    private fun assertCollectionProgress(progress: String) {
        val picker = page.locator("#collection-picker")
        assertThat(picker).containsText("Places I loved")
        assertThat(picker).containsText(progress)
    }

    private fun assertParisMembership(collectionId: String, visited: Boolean) {
        val rows = page.locator("[id^=collection-member-row-]")
        assertThat(rows).hasCount(1)
        assertThat(rows.first()).containsText("Paris")
        val response = page.request().get("$backendBaseUrl/api/v1/collections/$collectionId/members?filter=ALL&limit=30", fixtureRequestOptions())
        assertTrue(response.ok(), response.text())
        val matches = page.evaluate(
            "raw => JSON.parse(raw).items.length === 1 && JSON.parse(raw).items[0].name === 'Paris' && JSON.parse(raw).items[0].visited === $visited",
            response.text()
        ) as Boolean
        assertTrue(matches, "Collection membership and visited status must match the backend: ${response.text()}")
    }

    @Test
    fun `visiting a curated top sight updates Home World Collections progress cleanly`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.openVisits()

        page.fillCompose("Where have you been?", "Colosseum")
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Colosseum · Attraction")
        ).clickComposeAndDismiss()
        page.selectDate("visit-when", "2026-06-15")
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save visit")
        ).clickCompose()
        page.getByText("Visit saved").waitFor()

        val refreshedSights = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/sights/top-1000") },
        ) { page.locator("#navigation-overview").clickCompose() }
        assertTrue(refreshedSights.ok(), "Overview must refresh the collected sights")
        val collected = com.google.gson.JsonParser.parseString(refreshedSights.text()).asJsonArray
            .map { it.asJsonObject }.filter { it.get("visited").asBoolean }
        assertEquals(listOf("Colosseum"), collected.map { it.get("name").asString })
        page.getByText("Top Sights Collection").waitFor()
        page.locator("#home-sights-browse-all").waitFor()
        val progress = page.request().get("$backendBaseUrl/api/v1/sights/top-1000/progress", fixtureRequestOptions())
        assertTrue(progress.ok(), progress.text())
        val total = page.evaluate("raw => JSON.parse(raw).totalCount", progress.text()) as Number
        assertTrue(total.toInt() > 0)
        // The progress text belongs to the merged, clickable collection row's accessible name.
        val collection = page.locator("#home-sights-browse-all")
        assertThat(collection).isVisible()
        assertThat(collection).hasAccessibleName(Pattern.compile("^Top Sights Collection\\s+1 / ${total.toInt()} visited$"))
        page.locator("#home-sights-browse-all").clickCompose()
        page.getByText("Curated Top Sights").waitFor()
        page.getByText("Colosseum").first().waitFor()
        page.getByText("Iguazú Falls").first().waitFor()
        page.getByText("Argentina, Brazil · Natural").waitFor()
    }

    @Test
    fun `country visit dates retain partial precision and can be cleared`() = withFailureArtifact {
        enableManualCountryMarking()
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.openOverviewDetails(countries = true)
        page.fillCompose("Search country or territory", "France")
        page.getByLabel("France, France flag, Not visited").clickCompose()
        page.getByText("+ date", Page.GetByTextOptions().setExact(true)).clickCompose()

        fun saveVisit(buttonLabel: String): String {
            val response = page.waitForResponse(
                { it.url().substringBefore('?').endsWith("/api/v1/visits") && it.request().method() == "POST" },
                {
                    page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                        Page.GetByRoleOptions().setName(buttonLabel).setExact(true)).clickCompose()
                }
            )
            assertTrue(response.ok())
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#country-visit-when"))
                .hasText(Pattern.compile(".*Some time in the past.*"))
            return response.request().postData().orEmpty()
        }

        fun ensureOpen() { if (!page.locator("#country-visit-when-step-year").isVisible) page.locator("#country-visit-when").clickCompose() }
        // Year only, then year and month, then nothing picked (the lazy default is "some time in the past"): precision follows the picks.
        ensureOpen()
        page.locator("#country-visit-when-year-2024").clickCompose()
        assertTrue(saveVisit("Save visit").contains("\"precision\":\"YEAR\""))
        ensureOpen()
        page.locator("#country-visit-when-year-2025").clickCompose()
        page.locator("#country-visit-when-month-2").clickCompose()
        assertTrue(saveVisit("Add another visit").contains("\"precision\":\"MONTH\""))
        ensureOpen()
        page.locator("#country-visit-when-year-2026").clickCompose()
        page.locator("#country-visit-when-month-6").clickCompose()
        page.locator("#country-visit-when-day-15").clickCompose()
        // Tapping the chosen year again clears the whole pick.
        page.locator("#country-visit-when-step-year").clickCompose()
        page.locator("#country-visit-when-year-2026").clickCompose()
        assertTrue(saveVisit("Add another visit").contains("\"precision\":\"UNKNOWN\""))
    }

    @Test
    @Tag("smoke")
    fun `airport only contact shelf explains uncounted countries and toggles a session-only map layer`() = withFailureArtifact {
        // Take-off alone never collects a country: Poland stays a departure-only contact.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/explore/countries")
        val shelf = page.locator("#airport-contacts-shelf")
        shelf.waitFor()
        val rows = shelf.locator("[id^='airport-contact-']:not([id^='airport-contact-flight-']):not([id='airport-contact-explain'])")
        rows.first().waitFor()
        assertTrue(rows.count() >= 1, "expected at least one airport-only country")
        // The semantic row can settle before the canvas finishes the direct-route scroll.
        // Align and sample the real painted control, then send exactly one pointer click.
        rows.first().scrollComposeIntoView(minimumStableMillis = 350L)
        rows.first().clickPaintedControl("main-scroll-list")
        page.locator("#airport-contact-explain").waitFor()
        page.locator("#airport-contacts-layer").clickComposeInMainList()
        captureEvidence("airport-contacts-wide-dark")

        // The same session-only layer on the world map: Poland is marked, nothing else changes.
        val map = page.getByLabel("Tap a country on the map.", Page.GetByLabelOptions().setExact(false)).first()
        map.waitFor()
        // Preserve the pre-resize anchor even when only the phone frame was requested.
        if (evidenceRequested("airport-contacts-map-marked-wide-dark") ||
            evidenceRequested("airport-contacts-phone-dark")) {
            map.scrollComposeIntoView()
            captureEvidence("airport-contacts-map-marked-wide-dark")
        }

        page.setViewportSize(390, 844)
        shelf.scrollIntoViewIfNeeded()
        page.locator("#airport-contact-explain").waitFor()
        captureEvidence("airport-contacts-phone-dark")
    }
}
