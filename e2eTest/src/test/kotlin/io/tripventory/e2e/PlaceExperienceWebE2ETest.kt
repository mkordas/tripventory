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
        showConditions(phone = true)
        captureEvidence("place-experience-conditions-phone")
        openVariants(phone = true)
        captureEvidence("place-experience-variants-phone")
        closeVariantsAndOpenOptimizer(phone = true)
        captureEvidence("place-experience-optimizer-phone")
        closeOptimizerAndOpenFit()
        verifyConstraints()
        captureEvidence("place-experience-fit-constraints-phone")
        closeFitAndVerifyNotesAndSources()
        openCalendar(phone = true)
        captureEvidence("place-experience-calendar-phone")
        openVerifiedHours(phone = true)
        captureEvidence("place-experience-hours-phone")
    }

    private fun frameAboveNav(target: Locator, phone: Boolean) {
        if (phone) {
            target.scrollComposeInMainList()
            page.waitForCondition {
                val box = target.boundingBox()
                val nav = page.locator("#navigation-explore").boundingBox()
                box != null && (nav == null || box.y + box.height <= nav.y - 4.0)
            }
        } else {
            target.scrollIntoViewIfNeeded()
        }
    }

    private fun showGuide(phone: Boolean) {
        openColosseumAndVerifyGuide()
        frameAboveNav(page.locator("#experience-season-chart"), phone)
    }

    private fun showConditions(phone: Boolean = false) {
        val grid = page.locator("#experience-factor-grid")
        assertThat(grid).isVisible()
        frameAboveNav(grid, phone)
    }

    private fun openVariants(phone: Boolean = false) {
        val toggle = page.locator("#experience-variants-toggle")
        toggle.clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Full Experience Arena")
        frameAboveNav(toggle, phone)
    }

    private fun closeVariantsAndOpenOptimizer(phone: Boolean = false) {
        page.locator("#experience-variants-toggle").clickComposeInMainList()
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        page.locator("#experience-month-4").clickComposeInMainList()
        assertThat(page.locator("#place-experience-card")).containsText("Recommended month")
        frameAboveNav(page.locator(if (phone) "#experience-optimizer-verdict" else "#experience-optimizer-season-chart"), phone)
        if (phone) {
            val title = page.locator("#experience-optimizer-timing-title")
            val bestTime = page.locator("#experience-optimizer-best-time")
            assertThat(title).hasText("Recommended month")
            assertThat(bestTime).containsText("At opening")
            page.waitForCondition {
                val titleBounds = title.boundingBox()
                val timingBounds = bestTime.boundingBox()
                titleBounds != null && timingBounds != null &&
                    titleBounds.width >= 96.0 && titleBounds.y + titleBounds.height <= timingBounds.y
            }
        }
    }

    private fun closeOptimizerAndOpenFit() {
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        val toggle = page.locator("#experience-fit-toggle")
        toggle.clickComposeInMainList()
        assertThat(page.locator("#experience-interest-spectacle_first")).isVisible()
        page.locator("#experience-interest-spectacle_first").clickComposeInMainList()
        page.locator("#experience-interest-calm_atmosphere").clickComposeInMainList()
        toggle.scrollIntoViewIfNeeded()
    }

    private fun verifyConstraints() {
        page.locator("#experience-time-budget-60").clickComposeInMainList()
        assertThat(page.locator("#experience-time-fit-result")).containsText("Exceeds your limit")
        page.fillCompose(
            "Admission budget (whole amount)",
            "20",
            testTagOverride = "experience-admission-budget",
            inMainList = true,
        )
        val priceFit = page.locator("#experience-price-fit-result")
        assertThat(priceFit).containsText("Not enough verified data")
        priceFit.scrollComposeInMainList()
    }

    private fun closeFitAndVerifyNotesAndSources() {
        page.locator("#experience-fit-toggle").clickComposeInMainList()
        page.locator("#place-experience-notes-toggle").clickComposeInMainList()
        assertThat(page.locator("#place-experience-pro-tip")).isVisible()
        page.locator("#place-experience-sources-toggle").clickComposeInMainList()
        val sources = page.locator("#place-experience-sources")
        assertThat(sources).isVisible()
        assertThat(sources).containsText("colosseo.it")
    }

    private fun openCalendar(phone: Boolean = false) {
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
        page.locator("#experience-month-4").clickComposeInMainList()
        frameAboveNav(calendar, phone)
    }

    private fun openVerifiedHours(phone: Boolean = false) {
        page.navigate("$webBaseUrl#/explore/a494e8bb-5f78-b203-ff89-cfa334def8c9")
        val hours = page.locator("#experience-hour-windows")
        assertThat(hours).containsText("09:00–10:00")
        frameAboveNav(hours, phone)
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
        assertTrue(response.ok(), "Expected 200 experience guide for canonical attraction $search ($id), got ${response.status()}")
        page.waitForCondition { page.url().endsWith("#/explore/$id") }

        val card = page.locator("#place-experience-card")
        card.waitFor()
        assertThat(card).isVisible()
    }
}
