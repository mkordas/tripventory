package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Public area link sharing and local Dream Map / Been export menu in Explore (TV-833). */
class ExploreShareWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone share and local export preview opens above nav and cancels cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()

        val navBox = checkNotNull(page.locator("#navigation-explore").boundingBox())
        val bottomInset = requireNotNull(page.viewportSize()).height - navBox.y + 8.0

        page.locator("#explore-filter-toggle").clickComposeInMainList(browserBottomInset = bottomInset)
        val shareToggle = page.locator("#explore-share-toggle")
        assertThat(shareToggle).isVisible()
        val toggleBox = checkNotNull(shareToggle.boundingBox())
        assertTrue(toggleBox.height >= 47.0, "Share button must keep a 48 dp touch target")
        assertTrue(toggleBox.y + toggleBox.height <= navBox.y + 1.0, "Share button must clear mobile navigation")

        shareToggle.clickComposeInMainList(browserBottomInset = bottomInset)
        val dialog = page.locator("#explore-share-dialog")
        assertThat(dialog).isVisible()
        val linkPreview = page.locator("#explore-share-link-preview")
        assertThat(linkPreview).isVisible()
        val linkText = linkPreview.innerText()
        assertTrue(linkText.contains("#/explore?lat="), "Public area link should encode camera coordinates: $linkText")
        assertFalse(linkText.contains("status=", ignoreCase = true), "Public area link must not leak status")

        // The visible semantics tree mirrors the Wasm canvas; Playwright's DOM
        // actionability can stall on this dialog even when the real chip is framed.
        val exportTab = page.locator("#explore-share-tab-export")
        exportTab.clickCompose(requireWholeBounds = true)
        assertThat(exportTab).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#explore-export-preview")).isVisible()
        val geoJson = page.locator("#explore-export-format-geojson")
        geoJson.clickCompose(requireWholeBounds = true)
        assertThat(geoJson).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#explore-export-preview")).isVisible()
        assertThat(page.locator("#explore-export-toggle-dates")).hasAttribute("aria-checked", "false")
        captureEvidence("explore-share-menu-phone")

        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `device derived camera requires confirmation even after Around Me closes`() = withFailureArtifact {
        org.junit.jupiter.api.Assumptions.assumeTrue(sessionBrowser.browserType().name() == "chromium")
        page.setViewportSize(1440, 1000)
        context.setGeolocation(com.microsoft.playwright.options.Geolocation(27.1751, 78.0421))
        context.grantPermissions(listOf("geolocation"))
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("#explore-lens-around").clickComposeInMainList()
        assertThat(page.locator("#explore-around-source")).hasText("Using your current location once")
        page.locator("#explore-lens-around").clickComposeInMainList()
        assertThat(page.locator("#explore-around-source")).hasCount(0)
        page.locator("#explore-share-toggle").clickComposeInMainList()
        assertThat(page.locator("#explore-share-dialog")).isVisible()
        val confirm = page.locator("#explore-share-location-confirm")
        val copy = page.locator("#explore-share-copy-link")
        assertThat(confirm).isVisible()
        assertThat(confirm).hasAttribute("aria-checked", "false")
        assertThat(copy).isDisabled()
        assertThat(page.locator("#explore-share-link-preview")).hasCount(0)
        confirm.clickCompose(requireWholeBounds = true)
        assertThat(confirm).hasAttribute("aria-checked", "true")
        assertThat(copy).isEnabled()
        assertThat(page.locator("#explore-share-link-preview")).isVisible()
        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
    }

    @Test
    @Tag("smoke")
    fun `desktop share area link dialog opens and cancels cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("#explore-sight-map").waitFor()
        page.locator("[id^='explore-result-']").first().waitFor()

        val shareToggle = page.locator("#explore-share-toggle")
        assertThat(shareToggle).isVisible()
        shareToggle.clickComposeInMainList()

        val dialog = page.locator("#explore-share-dialog")
        assertThat(dialog).isVisible()
        assertThat(page.locator("#explore-share-link-preview")).isVisible()
        captureEvidence("explore-share-menu-wide")

        page.locator("#explore-share-cancel").clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
    }
}
