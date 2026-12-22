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
        closeOptimizerAndSelectFit()
        closeFitAndVerifyNotesAndSources()
        openRatedFit()
        captureEvidence("place-experience-fit-wide")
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
        openVariants(phone = true)
        captureEvidence("place-experience-variants-phone")
        closeVariantsAndOpenOptimizer(phone = true)
        captureEvidence("place-experience-optimizer-phone")
        closeOptimizerAndSelectFit()
        closeFitAndVerifyNotesAndSources()
        openRatedFit(phone = true)
        captureEvidence("place-experience-fit-phone")
        showConditions(phone = true)
        captureEvidence("place-experience-conditions-phone")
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
        val overview = page.locator("#experience-guide-overview")
        if (phone) frameAboveNav(overview, phone = true) else overview.scrollComposeInMainList()
    }

    private fun showConditions(phone: Boolean = false) {
        val grid = page.locator("#experience-factor-grid")
        assertThat(grid).isVisible()
        frameAboveNav(grid, phone)
    }

    private fun openVariants(phone: Boolean = false) {
        val toggle = page.locator("#experience-variants-toggle")
        toggle.clickComposeInMainList()
        val grid = page.locator("#experience-variant-grid")
        val arena = page.locator("#experience-variant-arena")
        val standard = page.locator("#experience-variant-standard")
        assertThat(arena).containsText("Arena access")
        assertThat(standard).containsText("Amphitheatre entry")
        assertThat(arena).containsText("Full Experience Arena")
        frameAboveNav(grid, phone)
    }

    private fun closeVariantsAndOpenOptimizer(phone: Boolean = false) {
        page.locator("#experience-variants-toggle").clickComposeInMainList()
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        val arena = page.locator("#experience-variant-choice-arena")
        val standard = page.locator("#experience-variant-choice-standard")
        assertThat(arena).containsText("Arena access")
        assertThat(standard).containsText("Amphitheatre entry")
        arena.clickComposeInMainList()
        assertThat(page.locator("#experience-optimizer-verdict")).containsText("Full Experience Arena")
        standard.clickComposeInMainList()
        assertThat(page.locator("#experience-optimizer-verdict")).containsText("Standard tickets cap time")
        page.locator("#experience-variant-choice-overview").clickComposeInMainList()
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

    private fun closeOptimizerAndSelectFit() {
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        val toggle = page.locator("#experience-fit-toggle")
        toggle.clickComposeInMainList()
        assertThat(page.locator("#experience-interest-spectacle_first")).isVisible()
        page.locator("#experience-interest-spectacle_first").clickComposeInMainList()
        page.locator("#experience-interest-calm_atmosphere").clickComposeInMainList()
        // The Colosseum guide is real, but its narrower editorial score is not
        // bound to this canonical card. Verify the actual saved interest selection.
        assertThat(toggle).containsText("2")
    }

    private fun openRatedFit(phone: Boolean = false) {
        // This is the exact curated Eiffel Tower identity from experience-identities.tsv
        // and approved-sight-score-seeds.tsv, not a candidate or synthetic score.
        page.navigate("$webBaseUrl/#/explore/e2a21283-f9b7-26e7-864c-b426d39a2a7e")
        assertThat(page.locator("#entity-name")).hasText("Eiffel Tower")
        assertThat(page.locator("#place-experience-card")).isVisible()
        val partialAccess = page.locator("#place-experience-factor-partial_step_free_access")
        assertThat(partialAccess).containsText("Step-free access")
        assertThat(partialAccess).containsText("Partial")
        assertThat(partialAccess).not().containsText("Moderate")
        val toggle = page.locator("#experience-fit-toggle")
        toggle.scrollComposeInMainList()
        assertThat(toggle).containsText("2")
        toggle.clickComposeInMainList()
        val gauge = page.locator("#experience-personal-fit-gauge")
        assertThat(gauge).isVisible()
        val fitContent = page.locator("#experience-fit-content")
        frameAboveNav(fitContent, phone)
        if (phone) {
            val first = page.locator("#experience-interest-spectacle_first")
            val second = page.locator("#experience-interest-rare_and_unique")
            page.waitForCondition {
                val a = first.boundingBox()
                val b = second.boundingBox()
                a != null && b != null && a.height >= 47.0 && b.height >= 47.0 &&
                    kotlin.math.abs(a.y - b.y) <= 2.0 && a.x + a.width <= b.x
            }
        }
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
        // Start on a fresh Collections route, not the intermediate Explore map:
        // their shared lazy list can retain an in-flight scroll after navigation.
        page.navigate("about:blank")
        // Response headers can arrive before Compose inserts the shelf above the calendar.
        val members = page.waitForResponse({ response -> response.url().endsWith("/api/v1/collections/last-members") }) {
            page.navigate("$webBaseUrl/#/explore/collections")
        }
        assertTrue(members.ok(), "Last-member shelf request failed with HTTP ${members.status()}")
        val shelf = page.locator("#explore-last-members")
        if (JsonParser.parseString(members.text()).asJsonArray.size() == 0) {
            assertThat(shelf).hasCount(0)
        } else {
            assertThat(shelf).isVisible()
        }
        val calendarToggle = page.locator("#experience-wow-calendar-toggle")
        assertThat(calendarToggle).isVisible()
        frameAboveNav(calendarToggle, phone)
        val response = page.waitForResponse({ result -> result.url().endsWith("/api/v1/places/experience-calendar") }) {
            calendarToggle.clickComposeInMainList()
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
        val timed = page.locator("#place-experience-factor-timed_entry_required")
        assertThat(timed).containsText("Yes")
        assertThat(timed).not().containsText("High")
        val access = page.locator("#place-experience-factor-partial_step_free_access")
        assertThat(access).containsText("Step-free access")
        assertThat(access).containsText("Partial")
        assertThat(page.locator("#place-experience-timing")).containsText("60–90 min")
        frameAboveNav(hours, phone)
    }

    private fun openColosseumAndVerifyGuide() {
        openPlace("Colosseum", "colosseum")
        assertThat(page.locator("#experience-season-chart")).isVisible()
        assertThat(page.locator("#experience-daypart-chart")).isVisible()
        assertThat(page.locator("#experience-season-month-4")).isVisible()
        val priceTier = page.locator("#place-experience-price-tier")
        assertThat(priceTier).isVisible()
        assertThat(priceTier).containsText("$19.50")
        assertThat(page.locator("#place-experience-timing")).isVisible()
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
