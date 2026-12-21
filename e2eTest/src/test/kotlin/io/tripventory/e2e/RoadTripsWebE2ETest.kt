package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.regex.Pattern

class RoadTripsWebE2ETest : WebE2ESupport() {
    @Test
    fun `user adds a historical road trip by choosing cities in the order visited`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.locator("#trip-mode").clickCompose()
        page.locator("#trip-mode-FERRY").clickCompose()
        page.selectDate("road-trip-dates", "2026-07-01", until = "2026-07-04")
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
        page.getByText("2 countries · 478 known km").waitFor()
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
}
