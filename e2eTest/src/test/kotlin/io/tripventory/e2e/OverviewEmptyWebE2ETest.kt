package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

/** Overview for a fresh account with no travel. Every test starts from a reset account. */
class OverviewEmptyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `fresh account overview renders its stats without travel`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/overview")
        dismissFirstAtlasForEmptyAccount()
        assertThat(page.locator("#overview-stats")).isVisible()
        val flights = page.locator("#overview-stats-flights")
        assertThat(flights).hasText(Pattern.compile("^0\\s*Flights flown$"))
        flights.scrollComposeInMainList(verticalInset = 24.0)
        captureEvidence("overview-empty-phone")
    }
}
