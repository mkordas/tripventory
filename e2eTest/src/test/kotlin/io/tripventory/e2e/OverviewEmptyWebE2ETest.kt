package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Overview for a fresh account with no travel. Every test starts from a reset account. */
class OverviewEmptyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `fresh account overview shows one invitation and no tiles`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/overview")
        dismissFirstAtlasForEmptyAccount()
        assertThat(page.locator("#overview-stats")).isVisible()
        val invitation = page.locator("#overview-empty-invitation")
        assertThat(invitation).isVisible()
        assertThat(page.locator("#overview-stats-flights")).hasCount(0)
        assertThat(page.locator("#overview-stats-airports")).hasCount(0)
        page.locator("#overview-empty-capture").scrollComposeInMainList(verticalInset = 24.0)
        assertThat(page.getByText("Your saved flight and visit history is incomplete")).hasCount(0)
        assertThat(page.getByText("Standout airports from your travels")).hasCount(0)
        assertThat(page.getByText("Top Sights Collection")).hasCount(0)
        captureEvidence("overview-empty-phone")
    }
}
