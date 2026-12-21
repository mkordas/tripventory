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
    fun `desktop experience charts and interactive tools`() = withFailureArtifact {
        showGuide()
        captureEvidence("place-experience-guide-wide")
        showConditions()
        captureEvidence("place-experience-conditions-wide")
        showVariants()
        captureEvidence("place-experience-variants-wide")
        showOptimizer()
        captureEvidence("place-experience-optimizer-wide")
        showFit()
        captureEvidence("place-experience-fit-wide")
        showConstraints()
        captureEvidence("place-experience-fit-constraints-wide")
        showCalendar()
        captureEvidence("place-experience-calendar-wide")
        showHours()
        captureEvidence("place-experience-hours-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone experience charts and interactive tools above navigation`() = withFailureArtifact {
        showGuide()
        captureEvidence("place-experience-guide-phone")
        showConditions()
        captureEvidence("place-experience-conditions-phone")
        showVariants()
        captureEvidence("place-experience-variants-phone")
        showOptimizer()
        captureEvidence("place-experience-optimizer-phone")
        showFit()
        captureEvidence("place-experience-fit-phone")
        showConstraints()
        captureEvidence("place-experience-fit-constraints-phone")
        showCalendar()
        captureEvidence("place-experience-calendar-phone")
        showHours()
        captureEvidence("place-experience-hours-phone")
    }

    private fun showGuide() {
        openColosseumAndVerifyGuide()
        page.locator("#experience-season-chart").scrollComposeInMainList()
    }

    private fun showConditions() {
        page.locator("#experience-factor-grid").scrollComposeInMainList()
    }

    private fun showVariants() {
        val variantToggle = page.locator("#experience-variants-toggle")
        variantToggle.clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Full Experience Arena")
        variantToggle.scrollComposeInMainList()
    }

    private fun showOptimizer() {
        page.locator("#experience-variants-toggle").clickComposeInMainList()

        val optimizerToggle = page.locator("#experience-optimizer-toggle")
        optimizerToggle.clickComposeInMainList()
        page.locator("#experience-month-4").clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Recommended month")
        page.locator("#experience-optimizer-season-chart").scrollComposeInMainList()
    }

    private fun showFit() {
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()

        val fitToggle = page.locator("#experience-fit-toggle")
        fitToggle.clickComposeInMainList()
        assertThat(page.locator("#experience-interest-spectacle_first")).isVisible()
        page.locator("#experience-interest-spectacle_first").clickComposeInMainList()
        page.locator("#experience-interest-calm_atmosphere").clickComposeInMainList()
        fitToggle.scrollComposeInMainList()
    }

    private fun showConstraints() {
        page.locator("#experience-time-budget-60").clickComposeInMainList()
        assertThat(page.locator("#experience-time-fit-result")).containsText("Exceeds your limit")
        page.locator("#experience-admission-budget").scrollComposeInMainList()
        page.fillCompose("Admission budget (whole amount)", "20", testTagOverride = "experience-admission-budget")
        val priceFit = page.locator("#experience-price-fit-result")
        assertThat(priceFit).containsText("Not enough verified data")
        priceFit.scrollComposeInMainList()
    }

    private fun showCalendar() {
        page.locator("#experience-fit-toggle").clickComposeInMainList()

        page.locator("#place-experience-notes-toggle").clickComposeInMainList()
        assertThat(page.locator("#place-experience-pro-tip")).isVisible()
        page.locator("#place-experience-sources-toggle").clickComposeInMainList()
        val sources = page.locator("#place-experience-sources")
        assertThat(sources).isVisible()
        assertThat(sources).containsText("colosseo.it")

        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.locator("#explore-tab-collections").clickCompose()
        page.locator("#experience-wow-calendar-toggle").clickComposeInMainList()
        val calendar = page.locator("#experience-calendar-month-chart")
        assertThat(calendar).isVisible()
        page.locator("#experience-month-4").clickComposeInMainList()
        calendar.scrollComposeInMainList()
    }

    private fun showHours() {

        page.navigate("$webBaseUrl/#/explore/a494e8bb-5f78-b203-ff89-cfa334def8c9")
        val hours = page.locator("#experience-hour-windows")
        assertThat(hours).containsText("09:00–10:00")
        hours.scrollComposeInMainList()
    }

    private fun openColosseumAndVerifyGuide() {
        openPlace("Colosseum", "colosseum")
        assertThat(page.locator("#experience-season-chart")).isVisible()
        assertThat(page.locator("#experience-daypart-chart")).isVisible()
        assertThat(page.locator("#experience-season-month-4")).isVisible()
    }

    private fun openPlace(search: String, key: String) {
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", search)
        val row = page.locator("#explore-place-list [id^='explore-result-']:not([id='explore-result-sight:$key'])")
            .filter(Locator.FilterOptions().setHasText(search))
        assertThat(row).hasCount(1)
        val detail = row.locator("[id^='explore-place-open-']")
        detail.waitFor()
        val id = UUID.fromString(checkNotNull(detail.getAttribute("id")).removePrefix("explore-place-open-"))
        val response = page.waitForResponse(
            { it.url().endsWith("/api/v1/places/$id/experience") && it.request().method() == "GET" },
            { detail.clickComposeInMainList() },
        )
        assertTrue(response.status() == 200, "Expected 200 experience guide for canonical attraction $search ($id), got ${response.status()}")
        page.waitForCondition { page.url().endsWith("#/explore/$id") }

        val card = page.locator("#place-experience-card")
        card.waitFor()
        assertThat(card).isVisible()
    }
}
