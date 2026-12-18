package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.AriaRole
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class RoadTripMapHandoffWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `car trip shows the exact stops before a cancellable map handoff`() = withFailureArtifact {
        val externalRequests = mutableListOf<String>()
        context.route("https://www.google.com/maps/dir/**") { route ->
            externalRequests += route.request().url()
            route.fulfill(Route.FulfillOptions().setBody("Local map fixture"))
        }
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        page.selectDate("road-trip-dates", "2000-07-01")
        for ((query, label) in listOf("Paris" to "+ Paris · France", "Frankfurt" to "+ Frankfurt · Germany")) {
            page.fillCompose("Search a place you visited", query)
            page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName(label)).clickComposeAndDismiss()
        }
        page.getByText("Past trip saved").waitFor()
        page.locator("#road-trip-done").clickCompose()
        page.locator("#road-trip-sort-added").scrollComposeInMainList()
        page.locator("[id^='road-trip-item-']")
            .filter(Locator.FilterOptions().setHasText("Paris → Frankfurt"))
            .clickComposeInMainList(horizontalFraction = 0.25)
        page.locator("#road-trip-detail-page").waitFor()

        val phoneEvidence = evidenceRequested("road-trip-map-handoff-phone")
        if (phoneEvidence) page.setViewportSize(390, 844)
        page.locator("#road-trip-map-handoff").clickComposeInMainList()
        val dialog = page.locator("#road-trip-map-handoff-dialog")
        assertThat(dialog).containsText("Paris → Frankfurt")
        assertThat(dialog).containsText("Only these stop coordinates are sent to Google Maps.")
        if (phoneEvidence) {
            assertThat(page.locator("#road-trip-map-handoff-cancel")).isVisible()
            assertThat(page.locator("#road-trip-map-handoff-confirm")).isVisible()
            dialog.scrollComposeInMainList()
            captureEvidence("road-trip-map-handoff-phone")
        } else if (evidenceRequested("road-trip-map-handoff-wide")) {
            dialog.scrollComposeInMainList()
            captureEvidence("road-trip-map-handoff-wide")
        }
        page.locator("#road-trip-map-handoff-cancel").clickComposeInMainList()
        assertThat(dialog).hasCount(0)
        assertEquals(0, externalRequests.size, "Cancelling must not contact Google Maps")

        page.locator("#road-trip-map-handoff").clickComposeInMainList()
        assertThat(dialog).hasCount(1)
        page.keyboard().press("Escape")
        assertThat(dialog).hasCount(0)
        assertEquals(0, externalRequests.size, "Escape must not contact Google Maps")

        // Compose Wasm focus is observable via the keyboard, not necessarily through document.activeElement.
        page.keyboard().press("Enter")
        assertThat(dialog).hasCount(1)
        page.locator("#road-trip-map-handoff-confirm").clickComposeInMainList()
        page.waitForCondition { externalRequests.isNotEmpty() }
        val url = java.net.URI.create(externalRequests.single())
        // The local reference fixture provides the city coordinates, not airport centroids.
        // Checking the whole query detects swapped cities, flight-airport substitutes and extra data.
        val parameters = url.query.split('&')
        assertEquals(4, parameters.size)
        assertEquals(
            setOf("api=1", "travelmode=driving", "origin=48.8566,2.3522", "destination=50.1109,8.6821"),
            parameters.toSet()
        )
        assertEquals("www.google.com", url.host)
    }
}
