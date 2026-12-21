package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Verifies the *Plan your visit* Experience Intelligence card and progressive disclosure
 * on a seeded canonical attraction (Colosseum) across desktop and phone viewports.
 */
class PlaceExperienceWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `desktop place card shows experience guide and expands sources`() = withFailureArtifact {
        openColosseumAndVerifyGuide(phone = false)
        captureEvidence("place-experience-guide-wide")
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        page.locator("#experience-month-4").clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Recommended month")
        page.locator("#experience-variants-toggle").clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Full Experience Arena")
        page.locator("#experience-fit-toggle").clickComposeInMainList()
        assertThat(page.locator("#experience-interest-spectacle_first")).isVisible()
        page.locator("#experience-interest-spectacle_first").clickComposeInMainList()
        page.locator("#experience-interest-calm_atmosphere").clickComposeInMainList()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone place card shows experience guide above fixed navigation`() = withFailureArtifact {
        openColosseumAndVerifyGuide(phone = true)
        captureEvidence("place-experience-guide-phone")
    }

    private fun openColosseumAndVerifyGuide(phone: Boolean) {
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        val row = page.locator("#explore-place-list [id^='explore-result-']:not([id='explore-result-sight:colosseum'])")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(row).hasCount(1)
        val detail = row.locator("[id^='explore-place-open-']")
        detail.waitFor()
        val id = UUID.fromString(checkNotNull(detail.getAttribute("id")).removePrefix("explore-place-open-"))
        val response = page.waitForResponse(
            { it.url().endsWith("/api/v1/places/$id/experience") && it.request().method() == "GET" },
            { detail.clickComposeInMainList() },
        )
        assertTrue(response.ok(), "Expected 200 experience guide for canonical Colosseum ($id), got ${response.status()}")
        page.waitForCondition { page.url().endsWith("#/explore/$id") }

        val card = page.locator("#place-experience-card")
        card.waitFor()
        assertThat(card).isVisible()
        assertThat(page.locator("#place-experience-best-months")).isVisible()
        assertThat(page.locator("#place-experience-pro-tip")).isVisible()

        val sourcesToggle = page.locator("#place-experience-sources-toggle")
        sourcesToggle.clickComposeInMainList()
        val sources = page.locator("#place-experience-sources")
        sources.waitFor()
        assertThat(sources).isVisible()
        assertThat(sources).containsText("colosseo.it")

        if (phone) {
            card.scrollIntoViewIfNeeded()
            page.waitForCondition {
                val tipBox = page.locator("#place-experience-pro-tip").boundingBox()
                val navBox = page.locator("#navigation-explore").boundingBox()
                tipBox != null && (navBox == null || tipBox.y + tipBox.height <= navBox.y - 4.0)
            }
        } else {
            card.scrollIntoViewIfNeeded()
        }
    }
}
