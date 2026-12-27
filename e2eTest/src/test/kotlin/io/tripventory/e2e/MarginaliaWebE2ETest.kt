package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** TV-385: notes beside the records, from the real private projection, with a redacted share card. */
class MarginaliaWebE2ETest : WebE2ESupport() {
    private fun openNotes() {
        seedManualFlight("SQ325", "FRA", "SIN", "2023-05-01T22:00", "2023-05-02T16:30")
        seedManualFlight("SQ326", "SIN", "FRA", "2023-05-08T23:30", "2023-05-09T06:15")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("[id^='flight-item-']").first().waitFor()
        page.openAirportTools()
        revealBelow(page.locator("#marginalia-note-EARTH_LAPS"))
    }

    /** Lazy Compose rows have no DOM node until they are composed near the viewport. */
    private fun revealBelow(locator: Locator) {
        val viewport = requireNotNull(page.viewportSize())
        page.mouse().move(viewport.width / 2.0, viewport.height / 2.0)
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
        captureEvidence("marginalia-shelf-wide")
        page.locator("#marginalia-share-EARTH_LAPS").clickComposeInMainList()
        page.locator("#marginalia-preview").waitFor()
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
}
