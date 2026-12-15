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

    private fun openSeededFlight() {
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
        page.getByText("ARRIVED", Page.GetByTextOptions().setExact(true)).waitFor()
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
        captureEvidence("flight-detail-wide-dark")
        revealBelow(country)
        val counted = page.locator("#flight-detail-stay-counted")
        revealBelow(counted)
        revealBelow(timeZones)
        revealBelow(page.locator("#flight-detail-tz-summary"))
        page.getByText("No time change: both airports are on UTC+2.").waitFor()
        revealBelow(page.locator("#flight-detail-aircraft"))
        revealBelow(weather)
        captureEvidence("flight-detail-wide-dark-sections")
        revealBelow(page.locator("#flight-detail-share"))
        revealBelow(page.locator("#flight-detail-calendar"))
        revealBelow(remove)

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        captureEvidence("flight-detail-phone-dark")
        revealBelow(country)
        revealBelow(counted)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        revealBelow(remove)
        assertTrue(remove.isVisible)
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
        page.getByLabel("Origin airport").waitFor()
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
    fun `answering in the country card clears the same connection question`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-01T17:40", "2020-05-01T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.getByLabel("Origin airport").waitFor()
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
        val card = page.locator("[id^='flight-item-']").filter(Locator.FilterOptions().setHasText(number)).first()
        card.waitFor()
        revealBelow(card)
        card.clickCompose()
        page.waitForCondition { page.url().contains("#/flights/") }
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
        page.getByLabel("Origin airport").waitFor()
        val flight = page.locator("[id^='flight-item-']").first()
        revealBelow(flight)
        flight.clickCompose()
        page.locator("#flight-detail-number").waitFor()
        val question = page.locator("#flight-discovery-nearby_wonder").first()
        revealBelow(page.locator("#flight-discovery-prompts"))
        val sight = question.locator("#discovery-chip-sight")
        sight.waitFor()
        question.locator("#discovery-chip-airport-KRK").waitFor()
        assertTrue(Regex("About [0-9]+ km from").containsMatchIn(question.innerText()))
        assertTrue(!question.innerText().contains("straight line"))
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
