package io.tripventory.e2e

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Page
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Playwright
import com.microsoft.playwright.Route
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.regex.Pattern

/**
 * Browser E2E for the actual Compose Multiplatform Wasm UI. Android and iOS reuse this same App()
 * composable and shared reducer/API client; this suite verifies the shared UI flow through a real browser.
 */
class AddFlightWebE2ETest {
    private lateinit var context: BrowserContext
    private lateinit var page: Page
    private var currentTestName = "unnamed"
    private val pageErrors = mutableListOf<String>()
    private val consoleErrors = mutableListOf<String>()
    private val failedApiRequests = mutableListOf<String>()
    private val serverErrorResponses = mutableListOf<String>()
    private var allowExpectedConflictConsoleError = false

    @BeforeEach
    fun openBrowserContext() {
        resetDemoTravelData()
        pageErrors.clear()
        consoleErrors.clear()
        failedApiRequests.clear()
        serverErrorResponses.clear()
        allowExpectedConflictConsoleError = false
        currentTestName = "add-flight-${System.nanoTime()}"
        val artifacts = artifactsDirectory().resolve(currentTestName)
        Files.createDirectories(artifacts.resolve("video"))
        context = browser.newContext(
            Browser.NewContextOptions()
                .setViewportSize(1440, 1000)
                .setLocale("en-GB")
                .setTimezoneId("Europe/Warsaw")
                .setColorScheme(com.microsoft.playwright.options.ColorScheme.LIGHT)
                .setReducedMotion(com.microsoft.playwright.options.ReducedMotion.REDUCE)
                .setRecordVideoDir(artifacts.resolve("video"))
        )
        context.tracing().start(
            com.microsoft.playwright.Tracing.StartOptions()
                .setScreenshots(true)
                .setSnapshots(true)
                .setSources(true)
        )
        page = context.newPage()
        attachBrowserDiagnostics(page, artifacts)
    }

    @AfterEach
    fun closeBrowserContext() {
        val artifacts = artifactsDirectory().resolve(currentTestName)
        runCatching { page.screenshot(Page.ScreenshotOptions().setPath(artifacts.resolve("final.png"))) }
        runCatching { context.tracing().stop(com.microsoft.playwright.Tracing.StopOptions().setPath(artifacts.resolve("trace.zip"))) }
        val capturedPageErrors = pageErrors.toList()
        val capturedConsoleErrors = consoleErrors.toList()
        val capturedFailedApiRequests = failedApiRequests.toList()
        val capturedServerErrorResponses = serverErrorResponses.toList()
        context.close()
        val unexpectedConsoleErrors = capturedConsoleErrors.filterNot {
            allowExpectedConflictConsoleError && it.contains("409")
        }
        assertTrue(capturedPageErrors.isEmpty(), "Uncaught browser page errors: ${capturedPageErrors.joinToString(" | ")}")
        assertTrue(unexpectedConsoleErrors.isEmpty(), "Browser console errors: ${unexpectedConsoleErrors.joinToString(" | ")}")
        assertTrue(capturedFailedApiRequests.isEmpty(), "Failed API requests: ${capturedFailedApiRequests.joinToString(" | ")}")
        assertTrue(capturedServerErrorResponses.isEmpty(), "API 5xx responses: ${capturedServerErrorResponses.joinToString(" | ")}")
    }

    @Test
    @Tag("smoke")
    fun `overview is the default screen and each section keeps its address after a refresh`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Your travel in numbers").waitFor()
        page.waitForCondition { page.url().endsWith("#/overview") }

        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByLabel("Search a city you visited").waitFor()
        page.waitForCondition { page.url().endsWith("#/trips") }
        page.reload()
        page.getByLabel("Search a city you visited").waitFor()

        page.navigate("$webBaseUrl/#/places/visits")
        page.getByText("Visits", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.reload()
        page.getByText("Visits", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertTrue(page.url().endsWith("#/places/visits"), page.url())
    }

    @Test
    fun `overview shows travel figures for all time and narrows them to a chosen year`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate(webBaseUrl)
        page.getByText("Your travel in numbers").waitFor()
        page.getByText("All time", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("Time in the air").waitFor()
        page.getByText("Airlines", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByText("2020", Page.GetByTextOptions().setExact(true)).first().clickCompose()
        page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
    }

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
    fun `overview figures follow completed flights and keep the transport invitation neutral`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Your travel in numbers").waitFor()

        page.getByText("Flights", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("Departure date", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()
        page.getByText("Flight TV1001 added to your travel log").waitFor()

        // Complete the flight and verify flown distance updates in Overview
        page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Flights", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Enter actual flight details")).clickCompose()
        page.fillCompose("Local departure (YYYY-MM-DDTHH:MM:SS)", "2027-06-15T06:35:00")
        page.fillCompose("Actual departure UTC offset", "+02:00")
        page.fillCompose("Local arrival (YYYY-MM-DDTHH:MM:SS)", "2027-06-15T08:10:00")
        page.fillCompose("Actual arrival UTC offset", "+02:00")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save as completed")).clickCompose()
        page.getByText("Flight correction saved").waitFor()
        // The flight detail summary labels the corrected values with their source.
        page.getByText("Source: Your correction").first().waitFor()

        page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Flights flown", Page.GetByTextOptions().setExact(true)).first().waitFor()


        // Verify travel-first dashboard hierarchy, yearly recap & 12-month chart, and neutral secondary transport invitation
        page.getByText("Monthly flight activity", Page.GetByTextOptions().setExact(false)).waitFor()
        page.getByText("Transport activities", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Optional · Separate from air distance").waitFor()
        page.getByText("No transport activities recorded yet.", Page.GetByTextOptions().setExact(false)).waitFor()
    }

    @Test
    fun `user adds a historical road trip by choosing cities in the order visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByLabel("Search a city you visited").waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Car ▾")).clickCompose()
        page.getByText("Ferry", Page.GetByTextOptions().setExact(true)).clickComposeAndDismiss()
        page.locator("#road-trip-add-dates").clickCompose()
        page.fillCompose("From (YYYY-MM-DD)", "2026-07-01")
        page.fillCompose("To (YYYY-MM-DD)", "2026-07-04")
        page.fillCompose("Search a city you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.fillCompose("Search a city you visited", "Frankfurt")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Frankfurt · Germany")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.getByText("Ferry · Paris (France) → Frankfurt (Germany)").waitFor()
        page.getByText("Countries: France, Germany").waitFor()
        page.getByText("477.9 km · Straight-line estimate, not road distance").waitFor()
        page.getByText("2 countries · 478 known km").waitFor()
    }

    @Test
    fun `walking is a selectable mode and is retained for a historical trip`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByLabel("Search a city you visited").waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Car ▾")).clickCompose()
        page.getByText("On foot", Page.GetByTextOptions().setExact(true)).clickComposeAndDismiss()
        page.locator("#road-trip-add-dates").clickCompose()
        page.fillCompose("From (YYYY-MM-DD)", "2026-10-10")
        page.fillCompose("To (YYYY-MM-DD)", "2026-10-10")
        page.fillCompose("Search a city you visited", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.getByText("On foot · Paris (France) · October 10, 2026 – October 10, 2026").waitFor()
    }

    @Test
    @Tag("smoke")
    @Tag("cross-browser")
    fun `overview dashboard loads live summary and neutral transport invitation without errors`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        val loadedCollections = mutableSetOf<String>()
        page.onResponse { response ->
            if (response.ok() && response.request().method() == "GET") {
                listOf("/api/v1/sights/top-1000")
                    .firstOrNull { response.url().endsWith(it) }
                    ?.let(loadedCollections::add)
            }
        }
        page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Start your travel logbook").waitFor()
        page.getByText("Your travel in numbers").waitFor()
        page.getByText("Transport activities", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Optional · Separate from air distance").waitFor()
        page.getByText("No transport activities recorded yet.", Page.GetByTextOptions().setExact(false)).waitFor()
        page.waitForCondition { loadedCollections.size == 1 }
    }

    @Test
    @Tag("cross-browser")
    fun `road trip web surface is retrospective only and does not offer GPS recording`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Trips", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("GPS capture is available in the Android and iOS apps. Use the web app to add trips you have already taken.").first().waitFor()
        val recordButton = page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Record GPS track")
        )
        org.junit.jupiter.api.Assertions.assertTrue(recordButton.isDisabled())
        page.getByText("Add a past trip").waitFor()
        page.getByLabel("Search a city you visited").waitFor()
    }

    @Test
    fun `CSV import visit history and dynamic collection progress form one travel data flow`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Places", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.selectPlacesTab("Import")

        val csv = """flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset
AB777,KRK,FRA,2027-06-18T08:00:00,Europe/Warsaw,+02:00,2027-06-18T09:30:00,Europe/Berlin,+02:00
"""
        page.fillCompose("CSV content", csv)
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Preview CSV")).clickCompose()
        page.getByText("Row 2 · AB777 · Ready", Page.GetByTextOptions().setExact(true)).waitFor()
        page.selectPlacesTab("Visits")
        page.fillCompose("Search a city, attraction or place", "Paris")
        page.selectPlacesTab("Import")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-csv-input")).hasText(csv.trim())
        page.getByText("Row 2 · AB777 · Ready", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Import 1 reviewed row(s)")).clickCompose()
        page.getByText("Imported", Page.GetByTextOptions().setExact(false)).first().waitFor()

        page.selectPlacesTab("Collections")
        page.fillCompose("New collection", "Places I loved")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Create")).clickCompose()
        page.getByText("Places I loved · 0/0 visited").waitFor()
        page.fillCompose("Add a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · City")).clickComposeAndDismiss()
        page.getByText("Places I loved · 0/1 visited").waitFor()
        page.getByLabel("Not visited: Paris").waitFor()

        page.selectPlacesTab("Visits")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-place-search")).hasText("Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Paris · City")).clickComposeAndDismiss()
        page.selectDate("Start date (YYYY-MM-DD)", "2025-11-10")
        page.selectDate("End date (same as start for exact day)", "2025-11-10")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save visit")).clickCompose()
        page.getByText("Visit saved").waitFor()
        page.getByText("Visit · Paris · November 10, 2025 · Exact day", Page.GetByTextOptions().setExact(true)).waitFor()

        page.selectPlacesTab("Collections")
        page.getByText("Places I loved · 1/1 visited").waitFor()
        page.getByLabel("Visited: Paris", Page.GetByLabelOptions().setExact(true)).waitFor()
    }

    @Test
    fun `visiting a curated top sight updates Home World Collections progress cleanly`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Places", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.selectPlacesTab("Visits")

        page.fillCompose("Search a city, attraction or place", "Colosseum")
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Colosseum · Attraction")
        ).clickComposeAndDismiss()
        page.selectDate("Start date (YYYY-MM-DD)", "2026-06-15")
        page.selectDate("End date (same as start for exact day)", "2026-06-15")
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save visit")
        ).clickCompose()
        page.getByText("Visit saved").waitFor()

        page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Top Sights Collection").waitFor()
        page.locator("#home-sights-progress").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#home-sights-progress"))
            .hasText("1 / 15 visited")
        page.getByText("Colosseum").first().waitFor()

        page.locator("#home-sights-browse-all").clickCompose()
        page.getByText("Curated Top Sights").waitFor()
        page.getByText("#6 · Iguazú Falls").waitFor()
        page.getByText("Argentina, Brazil · Natural").waitFor()
    }

    @Test
    fun `country visit dates retain partial precision and can be cleared`() = withFailureArtifact {
        enableManualCountryMarking()
        page.navigate(webBaseUrl)
        page.getByText("Places", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.fillCompose("Search country or territory", "France")
        page.getByLabel("France, France flag, Not visited").clickCompose()
        page.getByText("+ date", Page.GetByTextOptions().setExact(true)).clickCompose()

        fun saveVisit(buttonLabel: String): String {
            val response = page.waitForResponse(
                { it.url().endsWith("/api/v1/visits") && it.request().method() == "POST" },
                {
                    page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                        Page.GetByRoleOptions().setName(buttonLabel).setExact(true)).clickCompose()
                }
            )
            assertTrue(response.ok())
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#country-visit-year"))
                .hasText("")
            return response.request().postData().orEmpty()
        }

        page.fillCompose("Year · optional", "2024")
        assertTrue(saveVisit("Add visit to history").contains("\"precision\":\"YEAR\""))
        page.fillCompose("Year · optional", "2025")
        page.fillCompose("Month · optional", "2")
        assertTrue(saveVisit("Add another visit").contains("\"precision\":\"MONTH\""))
        page.fillCompose("Year · optional", "2026")
        page.fillCompose("Month · optional", "6")
        page.fillCompose("Day · optional", "15")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Date unknown").setExact(true)).clickCompose()
        assertTrue(saveVisit("Add another visit").contains("\"precision\":\"UNKNOWN\""))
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
        runCatching {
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
                runCatching {
                    page.waitForCondition(
                        { weatherCardTitle.count() > 0 },
                        Page.WaitForConditionOptions().setTimeout(400.0)
                    )
                }
            }
        }
        weatherCardTitle.waitFor()
    }


/**
 * Compose Web exposes accessibility/semantics nodes as DOM overlays while pointer input is
 * delivered through the Compose canvas. Scrolling via DOM `scrollIntoViewIfNeeded()` moves
 * the overlay immediately while Compose smoothly animates the canvas ~350ms behind, causing
 * forced clicks to miss on slower runners. Wheel-scrolling the canvas instead updates Compose
 * first and flushes the overlay coordinates afterward, keeping canvas and overlay aligned.
 */
private fun Locator.scrollComposeIntoView() {
    waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
    val viewportWidth = (page().viewportSize()?.width ?: 1440).toDouble()
    val viewportHeight = (page().viewportSize()?.height ?: 1000).toDouble()
    for (step in 1..25) {
        val box = boundingBox() ?: return
        if (box.y >= 20.0 && box.y + box.height <= viewportHeight - 10.0) {
            return
        }
        val targetDelta = if (box.y + box.height > viewportHeight - 10.0) {
            ((box.y + box.height) - (viewportHeight - 160.0)).coerceAtLeast(120.0)
        } else {
            (box.y - 160.0).coerceAtMost(-120.0)
        }
        val prevY = box.y
        page().mouse().move(viewportWidth / 2.0, viewportHeight / 2.0)
        page().mouse().wheel(0.0, targetDelta)
        val moved = runCatching {
            page().waitForCondition(
                {
                    val current = boundingBox()
                    current != null && kotlin.math.abs(current.y - prevY) >= 1.0
                },
                Page.WaitForConditionOptions().setTimeout(500.0)
            )
        }.isSuccess
        if (!moved) {
            return
        }
    }
}

private fun Locator.clickCompose() {
    scrollComposeIntoView()
    page().evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
    click(Locator.ClickOptions().setForce(true))
}

/**
 * Clicks a transient Compose suggestion or dropdown option and waits for it to disappear from
 * the accessibility DOM so post-collapse sibling coordinates are flushed before the next click.
 */
private fun Locator.clickComposeAndDismiss() {
    clickCompose()
    waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
}

private fun Page.selectAirportSuggestion(label: String) {
    getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName(label))
        .clickComposeAndDismiss()
}

private fun Page.selectPlacesTab(label: String) {
    getByRole(com.microsoft.playwright.options.AriaRole.TAB, Page.GetByRoleOptions().setName(label).setExact(true))
        .clickCompose()
}

private fun Page.enterDateInPicker(label: String, isoDate: String) {
    getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName(label).setExact(true))
        .clickCompose()
    getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
        Page.GetByRoleOptions().setName(Pattern.compile(".*input.*", Pattern.CASE_INSENSITIVE))).clickCompose()
    val input = getByRole(com.microsoft.playwright.options.AriaRole.DIALOG)
        .getByRole(com.microsoft.playwright.options.AriaRole.TEXTBOX)
    input.clickCompose()
    keyboard().press("Control+A")
    val parts = isoDate.split("-")
    val accessibleLabel = input.evaluate("""element => [
        element.getAttribute('aria-label'),
        element.getAttribute('placeholder'),
        ...(element.getAttribute('aria-labelledby') || '').split(' ').map(id => document.getElementById(id)?.textContent)
    ].filter(Boolean).join(' ')""").toString().uppercase()
    val digits = if (accessibleLabel.contains("MM/DD")) {
        parts[1] + parts[2] + parts[0]
    } else {
        parts[2] + parts[1] + parts[0]
    }
    keyboard().insertText(digits)
}

private fun Page.selectDate(label: String, isoDate: String) {
    enterDateInPicker(label, isoDate)
    getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
        Page.GetByRoleOptions().setName("OK").setExact(true)).clickCompose()
    val tag = when (label) {
        "Departure date" -> "departure-date-field"
        "Start date (YYYY-MM-DD)" -> "visit-start-date"
        "End date (same as start for exact day)" -> "visit-end-date"
        else -> error("No date field mapped for '$label'")
    }
    com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(locator("#$tag")).hasText(isoDate)
}

private fun Locator.containsActiveElement(): Boolean =
    evaluate(
        "element => element === document.activeElement || element.contains(document.activeElement) || " +
            "element.getAttribute('aria-label') === document.activeElement?.getAttribute('aria-label')"
    ) as Boolean

    /** Compose Web routes keyboard input through the focused backing input, not the
     * accessibility mirror itself. Click the semantic node to focus Compose, then send
     * keyboard events through the page so focus remains on Compose's backing input.
     */
    private fun Page.fillCompose(label: String, value: String) {
        // Stable Compose testTag values render as DOM id attributes inside the shadow tree.
        val testTag = when (label) {
            "Origin airport" -> "origin-airport-field"
            "Destination airport" -> "destination-airport-field"
            "Trip name" -> "road-trip-title-field"
            "From (YYYY-MM-DD)" -> "road-trip-start-date"
            "To (YYYY-MM-DD)" -> "road-trip-end-date"
            "Search a city you visited" -> "road-trip-city-search"
            "Search country or territory" -> "country-search"
            "Year · optional" -> "country-visit-year"
            "Month · optional" -> "country-visit-month"
            "Day · optional" -> "country-visit-day"
            "CSV content" -> "flight-csv-input"
            "Search a city, attraction or place" -> "visit-place-search"
            "New collection" -> "collection-name"
            "Add a place" -> "collection-place-search"
            "Local departure (YYYY-MM-DDTHH:MM:SS)" -> "flight-actual-departure-local"
            "Actual departure UTC offset" -> "flight-actual-departure-offset"
            "Local arrival (YYYY-MM-DDTHH:MM:SS)" -> "flight-actual-arrival-local"
            "Actual arrival UTC offset" -> "flight-actual-arrival-offset"
            "Search airports" -> "airport-search"
            else -> error("No stable Compose test tag mapped for field '$label'")
        }
        val field = locator("#$testTag")
        val expected = value.trim()
        val browserName = context().browser()?.browserType()?.name()
        for (attempt in 1..3) {
            if (field.textContent().orEmpty().trim() == expected) return
            field.clickCompose()
            evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val existing = field.textContent().orEmpty()
            if (existing.isNotEmpty()) {
                keyboard().press("Control+A")
                evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                // WebKit and Firefox replace the Control+A selection atomically on insertText without
                // emptying Compose's contenteditable SPAN (Backspace empties it and drops focus on
                // Firefox, while Chromium clears cleanly with Backspace).
                if (browserName != "webkit" && browserName != "firefox") {
                    keyboard().press("Backspace")
                    evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                }
                keyboard().insertText(value)
            } else {
                keyboard().insertText(value)
            }
            val synced = runCatching {
                com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(field).hasText(
                    expected,
                    com.microsoft.playwright.assertions.LocatorAssertions.HasTextOptions().setTimeout(3000.0)
                )
            }.isSuccess
            if (synced) return
        }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(field).hasText(expected)
    }

    private fun enableManualCountryMarking() {
        val request = HttpRequest.newBuilder(URI.create("$backendBaseUrl/__test/manual-country-marking"))
            .timeout(Duration.ofSeconds(5))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding())
        assertEquals(204, response.statusCode(), "Local test hook must switch on marking countries by hand")
    }

    /** Seeds one flight through the real API so list and detail tests do not depend on provider search. */
    private fun seedManualFlight(number: String, origin: String, destination: String, departure: String, arrival: String) {
        val body = """{"clientMutationId":"${java.util.UUID.randomUUID()}","flight":{"flightNumber":"$number","originIata":"$origin","destinationIata":"$destination","departure":{"localDateTime":"$departure"},"arrival":{"localDateTime":"$arrival"},"status":"COMPLETED"}}"""
        val request = HttpRequest.newBuilder(URI.create("$backendBaseUrl/api/v1/flights/manual"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(201, response.statusCode(), "Seeding a flight must succeed: ${response.body()}")
    }

    private fun resetDemoTravelData() {
        val request = HttpRequest.newBuilder(URI.create("$backendBaseUrl/__test/reset"))
            .timeout(Duration.ofSeconds(5))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding())
        assertEquals(204, response.statusCode(), "E2E test isolation endpoint must clear the local demo user's travel data")
    }

    private fun attachBrowserDiagnostics(targetPage: Page, artifacts: Path) {
        targetPage.onPageError { errorMessage ->
            pageErrors += errorMessage
            Files.writeString(artifacts.resolve("page-errors.log"), errorMessage + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
        }
        targetPage.onConsoleMessage { message ->
            if (message.type() == "error") {
                consoleErrors += message.text()
                Files.writeString(artifacts.resolve("console-errors.log"), message.text() + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
        targetPage.onRequestFailed { request ->
            // Superseded in-flight GETs are cancelled by the app on purpose (coroutine cancellation); they are not failures.
            val supersededRead = request.method() == "GET" &&
                (request.failure() == "net::ERR_ABORTED" || request.failure() == "Load request cancelled")
            if (request.url().contains("/api/") && !supersededRead) {
                val detail = "${request.method()} ${request.url()}: ${request.failure()}"
                failedApiRequests += detail
                Files.writeString(artifacts.resolve("failed-api-requests.log"), detail + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
        targetPage.onResponse { response ->
            if (response.url().contains("/api/") && response.status() >= 500) {
                val detail = "${response.status()} ${response.request().method()} ${response.url()}"
                serverErrorResponses += detail
                Files.writeString(artifacts.resolve("api-5xx-responses.log"), detail + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
    }

    private fun withFailureArtifact(block: () -> Unit) {
        try {
            block()
        } catch (failure: Throwable) {
            runCatching { page.screenshot(Page.ScreenshotOptions().setFullPage(true).setPath(artifactsDirectory().resolve(currentTestName).resolve("failure.png"))) }
            // Printed so the CI job log alone shows what was on screen when the test failed.
            runCatching {
                println("FAILURE-DIAG [$currentTestName] url=${page.url()}")
                println("FAILURE-DIAG visible text: " + page.locator("body").innerText().replace('\n', '|').take(1500))
            }
            throw failure
        }
    }

    private fun artifactsDirectory(): Path = Paths.get(
        System.getProperty("tripventory.e2e.artifacts", "build/e2e-artifacts")
    ).toAbsolutePath().normalize()

    companion object {
        private lateinit var playwright: Playwright
        private lateinit var browser: Browser
        private val webBaseUrl = System.getProperty("tripventory.web.baseUrl", "http://127.0.0.1:8080")
        private val backendBaseUrl = System.getProperty("tripventory.backend.baseUrl", "http://127.0.0.1:8081")

        @JvmStatic
        @BeforeAll
        fun launchBrowser() {
            playwright = Playwright.create()
            val browserName = System.getenv("TRIPVENTORY_E2E_BROWSER") ?: "chromium"
            val executable = System.getenv("PLAYWRIGHT_CHROMIUM_EXECUTABLE")
            val options = BrowserType.LaunchOptions().setHeadless(true)
            if (!executable.isNullOrBlank()) options.setExecutablePath(Paths.get(executable))
            if (System.getProperty("os.name").lowercase().contains("linux") &&
                System.getProperty("user.name") == "root" &&
                browserName.equals("chromium", ignoreCase = true)
            ) {
                options.setArgs(listOf("--no-sandbox", "--disable-dev-shm-usage"))
            }
            if (browserName.equals("firefox", ignoreCase = true)) {
                options.setFirefoxUserPrefs(
                    mapOf(
                        "webgl.force-enabled" to true,
                        "webgl.disabled" to false,
                        "layers.acceleration.force-enabled" to true,
                        "gfx.webrender.software" to true
                    )
                )
            }
            browser = browserType(playwright, browserName).launch(options)
        }

        private fun browserType(playwright: Playwright, name: String): BrowserType = when (name.lowercase()) {
            "chromium" -> playwright.chromium()
            "firefox" -> playwright.firefox()
            "webkit" -> playwright.webkit()
            else -> error("Unsupported E2E browser '$name'. Use chromium, firefox or webkit.")
        }

        @JvmStatic
        @AfterAll
        fun closeBrowser() {
            if (::browser.isInitialized) browser.close()
            if (::playwright.isInitialized) playwright.close()
        }
    }
}
