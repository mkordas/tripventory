package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** TV-385: notes beside the records, from the real private projection, with a redacted share card. */
class MarginaliaWebE2ETest : WebE2ESupport() {
    private fun openNotes() {
        seedManualFlight("SQ325", "FRA", "SIN", "2023-05-01T22:00", "2023-05-02T16:30")
        seedManualFlight("SQ326", "SIN", "FRA", "2023-05-08T23:30", "2023-05-09T06:15")
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#overview-stats").waitFor()
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
    }

    /** Lazy Compose rows have no DOM node until they are composed near the viewport. */
    private fun revealBelow(locator: Locator) {
        val viewport = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        page.mouse().move(viewport.x + 8.0, viewport.y + viewport.height / 2.0)
        repeat(30) {
            if (locator.isVisible) return locator.scrollComposeIntoView(bottomInset = 88.0)
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                locator.waitFor(Locator.WaitForOptions().setTimeout(750.0))
            } catch (_: TimeoutError) {
                // The next wheel step composes more of the list.
            }
        }
        locator.waitFor()
        locator.scrollComposeIntoView(bottomInset = 88.0)
    }

    @Test
    @Tag("smoke")
    fun `a margin note leads with its value and shares a redacted card`() = withFailureArtifact {
        openNotes()
        assertThat(page.locator("#marginalia-note-EARTH_LAPS")).containsText("times around the Earth")
        val clocks = page.locator("#marginalia-note-CLOCK_SHIFT")
        val distance = page.locator("#marginalia-note-EARTH_LAPS")
        assertThat(clocks).isVisible()
        val clockBounds = requireNotNull(clocks.boundingBox())
        val distanceBounds = requireNotNull(distance.boundingBox())
        assertTrue(kotlin.math.abs(clockBounds.y - distanceBounds.y) <= 2 &&
            clockBounds.x + clockBounds.width <= distanceBounds.x &&
            kotlin.math.abs(clockBounds.width - distanceBounds.width) <= 2,
            "Desktop notes should share one balanced row: $clockBounds, $distanceBounds")
        captureEvidence("marginalia-shelf-wide")
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        val share = requireNotNull(page.locator("#marginalia-export-share").boundingBox())
        val save = requireNotNull(page.locator("#marginalia-export-save").boundingBox())
        assertTrue(kotlin.math.abs(share.y - save.y) <= 2 && kotlin.math.abs(share.width - save.width) <= 2 &&
            kotlin.math.abs(share.height - save.height) <= 2 && share.height >= 48 && save.x >= share.x + share.width)
        assertTrue(requireNotNull(page.locator("#marginalia-preview").boundingBox()).width >= 320)
        captureEvidence("marginalia-share-wide")
        page.locator("#marginalia-export-save").clickCompose()
        assertThat(page.locator("#marginalia-export-message")).containsText("tripventory-marginalia-1080x1350.png")
        page.locator("#marginalia-close").clickCompose()
        assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `the phone shelf and story card stay readable`() = withFailureArtifact {
        openNotes()
        captureEvidence("marginalia-shelf-phone")
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        page.locator("#marginalia-format-1080x1920").clickCompose()
        page.locator("#marginalia-preview").waitFor()
        captureEvidence("marginalia-share-story-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `route exit and denied read retire the old preview until explicit fresh retry`() = withFailureArtifact {
        val endpoint = "**/api/v1/achievements/marginalia"
        var requests = 0
        var denied = 0
        page.onRequest { if (it.url().endsWith("/api/v1/achievements/marginalia")) requests++ }
        openNotes()
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        val beforeOffline = requests
        context.setOffline(true)
        try {
            assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
            assertThat(page.locator("#marginalia-preview")).hasCount(0)
            assertEquals(beforeOffline, requests, "Known disconnected shelf does not fetch a private projection")
            // Reconnection must obtain a fresh authorized projection; merely finding a
            // previously composed row would not prove it belongs to the new online state.
            val reconnected = page.waitForResponse({ response ->
                response.url().endsWith("/api/v1/achievements/marginalia") &&
                    response.request().method() == "GET" && response.ok()
            }) { context.setOffline(false) }
            assertEquals(200, reconnected.status())
        } finally {
            context.setOffline(false)
        }
        // Removing the offline dialog can retain the scroll anchor below the
        // reinserted notes. Start from the real top of Flights, not a series
        // of downwards wheels through the already visible flight history.
        val pane = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        page.mouse().move(pane.x + 12.0, pane.y + pane.height / 2.0)
        page.mouse().wheel(0.0, -pane.height * 12)
        page.locator("#flight-history-header").waitFor()
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
        // Real URL navigation retires the captured note even while dialog is open.
        page.navigate("$webBaseUrl/#/flights")
        assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
        page.route(endpoint) { route ->
            if (route.request().method() != "GET") route.resume()
            else {
                denied++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/problem+json")
                    .setBody("""{"title":"Forbidden","status":403}"""))
            }
        }
        // Reload the real Overview so the new projection is independently authorized.
        page.navigate("$webBaseUrl/#/overview")
        page.reload()
        page.locator("#overview-stats").waitFor()
        val retry = page.locator("#marginalia-retry")
        revealBelow(retry)
        assertThat(page.locator("#marginalia-note-EARTH_LAPS")).hasCount(0)
        assertThat(page.locator("#marginalia-preview")).hasCount(0)
        assertEquals(1, denied, "A definitive refusal must not automatically retry")
        page.unroute(endpoint)
        val recovered = page.waitForResponse({ response -> response.url().endsWith("/api/v1/achievements/marginalia") &&
            response.request().method() == "GET" && response.ok() }) { retry.clickComposeInMainList() }
        assertEquals(200, recovered.status())
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
        assertThat(page.locator("#marginalia-share-dialog")).hasCount(0)
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        assertThat(page.locator("#marginalia-preview")).isVisible()
    }
}
