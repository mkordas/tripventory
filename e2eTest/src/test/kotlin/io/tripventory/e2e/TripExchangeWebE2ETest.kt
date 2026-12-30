package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.options.FilePayload
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Real end-to-end coverage for Past Trips → Travel files (`TripExchangeCard`) without mocking
 * `/api/v1/stories/exchange/preview`. The isolated account is reset by WebE2ESupport; the
 * round-trip scenario commits only the repository fixture and verifies replay.
 */
class TripExchangeWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `travel files show GPX privacy warning and Italy partial order review on phone`() = withFailureArtifact {
        val exportHint = openExportGpxAndVerifyWarning(mobile = true)
        captureEvidence("trip-exchange-export-gpx-phone", stable = true)
        assertAbovePhoneNavigation(exportHint, "GPX private location warning")

        val orderEdges = uploadItalyAndVerifyReview(mobile = true)
        captureEvidence("trip-exchange-review-phone", stable = true)
        assertAbovePhoneNavigation(orderEdges, "Italy grouped travel sequence")
        val confirm = page.locator("#exchange-confirm")
        confirm.scrollComposeInMainList(browserBottomInset = 156.0, minimumStableMillis = 350L)
        assertThat(confirm).isEnabled()
        assertAbovePhoneNavigation(confirm, "Import confirmation")
        for (city in listOf("Florence", "Rome")) {
            val row = page.locator("[id^='exchange-visit-']").filter(Locator.FilterOptions().setHasText(city))
            assertAbovePhoneNavigation(row, "Reviewed visit $city")
        }
        captureEvidence("trip-exchange-confirm-phone", stable = true)
        assertAbovePhoneNavigation(confirm, "Import confirmation after capture")
        for (city in listOf("Florence", "Rome")) {
            assertAbovePhoneNavigation(page.locator("[id^='exchange-visit-']").filter(Locator.FilterOptions().setHasText(city)), "Reviewed visit $city after capture")
        }
    }

    @Test
    @Tag("smoke")
    fun `travel files show GPX privacy warning and Italy partial order review on desktop`() = withFailureArtifact {
        openExportGpxAndVerifyWarning(mobile = false)
        captureEvidence("trip-exchange-export-gpx-wide", stable = true)

        uploadItalyAndVerifyReview(mobile = false)
        captureEvidence("trip-exchange-review-wide", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `travel files commit reopen export and replay the same partial order`() = withFailureArtifact {
        openExportGpxAndVerifyWarning(mobile = false)
        val relations = uploadItalyAndVerifyReview(mobile = false)
        val siena = page.locator("[id^='exchange-visit-']").filter(Locator.FilterOptions().setHasText("Siena"))
        siena.clickComposeInMainList()
        assertThat(relations).not().containsText("Siena")
        assertThat(relations).containsText("Florence")
        assertThat(relations).containsText("Rome")
        siena.clickComposeInMainList()
        assertThat(relations).containsText("Siena")

        fun commit(): com.microsoft.playwright.Response {
            val confirm = page.locator("#exchange-confirm")
            assertThat(confirm).isEnabled()
            return page.waitForResponse({ resp ->
                resp.request().method() == "POST" && URI.create(resp.url()).path == "/api/v1/stories/commit"
            }) { confirm.clickComposeInMainList() }
        }
        fun successfulCommit(): com.google.gson.JsonObject {
            val response = commit()
            assertTrue(response.ok(), "Commit failed: ${response.status()} ${response.text()}")
            return JsonParser.parseString(response.text()).asJsonObject
        }
        fun assertOneSavedJourney(id: String) {
            val card = page.locator("#saved-journey-$id")
            card.waitFor()
            assertThat(page.locator("[id^='saved-journey-']")
                .filter(Locator.FilterOptions().setHasText("Wakacje we Włoszech"))).hasCount(1)
        }
        val saved = successfulCommit()
        assertEquals(false,saved.get("replayed")?.asBoolean ?: false)
        val journeyId = saved.getAsJsonArray("createdJourneyIds").single().asString
        assertEquals(3,saved.getAsJsonArray("createdVisitIds").size())
        page.reload()
        assertOneSavedJourney(journeyId)
        page.locator("#saved-journey-$journeyId").clickComposeInMainList()
        assertThat(page.locator("#journey-detail-screen")).isVisible()

        page.navigate("$webBaseUrl/#/trips")
        val exportChip = page.locator("#exchange-export")
        page.locator("#exchange-toggle").waitFor()
        if (!exportChip.isVisible) page.locator("#exchange-toggle").clickComposeInMainList()
        exportChip.clickComposeInMainList()
        page.locator("#exchange-format-tvx").clickComposeInMainList()
        val exported = page.waitForDownload { page.locator("#exchange-download").clickComposeInMainList() }
        assertEquals("past-trips.tvx.json",exported.suggestedFilename())
        val trips = JsonParser.parseString(Files.readString(exported.path())).asJsonObject.getAsJsonArray("journeys")
        val italy = trips.map { it.asJsonObject }.single { it.get("title").asString == "Wakacje we Włoszech" }
        assertItalyExport(italy)

        uploadItalyAndVerifyReview(mobile = false)
        val replay = successfulCommit()
        assertEquals(true,replay.get("replayed").asBoolean)
        assertEquals(journeyId,replay.getAsJsonArray("createdJourneyIds").single().asString)
        page.reload()
        assertOneSavedJourney(journeyId)

        page.locator("#exchange-toggle").clickComposeInMainList()
        uploadItalyAndVerifyReview(mobile = false)
        siena.clickComposeInMainList()
        val beforeConflict = consoleErrors.size
        val conflict = commit()
        assertEquals(409,conflict.status(),"Changed selections must not reuse an existing receipt")
        assertThat(page.getByText("This file was already imported with a different selection. Review your history before importing another file.")).isVisible()
        // Consume only the browser's one expected console diagnostic for this verified 409.
        val expectedConflict = consoleErrors.indices.firstOrNull { index ->
            index >= beforeConflict && consoleErrors[index] in setOf(
                "Failed to load resource: the server responded with a status of 409 (Conflict)",
                "Failed to load resource: the server responded with a status of 409 ()"
            )
        }
        expectedConflict?.let { consoleErrors.removeAt(it) }
        page.reload()
        assertOneSavedJourney(journeyId)
    }

    @Test
    @Tag("smoke")
    fun `legacy vendor flight requires explicit arrival day and remains independent`() = withFailureArtifact {
        val (key, expectedAirport) = prepareLegacyArrival(mobile = false)
        val confirmation = page.locator("#exchange-confirm")
        assertThat(page.locator("#exchange-summary")).containsText("Trips 0 · Visits 0 · Flights 1")
        assertThat(page.locator("#exchange-order-status")).hasCount(0)
        page.locator("#exchange-passenger-confirmation").clickComposeInMainList()
        assertThat(confirmation).isDisabled()
        val arrivalReview = page.locator("#exchange-arrival-date-review-$key")
        arrivalReview.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#exchange-arrival-required")).containsText("Arrival dates needed: 1")
        assertThat(page.locator("#exchange-resolution-required")).hasCount(0)
        captureEvidence("trip-exchange-legacy-arrival-required-wide", stable = true)
        assertThat(confirmation).isDisabled()
        val flightToggle = page.locator("#exchange-flight-$key")
        flightToggle.clickComposeInMainList()
        assertThat(confirmation).isDisabled()
        assertThat(page.locator("#exchange-arrival-date-review-$key")).hasCount(0)
        flightToggle.clickComposeInMainList()
        page.locator("#exchange-passenger-confirmation").clickComposeInMainList()
        assertThat(confirmation).isDisabled()
        page.locator("#exchange-flight-arrival-$key-2020-05-01").clickComposeInMainList()
        assertThat(confirmation).isEnabled()
        page.locator("#exchange-flight-arrival-$key-2020-05-02").clickComposeInMainList()
        assertThat(confirmation).isEnabled()
        assertThat(page.locator("#exchange-arrival-required")).hasCount(0)
        assertThat(page.locator("#exchange-resolution-required")).hasCount(0)
        arrivalReview.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("trip-exchange-legacy-arrival-selected-wide", stable = true)
        assertThat(confirmation).isEnabled()
        val committed = page.waitForResponse({ resp ->
            resp.request().method() == "POST" && URI.create(resp.url()).path == "/api/v1/stories/commit"
        }) { confirmation.clickComposeInMainList() }
        assertTrue(committed.ok(), "Legacy commit failed: ${committed.status()} ${committed.text()}")
        val request = JsonParser.parseString(requireNotNull(committed.request().postData())).asJsonObject
        assertTrue(request.get("journeys")?.asJsonArray?.size().let { it == null || it == 0 })
        val committedFlight = request.getAsJsonArray("standaloneFlights").single().asJsonObject
        assertEquals("2020-05-02",committedFlight.get("arrivalDate").asString)
        assertEquals(expectedAirport,committedFlight.get("destinationAirportId").asString)
        assertTrue(committedFlight.get("arrivalTime").let { it == null || it.isJsonNull })
        val result = JsonParser.parseString(committed.text()).asJsonObject
        assertEquals(1,result.getAsJsonArray("createdFlightIds").size())
        assertTrue(result.get("createdJourneyIds")?.asJsonArray?.size().let { it == null || it == 0 })

        page.locator("#exchange-export").clickComposeInMainList()
        page.locator("#exchange-format-tvx").clickComposeInMainList()
        val exported = page.waitForDownload { page.locator("#exchange-download").clickComposeInMainList() }
        val standalone = JsonParser.parseString(Files.readString(exported.path())).asJsonObject
            .getAsJsonArray("journeys").map { it.asJsonObject }.single { trip ->
                trip.getAsJsonArray("flights").any { it.asJsonObject.get("flightNumber")?.asString == "LH1363" }
            }
        assertTrue(standalone.get("standalone").asBoolean)
        val persisted = standalone.getAsJsonArray("flights").single().asJsonObject
        assertEquals("2020-05-01",persisted.get("departureDate").asString)
        assertEquals("2020-05-02",persisted.get("arrivalDate").asString)
        assertTrue(persisted.get("arrivalTime").let { it == null || it.isJsonNull })
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `legacy vendor arrival review is actionable above the phone navigation`() = withFailureArtifact {
        val (key, _) = prepareLegacyArrival(mobile = true)
        val confirmation = page.locator("#exchange-confirm")
        assertThat(page.locator("#exchange-summary")).containsText("Trips 0 · Visits 0 · Flights 1")
        assertThat(page.locator("#exchange-order-status")).hasCount(0)
        val passenger = page.locator("#exchange-passenger-confirmation")
        val arrivalReview = page.locator("#exchange-arrival-date-review-$key")
        val nextDay = page.locator("#exchange-flight-arrival-$key-2020-05-02")
        passenger.scrollComposeInMainList(browserBottomInset = 156.0)
        passenger.clickComposeInMainList()
        assertThat(confirmation).isDisabled()
        assertThat(page.locator("#exchange-arrival-required")).containsText("Arrival dates needed: 1")
        assertThat(page.locator("#exchange-resolution-required")).hasCount(0)
        confirmation.scrollComposeInMainList(browserBottomInset = 156.0, minimumStableMillis = 350L)
        assertAbovePhoneNavigation(arrivalReview, "Missing arrival date review")
        assertAbovePhoneNavigation(confirmation, "Disabled confirmation before arrival choice")
        captureEvidence("trip-exchange-legacy-arrival-required-phone", stable = true)
        assertAbovePhoneNavigation(page.locator("#exchange-cancel"), "Cancel after required arrival capture")
        assertAbovePhoneNavigation(arrivalReview, "Missing arrival date review after capture")
        assertAbovePhoneNavigation(confirmation, "Disabled confirmation after capture")
        assertThat(confirmation).isDisabled()
        nextDay.scrollComposeInMainList(browserBottomInset = 156.0)
        nextDay.clickComposeInMainList()
        assertThat(confirmation).isEnabled()
        assertThat(page.locator("#exchange-arrival-required")).hasCount(0)
        assertThat(page.locator("#exchange-resolution-required")).hasCount(0)
        confirmation.scrollComposeInMainList(browserBottomInset = 156.0, minimumStableMillis = 350L)
        assertAbovePhoneNavigation(confirmation, "Import confirmation after explicit arrival selection")
        assertAbovePhoneNavigation(nextDay, "Selected arrival date")
        captureEvidence("trip-exchange-legacy-arrival-selected-phone", stable = true)
        assertAbovePhoneNavigation(page.locator("#exchange-cancel"), "Cancel after selected arrival capture")
        assertAbovePhoneNavigation(confirmation, "Import confirmation after capture")
        assertAbovePhoneNavigation(nextDay, "Selected arrival date after capture")
        assertThat(confirmation).isEnabled()
    }

    private fun prepareLegacyArrival(mobile: Boolean): Pair<String, String> {
        page.navigate("$webBaseUrl/#/trips")
        val toggle = page.locator("#exchange-toggle")
        if (mobile) toggle.scrollComposeInMainList(browserBottomInset = 156.0)
        toggle.clickComposeInMainList()
        val pick = page.locator("#exchange-pick")
        if (mobile) pick.scrollComposeInMainList(browserBottomInset = 156.0)
        val picker = page.waitForFileChooser { pick.clickComposeInMainList() }
        val csv = "Date,From,To,Flight_Number\r\n2020-05-01,KRK,FRA,LH1363\r\n"
        val response = page.waitForResponse({ resp ->
            resp.request().method() == "POST" && URI.create(resp.url()).path == "/api/v1/stories/exchange/preview"
        }) { picker.setFiles(FilePayload("LegacyFlight.csv","text/csv",csv.toByteArray())) }
        assertTrue(response.ok(), "Legacy preview failed: ${response.status()} ${response.text()}")
        val journey = JsonParser.parseString(response.text()).asJsonObject.getAsJsonArray("journeys").single().asJsonObject
        assertTrue(journey.get("clientKey").asString.startsWith("standalone-"))
        val flight = journey.getAsJsonArray("flights").single().asJsonObject
        val key = flight.get("clientKey").asString
        assertTrue(flight.get("arrivalDate").let { it == null || it.isJsonNull })
        assertTrue(flight.get("destinationAirportId").let { it == null || it.isJsonNull })
        val facts = flight.getAsJsonObject("portableFlight")
        assertTrue(facts.get("arrivalDateNeedsReview").asBoolean)
        val options = facts.getAsJsonArray("arrivalDateOptions").map { it.asJsonObject }
        assertEquals(listOf("2020-05-01","2020-05-02","2020-05-03"),options.map { it.get("date").asString })
        val selected = options.single { it.get("date").asString == "2020-05-02" }
        val expectedAirport = selected.get("airportId").asString
        return key to expectedAirport
    }

    @Test
    @Tag("smoke")
    fun `track endpoint requires opting in and choosing a canonical place`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/trips")
        page.locator("#exchange-toggle").clickComposeInMainList()
        val picker = page.waitForFileChooser { page.locator("#exchange-pick").clickComposeInMainList() }
        val gpx = """<gpx version="1.1" creator="fixture" xmlns="http://www.topografix.com/GPX/1/1">
            <trk><trkseg><trkpt lat="41.9" lon="12.5"><time>2024-03-01T00:30:00Z</time></trkpt></trkseg></trk></gpx>"""
        val response = page.waitForResponse({ resp ->
            resp.request().method() == "POST" && URI.create(resp.url()).path == "/api/v1/stories/exchange/preview"
        }) { picker.setFiles(FilePayload("ObservedTrack.gpx","application/gpx+xml",gpx.toByteArray())) }
        assertTrue(response.ok(), "Track preview failed: ${response.status()} ${response.text()}")
        val endpoint = JsonParser.parseString(response.text()).asJsonObject.getAsJsonArray("journeys")
            .single().asJsonObject.getAsJsonArray("visits").single().asJsonObject
        val key = endpoint.get("clientKey").asString
        assertEquals(false, endpoint.get("included").asBoolean)
        assertTrue(endpoint.get("needsResolution").asBoolean)
        assertTrue(endpoint.get("geoEntityId").let { it == null || it.isJsonNull })
        assertEquals("TRACK_ENDPOINT_CANDIDATE",endpoint.get("provenanceNote").asString)
        val candidate = endpoint.getAsJsonArray("candidates").firstOrNull()
            ?: error("The fixture endpoint must offer a nearby canonical place")
        val candidateId = candidate.asJsonObject.get("geoEntityId").asString
        val confirm = page.locator("#exchange-confirm")
        val choose = page.locator("#exchange-visit-candidate-$key-$candidateId")
        assertThat(page.getByText("Track endpoint, not a confirmed visit. Select it only if you visited.")).isVisible()
        assertThat(confirm).isDisabled()
        assertThat(choose).hasCount(0)
        page.locator("#exchange-visit-$key").clickComposeInMainList()
        assertThat(confirm).isDisabled()
        choose.clickComposeInMainList()
        assertThat(confirm).isEnabled()
        // The coordinate was selected explicitly, but the test never commits it as a visit.
    }

    private fun assertItalyExport(italy: com.google.gson.JsonObject) {
        assertEquals("PARTIAL",italy.get("orderMode").asString)
        val places = italy.getAsJsonArray("visits").map { it.asJsonObject }
        val legs = italy.getAsJsonArray("legs").map { it.asJsonObject }
        val visitKeys = places.map { it.get("id").asString }.toSet()
        assertEquals(3,visitKeys.size)
        fun assertUnknownYear(time: com.google.gson.JsonObject, month: Int) {
            assertEquals(month,time.get("month").asInt)
            assertEquals("--${month.toString().padStart(2,'0')}",time.get("rawExpression").asString)
            assertTrue(time.get("startsOn").let { it == null || it.isJsonNull })
            assertTrue(time.get("endsOn").let { it == null || it.isJsonNull })
        }
        places.forEach { assertUnknownYear(it.getAsJsonObject("time"),8) }
        val outbound = legs.single { it.get("direction").asString == "OUTBOUND" }
        val back = legs.single { it.get("direction").asString == "RETURN" }
        assertEquals("BUS", outbound.get("travelMode").asString)
        assertEquals("CAR", back.get("travelMode").asString)
        assertUnknownYear(outbound.getAsJsonObject("time"),7)
        assertUnknownYear(back.getAsJsonObject("time"),9)
        val expected = visitKeys.map { outbound.get("id").asString to it }.toSet() +
            visitKeys.map { it to back.get("id").asString }.toSet()
        val links = italy.getAsJsonArray("orderEdges")
        assertEquals(6,links.size())
        assertEquals(expected,links.map { edge ->
            edge.asJsonObject.get("before").asString to edge.asJsonObject.get("after").asString
        }.toSet())
    }

    private fun openExportGpxAndVerifyWarning(mobile: Boolean): Locator {
        page.navigate("$webBaseUrl/#/trips")
        val toggle = page.locator("#exchange-toggle")
        toggle.waitFor()
        if (mobile) toggle.scrollComposeInMainList(browserBottomInset = 156.0)
        toggle.clickComposeInMainList()

        val exportChip = page.locator("#exchange-export")
        exportChip.waitFor()
        if (mobile) exportChip.scrollComposeInMainList(browserBottomInset = 156.0)
        exportChip.clickComposeInMainList()

        val gpxChip = page.locator("#exchange-format-gpx")
        gpxChip.waitFor()
        if (mobile) gpxChip.scrollComposeInMainList(browserBottomInset = 156.0)
        gpxChip.clickComposeInMainList()

        val hint = page.locator("#exchange-export-hint")
        assertThat(hint).hasText("Includes recorded GPS tracks and places with coordinates. This file may reveal private locations.")
        if (mobile) {
            hint.scrollComposeInMainList(browserBottomInset = 156.0)
            assertAbovePhoneNavigation(hint, "GPX private location warning")
        } else {
            hint.scrollComposeIntoView()
        }
        return hint
    }

    private fun uploadItalyAndVerifyReview(mobile: Boolean): Locator {
        val importChip = page.locator("#exchange-import")
        importChip.waitFor()
        if (mobile) importChip.scrollComposeInMainList(browserBottomInset = 156.0)
        importChip.clickComposeInMainList()

        assertThat(page.getByText("Location files may reveal private places.")).isVisible()

        val italyFixture = resolveItalyFixture()
        val pick = page.locator("#exchange-pick")
        if (mobile) pick.scrollComposeInMainList(browserBottomInset = 156.0)
        val picker = page.waitForFileChooser { pick.clickComposeInMainList() }
        val response = page.waitForResponse({ resp ->
            resp.request().method() == "POST" && URI.create(resp.url()).path == "/api/v1/stories/exchange/preview"
        }) {
            picker.setFiles(italyFixture)
        }
        assertTrue(response.ok(), "Exchange preview failed: ${response.status()} ${response.text()}")
        val preview = JsonParser.parseString(response.text()).asJsonObject
        val journey = preview.getAsJsonArray("journeys").single().asJsonObject
        assertEquals(6, journey.getAsJsonArray("orderEdges").size(), "Italy fixture must preserve all 6 precedence links")
        assertThat(page.locator("#exchange-summary")).containsText("Trips 1 · Visits 3 · Flights 0")
        assertThat(page.locator("#exchange-order-status")).containsText("Only part of the travel order is known")

        val orderSummary = page.locator("#exchange-order-summary")
        orderSummary.waitFor()
        assertThat(orderSummary).containsText("Bus")
        assertThat(orderSummary).containsText("Car")
        assertThat(orderSummary).containsText("Siena")
        assertThat(orderSummary).containsText("Florence")
        assertThat(orderSummary).containsText("Rome")
        assertThat(orderSummary).containsText("in any order")
        val relationToggle = page.locator("#exchange-order-relations-toggle")
        if (mobile) relationToggle.scrollComposeInMainList(browserBottomInset = 156.0)
        relationToggle.clickComposeInMainList()
        val orderEdges = page.locator("#exchange-order-edges")
        orderEdges.waitFor()
        assertThat(orderEdges).containsText("Bus")
        assertThat(orderEdges).containsText("Car")
        assertThat(orderEdges).containsText("Siena")
        assertThat(orderEdges).containsText("Florence")
        assertThat(orderEdges).containsText("Rome")
        assertThat(orderEdges).containsText("→")
        assertEquals(6, orderEdges.innerText().count { it == '→' }, "Every known relation must remain individually inspectable")
        // Six actual edges are individually available; no order is assumed between the visits.
        if (mobile) relationToggle.scrollComposeInMainList(browserBottomInset = 156.0)
        relationToggle.clickComposeInMainList()
        assertThat(orderEdges).hasCount(0)
        assertThat(page.locator("#exchange-confirm")).isEnabled()
        val orderCard = page.locator("#exchange-order-card")
        if (mobile) {
            orderCard.scrollComposeInMainList(browserBottomInset = 156.0)
            assertAbovePhoneNavigation(orderCard, "Italy grouped travel sequence")
        } else {
            orderCard.scrollComposeIntoView()
        }
        return orderSummary
    }

    private fun assertAbovePhoneNavigation(target: Locator, label: String) {
        // Trips now puts the capture action in its header, so there must be
        // exactly one capture control and it must live inside #global-header.
        // Still prove the full content is above the real persistent navigation
        // boundary, not just DOM-visible.
        val headerCapture = page.locator("#global-header #global-quick-capture")
        val allCaptures = page.locator("#global-quick-capture")
        val navigation = page.locator("#main-bottom-navigation")
        val pane = page.locator("#main-scroll-list")
        assertThat(headerCapture).hasCount(1)
        assertThat(allCaptures).hasCount(1)
        page.waitForCondition {
            val bounds = target.boundingBox() ?: return@waitForCondition false
            val navBounds = navigation.boundingBox() ?: return@waitForCondition false
            val paneBounds = pane.boundingBox() ?: return@waitForCondition false
            bounds.y >= maxOf(0.0, paneBounds.y) && bounds.y + bounds.height <=
                minOf(navBounds.y, paneBounds.y + paneBounds.height) - 8.0
        }
        val bounds = requireNotNull(target.boundingBox()) { "$label bounds missing" }
        val navBounds = requireNotNull(navigation.boundingBox()) { "Phone navigation bounds missing" }
        val paneBounds = requireNotNull(pane.boundingBox()) { "Phone scroll pane bounds missing" }
        assertTrue(
            bounds.y >= maxOf(0.0, paneBounds.y) && bounds.y + bounds.height <=
                minOf(navBounds.y, paneBounds.y + paneBounds.height) - 8.0,
            "$label must sit fully above the fixed phone navigation: target=$bounds navigation=$navBounds pane=$paneBounds"
        )
        assertThat(headerCapture).hasCount(1)
        assertThat(allCaptures).hasCount(1)
    }

    private fun resolveItalyFixture(): Path =
        listOf(
            Path.of("backend/src/test/resources/exchange/italy.tvx.json"),
            Path.of("../backend/src/test/resources/exchange/italy.tvx.json")
        ).firstOrNull(Files::isRegularFile)
            ?: error("Could not locate backend/src/test/resources/exchange/italy.tvx.json from ${Path.of("").toAbsolutePath()}")
}
