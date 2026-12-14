package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.ColorScheme
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertTrue

/** After-only evidence from the real Compose UI and seeded PostGIS catalogue. No personal account data. */
class UnescoWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `UNESCO category progress opens the matching Explore filter and captures responsive UI`() = withFailureArtifact {
        val artifacts = artifactsDirectory().resolve(currentTestName)
        page.navigate("$webBaseUrl/#/explore/collections")
        val mixed = page.locator("#unesco-filter-mixed")
        mixed.waitFor()
        mixed.scrollComposeIntoView()
        page.screenshot(Page.ScreenshotOptions().setPath(artifacts.resolve("unesco-collection-desktop.png")))
        mixed.clickCompose()
        page.locator("#unesco-browse-explore").clickCompose()
        val mixedChip = page.locator("#unesco-kind-mixed")
        mixedChip.waitFor()
        // Compose merges the label and title into one accessible result button.
        val firstResult = page.locator("[id^=explore-result-]").first()
        assertThat(firstResult).containsText("UNESCO · Mixed")
        mixedChip.scrollComposeIntoView()
        page.screenshot(Page.ScreenshotOptions().setPath(artifacts.resolve("unesco-filtered-desktop.png")))

        page.setViewportSize(390, 844)
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(ColorScheme.DARK))
        mixedChip.scrollComposeIntoView()
        assertThat(firstResult).containsText("UNESCO · Mixed")
        page.screenshot(Page.ScreenshotOptions().setPath(artifacts.resolve("unesco-filtered-mobile-dark.png")))
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
    }
}
