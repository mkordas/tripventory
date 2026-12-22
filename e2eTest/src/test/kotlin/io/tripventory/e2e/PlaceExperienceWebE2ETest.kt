package io.tripventory.e2e

import com.google.gson.JsonParser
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
        showGuide(phone = false)
        captureEvidence("place-experience-guide-wide")
        showConditions()
        openVariants()
        closeVariantsAndOpenOptimizer()
        captureEvidence("place-experience-optimizer-wide")
        closeOptimizerAndOpenFit()
        verifyConstraints()
        captureEvidence("place-experience-fit-wide")
        closeFitAndVerifyNotesAndSources()
        openCalendar()
        captureEvidence("place-experience-calendar-wide")
        openVerifiedHours()
        captureEvidence("place-experience-hours-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone experience charts and interactive tools above navigation`() = withFailureArtifact {
        showGuide(phone = true)
        captureEvidence("place-experience-guide-phone")
        showConditions()
        captureEvidence("place-experience-conditions-phone")
        openVariants()
        captureEvidence("place-experience-variants-phone")
        closeVariantsAndOpenOptimizer()
        captureEvidence("place-experience-optimizer-phone")
        closeOptimizerAndOpenFit()
        verifyConstraints()
        captureEvidence("place-experience-fit-constraints-phone")
        closeFitAndVerifyNotesAndSources()
        openCalendar()
        captureEvidence("place-experience-calendar-phone")
        openVerifiedHours()
        captureEvidence("place-experience-hours-phone")
    }

    private fun showGuide(phone: Boolean) {
        openColosseumAndVerifyGuide()
        val season = page.locator("#experience-season-chart")
        season.scrollComposeInMainList()
        if (phone) page.waitForCondition {
            val box = season.boundingBox()
            val nav = page.locator("#navigation-explore").boundingBox()
            box != null && (nav == null || box.y + box.height <= nav.y - 4.0)
        }
    }

    private fun showConditions() {
        val grid = page.locator("#experience-factor-grid")
        assertThat(grid).isVisible()
        grid.scrollComposeInMainList()
    }

    private fun openVariants() {
        val toggle = page.locator("#experience-variants-toggle")
        toggle.clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Full Experience Arena")
        toggle.scrollComposeInMainList()
    }

    private fun closeVariantsAndOpenOptimizer() {
        val card = page.locator("#place-experience-card")
        page.locator("#experience-variants-toggle").clickComposeInMainList()
        // The expanded variant cards sit above the optimizer. Wait for their removal before measuring it.
        assertThat(card).not().containsText("Full Experience Arena")
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        val chart = page.locator("#experience-optimizer-season-chart")
        assertThat(chart).isVisible()
        val april = page.locator("#experience-month-4")
        april.clickComposeInMainList()
        assertThat(april).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#place-experience-card")).containsText("Recommended month")
        assertThat(page.locator("#experience-season-chart")).hasCount(0)
        page.locator("#experience-optimizer-season-chart").scrollComposeInMainList()
    }

    private fun closeOptimizerAndOpenFit() {
        page.locator("#experience-variant-arena").clickComposeInMainList()
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        assertThat(page.locator("#experience-optimizer-season-chart")).hasCount(0)
        assertThat(page.locator("#experience-season-chart")).isVisible()
        val toggle = page.locator("#experience-fit-toggle")
        toggle.clickComposeInMainList()
        assertThat(page.locator("#experience-variant-arena")).isVisible()
        page.locator("#experience-time-budget-60").clickComposeInMainList()
        assertThat(page.locator("#experience-time-fit-result")).containsText("Not enough verified data")
        page.locator("#experience-variant-default").clickComposeInMainList()
        assertThat(page.locator("#experience-time-fit-result")).containsText("Exceeds your limit")
        page.locator("#experience-time-budget-60").clickComposeInMainList()
        assertThat(page.locator("#experience-interest-spectacle_first")).isVisible()
        page.locator("#experience-interest-spectacle_first").clickComposeInMainList()
        page.locator("#experience-interest-calm_atmosphere").clickComposeInMainList()
        toggle.scrollComposeInMainList()
    }

    private fun verifyConstraints() {
        page.locator("#experience-time-budget-60").clickComposeInMainList()
        assertThat(page.locator("#experience-time-fit-result")).containsText("Exceeds your limit")
        page.locator("#experience-admission-budget").scrollComposeInMainList()
        page.fillCompose("Admission budget (whole amount)", "20", testTagOverride = "experience-admission-budget")
        val priceFit = page.locator("#experience-price-fit-result")
        assertThat(priceFit).containsText("Not enough verified data")
        priceFit.scrollComposeInMainList()
    }

    private fun closeFitAndVerifyNotesAndSources() {
        page.locator("#experience-fit-toggle").clickComposeInMainList()
        assertThat(page.locator("#experience-admission-budget")).hasCount(0)
        page.locator("#place-experience-notes-toggle").clickComposeInMainList()
        assertThat(page.locator("#place-experience-pro-tip")).isVisible()
        page.locator("#place-experience-sources-toggle").clickComposeInMainList()
        val sources = page.locator("#place-experience-sources")
        assertThat(sources).isVisible()
        assertThat(sources).containsText("colosseo.it")
    }

    private fun openCalendar() {
        // This scenario begins on a fresh page. Clearing the previous hash alone
        // can retain the Compose canvas scroll position after reaching the source links.
        page.navigate("about:blank")
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        // Response headers can arrive before Compose inserts the shelf above the calendar.
        val members = page.waitForResponse({ response -> response.url().endsWith("/api/v1/collections/last-members") }) {
            page.locator("#explore-tab-collections").clickCompose()
        }
        assertTrue(members.ok(), "Last-member shelf request failed with HTTP ${members.status()}")
        val shelf = page.locator("#explore-last-members")
        if (JsonParser.parseString(members.text()).asJsonArray.size() == 0) {
            assertThat(shelf).hasCount(0)
        } else {
            assertThat(shelf).isVisible()
        }
        val response = page.waitForResponse({ result -> result.url().endsWith("/api/v1/places/experience-calendar") }) {
            page.locator("#experience-wow-calendar-toggle").clickComposeInMainList()
        }
        assertTrue(response.ok(), "Calendar request failed with HTTP ${response.status()}")
        val calendar = page.locator("#experience-calendar-month-chart")
        assertThat(calendar).isVisible()
        // Exercise an actual selection transition even if the runner's current month is April.
        val march = page.locator("#experience-month-3")
        val april = page.locator("#experience-month-4")
        march.clickComposeInMainList()
        assertThat(march).hasAttribute("aria-selected", "true")
        april.clickComposeInMainList()
        assertThat(april).hasAttribute("aria-selected", "true")
        assertThat(march).not().hasAttribute("aria-selected", "true")
        calendar.scrollComposeInMainList()
    }

    private fun openVerifiedHours() {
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
