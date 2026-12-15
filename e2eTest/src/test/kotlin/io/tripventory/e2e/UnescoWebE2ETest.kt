package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertTrue

/** After-only evidence from the real Compose UI and seeded PostGIS catalogue. No personal account data. */
class UnescoWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `UNESCO category progress opens the matching Explore filter and captures responsive UI`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/collections")
        val mixed = page.locator("#unesco-filter-mixed")
        mixed.waitFor()
        mixed.scrollComposeIntoView()
        captureEvidence("unesco-collection-desktop")
        mixed.clickCompose()
        page.locator("#unesco-browse-explore").clickCompose()
        val mixedChip = page.locator("#unesco-kind-mixed")
        mixedChip.waitFor()
        // Compose merges the label and title into one accessible result button.
        val firstResult = page.locator("[id^=explore-result-]").first()
        assertThat(firstResult).containsText("UNESCO · Mixed")
        mixedChip.scrollComposeIntoView()
        captureEvidence("unesco-filtered-desktop")

        page.setViewportSize(390, 844)
        mixedChip.scrollComposeIntoView()
        assertThat(firstResult).containsText("UNESCO · Mixed")
        captureEvidence("unesco-filtered-mobile-dark")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
    }
}
