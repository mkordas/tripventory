package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Smoke & responsive screenshot coverage for Tripventory Autopilot on Trips (AP02, AP08, AP19). */
class AutopilotWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `autopilot hub shows honest web notice, inline consent and live cockpit`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        val hub = page.locator("#autopilot-hub-card")
        hub.waitFor()
        assertThat(page.locator("#autopilot-web-notice")).isVisible()
        val start = page.locator("#autopilot-start-btn")
        assertThat(start).isVisible()
        captureResponsiveEvidence("autopilot-trips-desktop", "autopilot-trips-mobile", start, phoneBottomInset = 156.0)

        // Open inline consent sheet (no Dialog) and enable preferences.
        start.clickComposeInMainList()
        val consent = page.locator("#autopilot-consent-inline")
        consent.waitFor()
        page.locator("#autopilot-save-consents-btn").clickComposeInMainList()

        // Open Live Trip cockpit and confirm attribution + tabs render cleanly.
        val openAtlas = page.locator("#autopilot-open-atlas-btn")
        if (openAtlas.count() > 0) {
            openAtlas.clickComposeInMainList()
        } else {
            page.locator("#autopilot-open-live-btn").clickComposeInMainList()
        }
        page.locator("#autopilot-live-screen").waitFor()
        assertThat(page.locator("#autopilot-map-attribution")).isVisible()
        page.locator("#autopilot-tab-time").clickComposeInMainList()
        assertThat(page.locator("#autopilot-export-reel-btn")).isVisible()
    }
}
