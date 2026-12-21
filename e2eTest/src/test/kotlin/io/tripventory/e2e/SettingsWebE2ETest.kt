package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Settings opened from the navigation gear, captured for the screenshot registry. */
class SettingsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `settings opens from the gear and scrolls to the privacy section`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#navigation-options").clickCompose()
        val privacy = page.locator("#privacy-settings-section")
        assertThat(page.locator("#open-trash")).isVisible()
        assertThat(page.locator("#open-trash")).containsText("Trash")
        assertThat(privacy).isVisible()
        assertThat(privacy).containsText("Only me")
        captureEvidence("settings-phone")
        privacy.scrollComposeIntoView()
        assertThat(privacy).isVisible()
        captureEvidence("settings-privacy-phone")
    }

    @Test
    @Tag("smoke")
    fun `wide settings shows the privacy section beside the open dialog`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#navigation-options").clickCompose()
        assertThat(page.locator("#open-trash")).isVisible()
        assertThat(page.locator("#open-trash")).containsText("Trash")
        assertThat(page.locator("#privacy-settings-section")).isVisible()
        captureEvidence("settings-wide")
    }
}
