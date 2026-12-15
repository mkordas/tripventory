package io.tripventory.e2e

import com.microsoft.playwright.Browser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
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

    private fun openSeededFlight(expectedStatus: String = "ARRIVED") {
        page.navigate("$webBaseUrl/#/flights")
        page.getByLabel("Origin airport").waitFor()
        // The clickable card merges its child semantics on Web. Locate the card by its
        // real test tag rather than relying on an independent text node for the number.
        val card = page.locator("[id^='flight-item-']").first()
        revealBelow(card)
        assertEquals(0, page.getByText("Change history").count(), "The per-flight change history button was removed")
        card.clickCompose()
        page.waitForCondition { page.url().contains("#/flights/") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText(expectedStatus, Page.GetByTextOptions().setExact(true)).waitFor()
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
        assertEquals(0, page.locator("#global-quick-capture").count(), "Quick capture must not cover the flight details")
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
        val originBounds = departureTile.boundingBox()!!
        val destinationBounds = arrivalTile.boundingBox()!!
        assertTrue(originBounds.x + originBounds.width <= destinationBounds.x, "Mobile route endpoints must be side by side")
        assertTrue(kotlin.math.abs(originBounds.y - destinationBounds.y) < 20.0, "Mobile route endpoints must share a row")
        page.locator("#flight-header-compact").waitFor()
        val phoneHeader = page.locator("#flight-detail-header").boundingBox()!!
        page.locator("#navigation-options").waitFor()
        assertEquals(0, page.locator("#global-quick-capture").count(), "Phone details must not be obscured by quick capture")
        assertTrue(phoneHeader.height <= 300, "Compact mobile header must leave room for details: ${phoneHeader.height}")
        assertTrue(originBounds.x - phoneHeader.x >= 0 && destinationBounds.x + destinationBounds.width <= phoneHeader.x + phoneHeader.width + 1, "Route stays inside the padded header")
        val mobileMap = page.locator("#flight-detail-map")
        mobileMap.waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        assertTrue(mobileMap.boundingBox()!!.y >= phoneHeader.y + phoneHeader.height, "Mobile map must remain below the route")
        val mark = page.locator("[id^='flight-first-time-']").first().boundingBox()!!
        page.getByText("Booking code", Page.GetByTextOptions().setExact(true)).waitFor()
        val booking = page.locator("#flight-detail-booking-edit").boundingBox()!!
        assertTrue(kotlin.math.abs(mark.y + mark.height / 2 - booking.y - booking.height / 2) <= 12, "Single first-country mark and booking action share a mobile row")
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
    fun `requested flight list preview uses several seeded flights`() = withFailureArtifact {
        if (!evidenceRequested("flight-list-wide") && !evidenceRequested("flight-list-phone")) return@withFailureArtifact
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LO3002", "FRA", "KRK", "2025-03-05T10:00", "2025-03-05T11:45")
        seedManualFlight("LO3004", "KRK", "CDG", "2025-03-12T08:00", "2025-03-12T10:30")
        page.navigate("$webBaseUrl/#/flights")
        page.getByLabel("Origin airport").waitFor()
        val card = page.locator("[id^='flight-item-']").first()
        revealBelow(card)
        captureEvidence("flight-list-wide")
        if (evidenceRequested("flight-list-phone")) {
            page.setViewportSize(390, 844)
            revealBelow(card)
            captureEvidence("flight-list-phone")
        }
    }

    @Test
    fun `my flights has its filters on top and no separate history timeline`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertEquals(0, page.getByText("Flight history timeline").count(), "The separate timeline was removed")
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
        page.getByLabel("Origin airport").waitFor()
        page.waitForCondition { page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).count() == 0 }
    }

    @Test
    fun `user searches airports selects flight and sees planned flight in travel log`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.getByLabel("Origin airport").waitFor()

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
        page.getByLabel("Origin airport").waitFor()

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
        page.selectDate("departure-date-field", "2027-06-15")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .hasText(Pattern.compile(".*2027.*"))
        page.selectDay("departure-date-field", 15)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .not().hasText(Pattern.compile(".*2027.*"))
    }

    @Test
    @Tag("cross-browser")
    fun `shared UI remains usable at a mobile viewport`() = withFailureArtifact {
        val artifacts = artifactsDirectory().resolve(currentTestName)
        bestEffortCapture {
            context.tracing().stop(com.microsoft.playwright.Tracing.StopOptions().setPath(artifacts.resolve("desktop-context-trace.zip")))
        }
        context.close()
        Files.createDirectories(artifacts.resolve("video"))
        context = browser.newContext(
            Browser.NewContextOptions()
                .setViewportSize(390, 844)
                .setLocale("en-GB")
                .setTimezoneId("Europe/Warsaw")
                .setColorScheme(com.microsoft.playwright.options.ColorScheme.LIGHT)
                .setReducedMotion(com.microsoft.playwright.options.ReducedMotion.REDUCE)
                .setRecordVideoDir(artifacts.resolve("video"))
        )
        context.tracing().start(com.microsoft.playwright.Tracing.StartOptions().setScreenshots(true).setSnapshots(true))
        page = context.newPage()
        attachBrowserDiagnostics(page, artifacts)
        page.navigate("$webBaseUrl/#/flights")
        page.getByLabel("Origin airport").waitFor()
        val addFlightButton = page.getByText("Add a flight")
        assertTrue(addFlightButton.isVisible)
        // The mobile viewport must expose the complete capture form within the app's
        // own scroll surface. Scrolling the document itself would hide the Compose canvas.
        val origin = page.getByLabel("Origin airport")
        origin.waitFor()
        val departureDate = page.locator("#departure-date-field")
        departureDate.waitFor()
        assertTrue(origin.isVisible, "Origin airport must be visible at a mobile viewport")
        assertTrue(departureDate.isVisible, "Departure date must be visible at a mobile viewport")
        val documentWidth = (page.evaluate("document.documentElement.scrollWidth") as Number).toInt()
        assertTrue(documentWidth <= 390, "The shared UI must not overflow a 390px mobile viewport (document width: $documentWidth)")
    }

    @Test
    fun `airport directory search opens canonical airport profile cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.getByLabel("Origin airport").waitFor()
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
        page.getByLabel("Origin airport").waitFor()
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
        page.waitForCondition {
            val airportBounds = identity.boundingBox()
            val weatherBounds = weatherCard.boundingBox()
            val temperature = page.locator("#airport-weather-temperature").boundingBox()
            val feelsLike = page.locator("#airport-weather-feels-like").boundingBox()
            val wind = page.locator("#airport-weather-wind").boundingBox()
            val gusts = page.locator("#airport-weather-gusts").boundingBox()
            val humidity = page.locator("#airport-weather-humidity").boundingBox()
            airportBounds != null && weatherBounds != null && temperature != null && feelsLike != null &&
                wind != null && gusts != null && humidity != null &&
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
