package io.tripventory.e2e

import com.microsoft.playwright.Browser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.regex.Pattern

class FlightsWebE2ETest : WebE2ESupport() {
    @Test
    fun `flight list is compact and its page shows route time zones aircraft weather and actions without a history button`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("ARRIVED", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertEquals(0, page.getByText("Change history").count(), "The per-flight change history button was removed")

        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().clickCompose()
        page.getByText("Remove flight", Page.GetByTextOptions().setExact(true)).waitFor()
        page.waitForCondition { page.url().contains("#/flights/") }
        page.getByText("Time zones", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("No time change: both airports are on UTC+2.").waitFor()
        page.getByText("Aircraft", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Weather now", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Share as text", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Add to calendar", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Country count", Page.GetByTextOptions().setExact(true)).waitFor()

        page.reload()
        page.getByText("Remove flight", Page.GetByTextOptions().setExact(true)).waitFor()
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
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().clickCompose()
        page.getByText("Remove flight", Page.GetByTextOptions().setExact(true)).clickCompose()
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

        page.selectDate("Departure date", "2027-06-15")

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
        page.selectDate("Departure date", "2027-06-15")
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
        page.selectDate("Departure date", "2027-06-15")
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
        page.selectDate("Departure date", "2027-06-15")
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
        page.selectDate("Departure date", "2027-06-15")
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
        page.selectDate("Departure date", "2027-06-15")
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
        page.selectDate("Departure date", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    fun `invalid calendar date is rejected in shared UI before HTTP request`() = withFailureArtifact {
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
        page.enterDateInPicker("Departure date", "2027-02-29")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.getByRole(com.microsoft.playwright.options.AriaRole.DIALOG)
                .getByRole(com.microsoft.playwright.options.AriaRole.TEXTBOX)
        ).hasText(Pattern.compile("(29.02|02.29).2027"))
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("OK").setExact(true)).clickCompose()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .hasText("")

        assertEquals(0, searchRequestCount, "Invalid date must be rejected before the API is called")
    }

    @Test
    fun `changing search criteria clears previously displayed candidates`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("Departure date", "2027-06-15")

        val oldCandidate = page.getByText("TV1001", Page.GetByTextOptions().setExact(true))
        oldCandidate.waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Departure date").setExact(true)).clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("OK").setExact(true)).clickCompose()
        oldCandidate.waitFor()
        page.selectDate("Departure date", "2027-06-16")

        oldCandidate.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertEquals(0, oldCandidate.count(), "A candidate must not remain visible after its search criteria change")
    }

    @Test
    fun `cancelled date selection does not replace the committed date`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.selectDate("Departure date", "2027-06-15")
        page.enterDateInPicker("Departure date", "2027-06-16")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Cancel").setExact(true)).clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Departure date").setExact(true)).clickCompose()
        page.getByText("June 2027", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("OK").setExact(true)).clickCompose()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .hasText("2027-06-15")
    }

    @Test
    fun `cancelled date is not restored when the committed date is blank`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.enterDateInPicker("Departure date", "2027-06-16")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Cancel").setExact(true)).clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Departure date").setExact(true)).clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("OK").setExact(true)).clickCompose()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .hasText("")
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
        val weatherCardTitle = page.getByText("Aviation weather").first()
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
}
