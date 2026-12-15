package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertTrue

/** After-only evidence from the real Compose UI and seeded PostGIS catalogue. No personal account data. */
class UnescoWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `curated collection shows bounded read only member rows`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/collections")
        val toggle = page.locator("#world-set-toggle-unesco-heritage")
        toggle.clickCompose()
        val unescoRows = page.locator("[id^=world-set-member-]")
        assertThat(unescoRows).hasCount(30)
        unescoRows.nth(5).scrollComposeIntoView()
        captureEvidence("collections-unesco-wide")
        page.setViewportSize(390, 844)
        // Responsive composition can reset the expanded card; reopen if necessary.
        if (unescoRows.count() == 0) toggle.clickCompose()
        assertThat(unescoRows).hasCount(30)
        unescoRows.nth(5).scrollComposeIntoView()
        captureEvidence("collections-unesco-phone")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        page.locator("#world-set-more-unesco-heritage").clickCompose()
        assertThat(unescoRows).hasCount(60)
        toggle.clickCompose()
        assertThat(unescoRows).hasCount(0)

        val parks = page.locator("#collection-select-WORLD_NATIONAL_PARKS")
        parks.clickCompose()
        val rows = page.locator("[id^=collection-member-]")
        assertThat(rows).hasCount(30)
        assertThat(page.locator("#collection-select-WORLD_UNESCO")).hasCount(0)
        assertThat(page.locator("#collection-place-search")).hasCount(0)
        assertThat(page.locator("#collection-edit-members")).hasCount(0)
        assertThat(page.locator("[id^=collection-remove-]")).hasCount(0)
        rows.nth(5).scrollComposeIntoView()
        captureEvidence("collections-members-phone")
        page.setViewportSize(1440, 1000)
        rows.nth(5).scrollComposeIntoView()
        captureEvidence("collections-members-wide")
        page.locator("#collection-more-members").clickCompose()
        assertThat(rows).hasCount(32)
        assertThat(page.locator("[id^=collection-remove-]")).hasCount(0)
        val filter = page.locator("#collection-member-filter")
        filter.clickCompose()
        page.keyboard().type("Yellowstone")
        assertThat(rows).hasCount(1)
        assertThat(rows.first()).containsText("Yellowstone")
    }

    @Test
    @Tag("smoke")
    fun `personal collection only exposes removal in edit mode`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/collections")
        page.locator("#collection-new-toggle").clickCompose()
        page.fillCompose("New collection", "Collection UI regression")
        page.locator("#collection-create").clickCompose()
        page.fillCompose("Add a place", "Tower of London")
        val option = page.locator("[id^=collection-add-]")
            .filter(Locator.FilterOptions().setHasText("Tower of London")).first()
        option.clickComposeAndDismiss()
        val rows = page.locator("[id^=collection-member-]")
        assertThat(rows).hasCount(1)
        val removes = page.locator("[id^=collection-remove-]")
        assertThat(removes).hasCount(0)
        page.locator("#collection-edit-members").clickCompose()
        assertThat(removes).hasCount(1)
        removes.first().clickComposeAndDismiss()
        assertThat(rows).hasCount(0)
        val membersAfterReload = page.waitForResponse(
            { it.url().contains("/api/v1/collections/") && it.url().endsWith("/members") && it.request().method() == "GET" },
            { page.reload() }
        )
        assertTrue(membersAfterReload.ok())
        assertTrue(membersAfterReload.text().trim() == "[]")
        page.locator("#collection-place-search").waitFor()
        assertThat(rows).hasCount(0)
    }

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
        mixedChip.scrollComposeIntoView()
        assertThat(firstResult).containsText("UNESCO · Mixed")
        page.screenshot(Page.ScreenshotOptions().setPath(artifacts.resolve("unesco-filtered-mobile-dark.png")))
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
    }
}
