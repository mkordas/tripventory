package io.tripventory.e2e

import com.microsoft.playwright.assertions.LocatorAssertions
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class YearMapWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `my year on the map plays from Wrapped Studio on a desktop`() = withFailureArtifact {
        watch { captureEvidence("year-map-wide", stable = true) }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `my year on the map fits a phone above the navigation bar`() = withFailureArtifact {
        watch { captureEvidence("year-map-phone", stable = true) }
    }

    private fun watch(capture: () -> Unit) {
        seedManualFlight("LH1363", "KRK", "FRA", "2024-05-01T08:00", "2024-05-01T09:40")
        seedManualFlight("LH1362", "FRA", "KRK", "2024-05-05T08:00", "2024-05-05T09:40")
        seedManualFlight("LH1363", "KRK", "FRA", "2025-05-01T08:00", "2025-05-01T09:40")
        seedManualFlight("LH1034", "FRA", "CDG", "2025-05-02T10:00", "2025-05-02T11:15")
        seedManualFlight("LH1035", "CDG", "FRA", "2025-05-20T12:00", "2025-05-20T13:15")
        val uploads = mutableListOf<String>()
        page.onRequest { if (it.method() != "GET" && it.url().startsWith(backendBaseUrl)) uploads += it.url() }
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        page.locator("#wrapped-preview").waitFor()
        val inset = bottomNavigationInset()
        fun tap(tag: String) = page.locator("#$tag").clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
        tap("wrapped-tab-video")
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        uploads.clear()
        tap("wrapped-video-year-map")
        // The newest year of the records opens by itself.
        assertThat(page.locator("#wrapped-period-2025[aria-selected=true]")).isVisible()
        val preview = page.locator("#year-map-preview")
        assertThat(preview).hasAccessibleName(java.util.regex.Pattern.compile("My year on the map, 2025.*Germany.*France.*May, new.*"), LocatorAssertions.HasAccessibleNameOptions().setTimeout(60_000.0))
        assertEquals(0, page.locator("#year-map-save-video").count(), "The browser has no cleared encoder, so it offers no video")
        assertEquals(0, page.locator("#year-map-pause").count(), "The film must not start by itself")
        // The entire stage must fit above the real navigation, not merely the overlay viewport.
        val play = page.locator("#year-map-play")
        val stageInset = inset + 16 // navigation icons are inset from the bar's painted top
        // Scroll the whole film and controls together. Centering the play button alone
        // scrolls past the top of the portrait (the canvas is not a DOM scroller).
        val stage = page.locator("#year-map-stage")
        val posterHeight = requireNotNull(preview.boundingBox()).width * 16.0 / 9.0
        // The clipped semantics rectangle can be smaller than the logical stage.
        // Require space for the actual portrait and at least the 56dp play row and its gap.
        stage.scrollComposeInMainList(browserBottomInset = stageInset, minimumStableMillis = 180,
            minimumTargetHeight = posterHeight + 64.0)
        val bounds = requireNotNull(play.boundingBox())
        val picture = requireNotNull(preview.boundingBox())
        val scrub = requireNotNull(page.locator("#year-map-scrub").boundingBox())
        val pane = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        val visibleBottom = minOf(pane.y + pane.height, requireNotNull(page.viewportSize()).height - stageInset)
        fun fullyVisible(box: com.microsoft.playwright.options.BoundingBox) =
            box.width > 0 && box.height > 0 && box.x >= pane.x && box.x + box.width <= pane.x + pane.width + 1 &&
                box.y >= pane.y && box.y + box.height <= visibleBottom
        fun coordinates(box: com.microsoft.playwright.options.BoundingBox) = "${box.x},${box.y} ${box.width}x${box.height}"
        assertTrue(fullyVisible(bounds), "Playback above navigation: ${coordinates(bounds)}")
        assertTrue(fullyVisible(scrub), "Scrubber above navigation: ${coordinates(scrub)}")
        assertTrue(fullyVisible(picture), "Full poster fits: ${coordinates(picture)}; pane=${coordinates(pane)}")
        assertTrue(kotlin.math.abs(picture.height - picture.width * 16.0 / 9.0) <= 2.0,
            "Full 9:16 poster, not clipped: ${coordinates(picture)}")
        assertTrue(picture.y + picture.height <= scrub.y + 1 && scrub.y + scrub.height <= bounds.y + 1,
            "Poster and transport do not overlap")
        capture()
        // Hiding the places takes them out of the spoken film at once.
        tap("year-map-figures")
        assertThat(preview).not().hasAccessibleName(java.util.regex.Pattern.compile(".*France.*"), LocatorAssertions.HasAccessibleNameOptions().setTimeout(30_000.0))
        tap("year-map-figures")
        tap("year-map-play")
        page.locator("#year-map-pause").waitFor()
        // The button stands still while the film runs; waiting longer than other players do would only let the film end first.
        page.locator("#year-map-pause").clickComposeInMainList(browserBottomInset = inset)
        page.locator("#year-map-play").waitFor()
        // The project for a computer names its size; on a phone it waits in a closed drawer.
        if (page.locator("#year-map-profile").count() == 0) tap("year-map-computer")
        assertThat(page.locator("#year-map-profile")).containsText("2160 × 3840")
        assertTrue(uploads.isEmpty(), "Nothing leaves the device: $uploads")
    }
}
