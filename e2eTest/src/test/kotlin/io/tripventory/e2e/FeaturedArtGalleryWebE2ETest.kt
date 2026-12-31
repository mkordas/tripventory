package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class FeaturedArtGalleryWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `featured original and unfeatured fallback stay discoverable in the gallery`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        page.navigate("$webBaseUrl/#/explore")
        page.locator("#explore-omni-search").waitFor()

        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        val featured = page.locator("[id^='explore-result-'][id$='-art-ready-ghost']")
            .filter(Locator.FilterOptions().setHasText("Matterhorn")).first()
        featured.waitFor()
        assertThat(featured).containsText("Matterhorn")
        captureEvidence("featured-art-original-wide")

        page.fillCompose("Search countries, cities, sights or airports", "Technik Museum Sinsheim")
        val fallback = page.locator("[id='explore-result-sight:technik-museum-sinsheim']")
        fallback.waitFor()
        assertThat(fallback).containsText("Technik Museum Sinsheim")
        assertThat(fallback).containsText("Landmark")
        assertThat(page.locator("[id^='explore-result-sight:technik-museum-sinsheim-art-ready-']")).hasCount(0)
        captureEvidence("featured-art-fallback-wide")

        page.setViewportSize(390, 844)
        // Phone layout exposes the full-list switch inside the filter sheet.
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-toggle-map").clickComposeInMainList()
        page.locator("#explore-filter-toggle").clickComposeInMainList()
        page.locator("#explore-full-list-mode").waitFor()
        page.fillCompose("Search sights and UNESCO places", "Matterhorn")
        val phoneFeatured = page.locator("#explore-place-list [id^='explore-result-'][id$='-art-ready-ghost']")
            .filter(Locator.FilterOptions().setHasText("Matterhorn")).first()
        phoneFeatured.waitFor()
        assertPhoneRowAboveNav(phoneFeatured)
        captureEvidence("featured-art-original-phone")

        page.fillCompose("Search sights and UNESCO places", "Technik Museum Sinsheim")
        val phoneFallback = page.locator("#explore-place-list [id='explore-result-sight:technik-museum-sinsheim']")
        phoneFallback.waitFor()
        assertThat(phoneFallback).containsText("Technik Museum Sinsheim")
        assertThat(phoneFallback).containsText("Landmark")
        assertThat(page.locator("#explore-place-list [id^='explore-result-sight:technik-museum-sinsheim-art-ready-']")).hasCount(0)
        assertPhoneRowAboveNav(phoneFallback)
        captureEvidence("featured-art-fallback-phone")
    }

    private fun assertPhoneRowAboveNav(row: Locator) {
        val nav = page.locator("#navigation-explore")
        val inset = checkNotNull(page.viewportSize()).height - checkNotNull(nav.boundingBox()).y
        row.scrollComposeIntoView(bottomInset = inset)
        val bounds = checkNotNull(row.boundingBox())
        val navTop = checkNotNull(nav.boundingBox()).y
        org.junit.jupiter.api.Assertions.assertTrue(
            bounds.height > 0 && bounds.y >= 0 && bounds.y + bounds.height <= navTop + 1,
            "The gallery row must sit fully above the phone navigation"
        )
        row.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE))
    }
}
