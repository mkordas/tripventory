package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

/** The real local API serves a synthetic historical flight, not a mocked shelf response. */
class HistoricalFlightsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `wide Lost to Time shelf opens the same historical flight from the keyboard`() = withFailureArtifact {
        val (flight, shelf) = openArchiveShelf()
        // Keep keyboard setup identical in smoke and evidence runs.
        shelf.scrollComposeIntoView()
        captureEvidence("lost-to-time-wide")

        // The empty airport search directly precedes the shelf. The DOM semantics
        // mirror is not Compose's keyboard target; wait for its real focus indicator.
        val arrivalFocus = shelf.locator("#lost-to-time-$flight-ARRIVAL-focus-ready")
        page.locator("#airport-search").clickComposeInMainList()
        assertThat(arrivalFocus).hasCount(0)
        page.keyboard().press("Tab")
        assertThat(arrivalFocus).isVisible()
        captureEvidence("lost-to-time-focus-wide")
        page.keyboard().press("Enter")
        assertArchiveFlightOpened(flight)
        captureEvidence("lost-to-time-flight-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Lost to Time shelf fits above navigation and opens the same historical flight`() = withFailureArtifact {
        val (flight, shelf) = openArchiveShelf()
        shelf.scrollComposeIntoView(bottomInset = 88.0)
        val frame = requireNotNull(shelf.boundingBox())
        check(frame.y >= 0 && frame.y + frame.height <= requireNotNull(page.viewportSize()).height - 80) {
            "The shelf must be fully visible above phone navigation"
        }
        captureEvidence("lost-to-time-phone")

        shelf.locator("#lost-to-time-$flight-ARRIVAL").clickComposeInMainList()
        assertArchiveFlightOpened(flight)
        captureEvidence("lost-to-time-flight-phone")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a loaded modern flight does not show a historical shelf`() = withFailureArtifact {
        seedManualFlight("LO814", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val response = page.waitForResponse({ it.url().endsWith("/api/v1/airports/lost-to-time") }) {
            openAirportExplorer()
        }
        assertEquals(200, response.status())
        assertFalse(response.text().contains("\"flightId\""), "The real shelf API must return no historical contacts")
        // Compose the explorer before asserting that the historical shelf is absent.
        page.locator("#airport-explorer").scrollComposeIntoView(bottomInset = 88.0)
        assertThat(page.locator("#lost-to-time")).hasCount(0)
        captureEvidence("lost-to-time-empty-phone")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `an unread historical shelf can retry without losing the saved flight`() = withFailureArtifact {
        seedManualFlight("TV347", "KRK", "X0Z", "1998-07-04T08:00", "1998-07-04T09:40")
        var requests = 0
        page.route("**/api/v1/airports/lost-to-time") { route ->
            if (++requests == 1) {
                route.fulfill(Route.FulfillOptions().setStatus(503).setContentType("application/json").setBody("{}"))
            } else {
                route.resume()
            }
        }
        val flight = openAirportExplorer()
        val failure = page.locator("#lost-to-time-error")
        assertThat(failure).isVisible()
        // Scroll the explorer out of the lazy list and back. Neither that nor the real
        // margin notes above it should trigger a second request after a failed read.
        failure.scrollComposeInMainList(minimumStableMillis = 350L)
        val beforeDeparture = page.screenshot()
        val frame = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        page.mouse().move(frame.x + 12.0, frame.y + frame.height / 2.0)
        page.mouse().wheel(0.0, -frame.height * 12)
        // Compose can retain the old lazy shelf's accessibility rectangle even
        // after the real preceding Records grid fills the viewport. Establish
        // actual painted departure, not just removal of that stale node.
        val records = page.locator("#personal-records")
        val longest = page.locator("#record-longest-flight")
        fun shelfOutside(): Boolean {
            val viewport = page.locator("#main-scroll-list").boundingBox() ?: return false
            val error = if (failure.count() == 0) null else failure.boundingBox(
                Locator.BoundingBoxOptions().setTimeout(250.0))
            return error == null || error.y >= viewport.y + viewport.height || error.y + error.height <= viewport.y
        }
        fun recordsCoverShelf(): Boolean {
            val viewport = page.locator("#main-scroll-list").boundingBox() ?: return false
            val recordFrame = if (records.count() == 1) records.boundingBox(
                Locator.BoundingBoxOptions().setTimeout(250.0)) else null
            val tile = if (longest.count() == 1) longest.boundingBox(
                Locator.BoundingBoxOptions().setTimeout(250.0)) else null
            return recordFrame != null && tile != null &&
                recordFrame.y >= viewport.y && recordFrame.y + recordFrame.height >= viewport.y + viewport.height &&
                tile.y >= viewport.y && tile.y + tile.height <= viewport.y + viewport.height
        }
        page.waitForCondition {
            try { shelfOutside() || recordsCoverShelf() } catch (_: TimeoutError) { false }
        }
        if (!runCatching { shelfOutside() }.getOrDefault(false)) {
            // Records visibly occupy the remaining list; the later airport
            // shelf cannot also be visible even when its DOM mirror lags.
            longest.requireStablePaintedBounds(verticalInset = 0.0)
            assertTrue(recordsCoverShelf(), "The painted Records grid must still cover the rest of the viewport")
        }
        assertFalse(page.screenshot().contentEquals(beforeDeparture), "The actual viewport must change before retrying")
        assertEquals(1, requests, "Scrolling the shelf out of view must not retry")
        scrollToExplorer()
        assertThat(failure).isVisible()
        if (evidenceRequested("lost-to-time-error-phone")) {
            failure.scrollComposeIntoView(bottomInset = 88.0)
            captureEvidence("lost-to-time-error-phone")
        }
        if (evidenceRequested("lost-to-time-error-wide") || evidenceRequested("lost-to-time-recovered-wide")) {
            page.setViewportSize(1440, 1000)
            if (evidenceRequested("lost-to-time-error-wide")) {
                failure.scrollComposeIntoView()
                captureEvidence("lost-to-time-error-wide")
            }
        }
        assertEquals(1, requests, "The shelf must wait for an explicit retry")
        val retry = page.locator("#lost-to-time-retry").requirePaintedShelfAction(
            labelColor = 0xC2C9DA, outlined = true,
            browserBottomInset = if (checkNotNull(page.viewportSize()).width <= 600) 80.0 else 0.0,
            scrollTowardShelf = 1.0,
        )
        val response = page.waitForResponse({ it.url().endsWith("/api/v1/airports/lost-to-time") }) {
            page.mouse().click(retry.x + retry.width / 2.0, retry.y + retry.height / 2.0)
        }
        assertEquals(200, response.status())
        assertThat(failure).hasCount(0)
        assertThat(page.locator("#lost-to-time-$flight-ARRIVAL")).isVisible()
        if (evidenceRequested("lost-to-time-recovered-wide")) {
            page.locator("#lost-to-time").scrollComposeIntoView()
            captureEvidence("lost-to-time-recovered-wide")
        }
        assertEquals(2, requests, "Retry should do exactly one additional shelf request")
        // Consume only the single, scoped fixture response. Leave unrelated browser
        // errors and 5xx responses for the shared diagnostics to catch.
        assertTrue(serverErrorResponses.remove("503 GET ${response.url()}"))
        consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")
    }

    private fun openArchiveShelf(): Pair<String, Locator> {
        seedManualFlight("TV347", "KRK", "X0Z", "1998-07-04T08:00", "1998-07-04T09:40")
        var openedFlight: String? = null
        val response = page.waitForResponse({ it.url().endsWith("/api/v1/airports/lost-to-time") }) {
            openedFlight = openAirportExplorer()
        }
        val flight = requireNotNull(openedFlight)
        assertEquals(200, response.status(), "The real shelf API must load the seeded historical contact")
        assertTrue(response.text().contains(flight), "The shelf API must return the same saved flight before UI assertions")
        val shelf = page.locator("#lost-to-time")
        assertThat(shelf).containsText("Lost to Time")
        val arrival = shelf.locator("#lost-to-time-$flight-ARRIVAL")
        // A literal assertion keeps Java's \Q…\E regex escapes out of the browser matcher.
        assertThat(arrival).hasAccessibleName(
            "Landed at X0Z · Sample Harbour Airport, 1998-07-04 · TV347 · Closed 1998-07-06"
        )
        return flight to shelf
    }

    private fun openAirportExplorer(): String {
        page.navigate("$webBaseUrl/#/flights")
        val savedRows = page.locator("[id^='flight-item-']")
        assertThat(savedRows).hasCount(1)
        // Each test starts with exactly one seeded flight. Capture its identity from
        // the saved list before opening the shelf, not from the shelf under test.
        val flight = UUID.fromString(
            checkNotNull(savedRows.first().getAttribute("id")).removePrefix("flight-item-")
        ).toString()
        page.openAirportTools()
        scrollToExplorer()
        return flight
    }

    private fun scrollToExplorer() {
        val search = page.locator("#airport-search")
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        // A mirrored Compose node can be attached offscreen. Bring the real explorer
        // into the canvas viewport; stopping at DOM visibility can leave the manual form in view.
        repeat(24) {
            if (search.count() > 0) {
                try {
                    search.scrollComposeInMainList()
                    return
                } catch (_: TimeoutError) {
                    // A mirrored Compose node can detach between count() and boundingBox(); keep scrolling.
                }
            }
            val frame = requireNotNull(list.boundingBox())
            page.mouse().move(frame.x + 12.0, frame.y + frame.height / 2.0)
            page.mouse().wheel(0.0, frame.height * 0.4)
            try {
                search.waitFor(Locator.WaitForOptions().setTimeout(500.0))
                search.scrollComposeInMainList()
                return
            } catch (_: TimeoutError) {
                // A later wheel step composes the remaining items.
            }
        }
        search.scrollComposeInMainList()
    }

    private fun assertArchiveFlightOpened(flight: String) {
        page.waitForCondition { page.url().endsWith("#/flights/$flight") }
        val number = page.locator("#flight-detail-number")
        assertThat(number).hasText("TV347")
        number.scrollComposeInMainList()
    }
}
