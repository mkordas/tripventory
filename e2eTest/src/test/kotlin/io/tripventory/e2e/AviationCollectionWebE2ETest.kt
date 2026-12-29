package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AviationCollectionWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `browse the full catalogue and inspect a Dreamliner`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flights-mode-collection").clickComposeInMainList()
        page.locator("#collection-tab-aircraft").waitFor()
        page.locator("#aircraft-filter-all").clickComposeInMainList()
        // Wait for the Compose editor to accept the query before framing the family.
        page.fillCompose("Search the collection", "B78", testTagOverride = "collection-search", inMainList = true)
        val item = page.locator("#aircraft-card-B788")
        item.waitFor()
        captureResponsiveEvidence("aviation-fleet-wide", "aviation-fleet-phone", item, phoneBottomInset = 100.0)
        item.clickComposeInMainList()
        val hero = page.locator("#aircraft-passport-hero")
        hero.waitFor()
        assertThat(page.locator("#aircraft-passport-screen")).isVisible()
        captureResponsiveEvidence("aviation-passport-wide", "aviation-passport-phone", hero, phoneBottomInset = 100.0)
        page.locator("#aircraft-passport-back").clickComposeInMainList()
        assertThat(item).isVisible()
    }
}
