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
        // Test the map handoff without first loading the unrelated Overview dashboard.
        page.navigate("$webBaseUrl/#/trips")
        page.locator("#road-trip-city-search").waitFor()
        // Deep-linking bypasses the settling time of a navigation click. Wait for
        // startup to finish, then open the real date field once in the main list.
        page.locator("#tripventory-startup").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED)
        )
        page.selectDate("road-trip-dates", "2000-07-01", openFromMainList = true)
        for ((query, label) in listOf("Paris" to "+ Paris · France", "Frankfurt" to "+ Frankfurt · Germany")) {
            page.fillCompose("Find a place", query)
            page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName(label)).clickComposeAndDismiss()
        }
        page.getByText("Past trip saved").waitFor()
        val done = page.locator("#road-trip-done")
        done.clickComposeInMainList()
        assertThat(done).hasCount(0)
        val tripRow = page.locator("[id^='road-trip-item-']")
            .filter(Locator.FilterOptions().setHasText("Paris → Frankfurt"))
        // The click helper already settles and scrolls a mounted row. Keep the
        // sort-header anchor only when the lazy list has not materialized it.
        if (tripRow.count() == 0) page.locator("#road-trip-sort").scrollComposeInMainList()
        tripRow.clickComposeInMainList(horizontalFraction = 0.25)
        page.locator("#road-trip-detail-page").waitFor()

        val nearby = page.locator("#next-trip-road")
        assertThat(nearby).containsText("each stop")
        nearby.clickComposeInMainList()
        val area = page.locator("#next-trip-area")
        assertThat(area).containsText("each stop")
        assertThat(page.locator("#next-trip-title")).containsText("Paris")
        assertThat(page.locator("#next-trip-title")).containsText("Frankfurt")
        assertThat(page.locator("#next-trip-map")).isVisible()
        assertThat(page.locator("#next-trip-scale")).isVisible()
        page.locator("[id^='next-trip-place-']").first().waitFor()
        captureResponsiveEvidence("next-trip-stops-wide", "next-trip-stops-phone", area, phoneBottomInset = 112.0)
        page.locator("#next-trip-close").clickCompose(requireWholeBounds = true)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(area).hasCount(0)
        assertThat(nearby).isVisible()

        page.locator("#road-trip-map-handoff").clickComposeInMainList()
        val dialog = page.locator("#road-trip-map-handoff-dialog")
        assertThat(dialog).containsText("Paris → Frankfurt")
        assertThat(dialog).containsText("Only these stop coordinates are sent to Google Maps.")
        captureResponsiveEvidence("road-trip-map-handoff-wide", "road-trip-map-handoff-phone", dialog)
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
