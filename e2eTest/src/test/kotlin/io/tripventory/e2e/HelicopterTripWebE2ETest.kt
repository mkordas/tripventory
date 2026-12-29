package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.AriaRole
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class HelicopterTripWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `a helicopter trip retains its mode after reopening the editor`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        page.locator("#road-trip-city-search").waitFor()
        val mode = page.locator("#trip-mode")
        mode.clickPaintedControl("main-scroll-list")
        // The popup can expose semantics before the real option finishes reflowing.
        // Sample stable whole bounds before one physical click, then verify the selected mode.
        page.locator("#trip-mode-HELICOPTER").clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(mode).containsText("Helicopter")
        page.selectDate("road-trip-dates", "2025-03-08", openFromMainList = true)
        page.fillCompose("Find a place", "Paris")
        page.getByRole(AriaRole.BUTTON, Page.GetByRoleOptions().setName("+ Paris · France")).clickComposeAndDismiss()
        page.getByText("Past trip saved").waitFor()
        page.locator("#road-trip-done").clickComposeInMainList()
        val saved = page.locator("[id^='road-trip-item-']").first()
        assertThat(saved).containsText("Helicopter")
        saved.clickComposeInMainList(horizontalFraction = 0.25)
        page.locator("#road-trip-detail-title").waitFor()
        val edit = page.locator("#road-trip-detail-edit")
        edit.scrollComposeInMainList(minimumStableMillis = 350L)
        edit.clickPaintedControl("main-scroll-list")
        assertThat(mode).containsText("Helicopter")
        captureResponsiveEvidence("trip-helicopter-wide", "trip-helicopter-phone", mode, phoneBottomInset = 156.0)
    }

    @Test
    @Tag("smoke")
    fun `Chopok search opens the year round destination`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Chopok")
        val row = page.catalogueExploreResult("Chopok")
        val id = checkNotNull(row.getAttribute("id")).removePrefix("explore-result-")
        val open = row.exploreOpenButton(id)
        val map = page.locator("#explore-sight-map")
        page.waitForCondition {
            val pane = map.boundingBox() ?: return@waitForCondition false
            val button = open.boundingBox() ?: return@waitForCondition false
            pane.width > 0 && button.x >= pane.x + pane.width && button.y >= pane.y &&
                button.y + button.height <= pane.y + pane.height
        }
        open.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore/$id") }
        val name = page.locator("#entity-name")
        assertThat(name).hasText("Jasná – Chopok")
        captureResponsiveEvidence("chopok-wide", "chopok-phone", name, phoneBottomInset = 88.0)
    }
}
