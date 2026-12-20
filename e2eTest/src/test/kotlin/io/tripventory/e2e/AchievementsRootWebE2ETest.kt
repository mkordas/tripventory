package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The Achievements root, captured at phone and wide sizes for the screenshot registry. */
class AchievementsRootWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `achievements root shows its page on a phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/achievements")
        assertThat(page.locator("#achievements-page")).isVisible()
        assertThat(page.locator("#achievements-banner").or(page.locator("#achievements-empty"))).isVisible()
        captureEvidence("achievements-phone")
    }

    @Test
    @Tag("smoke")
    fun `achievements root shows its page on a wide screen`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/achievements")
        assertThat(page.locator("#achievements-page")).isVisible()
        assertThat(page.locator("#achievements-banner").or(page.locator("#achievements-empty"))).isVisible()
        captureEvidence("achievements-wide")
    }
}
