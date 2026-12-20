package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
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
        val wrappedAction = page.locator("#privacy-create-wrapped-link")
        val trophyAction = page.locator("#privacy-create-trophy-link")
        assertThat(wrappedAction).isVisible()
        assertThat(trophyAction).isVisible()
        page.waitForCondition {
            val first = wrappedAction.boundingBox()
            val second = trophyAction.boundingBox()
            first != null && second != null && second.y + 1.0 >= first.y + first.height
        }
        val trophyBounds = requireNotNull(trophyAction.boundingBox())
        assertTrue(trophyBounds.width >= 120.0, "The trophy label is squeezed to ${trophyBounds.width}px")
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
        val wrappedAction = page.locator("#privacy-create-wrapped-link")
        val trophyAction = page.locator("#privacy-create-trophy-link")
        trophyAction.scrollComposeIntoView(bottomInset = 240.0)
        assertThat(wrappedAction).isVisible()
        assertThat(trophyAction).isVisible()
        page.waitForCondition {
            val first = wrappedAction.boundingBox()
            val second = trophyAction.boundingBox()
            first != null && second != null &&
                kotlin.math.abs(first.y - second.y) < 2.0 &&
                second.x + 1.0 >= first.x + first.width
        }
        captureEvidence("settings-privacy-wide")
    }
}
