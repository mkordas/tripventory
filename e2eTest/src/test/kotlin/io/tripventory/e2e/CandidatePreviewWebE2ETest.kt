package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class CandidatePreviewWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `candidate map loads searches restores and revalidates the research snapshot`() = withFailureArtifact {
        openPreview()
        assertThat(page.locator("#candidate-preview-count")).containsText("candidate places")
        captureEvidence("candidate-preview-wide")

        page.fillCompose("Search candidate places", "krakow", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-item-krakow-main-market-square").waitFor()
        page.fillCompose("Search candidate places", "no preview match xvzz0", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-empty").waitFor()
        page.fillCompose("Search candidate places", "", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-map").waitFor()
        page.locator("#candidate-preview-empty").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))

        page.locator("#explore-candidate-preview-toggle").clickCompose()
        page.locator("#explore-map-screen").waitFor()
        val cached = page.waitForResponse({ response -> response.url().endsWith("/api/v1/explore/candidate-preview") }) {
            openPreviewFromMapToolbar()
        }
        assertEquals(304, cached.status())
        page.locator("#candidate-preview-map").waitFor()
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `candidate phone detail does not expose visit actions`() = withFailureArtifact {
        openPreview()
        captureEvidence("candidate-preview-phone")
        page.fillCompose("Search candidate places", "sagrada familia", testTagOverride = "candidate-preview-search")
        page.locator("#candidate-preview-item-sagrada-familia").clickComposeInMainList()
        val details = page.locator("#candidate-preview-detail")
        assertThat(details).containsText("Sagrada Família")
        assertEquals(0, details.getByText("Log visit").count())
        assertEquals(0, details.getByText("Want").count())
        captureEvidence("candidate-preview-detail-phone")
        page.locator("#candidate-preview-detail-close").clickCompose()
        details.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertThat(page.locator("#candidate-preview-item-sagrada-familia")).isVisible()
    }

    private fun openPreview() {
        page.navigate("$webBaseUrl/#/explore")
        openPreviewFromMapToolbar()
        page.locator("#candidate-preview-map").waitFor()
    }

    private fun openPreviewFromMapToolbar() {
        val toolbarAction = page.locator("#explore-map-screen").locator("#explore-candidate-preview-toggle")
        toolbarAction.clickComposeInMainList()
    }
}
