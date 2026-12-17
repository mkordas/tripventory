package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.BoundingBox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.regex.Pattern

class FlightsWebE2ETest : WebE2ESupport() {
    /** Lazy Compose rows have no DOM node until they are composed near the viewport. */
    private fun revealBelow(locator: Locator) {
        val viewport = requireNotNull(page.viewportSize()) { "The E2E browser context must have a fixed viewport" }
        page.mouse().move(viewport.width / 2.0, viewport.height / 2.0)
        repeat(24) {
            if (locator.isVisible) {
                locator.scrollComposeIntoView()
                return
            }
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                locator.waitFor(Locator.WaitForOptions().setTimeout(750.0))
                locator.scrollComposeIntoView()
                return
            } catch (_: TimeoutError) {
                // The next wheel step composes more of the real list.
            }
        }
        locator.waitFor()
        locator.scrollComposeIntoView()
    }

    private fun openSeededFlight(expectedStatus: String = "ARRIVED", number: String = "LH1363") {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        // The clickable card merges its child semantics on Web. Locate the card by its
        // real test tag rather than relying on an independent text node for the number.
        val card = page.locator("[id^='flight-item-']").first()
        revealBelow(card)
        assertEquals(0, page.getByText("Change history").count(), "The per-flight change history button was removed")
        // A wheel scroll can still be animating after the card enters the viewport.
        // Click only once its real canvas-backed bounds stop moving.
        card.scrollComposeIntoView()
        var lastBounds = card.boundingBox()
        var stableFrames = 0
        page.waitForCondition {
            val current = card.boundingBox()
            stableFrames = if (current != null && lastBounds != null &&
                kotlin.math.abs(current.y - lastBounds!!.y) < 0.5 &&
                kotlin.math.abs(current.height - lastBounds!!.height) < 0.5) stableFrames + 1 else 0
            lastBounds = current
            stableFrames >= 3
        }
        card.clickCompose()
        page.waitForCondition { page.url().contains("#/flights/") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText(number, Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText(expectedStatus, Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    @Tag("smoke")
    fun `rarest airport keeps visit state visible while collector details are disclosed`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        assertEquals(0, page.locator("#origin-airport-field").count(), "History opens without the flight editor")
        page.locator("#flight-airport-tools").clickCompose()
        assertEquals(0, page.locator("#origin-airport-field").count(), "Airport tools must not open the flight editor")
        // Scroll the actual main-list gutter, not the map or any nested scrolling surface.
        // The large AirportInsights item is composed lazily; its catalogue can arrive asynchronously.
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        val panel = page.locator("#rarest-visited-airports")
        val toggle = page.locator("#rarest-airport-details-KRK")
        for (step in 0 until 24) {
            if (panel.count() > 0) break
            val bounds = checkNotNull(list.boundingBox())
            page.mouse().move(bounds.x + 12.0, bounds.y + bounds.height / 2.0)
            page.mouse().wheel(0.0, bounds.height * 0.4)
            try {
                panel.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED).setTimeout(500.0))
                break
            } catch (_: TimeoutError) {
                // Let the lazy list compose after each wheel step instead of overscrolling.
            }
        }
        panel.waitFor()
        toggle.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        val state = page.locator("#airport-collector-state-KRK")
        val counts = page.locator("#rarest-airport-counts-KRK")
        state.waitFor()
        assertEquals("Visited by air", state.innerText())
        assertEquals(0, counts.count(), "Detailed counters start collapsed")
        val card = panel.locator("#airport-card-KRK")
        val methodToggle = page.locator("#rarest-airport-method-toggle")
        val method = page.locator("#rarest-airport-method")
        assertEquals(0, method.count(), "Ranking explanation starts collapsed")
        methodToggle.clickComposeInMainList()
        method.waitFor()
        methodToggle.clickComposeInMainList()
        method.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        if (evidenceRequested("rarest-airport-summary-phone")) {
            card.scrollComposeInMainList()
            captureEvidence("rarest-airport-summary-phone")
        }
        toggle.clickComposeInMainList()
        counts.waitFor()
        assertEquals(1, state.count(), "Expansion must not duplicate collector state")
        assertTrue(counts.innerText().contains("Take-offs 1"))
        if (evidenceRequested("rarest-airport-expanded-phone")) {
            card.scrollComposeInMainList()
            captureEvidence("rarest-airport-expanded-phone")
        }
        toggle.clickComposeInMainList()
        counts.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        state.waitFor()
        assertEquals("Visited by air", state.innerText())
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    @Tag("mobile")
    fun `Polish flight detail has readable labels and header capture`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#navigation-flights").waitFor()
        assertTrue(page.locator("#navigation-flights").innerText().contains("Loty"))
        page.locator("#flight-history-header").waitFor()
        // A visible semantics card can still be clipped by the phone's capture dock.
        // Reuse the list-aware pointer path, which also verifies the exact flight route.
        openFlight("LH1363")
        // A map label is rendered only after the atlas resource has been decoded.
        // Do not tear down the page while its initial resource request is in flight.
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        val detailUrl = page.url()
        page.reload()
        page.waitForCondition { page.url() == detailUrl }
        page.locator("#flight-detail-number").waitFor()
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        page.locator("#flight-detail-booking-edit").waitFor()
        page.locator("#airport-card-KRK").waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.locator("#airport-card-FRA").waitFor()
        assertEquals(1, page.locator("#flight-detail-navigation #global-quick-capture").count())
        assertEquals(0, page.locator("#global-action-dock").count())
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-detail-polish-phone")
    }

    @Test
    @Tag("smoke")
    fun `flight list is compact and its page shows route time zones aircraft weather and actions without a history button`() = withFailureArtifact {
        // Keep the visual fixture independent of the current weather/provider availability.
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}""")
            )
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight()
        val airlineBadge = page.locator("#flight-detail-airline-logo")
        airlineBadge.waitFor()
        page.waitForCondition { (airlineBadge.boundingBox()?.width ?: 0.0) >= 47.0 && (airlineBadge.boundingBox()?.height ?: 0.0) >= 47.0 }
        val country = page.locator("#flight-detail-country")
        val timeZones = page.locator("#flight-detail-timezones")
        val weather = page.locator("#flight-detail-weather")
        val remove = page.locator("#flight-detail-remove")
        val departureTile = page.locator("#airport-card-KRK")
        val arrivalTile = page.locator("#airport-card-FRA")
        // The catalogue is intentionally refreshed in the background on a cold start.
        // Wait at the top rather than scrolling the as-yet-uncomposed header off-screen.
        departureTile.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        arrivalTile.waitFor()
        page.locator("#flight-detail-countdown").waitFor()
        assertTrue(page.locator("#flight-detail-countdown").textContent().orEmpty().contains("years"))
        assertEquals(0, page.locator("[id^='airport-rarity-explanation-']").count(), "Rarity explanation belongs in the airport details")
        assertEquals(0, page.locator("[id^='airport-collector-state-']").count(), "Personal airport history must not clutter the route")
        page.locator("#flight-header-wide").waitFor()
        val headerBounds = page.locator("#flight-detail-header").boundingBox()!!
        val navBounds = page.locator("#flight-detail-navigation").boundingBox()!!
        assertTrue(headerBounds.y - navBounds.y - navBounds.height <= 36, "Detail hero follows one compact navigation row")
        assertEquals(1, page.locator("#flight-detail-navigation #global-quick-capture").count(), "Quick capture belongs in navigation, not over details")
        val routeBounds = page.locator("#flight-detail-route-horizontal").boundingBox()!!
        val bookingBounds = page.locator("#flight-header-booking-region").boundingBox()!!
        val map = page.locator("#flight-detail-map")
        map.waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        val mapBounds = map.boundingBox()!!
        assertTrue(headerBounds.width >= 1100, "Wide flight detail should use the available desktop canvas")
        assertTrue(headerBounds.height <= 300, "Combined route and map must fit a compact hero: ${headerBounds.height}")
        assertTrue(routeBounds.x + routeBounds.width <= mapBounds.x, "Map belongs beside the route")
        assertTrue(mapBounds.width >= 400 && mapBounds.height <= 260, "Map must use a meaningful horizontal area")
        assertTrue(bookingBounds.x + bookingBounds.width <= mapBounds.x, "Booking remains a secondary action within the route region")
        assertTrue(mapBounds.y >= headerBounds.y && mapBounds.y + mapBounds.height <= headerBounds.y + headerBounds.height + 1, "Map must be inside the hero")
        page.locator("#flight-weather-temperature-KRK").waitFor()
        page.locator("#flight-weather-temperature-FRA").waitFor()
        val weatherOrigin = page.locator("#flight-detail-weather-KRK").boundingBox()!!
        val weatherDestination = page.locator("#flight-detail-weather-FRA").boundingBox()!!
        assertTrue(weatherOrigin.x + weatherOrigin.width <= weatherDestination.x, "Desktop weather compares the two airports side by side")
        assertTrue(kotlin.math.abs(weatherOrigin.y - weatherDestination.y) < 10, "Weather readings share a row")
        val comparisonPanel = page.locator("#flight-detail-comparison-panel").boundingBox()!!
        val weatherPanel = weather.boundingBox()!!
        val timezonePanel = timeZones.boundingBox()!!
        val actionsPanel = page.locator("#flight-detail-actions-panel").boundingBox()!!
        assertTrue(weatherPanel.y - comparisonPanel.y - comparisonPanel.height in 0.0..24.0, "Weather follows its own column without a blank row")
        assertTrue(actionsPanel.y - timezonePanel.y - timezonePanel.height in 0.0..24.0, "Actions follow the supporting column without waiting for the comparison")
        assertTrue(kotlin.math.abs(weatherPanel.x - comparisonPanel.x) <= 2.0, "Primary panels align")
        assertTrue(kotlin.math.abs(actionsPanel.x - timezonePanel.x) <= 2.0, "Supporting panels align")
        page.getByText("Country visit", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Edit flight details", Page.GetByTextOptions().setExact(true)).waitFor()
        val provenanceInfo = page.locator("#flight-detail-source-info")
        provenanceInfo.waitFor()
        assertEquals(1, provenanceInfo.count(), "One disclosure for the whole comparison")
        assertEquals(0, page.getByText("Manually updated", Page.GetByTextOptions().setExact(true)).count())
        assertEquals(0, page.locator("[id^='flight-detail-corrected-']").count(), "Audit timestamp is contextual too")
        assertEquals(0, page.locator("#flight-weather-privacy-note").count(), "Privacy note must be contextual rather than permanent")
        captureEvidence("flight-detail-wide-dark")
        provenanceInfo.clickCompose()
        val provenanceDialog = page.locator("#flight-detail-source-dialog")
        provenanceDialog.waitFor()
        assertEquals(2, provenanceDialog.getByText("Manually updated", Locator.GetByTextOptions().setExact(true)).count())
        page.locator("#flight-detail-source-close").clickComposeAndDismiss()
        provenanceDialog.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        departureTile.clickCompose()
        val airportDetails = page.locator("#flight-airport-details-KRK")
        airportDetails.waitFor()
        page.locator("#airport-collector-state-KRK").waitFor()
        page.getByText("Visited by air", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#airport-collector-stat-grid").waitFor()
        page.getByText("Landings with a stay", Page.GetByTextOptions().setExact(true)).waitFor()
        captureEvidence("flight-detail-airport-details-wide-dark")
        page.locator("#flight-airport-close-KRK").clickComposeAndDismiss()
        airportDetails.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        arrivalTile.clickCompose()
        val arrivalDetails = page.locator("#flight-airport-details-FRA")
        arrivalDetails.waitFor()
        page.locator("#flight-airport-close-FRA").clickComposeAndDismiss()
        arrivalDetails.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        revealBelow(country)
        val counted = page.locator("#flight-detail-stay-counted")
        revealBelow(counted)
        revealBelow(timeZones)
        revealBelow(page.locator("#flight-detail-tz-summary"))
        page.getByText("No time change: both airports are on UTC+2.").waitFor()
        val aircraft = page.locator("[id^='flight-detail-aircraft-']")
        revealBelow(aircraft)
        assertEquals(1, aircraft.count(), "Aircraft information has one canonical comparison row")
        page.locator("#flight-aircraft-unrecorded").waitFor()
        assertEquals(0, aircraft.getByText("Not recorded", Locator.GetByTextOptions().setExact(true)).count(), "Missing aircraft data needs one concise message, not two placeholders")
        assertEquals(0, page.locator("#flight-detail-aircraft").count(), "Do not repeat the aircraft in a separate empty panel")
        page.locator("#flight-detail-comparison-headings").waitFor()
        revealBelow(weather)
        val privacyToggle = page.locator("#flight-weather-privacy-toggle")
        revealBelow(privacyToggle)
        privacyToggle.clickCompose()
        val privacyNote = page.locator("#flight-weather-privacy-note")
        privacyNote.waitFor()
        page.getByText("Only the two airports' coordinates are sent to Open-Meteo.", Page.GetByTextOptions().setExact(true)).waitFor()
        privacyToggle.clickCompose()
        privacyNote.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        captureEvidence("flight-detail-wide-dark-sections")
        revealBelow(page.locator("#flight-detail-share"))
        revealBelow(page.locator("#flight-detail-calendar"))
        revealBelow(remove)

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        page.locator("#flight-detail-route-horizontal").waitFor()
        departureTile.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        arrivalTile.waitFor()
        // Semantics for the catalogue-backed cards may be updated separately after reload.
        // Wait for the intended geometry, then retain both original layout assertions.
        page.locator("#flight-header-compact").waitFor()
        fun settledPair(
            first: Locator, second: Locator, description: String,
            aligned: (BoundingBox, BoundingBox) -> Boolean
        ): Pair<BoundingBox, BoundingBox> {
            fun sample(): Pair<BoundingBox, BoundingBox>? {
                val a = first.boundingBox() ?: return null
                val b = second.boundingBox() ?: return null
                if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return null
                return a to b
            }
            fun stable(before: BoundingBox, after: BoundingBox): Boolean =
                kotlin.math.abs(before.x - after.x) < 1.0 && kotlin.math.abs(before.y - after.y) < 1.0 &&
                    kotlin.math.abs(before.width - after.width) < 1.0 && kotlin.math.abs(before.height - after.height) < 1.0

            var settled: Pair<BoundingBox, BoundingBox>? = null
            var last: Pair<BoundingBox, BoundingBox>? = null
            try {
                page.waitForCondition {
                    val before = sample() ?: return@waitForCondition false
                    last = before
                    if (!aligned(before.first, before.second)) return@waitForCondition false
                    page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                    val after = sample() ?: return@waitForCondition false
                    last = after
                    if (!aligned(after.first, after.second) ||
                        !stable(before.first, after.first) || !stable(before.second, after.second)
                    ) return@waitForCondition false
                    settled = after
                    true
                }
            } catch (failure: TimeoutError) {
                throw AssertionError("$description: last measured bounds=$last", failure)
            }
            // Assert the exact settled geometry that satisfied the wait.
            return checkNotNull(settled)
        }
        val (originBounds, destinationBounds) = settledPair(departureTile, arrivalTile, "Mobile route endpoints") { origin, destination ->
            origin.x + origin.width <= destination.x && kotlin.math.abs(origin.y - destination.y) < 20.0
        }
        assertTrue(originBounds.x + originBounds.width <= destinationBounds.x, "Mobile route endpoints must be side by side")
        assertTrue(kotlin.math.abs(originBounds.y - destinationBounds.y) < 20.0,
            "Mobile route endpoints must share a row: origin=$originBounds destination=$destinationBounds")
        page.locator("#flight-header-compact").waitFor()
        val phoneHeader = page.locator("#flight-detail-header").boundingBox()!!
        page.locator("#navigation-options").waitFor()
        assertEquals(1, page.locator("#flight-detail-navigation #global-quick-capture").count(), "Phone capture belongs in navigation")
        assertTrue(phoneHeader.height <= 300, "Compact mobile header must leave room for details: ${phoneHeader.height}")
        assertTrue(originBounds.x - phoneHeader.x >= 0 && destinationBounds.x + destinationBounds.width <= phoneHeader.x + phoneHeader.width + 1, "Route stays inside the padded header")
        val mobileMap = page.locator("#flight-detail-map")
        mobileMap.waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        assertTrue(mobileMap.boundingBox()!!.y >= phoneHeader.y + phoneHeader.height, "Mobile map must remain below the route")
        val firstCountryMark = page.locator("[id^='flight-first-time-']").first()
        val bookingAction = page.locator("#flight-detail-booking-edit")
        firstCountryMark.waitFor()
        page.getByText("Booking code", Page.GetByTextOptions().setExact(true)).waitFor()
        bookingAction.waitFor()
        // The catalogue, booking lookup and Compose semantics can settle on different frames.
        // Keep the 12 px layout contract; wait for both bounds instead of mixing transient frames.
        val (mark, booking) = settledPair(firstCountryMark, bookingAction, "First-country mark and booking action") { a, b ->
            kotlin.math.abs(a.y + a.height / 2 - b.y - b.height / 2) <= 12
        }
        assertTrue(kotlin.math.abs(mark.y + mark.height / 2 - booking.y - booking.height / 2) <= 12,
            "Single first-country mark and booking action share a mobile row: mark=$mark booking=$booking")
        captureEvidence("flight-detail-phone-dark")
        revealBelow(provenanceInfo)
        assertEquals(0, page.getByText("Manually updated", Page.GetByTextOptions().setExact(true)).count())
        provenanceInfo.clickCompose()
        provenanceDialog.waitFor()
        assertEquals(2, provenanceDialog.getByText("Manually updated", Locator.GetByTextOptions().setExact(true)).count())
        captureEvidence("flight-detail-source-phone-dark")
        page.locator("#flight-detail-source-close").clickComposeAndDismiss()
        provenanceDialog.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        revealBelow(country)
        revealBelow(counted)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        revealBelow(remove)
        assertTrue(remove.isVisible)
    }

    @Test
    @Tag("smoke")
    fun `flight detail adapts across widths and keeps booking and corrected duration coherent`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        openSeededFlight("SCHEDULED")
        val departure = page.locator("#airport-card-KRK")
        departure.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.locator("#airport-card-FRA").waitFor()

        page.setViewportSize(800, 900)
        page.locator("#flight-header-compact").waitFor()
        page.locator("#flight-detail-route-horizontal").waitFor()
        val header = page.locator("#flight-detail-header").boundingBox()!!
        assertTrue(header.width <= 800)
        val mediumMap = page.locator("#flight-detail-map")
        mediumMap.waitFor()
        assertTrue(mediumMap.boundingBox()!!.y >= header.y + header.height)

        page.setViewportSize(300, 844)
        page.locator("#flight-detail-route-stacked").waitFor()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 300)
        page.setViewportSize(1440, 1000)
        page.locator("#flight-header-wide").waitFor()

        page.locator("#flight-detail-booking-edit").clickCompose()
        page.locator("#flight-detail-booking-field").waitFor()
        page.locator("#flight-detail-booking-cancel").clickCompose()
        page.locator("#flight-detail-booking-edit").waitFor()
        page.locator("#flight-detail-booking-edit").clickCompose()
        page.locator("#flight-detail-booking-field").waitFor()
        page.fillCompose("Booking code", "ABC123")
        page.locator("#flight-detail-booking-save").clickCompose()
        page.locator("#flight-detail-booking").waitFor()
        page.getByText("ABC123", Page.GetByTextOptions().setExact(true)).waitFor()

        val edit = page.locator("#flight-actual-toggle")
        revealBelow(edit)
        page.getByText("Enter actual flight details", Page.GetByTextOptions().setExact(true)).waitFor()
        edit.clickCompose()
        revealBelow(page.locator("#flight-actual-departure-local"))
        page.fillCompose("Local departure (YYYY-MM-DDTHH:MM:SS)", "2020-05-01T08:00:00")
        revealBelow(page.locator("#flight-actual-departure-offset"))
        page.fillCompose("Actual departure UTC offset", "+02:00")
        val arrival = page.locator("#flight-actual-arrival-local")
        revealBelow(arrival)
        page.fillCompose("Local arrival (YYYY-MM-DDTHH:MM:SS)", "2020-05-01T10:10:00")
        revealBelow(page.locator("#flight-actual-arrival-offset"))
        page.fillCompose("Actual arrival UTC offset", "+02:00")
        val actualDestination = page.locator("#flight-actual-destination")
        revealBelow(actualDestination)
        page.fillCompose("Actual destination IATA, only if diverted", "CDG")
        val save = page.locator("#flight-actual-save")
        revealBelow(save)
        val correction = page.waitForResponse(
            { it.request().method() == "PATCH" && it.url().contains("/api/v1/flights/") },
            { save.clickCompose() }
        )
        assertTrue(correction.ok(), "Flight correction must be accepted by the real API: ${correction.status()} ${correction.text()}")
        // Reload only after persistence, not while the correction is in flight.
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        page.locator("#airport-card-CDG").waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.locator("#flight-map-label-CDG").waitFor()
        assertEquals(0, page.locator("#airport-card-FRA").count())
        page.locator("#flight-detail-duration").waitFor()
        page.getByText("2h 10m", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.locator("#flight-detail-booking").waitFor()
        // A longer non-English locale must still fit a normal phone route.
        page.evaluate("localStorage.setItem('tripventory.ui.language', 'de')")
        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-route-horizontal").waitFor()
        val countdown = page.locator("#flight-detail-countdown")
        countdown.waitFor()
        page.waitForCondition { countdown.textContent().orEmpty().contains("Jahren") }
        val origin = page.locator("#airport-card-KRK")
        val destination = page.locator("#airport-card-CDG")
        origin.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        destination.waitFor()
        val left = origin.boundingBox()!!
        val right = destination.boundingBox()!!
        assertTrue(left.x + left.width <= right.x && right.x + right.width <= 390, "Localized route stays within the phone viewport")
    }

    @Test
    @Tag("smoke")
    fun `date only flight remains readable with unavailable offline catalogue`() = withFailureArtifact {
        // A syntactically valid but empty snapshot is rejected by the catalogue; no fabricated airport coordinates.
        var snapshotRequests = 0
        page.route("**/api/v1/airports/snapshot") { route ->
            snapshotRequests++
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setBody("""{"version":"empty-fixture","airports":[]}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01", "2020-05-01", timePrecision = "DATE_ONLY")
        openSeededFlight()
        page.locator("#flight-detail-route-horizontal").waitFor()
        page.waitForCondition({ snapshotRequests > 0 }, Page.WaitForConditionOptions().setTimeout(100_000.0))
        assertEquals(0, page.locator("#flight-detail-duration").count())
        assertEquals(0, page.locator("#flight-detail-map").count())
        assertEquals(0, page.locator("#airport-card-KRK").count())
        revealBelow(page.locator("#flight-detail-date-only-note"))
        assertEquals(0, page.locator("#flight-actual-toggle").count())
    }

    @Test
    @Tag("smoke")
    fun `wide airline wordmark remains legible on a narrow phone`() = withFailureArtifact {
        seedManualFlight("VJ1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight(number = "VJ1363")
        val badge = page.locator("#flight-detail-airline-logo")
        badge.waitFor()
        page.waitForCondition { (badge.boundingBox()?.width ?: 0.0) >= 80.0 }
        captureEvidence("flight-detail-wordmark-wide-dark")
        page.setViewportSize(390, 844)
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        badge.waitFor()
        page.waitForCondition { (badge.boundingBox()?.width ?: 0.0) >= 80.0 }
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-detail-wordmark-phone-dark")
    }

    @Test
    @Tag("smoke")
    @Tag("hidpi")
    fun `vector wordmark stays sharp at three physical pixels per dp`() = withFailureArtifact {
        val vectorRequests = mutableListOf<String>()
        val rasterRequests = mutableListOf<String>()
        page.onRequest { request ->
            if (request.url().contains("/airline-vectors/")) vectorRequests += request.url()
            if (request.url().contains("/airline-marks/") || request.url().contains("/airline-hd/")) rasterRequests += request.url()
        }
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        seedManualFlight("VJ1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight(number = "VJ1363")
        val badge = page.locator("#flight-detail-airline-logo")
        badge.waitFor()
        page.waitForCondition { (badge.boundingBox()?.width ?: 0.0) >= 80.0 }
        assertEquals(3.0, (page.evaluate("window.devicePixelRatio") as Number).toDouble())
        assertTrue(vectorRequests.any { it.contains("fa79884ee8c718d431dcc0ffb29a46176313c1fd.tsv") },
            "VietJet must read its exact local vector")
        assertTrue(rasterRequests.isEmpty(), "A supported vector must not be replaced by a bitmap")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-detail-wordmark-phone-dark-3x")
    }

    // Expensive evidence sweep only on airline artwork/renderer changes. Each cell is
    // an unscaled crop from the actual Compose flight detail, not a reconstruction.
    private data class MarkFixture(val code: String, val name: String, val asset: String, val date: String = "2026-12-15")

    private val globalMarks = listOf(
        MarkFixture("LH", "Lufthansa", "airline-vectors/220df903291006f6913b9915f50e75aec55880a8.tsv"),
        MarkFixture("LO", "LOT Polish Airlines", "airline-vectors/087b8b898e3875b841d7b3ab79426dc8b8187b15.tsv"),
        MarkFixture("FR", "Ryanair", "airline-vectors/76c048505e5612efd43bbd11318f217012d82eec.tsv"),
        MarkFixture("W6", "Wizz Air", "airline-vectors/c82fc285e5f0853f5090ca6679d873b9a3e1710a.tsv"),
        MarkFixture("EK", "Emirates", "airline-vectors/116e87a2925fabccda5aeacc8bf1852a4a484d3e.tsv"),
        MarkFixture("QR", "Qatar Airways", "airline-vectors/201f69278f64daabd88517b8cca230e83844af61.tsv"),
        MarkFixture("AF", "Air France", "airline-vectors/884d26b0db25c0e252706a831bd1accd2cf87ed5.tsv"),
        MarkFixture("BA", "British Airways", "airline-hd/573b40d68c762415231339f5a59a904040593410.png"),
        MarkFixture("U2", "easyJet", "airline-vectors/cbed9a60064b328aa4d69e59b7005cc14af5fb28.tsv"),
        MarkFixture("NZ", "Air New Zealand", "airline-vectors/e018fff1e7b1dea4f8e8d9433545cccb29e87a27.tsv"),
        MarkFixture("FJ", "Fiji Airways", "airline-vectors/e729109c814e1774f355f482e5bae4d7ca3d46e1.tsv"),
        MarkFixture("WM", "Winair", "airline-vectors/6adcc394af516c65571ab1807803de62bca6c65a.tsv"),
        MarkFixture("GL", "Air Greenland", "airline-vectors/d0b00d5918ed1a4857d2b41cfb1f87c8c0506e2b.tsv"),
        MarkFixture("RC", "Atlantic Airways", "airline-vectors/b120b5eb1f69a30c31b1b552a087259a0f836134.tsv"),
        MarkFixture("VJ", "VietJet Air", "airline-vectors/fa79884ee8c718d431dcc0ffb29a46176313c1fd.tsv"),
        MarkFixture("NK", "Spirit Airlines", "airline-vectors/bfd80712a7dff1d5bd8c806c7668fff93c2fff4d.tsv", "2025-12-01"),
        MarkFixture("AB", "Air Berlin", "airline-vectors/b76096b19e01d51c71cba69dce83bca823b85620.tsv", "2016-05-01"),
        MarkFixture("E4", "Enter Air", "airline-vectors/df7c72a99ab4ce719b979c0fdea2df055c3fd56c.tsv"),
        MarkFixture("GQ", "SKY express", "airline-hd/a6360975ede82f8b392a49598059295e68d4e023.png"),
        MarkFixture("PQ", "SkyUp Airlines", "airline-hd/8c9d852737c8b8559cc10e38fa8c88d2b454e742.png"),
        MarkFixture("RR", "Buzz", "airline-hd/5e42ef7c428c4538ff1762d04f7fb6abdc2cc7a2.png"),
        MarkFixture("QS", "Smartwings", "airline-hd/61141a19b20bdc8ddde2f30abf14a59e3848a186.png"),
        MarkFixture("NO", "Neos", "airline-hd/c91c04a63fa6587486cace0bd5820d4be546f44c.png")
    )
    private val remoteMarks = listOf(
        MarkFixture("3R", "Divi Divi Air", "airline-hd/e2638b66ce99f316d8d4b7f4cd727ecc949da6a8.png"),
        MarkFixture("4Z", "Airlink", "airline-hd/daa2f4556139f58df7f3baa502bdd8f2776fc66d.png"),
        MarkFixture("GZ", "Air Rarotonga", "airline-hd/21ec06a60c9c02e7aa1d987cf5813d067446ee5a.png"),
        MarkFixture("PV", "St Barth Commuter", "airline-hd/61668ecbbefdc26057379da2718201a7f559481f.png"),
        MarkFixture("VT", "Air Tahiti", "airline-hd/bf93be5da6c5eecba830c922c4f63910b4ad8896.png"),
        MarkFixture("NM", "Air Moana", "airline-hd/5dc57e420708d9911bb90c9ad050517b8afb7a95.png"),
        MarkFixture("5M", "FlyMontserrat", "airline-hd/6b8802236273dbc36ab2cf9169137fd8e62043b1.png"),
        MarkFixture("OL", "Samoa Airways", "airline-hd/244cfe08f893ab373d623fc1ce1bb96fb0210da5.png"),
        MarkFixture("TY", "Air Calédonie", "airline-hd/030f901e671c8e0c35c00a6761e3f8447a02b6a7.png"),
        MarkFixture("9K", "Cape Air", "airline-hd/7acc08047ea0c328f55ac845701588cf6266c433.png"),
        MarkFixture("JY", "interCaribbean Airways", "airline-hd/ad4d55c118978d435b87bc095481c54ad1a6c53a.png"),
        MarkFixture("SB", "Aircalin", "airline-hd/b7e4c9858d2c62e7b1590b3cfc2d5370c51dc5cd.png"),
        MarkFixture("3C", "Air Chathams", "airline-hd/9b2b24bc3ac3423aef889ed68d776b27df0024af.png"),
        MarkFixture("Y2", "Air Century", "airline-hd/4d41e61f3166658d6187fb1206bad53e04850767.png"),
        MarkFixture("DO", "SKYhigh Dominicana", "airline-hd/a5a4bf12ed9cc52daa508c3340243c488a97277a.png"),
        MarkFixture("TX", "Air Caraïbes", "airline-hd/3199dd342d733dfe472bc65e65f7a44df7cd4486.png"),
        MarkFixture("SVD", "SVG Air", "airline-hd/f6a8e1649d84245c89075ed8909c58997c7863e4.png")
    )

    private val correctedMarks = listOf(
        MarkFixture("QU", "Skyline Express Airlines", "airline-hd/a08a0830b229a90a3bee55977091b0965fce494f.png"),
        MarkFixture("SVI", "Sky Vision Airlines", "airline-hd/8ef48ac9e71b1700ed5edbcab6c19d0ac3cf9c96.png"),
        MarkFixture("MK", "Air Mauritius", "airline-vectors/8d16205a8020bba00a934b17e73f65917784ee54.tsv"),
        MarkFixture("JL", "Japan Airlines", "airline-vectors/3e24f4080494c00530e219a73543d46fa210de6f.tsv"),
        MarkFixture("FZ", "flydubai", "airline-vectors/6d53b7806208b3ae43f65cb1d08792dcfe4d474a.tsv"),
        MarkFixture("CAT", "Copenhagen AirTaxi", "airline-hd/7a4f2c9e4afd04cc76e120d93c7e5b5b8cc848a8.png"),
        MarkFixture("4Y", "Discover Airlines", "airline-hd/34cc401f6fbbafa54f8d3aa204430e37ac100132.png"),
        MarkFixture("NP", "Nile Air", "airline-hd/fc0b18583c91fd7783b18176638ee6699c5ca558.png"),
        MarkFixture("3M", "Silver Airways", "airline-vectors/d24cc9732d167f139212fc2f750a35352557cf40.tsv", "2025-12-01"),
        MarkFixture("OD", "Batik Air Malaysia", "airline-hd/5513bd985027ffa5c597c2dc1da4f29d8462f9ef.png"),
        MarkFixture("MI", "Freebird Airlines Europe", "airline-hd/15c01c91c72eb480be5555bbf7738adf1421120e.png"),
        MarkFixture("3E", "Electra Airways", "airline-hd/465c6c27b22ade533c31293ce11d7e76d088b9e7.png"),
        MarkFixture("VA", "Virgin Australia", "airline-vectors/ee457f19047e4de61a1e2fb793883a5ee3121b73.tsv"),
        MarkFixture("3U", "Sichuan Airlines", "airline-vectors/64100e02fecc76016801407911d51e883016bf07.tsv"),
        MarkFixture("G3", "Gol Linhas Aéreas", "airline-marks/5d3adb16a29cf9e3d61c880dcd12dc9e84b161c7.png")
    )

    @Test
    @Tag("smoke")
    @Tag("airline-visual")
    @Tag("mobile")
    fun `airline artwork audit on narrow phone at one physical pixel per dp`() = withFailureArtifact {
        auditAirlineArtwork(1)
    }

    @Test
    @Tag("smoke")
    @Tag("hidpi")
    @Tag("airline-visual")
    fun `airline artwork audit on narrow phone at three physical pixels per dp`() = withFailureArtifact {
        auditAirlineArtwork(3)
    }

    private fun auditAirlineArtwork(dpr: Int) {
        org.junit.jupiter.api.Assumptions.assumeTrue(System.getenv("TRIPVENTORY_AIRLINE_VISUAL_AUDIT") == "true",
            "Enable only for airline artwork/renderer changes or explicit local review")
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        assertEquals(dpr.toDouble(), (page.evaluate("window.devicePixelRatio") as Number).toDouble())
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        val assets = mutableSetOf<String>()
        page.onResponse { response ->
            if (response.ok() && response.url().contains("/airline-")) assets += response.url()
        }
        val failures = mutableListOf<String>()
        for ((group, fixtures) in listOf("global" to globalMarks, "remote" to remoteMarks, "corrected" to correctedMarks)) {
            val cells = mutableListOf<Pair<String, java.awt.image.BufferedImage>>()
            for (fixture in fixtures) {
                try {
                    // New document and isolated synthetic flight. Never confuse a previous mark with this one.
                    page.navigate("about:blank")
                    resetDemoTravelData()
                    assets.clear()
                    val number = fixture.code + "1363"
                    seedManualFlight(number, "KRK", "FRA", fixture.date + "T01:00", fixture.date + "T02:40")
                    openSeededFlight(number = number)
                    val badge = page.locator("#flight-detail-airline-logo")
                    val name = page.locator("#flight-detail-airline")
                    badge.waitFor(Locator.WaitForOptions().setTimeout(10000.0))
                    name.waitFor()
                    page.waitForCondition({ assets.any { it.contains("/" + fixture.asset) } },
                        Page.WaitForConditionOptions().setTimeout(10000.0))
                    assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
                    page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                    val b = requireNotNull(badge.boundingBox())
                    val n = requireNotNull(name.boundingBox())
                    assertTrue(b.width >= 39 && b.height >= 39, "Clipped badge for " + fixture.name)
                    when (fixture.code) {
                        "QU", "SVI" -> assertTrue(b.width >= 79 && b.height >= 55, "Small carrier lockup must have adequate ink")
                        "MK", "FZ" -> assertTrue(b.width >= 143, "Thin wordmark needs its reviewed width")
                        "JL", "3M", "VA", "3U" -> assertTrue(b.width >= 55 && b.height >= 55, "Fine symbol needs larger backing")
                        "CAT", "4Y" -> assertTrue(b.width >= 127, "Reviewed detailed wordmark width")
                        "NP" -> assertTrue(b.width >= 111 && b.height >= 55, "Bilingual wordmark needs more space")
                        "G3" -> assertTrue(b.width >= 47 && b.height >= 47, "GOL mark needs reviewed ink area")
                        "PQ" -> assertTrue(b.width >= 127 && b.height >= 39, "SkyUp needs more space for its thin lettering")
                        "QS" -> assertTrue(b.width >= 143 && b.height >= 39, "Smartwings needs more space for its thin lettering")
                        "GQ" -> assertTrue(b.width >= 55 && b.height >= 47, "SKY express needs more space for its second line")
                        "W6" -> assertTrue(b.width >= 111 && b.height >= 55, "Wizz outline needs its reviewed display area")
                        "OL" -> assertTrue(b.width >= 99 && b.height >= 39, "Official Samoa wordmark needs its reviewed display area")
                        "TY" -> assertTrue(b.width >= 127 && b.height >= 47, "Official horizontal Air Calédonie mark needs wordmark space")
                        "5M" -> assertTrue(b.width >= 127 && b.height >= 47, "FlyMontserrat needs its reviewed display area")
                        "3C" -> assertTrue(b.width >= 111 && b.height >= 47, "Air Chathams needs more space for its details")
                        "4Z" -> assertTrue(b.width >= 127 && b.height >= 47, "Airlink needs more space for its slogan")
                        "GZ" -> assertTrue(b.width >= 127 && b.height >= 39, "Air Rarotonga wordmark needs its reviewed display area")
                    }
                    val shot = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(page.screenshot()))
                    val scale = shot.width / 390.0
                    assertEquals(dpr.toDouble(), scale, "Screenshot must preserve device pixels")
                    if (dpr == 1 && fixture.code in setOf("PQ", "GQ")) {
                        val assetUrl = assets.first { it.contains("/" + fixture.asset) }
                        val response = page.request().get(assetUrl)
                        assertTrue(response.ok(), "Exact bundled reference artwork must be available")
                        val source = javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(response.body()))
                        assertOneXInkCoverage(source, shot, b, fixture.code)
                    }
                    val x = kotlin.math.floor((minOf(b.x, n.x) - 6) * scale).toInt().coerceAtLeast(0)
                    val y = kotlin.math.floor((minOf(b.y, n.y) - 6) * scale).toInt().coerceAtLeast(0)
                    val right = kotlin.math.ceil((maxOf(b.x + b.width, n.x + n.width) + 6) * scale).toInt()
                    val bottom = kotlin.math.ceil((maxOf(b.y + b.height, n.y + n.height) + 6) * scale).toInt()
                    assertTrue(right <= shot.width && bottom <= shot.height, "Brand and name must fit viewport: " + fixture.name)
                    cells += (fixture.code + " · " + fixture.name) to shot.getSubimage(x, y, right - x, bottom - y)
                } catch (failure: Exception) {
                    failures += fixture.code + " " + fixture.name + ": " + failure.message
                    bestEffortCapture {
                        val target = artifactsDirectory().resolve(currentTestName).resolve("audit-fail-" + fixture.code + ".png")
                        page.screenshot(Page.ScreenshotOptions().setPath(target))
                    }
                } catch (failure: AssertionError) {
                    failures += fixture.code + " " + fixture.name + ": " + failure.message
                }
            }
            if (cells.isNotEmpty()) writeAirlineAuditSheet(cells, group, dpr)
        }
        assertTrue(failures.isEmpty(), "Airline visual sweep failures:\n" + failures.joinToString("\n"))
    }

    // Independent area-coverage reference. A direct one-pass point/bilinear sample
    // previously scored ~14 RGB levels for GQ and ~11 for PQ on real 1x captures.
    // Compare the actual badge pixels, allowing a one-pixel placement tolerance.
    private fun assertOneXInkCoverage(
        source: java.awt.image.BufferedImage, shot: java.awt.image.BufferedImage,
        badge: com.microsoft.playwright.options.BoundingBox, code: String
    ) {
        val scale = minOf((badge.width - 10) / source.width, (badge.height - 10) / source.height, 1.0)
        val width = kotlin.math.round(source.width * scale).toInt()
        val height = kotlin.math.round(source.height * scale).toInt()
        val background = intArrayOf(241, 243, 247)
        val pixels = source.getRGB(0, 0, source.width, source.height, null, 0, source.width)
        val reference = DoubleArray(width * height * 3)
        for (dy in 0 until height) for (dx in 0 until width) {
            val left = dx.toDouble() * source.width / width
            val right = (dx + 1.0) * source.width / width
            val top = dy.toDouble() * source.height / height
            val bottom = (dy + 1.0) * source.height / height
            val area = (right - left) * (bottom - top)
            for (sy in kotlin.math.floor(top).toInt() until kotlin.math.ceil(bottom).toInt().coerceAtMost(source.height)) {
                for (sx in kotlin.math.floor(left).toInt() until kotlin.math.ceil(right).toInt().coerceAtMost(source.width)) {
                    val weight = (minOf(sx + 1.0, right) - maxOf(sx.toDouble(), left)) *
                        (minOf(sy + 1.0, bottom) - maxOf(sy.toDouble(), top)) / area
                    val pixel = pixels[sy * source.width + sx]
                    val alpha = (pixel ushr 24) / 255.0
                    for (channel in 0..2) {
                        val ink = (pixel ushr (16 - channel * 8)) and 255
                        reference[(dy * width + dx) * 3 + channel] += weight *
                            (ink * alpha + background[channel] * (1 - alpha))
                    }
                }
            }
        }
        val cx = kotlin.math.round(badge.x + (badge.width - width) / 2).toInt()
        val cy = kotlin.math.round(badge.y + (badge.height - height) / 2).toInt()
        var best = Double.POSITIVE_INFINITY
        for (oy in -1..1) for (ox in -1..1) {
            var error = 0.0
            for (y in 0 until height) for (x in 0 until width) {
                val actual = shot.getRGB(cx + ox + x, cy + oy + y)
                for (channel in 0..2) {
                    val color = (actual ushr (16 - channel * 8)) and 255
                    error += kotlin.math.abs(color - reference[(y * width + x) * 3 + channel])
                }
            }
            best = minOf(best, error / reference.size)
        }
        val limit = if (code == "GQ") 10.0 else 9.0
        assertTrue(best <= limit, "$code 1x raster mean RGB error $best exceeds $limit")
    }

    private fun writeAirlineAuditSheet(
        cells: List<Pair<String, java.awt.image.BufferedImage>>, group: String, dpr: Int
    ) {
        // Compact contact sheets instead of individual full-page screenshots.
        val padding = 10 * dpr
        val labelHeight = 19 * dpr
        val columnWidth = cells.maxOf { it.second.width } + 2 * padding
        val rowHeight = cells.maxOf { it.second.height } + labelHeight + 2 * padding
        val sheet = java.awt.image.BufferedImage(columnWidth * 2, rowHeight * ((cells.size + 1) / 2),
            java.awt.image.BufferedImage.TYPE_INT_RGB)
        val g = sheet.createGraphics()
        try {
            g.color = java.awt.Color(0x101318)
            g.fillRect(0, 0, sheet.width, sheet.height)
            g.font = java.awt.Font("SansSerif", java.awt.Font.PLAIN, 12 * dpr)
            g.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            cells.forEachIndexed { index, (label, crop) ->
                val x = index % 2 * columnWidth + padding
                val y = index / 2 * rowHeight + padding
                g.color = java.awt.Color(0xA8B1C0)
                g.drawString(label, x, y + 12 * dpr)
                g.drawImage(crop, x, y + labelHeight, null)
            }
        } finally {
            g.dispose()
        }
        val target = artifactsDirectory().resolve(currentTestName).resolve("evidence")
            .resolve("airline-audit-" + group + "-" + dpr + "x.png")
        Files.createDirectories(target.parent)
        assertTrue(javax.imageio.ImageIO.write(sheet, "png", target.toFile()), "Audit evidence must be written")
    }

    @Test
    @Tag("smoke")
    fun `requested flight list preview uses several seeded flights`() = withFailureArtifact {
        // Deterministic reference metadata: the backend seeds the actual flights, the snapshot
        // supplies only the three known airport labels for this visual/interaction scenario.
        page.route("**/api/v1/airports/snapshot") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setBody("""{"version":"flight-list-cities","airports":[
                    {"geoEntityId":"00000000-0000-0000-0000-000000000001","iataCode":"KRK","name":"Kraków John Paul II International Airport","cityName":"Kraków","countryName":"Poland","timeZoneId":"Europe/Warsaw","lifecycleStatus":"ACTIVE"},
                    {"geoEntityId":"00000000-0000-0000-0000-000000000002","iataCode":"FRA","name":"Frankfurt Airport","cityName":"Frankfurt","countryName":"Germany","timeZoneId":"Europe/Berlin","lifecycleStatus":"ACTIVE"},
                    {"geoEntityId":"00000000-0000-0000-0000-000000000003","iataCode":"CDG","name":"Paris Charles de Gaulle Airport","cityName":"Paris","countryName":"France","timeZoneId":"Europe/Paris","lifecycleStatus":"ACTIVE"}
                ]}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LO3002", "FRA", "KRK", "2025-03-05T10:00", "2025-03-05T11:45")
        seedManualFlight("LO3004", "KRK", "CDG", "2025-03-12T08:00", "2025-03-12T10:30")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        val cards = page.locator("[id^='flight-item-']")
        val first = cards.filter(Locator.FilterOptions().setHasText("LO3004")).first()
        val second = cards.filter(Locator.FilterOptions().setHasText("LO3002")).first()
        page.waitForCondition({
            first.count() == 1 && second.count() == 1 &&
                first.textContent().orEmpty().contains("Kraków") && first.textContent().orEmpty().contains("Paris") &&
                second.textContent().orEmpty().contains("Frankfurt") && second.textContent().orEmpty().contains("Kraków")
        }, Page.WaitForConditionOptions().setTimeout(100_000.0))
        captureEvidence("flight-list-wide")

        page.setViewportSize(390, 844)
        val list = page.locator("#main-scroll-list")
        // No scrolling or shrinking the cards in the test. The complete bounds must
        // fit inside the actual Compose viewport, which excludes navigation and docks.
        page.waitForCondition {
            if (first.count() != 1 || second.count() != 1) return@waitForCondition false
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val a = first.boundingBox() ?: return@waitForCondition false
            val b = second.boundingBox() ?: return@waitForCondition false
            a.y >= viewport.y && b.y >= a.y + a.height &&
                b.y + b.height <= viewport.y + viewport.height + 1
        }
        assertEquals(0, page.locator("#global-action-dock").count(), "No redundant capture dock on Flights")
        assertEquals(0, page.locator("#origin-airport-field").count())
        captureEvidence("flight-list-phone")

        // The global capture menu is still accessible from the compact header.
        page.locator("#global-quick-capture").clickCompose()
        page.locator("#quick-capture-add-flight").waitFor()

    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("narrow-mobile")
    fun `German flight filters remain usable on a narrow phone`() = withFailureArtifact {
        // Start the translated UI at its target viewport, not with a resized desktop canvas.
        seedManualFlight("LO3004", "KRK", "CDG", "2025-03-12T08:00", "2025-03-12T10:30")
        page.addInitScript("localStorage.setItem('tripventory.ui.language', 'de')")
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("Meine Flüge", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#open-flight-editor").waitFor()
        page.locator("#flight-filter-search").waitFor()
        // The filters live in the lazy main list. Settle within that viewport before
        // clicking once; the browser-window bounds alone do not prove an unoccluded target.
        page.locator("#flight-filter-toggle").clickComposeInMainList()
        page.locator("#flight-filter-year").scrollComposeInMainList()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 320)
    }

    @Test
    @Tag("smoke")
    fun `a flight page asks its own connection question and Just transit answers it`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}""")
            )
        }
        // Landing at FRA at 09:40 and leaving again at 17:40 is an 8 hour connection: long enough to be worth a question.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-01T17:40", "2020-05-01T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        openFlight("LH1363")
        page.waitForCondition { page.url().contains("#/flights/") }
        page.locator("#flight-detail-number").waitFor()
        val questions = page.locator("#flight-discovery-prompts")
        revealBelow(questions)
        page.locator("#flight-discovery-borderline_layover").waitFor()
        captureEvidence("flight-questions-wide-dark")

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        revealBelow(page.locator("#flight-discovery-prompts"))
        captureEvidence("flight-questions-phone-dark")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)

        // The 8 h connection counts by default (6 h limit); answering "just transit" must refresh the country card too.
        page.locator("#flight-detail-stay-counted").waitFor()
        page.locator("#flight-discovery-transit").clickCompose()
        page.waitForCondition { page.locator("#flight-discovery-prompts").count() == 0 }
        page.waitForCondition { page.locator("#flight-detail-stay-counted").count() == 0 }
        assertTrue(page.locator("#flight-detail-stay-text").innerText().contains("just transit"))
        // The departing flight's page shows the same decision: no question is left to answer.
        openFlight("LH1364")
        page.locator("#flight-detail-number").waitFor()
        assertEquals(0, page.locator("#flight-discovery-borderline_layover").count())
    }

    @Test
    @Tag("smoke")
    fun `open jaw question shows the airport trip draft without saving it`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        seedManualFlight("LO501", "KRK", "CDG", "2020-05-01T08:00", "2020-05-01T10:10")
        seedManualFlight("LO502", "FRA", "KRK", "2020-05-03T10:00", "2020-05-03T11:40")
        val tripPosts = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().endsWith("/api/v1/road-trips/historical")) tripPosts += request.url()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        openFlight("LO501")
        val question = page.locator("#flight-discovery-open_jaw_gap")
        val addTrip = question.locator("#flight-discovery-add-airport-trip")
        revealBelow(addTrip)
        captureEvidence("flight-open-jaw-prompt-wide")

        page.setViewportSize(390, 844)
        revealBelow(addTrip)
        addTrip.clickCompose()
        val editor = page.locator("#road-trip-editor")
        val start = editor.getByText("1. CDG", Locator.GetByTextOptions().setExact(true))
        val end = editor.getByText("2. FRA", Locator.GetByTextOptions().setExact(true))
        revealBelow(end)
        start.waitFor()
        end.waitFor()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-open-jaw-draft-phone")
        assertTrue(tripPosts.isEmpty(), "Opening the prefilled editor must not write a trip")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `GPX preview shows real landmarks without attaching unrelated discovery prompts or saving`() = withFailureArtifact {
        val noWrites = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && (request.url().endsWith("/api/v1/visits") ||
                    request.url().endsWith("/api/v1/road-trips/historical"))) noWrites += request.url()
        }
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        val picker = page.locator("#road-trip-gpx-pick-file")
        revealBelow(picker)
        val gpx = Files.createTempFile("wawel-preview-", ".gpx")
        try {
            // Real catalogue anchor: Dragon's Den, a component of Kraków's Wawel Castle.
            Files.writeString(gpx, """<gpx version="1.1" creator="Tripventory test" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg><trkpt lat="50.0538" lon="19.9348"><time>2026-07-01T08:00:00Z</time></trkpt>
              <trkpt lat="50.0542" lon="19.9350"><time>2026-07-01T08:03:00Z</time></trkpt></trkseg></trk></gpx>""")
            page.waitForFileChooser { picker.clickCompose() }.setFiles(gpx)
            page.locator("#road-trip-gpx-points").waitFor()
            val candidate = page.locator("[id^='road-trip-gpx-landmark-']").first()
            revealBelow(candidate)
            candidate.waitFor()
            assertEquals(0, page.locator("#road-trip-gpx-discovery-prompts").count())
            assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
            captureEvidence("road-gpx-preview-phone")
            assertTrue(noWrites.isEmpty(), "Rendering a GPX preview must not save a visit or a trip")
        } finally {
            Files.deleteIfExists(gpx)
        }
    }
    @Test
    @Tag("smoke")
    fun `answering in the country card clears the same connection question`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-01T17:40", "2020-05-01T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        openFlight("LH1363")
        page.locator("#flight-detail-number").waitFor()
        page.locator("#flight-discovery-borderline_layover").waitFor()
        // Marking the landing as transit from the country card decides the stay, so the question must go away.
        val transit = page.locator("#flight-stay-override-transit")
        revealBelow(transit)
        transit.clickCompose()
        page.waitForCondition { page.locator("#flight-discovery-prompts").count() == 0 }
        page.waitForCondition { page.locator("#flight-detail-stay-counted").count() == 0 }
        openFlight("LH1364")
        page.locator("#flight-detail-number").waitFor()
        assertEquals(0, page.locator("#flight-discovery-borderline_layover").count())
        openFlight("LH1363")
        val reset = page.locator("#flight-stay-override-auto")
        revealBelow(reset)
        reset.clickCompose()
        page.locator("#flight-detail-stay-counted").waitFor()
        page.locator("#flight-discovery-borderline_layover").waitFor()
        assertEquals(0, reset.count(), "Automatic mode must not offer a reset")
    }

    /** Opens a flight from the list, going back to the list first when a flight page is open. */
    private fun openFlight(number: String) {
        if (page.locator("#flight-detail-back").count() > 0) page.locator("#flight-detail-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights") }
        val card = page.locator("[id^='flight-item-']").filter(Locator.FilterOptions().setHasText(number)).first()
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        // The semantic DOM can report a card below the actual Compose scroll viewport,
        // especially with a fixed capture dock. Scroll the list gutter and click only
        // inside the visible intersection, never the independent DOM overlay.
        fun visibleCardPoint(): Pair<Double, Double>? {
            val viewport = list.boundingBox() ?: return null
            val bounds = card.boundingBox() ?: return null
            val left = maxOf(viewport.x, bounds.x)
            val top = maxOf(viewport.y, bounds.y)
            val right = minOf(viewport.x + viewport.width, bounds.x + bounds.width)
            val bottom = minOf(viewport.y + viewport.height, bounds.y + bounds.height)
            if (right - left < 80.0 || bottom - top < 48.0) return null
            return (left + right) / 2.0 to (top + bottom) / 2.0
        }
        var point: Pair<Double, Double>? = null
        for (step in 1..30) {
            val viewport = checkNotNull(list.boundingBox())
            val bounds = card.boundingBox()
            if (bounds != null && visibleCardPoint() != null) {
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                val settled = card.boundingBox()
                if (settled != null && kotlin.math.abs(settled.y - bounds.y) < 1.0) {
                    point = visibleCardPoint()
                    if (point != null) break
                }
            }
            val delta = when {
                bounds == null -> viewport.height * 0.6
                bounds.y < viewport.y -> bounds.y - viewport.y - 32.0
                bounds.y + bounds.height > viewport.y + viewport.height -> bounds.y + bounds.height - viewport.y - viewport.height + 32.0
                else -> 0.0
            }
            if (delta != 0.0) {
                page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
                page.mouse().wheel(0.0, delta)
            }
            page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        }
        val target = checkNotNull(point) { "Flight $number must be visible inside the real scroll viewport" }
        val id = checkNotNull(card.getAttribute("id")).removePrefix("flight-item-")
        page.mouse().click(target.first, target.second)
        page.waitForCondition { page.url().substringBefore('?').endsWith("#/flights/$id") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText(number, Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    @Tag("smoke")
    fun `nearby sights show compact explorable questions on wide and phone layouts`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}""")
            )
        }
        // KRK is present in the deterministic airport fixture; the UNESCO catalogue supplies actual nearby sights.
        seedManualFlight("LH1363", "FRA", "KRK", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "KRK", "FRA", "2020-05-08T17:40", "2020-05-08T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        // Open the inbound leg explicitly: this is the arrival that generated the nearby sight suggestions.
        openFlight("LH1363")
        val question = page.locator("#flight-discovery-nearby_wonder").first()
        revealBelow(page.locator("#flight-discovery-prompts"))
        val sight = question.locator("#discovery-chip-sight")
        sight.waitFor()
        question.locator("#discovery-chip-airport-KRK").waitFor()
        // Each word of a prompt sentence is its own text node, so the page text may break lines between words.
        val questionText = question.innerText().replace(Regex("\\s+"), " ")
        assertTrue(Regex("About [0-9]+ km from").containsMatchIn(questionText), "Distance label missing: $questionText")
        assertTrue(!questionText.contains("straight line"), "Unexpected wording: $questionText")
        val visitWide = question.locator("#flight-discovery-visited")
        visitWide.waitFor()
        val titleWide = sight.boundingBox()
        val actionWide = visitWide.boundingBox()
        assertTrue(titleWide != null && actionWide != null && actionWide.x >= titleWide.x + titleWide.width,
            "Wide layout must reserve a trailing action column")
        assertEquals(1, page.locator("#flight-discovery-interval").count(), "Shared flight interval appears only once")
        captureEvidence("flight-nearby-sights-wide-dark")
        sight.clickCompose()
        page.locator("#discovery-sight-card").waitFor()
        page.locator("#discovery-sight-open-full").waitFor()
        captureEvidence("flight-nearby-sight-dialog-dark", stable = true)
        page.locator("#discovery-card-close").clickCompose()

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        revealBelow(question)
        sight.waitFor()
        val bounds = sight.boundingBox()
        assertTrue(bounds != null && bounds.x >= 0 && bounds.x + bounds.width <= 390)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        assertEquals(1, page.locator("#flight-discovery-interval").count())
        val dismiss = question.locator("#flight-discovery-dismiss")
        dismiss.waitFor()
        val dismissBounds = dismiss.boundingBox()
        assertTrue(dismissBounds != null && dismissBounds.x + dismissBounds.width <= 390)
        captureEvidence("flight-nearby-sights-phone-dark")
        val visit = question.locator("#flight-discovery-visited")
        revealBelow(visit)
        visit.clickCompose()
        page.locator("#discovery-visit-save").waitFor()
        captureEvidence("flight-nearby-visit-dialog-phone-dark", stable = true)
        val sightName = sight.innerText()
        val saved = page.waitForResponse({ response ->
            response.url().endsWith("/api/v1/visits") && response.request().method() == "POST"
        }) { page.locator("#discovery-visit-save").clickCompose() }
        assertEquals(201, saved.status(), saved.text())
        val entityId = Regex(""""geoEntityId"\s*:\s*"([^"]+)"""").find(saved.text())?.groupValues?.get(1)
        assertTrue(!entityId.isNullOrBlank(), "Visit response must name the saved attraction")
        page.locator("#flight-discovery-visit-saved").waitFor()
        page.waitForCondition { page.locator("#flight-discovery-nearby_wonder").filter(Locator.FilterOptions().setHasText(sightName)).count() == 0 }
        val persisted = java.net.http.HttpClient.newHttpClient().send(
            java.net.http.HttpRequest.newBuilder(java.net.URI.create("$backendBaseUrl/api/v1/visits")).GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, persisted.statusCode())
        assertTrue(persisted.body().contains(requireNotNull(entityId)), "Saved attraction must exist in the real visits API")
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        revealBelow(page.locator("#flight-discovery-prompts"))
        page.locator("#flight-discovery-nearby_wonder").first().waitFor()
        assertEquals(0, page.locator("#flight-discovery-nearby_wonder").filter(Locator.FilterOptions().setHasText(sightName)).count())
    }

    @Test
    fun `confirmed empty history shows zero and add action`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-empty").waitFor()
        assertEquals("0", page.locator("#flight-history-total").textContent().orEmpty().trim())
        assertEquals(0, page.locator("#flight-history-availability").count())
        page.locator("#open-flight-editor").waitFor()
    }

    @Test
    fun `my flights opens on history with capture and advanced filters collapsed`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertEquals(0, page.locator("#origin-airport-field").count(), "Capture must be closed by default")
        assertEquals(0, page.locator("#flight-filter-year").count(), "Advanced filters must be collapsed")
        page.locator("#flight-month-2020-05").waitFor()
        page.locator("#flight-filter-toggle").clickCompose()
        page.locator("#flight-filter-year").waitFor()
        page.locator("#flight-filter-toggle").clickCompose()
        assertEquals(0, page.locator("#flight-filter-year").count())
        page.locator("#open-flight-editor").clickCompose()
        page.locator("#origin-airport-field").waitFor()
        page.locator("#close-flight-editor").clickCompose()
        page.locator("#open-flight-editor").waitFor()
        assertEquals(0, page.locator("#origin-airport-field").count())
        page.fillCompose("Search flights", "ZZZ")
        page.getByText("No flights match the selected filters.").waitFor()
        page.getByText("Clear filters", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().waitFor()
    }

    @Test
    fun `removing a flight from its page takes it out of the list`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight()
        val remove = page.locator("#flight-detail-remove")
        revealBelow(remove)
        remove.clickCompose()
        page.getByText("Remove this flight?").waitFor()
        page.getByText("Remove", Page.GetByTextOptions().setExact(true)).last().clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights") }
        page.locator("#flight-history-header").waitFor()
        page.waitForCondition { page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).count() == 0 }
    }

    @Test
    fun `user searches airports selects flight and sees planned flight in travel log`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.locator("#origin-airport-field").waitFor()

        page.fillCompose("Origin airport", "Kraków")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")

        page.fillCompose("Destination airport", "Frankfurt")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")

        page.selectDate("departure-date-field", "2027-06-15")

        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("DEMO DATA · Not a real flight schedule").first().waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()

        page.getByText("Flight TV1001 added to your travel log").waitFor()
        page.getByText("SCHEDULED", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertTrue(page.getByText("KRK", Page.GetByTextOptions().setExact(true)).count() > 0)
    }

    @Test
    @Tag("smoke")
    fun `a flight number in the first box finds the flight on a date without asking for a destination`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "TV1001")
        page.getByText("No destination needed", Page.GetByTextOptions().setExact(false)).waitFor()
        assertEquals(0, page.getByLabel("Destination airport").count(), "A flight number needs no destination field")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).waitFor()
    }

    @Test
    fun `planned flight remains visible after a full browser reload`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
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

        page.reload()
        page.getByText("My flights").waitFor()
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("SCHEDULED", Page.GetByTextOptions().setExact(true)).first().waitFor()
    }

    @Test
    fun `no matching route shows a calm empty state`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.fillCompose("Destination airport", "CDG")
        page.selectAirportSuggestion("CDG · Paris Charles de Gaulle Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("No matching flights found. Try another date or route.").waitFor()
    }

    @Test
    fun `API conflict is rendered as an actionable message`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        page.route("**/api/v1/flights") { route ->
            if (route.request().method() == "POST") {
                route.fulfill(
                    Route.FulfillOptions()
                        .setStatus(409)
                        .setContentType("application/problem+json")
                        .setBody("""{"title":"Data conflict","status":409,"detail":"This flight overlaps another activity in your timeline. Review the dates and times before adding it."}""")
                )
            } else {
                route.resume()
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()
        page.getByText("This flight overlaps another activity in your timeline. Review the dates and times before adding it.").waitFor()
    }

    @Test
    fun `same airport cannot be used for both ends of a flight`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("Check your search details").waitFor()
    }


    @Test
    fun `form controls expose accessible names and accept text input`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.locator("#origin-airport-field").waitFor()

        val origin = page.getByLabel("Origin airport")
        val destination = page.getByLabel("Destination airport")
        val date = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Departure date").setExact(true))
        assertEquals(1, origin.count())
        assertEquals(0, destination.count(), "Destination stays hidden until origin is entered")
        assertEquals(1, date.count())
        assertTrue(origin.isEditable, "Origin airport must be an editable control")
        assertTrue(date.isEnabled, "Departure date picker must be accessible")

        page.fillCompose("Origin airport", "KRK")
        assertEquals(1, destination.count())
        assertTrue(destination.isEditable, "Destination airport must be an editable control")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    fun `a calendar date that does not exist cannot be picked so no request is sent`() = withFailureArtifact {
        var searchRequestCount = 0
        page.route("**/api/v1/flights/search") { route ->
            searchRequestCount++
            route.resume()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.locator("#departure-date-field").clickCompose()
        page.locator("#departure-date-field-year-2027").clickCompose()
        page.locator("#departure-date-field-month-2").clickCompose()
        page.locator("#departure-date-field-day-28").waitFor()
        assertEquals(0, page.locator("#departure-date-field-day-29").count(), "February 2027 has no 29th")
        assertEquals(0, searchRequestCount, "No date was completed, so the API must not be called")
    }

    @Test
    fun `changing search criteria clears previously displayed candidates`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")

        val oldCandidate = page.getByText("TV1001", Page.GetByTextOptions().setExact(true))
        oldCandidate.waitFor()
        page.selectDay("departure-date-field", 16)

        oldCandidate.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertEquals(0, oldCandidate.count(), "A candidate must not remain visible after its search criteria change")
    }

    @Test
    fun `tapping the chosen day again clears the departure date`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.selectDate("departure-date-field", "2027-06-15")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .hasText(Pattern.compile(".*2027.*"))
        page.selectDay("departure-date-field", 15)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .not().hasText(Pattern.compile(".*2027.*"))
    }

    @Test
    @Tag("cross-browser")
    @Tag("mobile")
    @Tag("smoke")
    fun `shared UI remains usable at a mobile viewport`() = withFailureArtifact {
        assertEquals(390, requireNotNull(page.viewportSize()).width)
        assertEquals(844, requireNotNull(page.viewportSize()).height)
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#open-flight-editor").clickCompose()
        page.locator("#origin-airport-field").waitFor()
        val addFlightButton = page.locator("#close-flight-editor")
        assertTrue(addFlightButton.isVisible)
        // The mobile viewport must expose the complete capture form within the app's
        // own scroll surface. Scrolling the document itself would hide the Compose canvas.
        val origin = page.getByLabel("Origin airport")
        origin.waitFor()
        val departureDate = page.locator("#departure-date-field")
        departureDate.waitFor()
        assertTrue(origin.isVisible, "Origin airport must be visible at a mobile viewport")
        assertTrue(departureDate.isVisible, "Departure date must be visible at a mobile viewport")
        // Prove the controls can receive actual pointer/keyboard input inside the
        // Compose scroll pane, not just report visible semantics nodes.
        page.locator("#origin-airport-field").clickComposeInMainList()
        page.keyboard().insertText("KRK")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(origin).hasText("KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        departureDate.clickComposeInMainList()
        page.locator("#departure-date-field-step-year").waitFor()
        val documentWidth = (page.evaluate("document.documentElement.scrollWidth") as Number).toInt()
        assertTrue(documentWidth <= 390, "The shared UI must not overflow a 390px mobile viewport (document width: $documentWidth)")
    }

    @Test
    fun `airport directory search opens canonical airport profile cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-airport-tools").clickCompose()
        page.locator("#flight-history-header").waitFor()
        page.fillCompose("Search airports", "EPKK")

        val krkResult = page.locator("#airport-result-KRK")
        krkResult.waitFor()
        krkResult.clickCompose()

        page.getByText("Kraków John Paul II International Airport").first().waitFor()
        page.getByText("Europe/Warsaw").first().waitFor()
        // The weather card sits below the fold; Compose only exposes off-screen semantics near the viewport.
        // Assert the card itself because its content depends on live NOAA coverage and must not make CI nondeterministic.
        val weatherCardTitle = page.locator("#airport-weather-card")
        page.mouse().move(720.0, 500.0)
        repeat(12) {
            if (weatherCardTitle.count() == 0) {
                page.mouse().wheel(0.0, 500.0)
                bestEffortCapture {
                    page.waitForCondition(
                        { weatherCardTitle.count() > 0 },
                        Page.WaitForConditionOptions().setTimeout(400.0)
                    )
                }
            }
        }
        weatherCardTitle.waitFor()
    }
    @Test
    @Tag("smoke")
    fun `selected airport lists its most frequent direct connections with separate directions`() = withFailureArtifact {
        // The weather line calls the live Open-Meteo API from the browser; CI shares one address and gets rate-limited, so stub it.
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions().setStatus(200).setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":4.0,"wind_speed_10m":12.0,"weather_code":2,"is_day":1,"apparent_temperature":1.0,"wind_gusts_10m":22.0,"relative_humidity_2m":84}}""")
            )
        }
        seedManualFlight("LO3001", "KRK", "FRA", "2025-03-01T08:00", "2025-03-01T09:45")
        seedManualFlight("LO3002", "FRA", "KRK", "2025-03-05T10:00", "2025-03-05T11:45")
        seedManualFlight("LO3003", "KRK", "FRA", "2025-03-09T08:00", "2025-03-09T09:45")
        seedManualFlight("LO3004", "KRK", "CDG", "2025-03-12T08:00", "2025-03-12T10:30")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-airport-tools").clickCompose()
        page.locator("#flight-history-header").waitFor()
        // Seeded flights lengthen the page, so the explorer's field is only in the DOM once scrolled near it.
        val searchField = page.locator("#airport-search")
        page.mouse().move(720.0, 500.0)
        repeat(30) {
            if (searchField.count() == 0) {
                page.mouse().wheel(0.0, 500.0)
                bestEffortCapture {
                    page.waitForCondition({ searchField.count() > 0 }, Page.WaitForConditionOptions().setTimeout(400.0))
                }
            }
        }
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").also { it.waitFor() }.clickCompose()

        val weatherCard = page.locator("#airport-weather-card")
        revealBelow(weatherCard)
        page.locator("#airport-weather-temperature").waitFor()
        page.getByText("4°C", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("12 km/h", Page.GetByTextOptions().setExact(true)).waitFor()
        assertEquals(0, weatherCard.getByText("KRK:").count())
        assertEquals(0, weatherCard.getByText("Only this airport's public coordinates are sent to Open-Meteo.").count())
        assertEquals(0, page.getByText("Live flight board is unavailable.", Page.GetByTextOptions().setExact(false)).count())
        page.getByText("Current conditions at this airport", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#airport-weather-feels-like").waitFor()
        page.locator("#airport-weather-gusts").waitFor()
        page.locator("#airport-weather-humidity").waitFor()
        page.getByText("Feels like 1°C", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Wind gusts 22 km/h", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("84%", Page.GetByTextOptions().setExact(true)).waitFor()
        val identity = page.locator("#airport-profile-identity")
        identity.waitFor()
        page.locator("#airport-profile-country-flag").waitFor()
        val collector = page.locator("#airport-profile-collector")
        collector.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.waitForCondition {
            val collectorBounds = collector.boundingBox()
            val airportBounds = identity.boundingBox()
            val weatherBounds = weatherCard.boundingBox()
            val temperature = page.locator("#airport-weather-temperature").boundingBox()
            val feelsLike = page.locator("#airport-weather-feels-like").boundingBox()
            val wind = page.locator("#airport-weather-wind").boundingBox()
            val gusts = page.locator("#airport-weather-gusts").boundingBox()
            val humidity = page.locator("#airport-weather-humidity").boundingBox()
            airportBounds != null && weatherBounds != null && temperature != null && feelsLike != null &&
                wind != null && gusts != null && humidity != null && collectorBounds != null &&
                collectorBounds.y >= maxOf(airportBounds.y + airportBounds.height, weatherBounds.y + weatherBounds.height) - 1 &&
                weatherBounds.x >= airportBounds.x + airportBounds.width - 1 &&
                kotlin.math.abs(weatherBounds.y - airportBounds.y) <= 2 &&
                weatherBounds.width < airportBounds.width &&
                kotlin.math.abs(weatherBounds.height - airportBounds.height) <= 2 &&
                // This short seeded profile needs no tall, mostly empty desktop cards.
                weatherBounds.height <= 290 &&
                feelsLike.y > temperature.y && wind.y > feelsLike.y && gusts.y > wind.y &&
                humidity.x > wind.x && kotlin.math.abs(humidity.y - wind.y) <= 4
        }
        captureEvidence("airport-card-wide")
        captureEvidence("airport-weather-wide")
        val details = page.locator("#airport-weather-details-toggle")
        details.clickCompose()
        page.getByText("Only this airport's public coordinates are sent to Open-Meteo.").waitFor()
        details.clickCompose()
        val viewport = requireNotNull(page.viewportSize())
        page.setViewportSize(390, 844)
        weatherCard.scrollComposeIntoView()
        val temperature = page.locator("#airport-weather-temperature")
        val wind = page.locator("#airport-weather-wind")
        temperature.waitFor()
        wind.waitFor()
        page.waitForCondition {
            val left = temperature.boundingBox()
            val right = wind.boundingBox()
            left != null && right != null && right.x >= left.x + left.width - 1 &&
                right.x - (left.x + left.width) <= 90 &&
                kotlin.math.abs((left.y + left.height / 2) - (right.y + right.height / 2)) <= 32
        }
        page.waitForCondition {
            val airportBounds = identity.boundingBox()
            val weatherBounds = weatherCard.boundingBox()
            airportBounds != null && weatherBounds != null &&
                weatherBounds.y >= airportBounds.y + airportBounds.height - 1 &&
                kotlin.math.abs(weatherBounds.x - airportBounds.x) <= 2
        }
        page.locator("#airport-profile-country-flag").waitFor()
        assertEquals(0, page.locator("#airport-weather-feels-like").count())
        assertEquals(0, page.locator("#airport-weather-gusts").count())
        assertEquals(0, page.locator("#airport-weather-humidity").count())
        captureEvidence("airport-card-phone")
        captureEvidence("airport-weather-phone")
        // A compact viewport forces the accessible stacked fallback without clipping.
        page.setViewportSize(260, 844)
        revealBelow(weatherCard)
        page.waitForCondition {
            val left = temperature.boundingBox()
            val right = wind.boundingBox()
            left != null && right != null && right.y >= left.y + left.height
        }
        page.setViewportSize(viewport.width, viewport.height)

        val connections = page.locator("#airport-connections")
        page.mouse().move(720.0, 500.0)
        repeat(24) {
            if (connections.count() == 0) {
                page.mouse().wheel(0.0, 400.0)
                bestEffortCapture {
                    page.waitForCondition({ connections.count() > 0 }, Page.WaitForConditionOptions().setTimeout(400.0))
                }
            }
        }
        connections.waitFor()
        val fra = page.locator("#airport-connection-FRA")
        fra.waitFor()
        page.locator("#airport-connection-CDG").waitFor()
        connections.scrollComposeIntoView()
        captureEvidence("airport-connections-wide")

        page.setViewportSize(390, 844)
        connections.waitFor()
        connections.scrollComposeIntoView()
        captureEvidence("airport-connections-phone")
    }
}
