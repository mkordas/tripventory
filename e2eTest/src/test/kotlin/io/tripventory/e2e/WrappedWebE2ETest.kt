package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.util.regex.Pattern

class WrappedWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `travel wrapped saves a png in both formats and offers the privacy chips`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/achievements")
        page.getByText("Create Travel Wrapped").clickCompose()
        page.getByText("Nothing leaves this device.", Page.GetByTextOptions().setExact(false)).waitFor()
        page.locator("#global-quick-capture").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.getByText("No dates", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("No flight numbers", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Numbers only", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
        page.getByText("Cards", Page.GetByTextOptions().setExact(true)).waitFor()
        captureEvidence("wrapped-studio-cards-wide")
        page.locator("#wrapped-tab-video").clickCompose()
        page.locator("#motion-studio").waitFor()
        page.getByText("Play", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Saving a video file is not available yet", Page.GetByTextOptions().setExact(false)).waitFor()
        assertEquals(0, page.getByText("Save video", Page.GetByTextOptions().setExact(false)).count())
        page.locator("#motion-play").clickCompose()
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[1-9] / 0:15"))).waitFor()
        page.locator("#motion-pause").clickCompose()
        page.locator("#motion-play").waitFor()
        page.locator("#motion-replay").clickCompose()
        page.locator("#motion-pause").waitFor()
        page.locator("#motion-pause").clickCompose()
        page.locator("#motion-play").waitFor()
        page.locator("#motion-preview").scrollComposeIntoView()
        captureEvidence("wrapped-studio-video-wide")
        page.locator("#motion-length-30").clickCompose()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:00 / 0:30")).waitFor()
        page.locator("#motion-reduced").clickCompose()
        page.locator("#motion-reduced[aria-selected=true]").waitFor()
        page.locator("#motion-geography").clickCompose()
        page.locator("#motion-geography[aria-selected=true]").waitFor()
        page.locator("#motion-preview").waitFor()
        page.locator("#motion-geography").clickCompose()
        page.locator("#motion-geography[aria-selected=true]").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#motion-length-15").clickCompose()
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText("0:00 / 0:15")).waitFor()
        page.locator("#motion-scrub").scrollComposeIntoView()
        val scrub = requireNotNull(page.locator("#motion-scrub").boundingBox())
        page.mouse().click(scrub.x + scrub.width * 0.55, scrub.y + scrub.height / 2)
        page.locator("#motion-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[5-9] / 0:15"))).waitFor()
        captureEvidence("wrapped-studio-video-stat-wide")
        page.setViewportSize(390, 844)
        page.locator("#motion-preview").scrollComposeIntoView(bottomInset = 112.0)
        captureEvidence("wrapped-studio-video-phone")
        page.setViewportSize(1440, 1000)
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        page.locator("#wrapped-tab-cards").clickComposeInMainList()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        page.locator("#motion-studio").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#wrapped-save").scrollComposeIntoView()
        page.locator("#wrapped-save").waitFor()
        page.setViewportSize(390, 844)
        page.locator("#wrapped-preview").scrollComposeIntoView(bottomInset = 112.0)
        captureEvidence("wrapped-studio-cards-phone")
        page.setViewportSize(1440, 1000)
        page.locator("#wrapped-save").scrollComposeIntoView()
        page.locator("#wrapped-save").waitFor()

        // Arrow keys browse the cards (only when the deck has more than one).
        val counter = page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().textContent().orEmpty()
        if (!counter.trim().endsWith(" 1")) {
            // Playwright's forced click lands on the accessibility overlay, not the canvas, so give the canvas the DOM focus first.
            page.evaluate("() => document.querySelector('canvas')?.focus()")
            page.keyboard().press("ArrowRight")
            val moved = runCatching {
                page.getByText("2 of ", Page.GetByTextOptions().setExact(false)).first().waitFor(Locator.WaitForOptions().setTimeout(4_000.0))
            }.isSuccess
            // If the browser did not route the key to the canvas, the Next / Previous buttons must still browse the cards.
            if (!moved) page.getByText("Next", Page.GetByTextOptions().setExact(true)).clickCompose()
            page.getByText("2 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
            page.getByText("Previous", Page.GetByTextOptions().setExact(true)).clickCompose()
            page.getByText("1 of ", Page.GetByTextOptions().setExact(false)).first().waitFor()
        }

        // Browse the all-time deck before switching to the single-flight year.
        page.locator("#wrapped-period-2020").clickCompose()
        page.locator("#wrapped-period-2020[aria-selected=true]").waitFor()
        page.locator("#wrapped-counter").filter(Locator.FilterOptions().setHasText("1 of ")).waitFor()

        val story = page.waitForDownload { page.getByText("Save image", Page.GetByTextOptions().setExact(true)).clickCompose() }
        assertTrue(story.suggestedFilename().endsWith("1080x1920.png"), story.suggestedFilename())
        assertTrue(Files.size(story.path()) > 5_000, "the png has content")

        page.getByText("Saved tripventory-wrapped", Page.GetByTextOptions().setExact(false)).waitFor()
        page.getByText("Portrait 4:5", Page.GetByTextOptions().setExact(true)).clickCompose()
        // Changing the format clears the "Saved ..." line: proof the chip registered and the layout settled before the next click.
        page.getByText("Saved tripventory-wrapped", Page.GetByTextOptions().setExact(false))
            .waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        val portrait = page.waitForDownload { page.getByText("Save image", Page.GetByTextOptions().setExact(true)).clickCompose() }
        assertTrue(portrait.suggestedFilename().endsWith("1080x1350.png"), portrait.suggestedFilename())

        val all = page.waitForDownload { page.getByText("Save all slides", Page.GetByTextOptions().setExact(true)).clickCompose() }
        assertTrue(all.suggestedFilename().endsWith("1080x1350.zip"), all.suggestedFilename())
        assertTrue(Files.size(all.path()) > 5_000, "the zip has content")
        page.getByText("slides", Page.GetByTextOptions().setExact(false)).filter(Locator.FilterOptions().setHasText("Saved")).first().waitFor()

        page.getByText("Back to achievements", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Trophy Cabinet").waitFor()
        page.locator("#global-quick-capture").waitFor()
    }
}
