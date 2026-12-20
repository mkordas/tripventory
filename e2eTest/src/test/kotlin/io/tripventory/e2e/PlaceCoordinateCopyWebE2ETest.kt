package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

class PlaceCoordinateCopyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `copy a catalogue pin from the desktop place card`() = withFailureArtifact {
        verifyCopy()
        captureEvidence("place-coordinate-copy-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `copy a catalogue pin from the phone place card`() = withFailureArtifact {
        verifyCopy()
        captureEvidence("place-coordinate-copy-phone")
    }

    private fun verifyCopy() {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        val row = page.locator("#explore-place-list [id^='explore-result-']")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        val detail = row.locator("[id^='explore-place-open-']").first()
        detail.waitFor()
        val id = UUID.fromString(checkNotNull(detail.getAttribute("id")).removePrefix("explore-place-open-"))
        detail.clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/explore/$id") }

        val copy = page.locator("#entity-coordinate-copy")
        copy.clickComposeInMainList()
        assertThat(page.locator("#entity-coordinate-copy-result")).hasText("Coordinates copied")
        assertThat(page.locator("#entity-location")).isVisible()
        page.waitForCondition {
            val value = page.evaluate("() => navigator.clipboard.readText()") as String
            val point = value.split(", ").mapNotNull { it.toDoubleOrNull() }
            point.size == 2 && point[0] in 41.88..41.90 && point[1] in 12.48..12.51
        }
    }
}
