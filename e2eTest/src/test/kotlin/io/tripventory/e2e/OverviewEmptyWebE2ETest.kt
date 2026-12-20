package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Overview for a fresh account with no travel. Every test starts from a reset account. */
class OverviewEmptyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `fresh account overview renders its stats without travel`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/overview")
        assertThat(page.locator("#overview-stats")).isVisible()
        captureEvidence("overview-empty-phone")
    }
}
