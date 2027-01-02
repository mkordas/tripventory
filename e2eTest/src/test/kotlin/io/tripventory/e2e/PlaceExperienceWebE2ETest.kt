package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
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
        captureEvidence("place-experience-conditions-wide")
        openVariants()
        captureEvidence("place-experience-variants-wide")
        closeVariantsAndOpenOptimizer()
        captureEvidence("place-experience-optimizer-wide")
        closeOptimizerAndOpenFit()
        closeFitAndVerifyNotesAndSources()
        captureEvidence("place-experience-notes-wide")
        openRatedFit(captureDialog = { captureEvidence("place-personal-fit-dialog-wide", stable = true) })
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
        captureEvidence("place-experience-conditions-phone")
        openVariants(phone = true)
        captureEvidence("place-experience-variants-phone")
        closeVariantsAndOpenOptimizer(phone = true)
        captureEvidence("place-experience-optimizer-phone")
        closeOptimizerAndOpenFit(phone = true)
        closeFitAndVerifyNotesAndSources(phone = true)
        captureEvidence("place-experience-notes-phone")
        openRatedFit(phone = true, captureDialog = { captureEvidence("place-personal-fit-dialog-phone", stable = true) })
        captureEvidence("place-experience-fit-phone")
        openCalendar(phone = true)
        captureEvidence("place-experience-calendar-phone")
        openVerifiedHours(phone = true)
        captureEvidence("place-experience-hours-phone")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `compact phone keeps visit charts and controls inside the usable viewport`() = withFailureArtifact {
        page.setViewportSize(360, 844)
        showGuide(phone = true)
        val january = checkNotNull(page.locator("#experience-season-month-1").boundingBox())
        val december = checkNotNull(page.locator("#experience-season-month-12").boundingBox())
        assertTrue(kotlin.math.abs(january.y - december.y) < 2.0)
        assertTrue(january.x >= 0 && december.x + december.width <= 361.0)
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        val target = page.locator("#experience-month-4")
        target.scrollComposeInMainList()
        val bounds = checkNotNull(target.boundingBox())
        val usableBottom = phoneUsableBottom()
        assertTrue(bounds.width >= 47.5 && bounds.height >= 47.5 && bounds.y + bounds.height <= usableBottom)
        target.clickComposeInMainList()
        assertThat(target).hasAttribute("aria-selected", "true")
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        assertThat(page.locator("#experience-optimizer-season-chart")).hasCount(0)
        page.locator("#experience-fit-toggle").clickComposeInMainList()
        assertThat(page.locator("#experience-fit-constraints-toggle")).hasCount(0)
        assertThat(page.locator("#experience-admission-budget")).hasCount(0)
        val interest = page.locator("#experience-interest-spectacle_first")
        interest.scrollComposeInMainList()
        val box = checkNotNull(interest.boundingBox())
        assertTrue(box.width >= 47.5 && box.height >= 47.5 && box.x + box.width <= 361.0 && box.y + box.height <= phoneUsableBottom())
        interest.clickComposeInMainList()
        assertThat(interest).hasAttribute("aria-selected", "true")
    }

    @Test
    @Tag("smoke")
    fun `reviewed experience variants show distinct real options on desktop`() = withFailureArtifact {
        verifyEiffelVariants()
        frameReviewedVariant("summit-lift", phone = false)
        captureEvidence("experience-eiffel-summit-lift-wide", stable = true)
        frameReviewedVariant("stairs-summit", phone = false)
        captureEvidence("experience-eiffel-stairs-summit-wide", stable = true)
        verifySkocjanVariants()
        frameReviewedVariant("standard", phone = false)
        captureEvidence("experience-skocjan-standard-wide", stable = true)
        frameReviewedVariant("extended", phone = false)
        captureEvidence("experience-skocjan-extension-wide", stable = true)
        verifyMatterhornVariants()
        frameReviewedVariant("viewing", phone = false)
        captureEvidence("experience-matterhorn-viewing-wide", stable = true)
        frameReviewedVariant("hoernli-ascent", phone = false)
        captureEvidence("experience-matterhorn-ascent-wide", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `reviewed experience variants show distinct real options on phone`() = withFailureArtifact {
        verifyEiffelVariants()
        frameReviewedVariant("stairs-second-floor", phone = true)
        captureEvidence("experience-eiffel-stairs-phone", stable = true)
        frameReviewedVariant("lift-second-floor", phone = true)
        captureEvidence("experience-eiffel-lift-phone", stable = true)
        verifySkocjanVariants()
        frameReviewedVariant("extended", phone = true)
        captureEvidence("experience-skocjan-extension-phone", stable = true)
        verifyMatterhornVariants()
        frameReviewedVariant("hoernli-ascent", phone = true)
        captureEvidence("experience-matterhorn-ascent-phone", stable = true)
    }

    private fun openReviewedVariants(id: String, expectedName: String, expectedVariants: Set<String>) {
        // Real shipped catalogue, without route interception or mock variant data.
        val response = page.waitForResponse(
            { it.url().endsWith("/api/v1/places/$id/experience") && it.request().method() == "GET" },
            { page.navigate("$webBaseUrl/#/explore/$id") },
        )
        assertTrue(response.ok(), "Expected the shipped experience guide for $expectedName: HTTP ${response.status()}")
        val actual = JsonParser.parseString(response.text()).asJsonObject.getAsJsonArray("variants")
        assertTrue(actual.map { it.asJsonObject.get("variantId").asString }.toSet() == expectedVariants &&
            actual.size() == expectedVariants.size, "Unexpected variants for $expectedName: $actual")
        assertThat(page.locator("#entity-name")).hasText(expectedName)
        assertThat(page.locator("#place-experience-card")).isVisible()
        assertThat(page.locator("#experience-variant-options")).hasCount(0)
        val toggle = page.locator("#experience-variants-toggle")
        toggle.clickComposeInMainList(horizontalFraction = 0.94, minimumStableMillis = 350L)
        assertThat(page.locator("#experience-variant-options")).isVisible()
        expectedVariants.forEach { variant ->
            assertThat(page.locator("#experience-option-$variant")).isVisible()
        }
    }

    private fun verifyEiffelVariants() {
        openReviewedVariants(
            "e2a21283-f9b7-26e7-864c-b426d39a2a7e", "Eiffel Tower",
            setOf("stairs-second-floor", "lift-second-floor", "summit-lift", "stairs-summit"),
        )
        val stairs = page.locator("#experience-option-stairs-second-floor")
        assertThat(stairs).containsText("Stairs to second floor")
        assertThat(stairs).containsText("674")
        assertThat(stairs).containsText("no on-site upgrade to the summit")
        val lift = page.locator("#experience-option-lift-second-floor")
        assertThat(lift).containsText("Second floor by lift")
        assertThat(lift).containsText("Wheelchair access covers the first floor and the lower level of the second floor")
        val summit = page.locator("#experience-option-summit-lift")
        assertThat(summit).containsText("Summit by lift")
        assertThat(summit).containsText("90 days ahead")
        val hybrid = page.locator("#experience-option-stairs-summit")
        assertThat(hybrid).containsText("Stairs then summit lift")
        assertThat(hybrid).containsText("usually buy at the ticket office")
        assertThat(hybrid).containsText("quieter season")
    }

    private fun verifySkocjanVariants() {
        openReviewedVariants(
            "f1b367c8-b64e-36ad-daa2-088da0a4e92c", "Škocjan Caves",
            setOf("standard", "extended"),
        )
        val standard = page.locator("#experience-option-standard")
        assertThat(standard).containsText("Standard entry")
        val extended = page.locator("#experience-option-extended")
        assertThat(extended).containsText("Extended route")
        assertThat(extended).containsText("Available in warmer months if open")
        assertThat(extended).containsText("The underground core is guided; the longer route continues independently")
    }

    private fun verifyMatterhornVariants() {
        openReviewedVariants(
            "d6347f0c-a9dc-8e1b-dc49-837ce4a3035e", "Matterhorn",
            setOf("viewing", "hoernli-ascent"),
        )
        val viewing = page.locator("#experience-option-viewing")
        assertThat(viewing).containsText("Exterior view")
        assertThat(viewing).containsText("Riffelsee reflection")
        val ascent = page.locator("#experience-option-hoernli-ascent")
        assertThat(ascent).containsText("Summit or climb")
        assertThat(ascent).containsText("experienced alpinists")
        assertThat(ascent).containsText("local guide advised")
    }

    private fun frameReviewedVariant(id: String, phone: Boolean) {
        val target = page.locator("#experience-option-$id")
        val viewport = requireNotNull(page.viewportSize())
        // A delayed wheel can move the option above the pane while its bottom
        // still clears the phone controls. Settle both edges before reading it.
        val inset = if (phone) (viewport.height - phoneUsableBottom() + 4.0).coerceAtLeast(0.0) else 0.0
        target.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
        val box = requireNotNull(target.boundingBox())
        val pane = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        assertTrue(box.x >= 0 && box.x + box.width <= viewport.width + 1.0 &&
            box.y >= maxOf(0.0, pane.y) - 1.0 &&
            box.y + box.height <= minOf(pane.y + pane.height + 1.0, if (phone) phoneUsableBottom() - 4.0 else viewport.height + 1.0),
            "Reviewed variant $id must be fully readable in the actual pane: $box, pane=$pane")
    }

    private fun expandPublicExplanation(phone: Boolean) {
        if (phone) {
            val detail = page.url()
            page.navigate("$webBaseUrl/#/settings/language")
            page.locator("#settings-language-pl").clickCompose()
            page.navigate(detail)
        }
        val explanation = page.locator("#score-public-explanation")
        assertThat(explanation).hasCount(0)
        page.locator("#sight-score-explanation").clickComposeInMainList()
        assertThat(explanation).containsText(if (phone) "Uzasadnienie redakcji" else "Editorial rationale (English)")
        assertThat(explanation).containsText(if (phone) "Fałdy piaskowca" else "Sandstone folds")
        assertThat(page.locator("#score-rationale-google-badge")).hasCount(0)
        assertThat(page.locator("#sight-score-profile")).containsText("navajonationparks.org")
        frameEvidence(explanation, phone)
        val box = requireNotNull(explanation.boundingBox())
        val viewport = requireNotNull(page.viewportSize())
        val bottom = if (phone) phoneUsableBottom() else viewport.height.toDouble()
        assertTrue(box.y >= 0 && box.height > 0 && box.y + box.height <= bottom)
    }

    private fun phoneUsableBottom(): Double {
        val nav = page.locator("#navigation-explore")
        if (nav.count() > 0) nav.boundingBox()?.let { return it.y }
        val list = page.locator("#main-scroll-list").boundingBox()
        val viewportHeight = requireNotNull(page.viewportSize()).height.toDouble()
        return list?.let { minOf(viewportHeight, it.y + it.height) } ?: viewportHeight
    }

    private fun frameEvidence(target: Locator, phone: Boolean) {
        target.scrollComposeInMainList()
        if (phone) page.waitForCondition {
            val box = target.boundingBox()
            box != null && box.y + box.height <= phoneUsableBottom() - 4.0
        }
    }

    /** Do not require a multi-card container taller than the actual viewport to fit. */
    private fun frameGroupOrChild(group: Locator, child: Locator, phone: Boolean) {
        val groupBounds = if (group.count() > 0) group.boundingBox() else null
        val listBounds = page.locator("#main-scroll-list").boundingBox()
        if (groupBounds != null && listBounds != null && groupBounds.height + 16.0 <= listBounds.height) {
            frameEvidence(group, phone)
        } else {
            frameEvidence(child, phone)
        }
    }

    private fun showGuide(phone: Boolean) {
        openColosseumAndVerifyGuide()
        val season = page.locator("#experience-season-chart")
        frameGroupOrChild(page.locator("#experience-guide-overview"), season, phone)
    }

    private fun showConditions(phone: Boolean = false) {
        val grid = page.locator("#experience-factor-grid")
        assertThat(grid).isVisible()
        frameEvidence(grid, phone)
    }

    private fun openVariants(phone: Boolean = false) {
        val toggle = page.locator("#experience-variants-toggle")
        toggle.clickComposeInMainList()
        val grid = page.locator("#experience-variant-options")
        val arena = page.locator("#experience-option-arena")
        val standard = page.locator("#experience-option-standard")
        assertThat(arena).containsText("Arena access")
        assertThat(arena).containsText("Full Experience Arena")
        assertThat(standard).containsText("Amphitheatre entry")
        frameEvidence(standard, phone)
        frameGroupOrChild(grid, arena, phone)
    }

    private fun closeVariantsAndOpenOptimizer(phone: Boolean = false) {
        val card = page.locator("#place-experience-card")
        page.locator("#experience-variants-toggle").clickComposeInMainList()
        // The expanded variant cards sit above the optimizer. Wait for their removal before measuring it.
        assertThat(card).not().containsText("Full Experience Arena")
        page.locator("#experience-optimizer-toggle").clickComposeInMainList()
        val chart = page.locator("#experience-optimizer-season-chart")
        assertThat(chart).isVisible()
        val arena = page.locator("#experience-variant-arena")
        val standard = page.locator("#experience-variant-standard")
        assertThat(arena).containsText("Arena access")
        assertThat(standard).containsText("Amphitheatre entry")
        arena.clickComposeInMainList()
        assertThat(arena).hasAttribute("aria-selected", "true")
        assertThat(card).containsText("Full Experience Arena")
        standard.clickComposeInMainList()
        assertThat(standard).hasAttribute("aria-selected", "true")
        assertThat(card).containsText("Standard tickets cap time")
        page.locator("#experience-variant-default").clickComposeInMainList()
        val march = page.locator("#experience-month-3")
        val april = page.locator("#experience-month-4")
        march.clickComposeInMainList()
        assertThat(march).hasAttribute("aria-selected", "true")
        april.clickComposeInMainList()
        assertThat(april).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#experience-optimizer-timing-title")).containsText("Recommended month")
        assertThat(page.locator("#experience-season-chart")).hasCount(0)
        frameGroupOrChild(page.locator("#experience-optimizer-content"), chart, phone)
    }

    /** Allow the real Compose canvas to catch up with its semantic mirror after
     * an accordion or selected variant changes height. On phones keep a full
     * touch-target's clearance from the usable bottom, not just its center.
     */
    private fun clickSettledExperienceControl(target: Locator, phone: Boolean, horizontalFraction: Double = 0.5) {
        val bottomInset = if (phone) {
            (requireNotNull(page.viewportSize()).height - phoneUsableBottom()).coerceAtLeast(0.0) + 48.0
        } else 0.0
        target.clickComposeInMainList(horizontalFraction = horizontalFraction,
            browserBottomInset = bottomInset, minimumStableMillis = 350L)
    }

    private fun assertSourcesClosed() {
        assertThat(page.locator("#place-experience-sources")).hasCount(0)
        assertThat(page.locator("#place-experience-sources-toggle")).containsText("Show sources")
    }

    private fun closeOptimizerAndOpenFit(phone: Boolean = false) {
        assertSourcesClosed()
        val arena = page.locator("#experience-variant-arena")
        clickSettledExperienceControl(arena, phone)
        assertThat(arena).hasAttribute("aria-selected", "true")
        clickSettledExperienceControl(page.locator("#experience-optimizer-toggle"), phone, horizontalFraction = 0.94)
        assertThat(page.locator("#experience-optimizer-season-chart")).hasCount(0)
        assertThat(page.locator("#experience-season-chart")).isVisible()
        val toggle = page.locator("#experience-fit-toggle")
        clickSettledExperienceControl(toggle, phone, horizontalFraction = 0.94)
        assertThat(arena).isVisible()
        assertThat(page.locator("#experience-fit-constraints-toggle")).hasCount(0)
        assertThat(page.locator("#experience-admission-budget")).hasCount(0)
        val overview = page.locator("#experience-variant-default")
        clickSettledExperienceControl(overview, phone)
        assertThat(overview).hasAttribute("aria-selected", "true")
        assertSourcesClosed()

        // Each physical click must actually select its intended interest before
        // measuring the next one. An accidental disclosure click must fail here,
        // not be silently repaired later while collecting Notes screenshots.
        for (id in listOf("experience-interest-spectacle_first", "experience-interest-calm_atmosphere")) {
            val interest = page.locator("#" + id)
            assertThat(interest).hasAttribute("aria-selected", "false")
            clickSettledExperienceControl(interest, phone)
            assertThat(interest).hasAttribute("aria-selected", "true")
            assertSourcesClosed()
        }
        assertThat(page.locator("#experience-interest-spectacle_first")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#experience-interest-calm_atmosphere")).hasAttribute("aria-selected", "true")
        toggle.scrollComposeInMainList(minimumStableMillis = 350L)
    }

    private fun closeFitAndVerifyNotesAndSources(phone: Boolean = false) {
        // The budget control is already absent for this unrated guide. Wait for
        // a real previously visible Fit control to disappear before targeting
        // the next disclosure; collapsing Fit shifts the entire notes row.
        val interest = page.locator("#experience-interest-spectacle_first")
        assertThat(interest).isVisible()
        assertThat(interest).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#experience-interest-calm_atmosphere")).hasAttribute("aria-selected", "true")
        val fit = page.locator("#experience-fit-toggle")
        clickSettledExperienceControl(fit, phone, horizontalFraction = 0.94)
        assertThat(interest).hasCount(0)
        assertThat(page.locator("#experience-admission-budget")).hasCount(0)
        assertThat(fit).containsText("2")
        assertSourcesClosed()

        val notes = page.locator("#place-experience-notes-toggle")
        val proTip = page.locator("#place-experience-pro-tip")
        assertThat(proTip).hasCount(0)
        frameEvidence(notes, phone)
        clickSettledExperienceControl(notes, phone, horizontalFraction = 0.94)
        assertThat(proTip).isVisible()

        val sourcesToggle = page.locator("#place-experience-sources-toggle")
        val sources = page.locator("#place-experience-sources")
        assertSourcesClosed()
        frameEvidence(sourcesToggle, phone)
        clickSettledExperienceControl(sourcesToggle, phone, horizontalFraction = 0.94)
        assertThat(sources).isVisible()
        assertThat(sources).containsText("colosseo.it")
        assertThat(sourcesToggle).containsText("Hide sources")
        frameEvidence(sourcesToggle, phone)
    }

    private fun openRatedFit(phone: Boolean = false, captureDialog: () -> Unit) {
        // Exact canonical Eiffel Tower, not an editorial candidate or a synthetic score.
        page.navigate("$webBaseUrl/#/explore/e2a21283-f9b7-26e7-864c-b426d39a2a7e")
        assertThat(page.locator("#entity-name")).hasText("Eiffel Tower")
        assertThat(page.locator("#place-experience-card")).isVisible()
        val partialAccess = page.locator("#place-experience-factor-partial_step_free_access")
        assertThat(partialAccess).containsText("Step-free access")
        assertThat(partialAccess).containsText("Some areas only")
        assertThat(partialAccess).not().containsText("Moderate")
        val universalBadge = page.locator("#sight-score-ranked-total")
        universalBadge.scrollComposeInMainList()
        assertThat(universalBadge).isVisible()
        val universalScoreBefore = requireNotNull(universalBadge.textContent()).trim()
        assertTrue(universalScoreBefore.isNotEmpty())
        val toggle = page.locator("#experience-fit-toggle")
        assertThat(toggle).containsText("2")
        toggle.clickComposeInMainList()
        val gauge = page.locator("#experience-personal-fit-gauge")
        assertThat(gauge).isVisible()
        assertThat(toggle).containsText("Personal travel fit")
        val contributions = page.locator("#experience-personal-fit-contributions")
        assertThat(contributions).containsText("WOW")
        assertThat(contributions).containsText("%")
        val grid = page.locator("#experience-interest-grid")
        frameEvidence(grid, phone)
        val time120 = page.locator("#experience-fit-time-120")
        time120.scrollComposeInMainList()
        time120.clickComposeInMainList()
        assertThat(time120).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#experience-fit-time-status")).containsText("May exceed your limit")
        // Currency is configured globally in Settings rather than per place.
        assertThat(page.locator("#experience-fit-currency-hint")).containsText("Set currency in Settings")
        assertThat(page.locator("#experience-fit-currency-usd")).hasCount(0)
        // Reload and verify interests + time default persist.
        page.reload()
        assertThat(page.locator("#entity-name")).hasText("Eiffel Tower")
        val reloadedToggle = page.locator("#experience-fit-toggle")
        reloadedToggle.scrollComposeInMainList()
        assertThat(reloadedToggle).containsText("3")
        // The visible personal fit action must open the dialog without changing the rank badge.
        val detailFit = page.locator("#sight-score-personal-fit")
        detailFit.scrollComposeInMainList()
        assertThat(universalBadge).hasText(universalScoreBefore)
        detailFit.clickComposeInMainList()
        assertThat(page.locator("#personal-fit-detail-dialog")).isVisible()
        page.locator("#personal-fit-dialog-settings-link").clickCompose(requireWholeBounds = true)
        // Configure global preferred currency + default budget through the real Settings link.
        page.waitForURL("**/#/settings/personal-fit")
        assertThat(page.locator("#settings-detail-personal-fit")).isVisible()
        // Full-screen Settings owns its own scroll pane (not the Explore main list).
        val currency = page.locator("#ts-field-currency")
        currency.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val usd = page.locator("#ts-currency-USD")
        usd.scrollComposeIntoView(bottomInset = 32.0)
        usd.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(currency).containsText("USD")
        val saveProfile = page.locator("#ts-save")
        saveProfile.scrollComposeIntoView(bottomInset = 32.0)
        saveProfile.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(page.locator("#traveller-settings-section")).containsText("✓ Saved")
        val budget = page.locator("#settings-fit-budget-30")
        budget.scrollComposeIntoView(bottomInset = 32.0)
        assertThat(budget).hasAttribute("aria-label", "30 USD")
        assertThat(budget).isEnabled()
        budget.clickCompose(requireWholeBounds = true)
        assertThat(budget).hasAttribute("aria-selected", "true")
        // Return to Eiffel Tower and confirm Settings currency/budget apply globally.
        page.navigate("$webBaseUrl/#/explore/e2a21283-f9b7-26e7-864c-b426d39a2a7e")
        assertThat(page.locator("#entity-name")).hasText("Eiffel Tower")
        val updatedToggle = page.locator("#experience-fit-toggle")
        updatedToggle.scrollComposeInMainList()
        assertThat(updatedToggle).containsText("4")
        updatedToggle.clickComposeInMainList()
        assertThat(page.locator("#experience-fit-time-120")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#experience-fit-budget-30")).hasAttribute("aria-selected", "true")
        // Eiffel Tower has no verified admission price, so USD honestly reports unknown.
        assertThat(page.locator("#experience-fit-budget-status")).containsText("Not enough verified data")
        universalBadge.scrollComposeInMainList()
        assertThat(universalBadge).hasText(universalScoreBefore)
        detailFit.scrollComposeInMainList()
        detailFit.clickComposeInMainList()
        val dialog = page.locator("#personal-fit-detail-dialog")
        assertThat(dialog).isVisible()
        assertThat(page.locator("#personal-fit-universal-score")).containsText("Universal score")
        assertThat(page.locator("#personal-fit-universal-score")).containsText(universalScoreBefore)
        captureDialog()
        val changedPreset = dialog.locator("#experience-interest-rare_and_unique")
        val wasSelected = requireNotNull(changedPreset.getAttribute("aria-selected"))
        assertTrue(wasSelected == "true" || wasSelected == "false")
        changedPreset.clickCompose(requireWholeBounds = true)
        assertThat(changedPreset).hasAttribute("aria-selected", if (wasSelected == "true") "false" else "true")
        page.locator("#personal-fit-dialog-done").clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        // The numeric disclosure badge is intentionally shown only when collapsed.
        // Confirm both the count and the live, shared preference after reopening.
        fun verifyCountAndReopen(expected: String) {
            val fitContent = page.locator("#experience-fit-content")
            // Click the visible chevron once, away from selectable text on Web.
            updatedToggle.clickComposeInMainList(horizontalFraction = 0.94, minimumStableMillis = 350L)
            assertThat(fitContent).hasCount(0)
            assertThat(updatedToggle).containsText(expected)
            updatedToggle.clickComposeInMainList(horizontalFraction = 0.94, minimumStableMillis = 350L)
            assertThat(fitContent).isVisible()
        }
        verifyCountAndReopen(if (wasSelected == "true") "3" else "5")
        val planningPreset = grid.locator("#experience-interest-rare_and_unique")
        assertThat(planningPreset).hasAttribute("aria-selected", if (wasSelected == "true") "false" else "true")
        planningPreset.scrollComposeInMainList()
        planningPreset.clickComposeInMainList()
        assertThat(planningPreset).hasAttribute("aria-selected", wasSelected)
        verifyCountAndReopen("4")
        assertThat(universalBadge).hasText(universalScoreBefore)
        grid.scrollComposeInMainList()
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
        frameGroupOrChild(page.locator("#experience-fit-summary"), gauge, phone)
    }

    /** Crop-safe calendar disclosure: observe both live boxes in one browser call.
     * Separate Playwright selector/box hops can each stall for seconds on a busy runner;
     * the browser itself can still observe continuous geometry across animation frames.
     */
    private fun clickSettledCalendarToggle(toggle: Locator, bottomInset: Double) {
        val list = page.locator("#main-scroll-list")
        val both = toggle.or(list)
        val deadline = System.nanoTime() + java.time.Duration.ofSeconds(25).toNanos()
        var last: List<*> = emptyList<Any>()
        var previousWheelY: Double? = null
        var wheelAttempts = 0
        while (System.nanoTime() < deadline) {
            last = both.evaluateAll(
                """async (nodes, args) => {
                    const target = nodes.filter(n => n.id === 'experience-wow-calendar-toggle');
                    const pane = nodes.filter(n => n.id === 'main-scroll-list');
                    if (target.length !== 1 || pane.length !== 1) return ['pending'];
                    function read() {
                        if (!target[0].isConnected || !pane[0].isConnected ||
                            target[0].getAttribute('aria-disabled') === 'true') return null;
                        const t = target[0].getBoundingClientRect(), p = pane[0].getBoundingClientRect();
                        const top = p.y + 8, bottom = Math.min(p.bottom - 8, innerHeight - args.bottomInset);
                        return {t, p, top, bottom, inside: t.width > 0 && t.height >= 47 &&
                            t.y >= top && t.bottom <= bottom && t.x >= Math.max(0, p.x) &&
                            t.right <= Math.min(innerWidth, p.right)};
                    }
                    const frame = () => new Promise(resolve => requestAnimationFrame(resolve));
                    // After a real wheel, allow Compose to react before recalculating the delta.
                    const motionDeadline = performance.now() + 650;
                    let current = read();
                    while (current && args.previousY != null && !current.inside &&
                        Math.abs(current.t.y - args.previousY) < 1 && performance.now() < motionDeadline) {
                        await frame(); current = read();
                    }
                    if (!current) return ['pending'];
                    const box = s => [s.t.x, s.t.y, s.t.width, s.t.height, s.p.x, s.p.y, s.p.width, s.p.height];
                    if (!current.inside) return ['scroll', ...box(current), current.top, current.bottom];
                    let anchor = box(current), since = performance.now(), samples = 1;
                    const settleDeadline = performance.now() + 4000;
                    while (performance.now() < settleDeadline) {
                        await frame(); current = read();
                        if (!current) return ['pending'];
                        if (!current.inside) return ['scroll', ...box(current), current.top, current.bottom];
                        const next = box(current);
                        if (!next.every((v, i) => Math.abs(v - anchor[i]) < 1)) {
                            anchor = next; since = performance.now(); samples = 1;
                        } else {
                            samples++;
                            if (samples >= 4 && performance.now() - since >= 350) return ['ready', ...next];
                        }
                    }
                    return ['pending'];
                }""", mapOf("bottomInset" to bottomInset, "previousY" to previousWheelY),
            ) as List<*>
            val state = last.first()
            fun number(index: Int) = (last[index] as Number).toDouble()
            if (state == "ready") {
                val x = number(1); val y = number(2); val width = number(3); val height = number(4)
                // Click the actual painted title, not a stale semantic center. One real click only.
                page.mouse().move(x + 60.0, y + height / 2)
                val remaining = (deadline - System.nanoTime()) / 1_000_000.0
                if (remaining <= 0.0) break
                val current = both.evaluateAll("""nodes => {
                    const t=nodes.filter(n=>n.id==='experience-wow-calendar-toggle'), p=nodes.filter(n=>n.id==='main-scroll-list');
                    if(t.length!==1||p.length!==1||!t[0].isConnected||!p[0].isConnected||t[0].getAttribute('aria-disabled')==='true')return [];
                    const a=t[0].getBoundingClientRect(),b=p[0].getBoundingClientRect();
                    return [a.x,a.y,a.width,a.height,b.x,b.y,b.width,b.height];
                }""") as List<*>
                if (current.size != 8 || current.indices.any { kotlin.math.abs((current[it] as Number).toDouble() - number(it+1)) >= 1.0 }) continue
                if (System.nanoTime() >= deadline) break
                val finalFrame = page.screenshot(Page.ScreenshotOptions()
                    .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS)
                    .setTimeout(minOf(2500.0, (deadline - System.nanoTime()) / 1_000_000.0)))
                val image = javax.imageio.ImageIO.read(finalFrame.inputStream()) ?: continue
                val crop = completeCssViewportCrop(image, x, y, width, height) ?: continue
                if (!hasPaintedCalendarTitle(crop)) continue
                page.mouse().down()
                page.mouse().up()
                return
            }
            if (state == "scroll") {
                val paneX = number(5)
                val width = number(7)
                val height = number(8)
                val centreY = (number(9) + number(10)) / 2
                val delta = (number(2) + number(4) / 2 - centreY).coerceIn(-height * 0.6, height * 0.6)
                val x = when (wheelAttempts++ % 3) {
                    0 -> paneX + 12
                    1 -> paneX + width - 12
                    else -> paneX + width / 2
                }
                previousWheelY = number(2)
                page.mouse().move(x, centreY)
                page.mouse().wheel(0.0, delta)
            } else {
                page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
            }
        }
        error("Calendar disclosure never settled above navigation: $last")
    }

    private fun hasPaintedCalendarTitle(image: java.awt.image.BufferedImage): Boolean {
        if (image.width < 160 || image.height < 47) return false
        fun near(rgb: Int, expected: Int) = listOf(0, 8, 16).all { shift ->
            kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 12
        }
        val ys = 7 until image.height - 7
        val iconInk = ys.sumOf { y -> (10 until 32).count { x -> near(image.getRGB(x, y), 0x8EA2F3) } }
        val titleInk = ys.sumOf { y -> (35 until 155).count { x -> near(image.getRGB(x, y), 0xE8EBF5) } }
        return iconInk >= 20 && titleInk >= 80
    }

    private fun openCalendar(phone: Boolean = false) {
        // This scenario begins on a fresh page. Clearing the previous hash alone
        // can retain the Compose canvas scroll position after reaching the source links.
        page.navigate("about:blank")
        // Navigate directly to the Collections route to avoid inheriting an intermediate map scroll.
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
        // The mobile main-list semantics can extend behind the fixed navigation.
        // Frame the actual disclosure above the live navigation before the one click.
        val bottomInset = if (phone) {
            val navigation = page.locator("#navigation-explore")
            assertThat(navigation).isVisible()
            val navBounds = checkNotNull(navigation.boundingBox())
            requireNotNull(page.viewportSize()).height - navBounds.y + 8.0
        } else 0.0
        // The collections hub may insert rows as the actual catalogue settles. Require its
        // loaded layout before targeting the calendar; a visible semantics mirror alone is insufficient.
        page.locator("#explore-world-collections-title").waitFor()
        page.locator("#explore-sets-loading").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        val toggle = page.locator("#experience-wow-calendar-toggle")
        val opened = page.locator("#experience-unvisited")
        assertThat(opened).hasCount(0)
        val response = page.waitForResponse({ result -> result.url().endsWith("/api/v1/places/experience-calendar") }) {
            // Compose scroll can remain animated after three consecutive frames on either viewport.
            // Wait for continuous geometric stability, then deliver exactly one real click.
            clickSettledCalendarToggle(toggle, bottomInset)
            assertThat(opened).isVisible()
        }
        assertTrue(response.ok(), "Calendar request failed with HTTP ${response.status()}")
        val calendar = page.locator("#experience-calendar-month-chart")
        assertThat(calendar).isVisible()
        // Exercise an actual selection transition even if the runner's current month is April.
        val march = page.locator("#experience-month-3")
        val april = page.locator("#experience-month-4")
        assertThat(april).containsText(java.util.regex.Pattern.compile("[0-9]"))
        if (phone) march.clickComposeInMainList(browserBottomInset = bottomInset)
        else clickPaintedCalendarMonth(march, bottomInset)
        assertThat(march).hasAttribute("aria-selected", "true")
        if (phone) april.clickComposeInMainList(browserBottomInset = bottomInset)
        else clickPaintedCalendarMonth(april, bottomInset)
        assertThat(april).hasAttribute("aria-selected", "true")
        assertThat(march).not().hasAttribute("aria-selected", "true")
        frameEvidence(calendar, phone)
    }

    private fun clickPaintedCalendarMonth(month: Locator, bottomInset: Double) {
        month.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L, gutterOnly = true)
        // If the semantics mirror is displaced while the canvas remains still, a real gutter
        // scroll refreshes it. Never scroll after a click or retry an already delivered selection.
        val initial = checkNotNull(month.boundingBox())
        val crop = javax.imageio.ImageIO.read(page.screenshot(Page.ScreenshotOptions()
            .setClip(initial.x, initial.y, initial.width, initial.height)).inputStream())
        if (!hasPaintedCalendarMonthTile(crop)) {
            month.advancePaintedList(96.0)
            month.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L, gutterOnly = true)
        }
        val target = month.requireStablePaintedBounds(browserBottomInset = bottomInset, verticalInset = 0.0,
            reframeOnShift = true, allowStableNotice = true, paintReady = ::hasPaintedCalendarMonthTile)
        check(month.isEnabled()) { "Calendar month must be enabled before the real click" }
        page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0)
    }

    private fun openVerifiedHours(phone: Boolean = false) {
        page.navigate("$webBaseUrl/#/explore/a494e8bb-5f78-b203-ff89-cfa334def8c9")
        val hours = page.locator("#experience-hour-windows")
        assertThat(hours).containsText("09:00–10:00")
        val timed = page.locator("#place-experience-factor-timed_entry_required")
        assertThat(timed).containsText("Yes")
        assertThat(timed).not().containsText("High")
        val access = page.locator("#place-experience-factor-partial_step_free_access")
        assertThat(access).containsText("Step-free access")
        assertThat(access).containsText("Some areas only")
        assertThat(access).hasAttribute("aria-label", "Step-free access: Some areas only")
        assertThat(access).not().containsText("Moderate")
        assertThat(page.locator("#place-experience-timing")).containsText("60–90 min")
        frameEvidence(hours, phone)
    }

    private fun openColosseumAndVerifyGuide() {
        openPlace("Colosseum", "colosseum")
        assertThat(page.locator("#experience-season-chart")).isVisible()
        assertThat(page.locator("#experience-daypart-chart")).containsText("At opening")
        assertThat(page.locator("#experience-solar-arc")).isVisible()
        assertThat(page.locator("#experience-daypart-pointer")).isVisible()
        assertThat(page.locator("#experience-solar-phase-opening")).isVisible()
        assertThat(page.locator("#place-experience-reliability")).containsText("Consistent")
        assertThat(page.locator("#experience-season-month-4")).isVisible()
        val price = page.locator("#place-experience-price-tier")
        assertThat(price).isVisible()
        assertThat(price).containsText("$19.50")
        assertThat(page.locator("#place-experience-timing")).isVisible()
    }

    private fun openPlace(search: String, key: String) {
        page.navigate(webBaseUrl)
        // The guide needs a real Explore navigation control, not the optional first-run hero wrapper.
        page.locator("#navigation-explore").waitFor()
        if (java.net.URI.create(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        page.locator("#navigation-explore").clickCompose(minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/explore") }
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

    @Test
    @Tag("smoke")
    fun `visit destination score and sunlight on wide`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/22f15065-3bc4-97bd-2b76-040f298ada45")
        page.locator("#entity-mark-visited").clickComposeInMainList()
        val choice = page.locator("#entity-visit-choice")
        assertThat(choice).containsText("Lower Antelope Canyon")
        frameEvidence(choice, phone = false)
        captureEvidence("sight-visit-choice-wide")
        page.locator("#entity-visit-parts").getByText("Upper Antelope Canyon").clickComposeInMainList()
        assertThat(page.locator("#entity-hero-score")).containsText("8.2")
        val radar = page.locator("#sight-score-radar")
        assertThat(radar).isVisible()
        frameGroupOrChild(page.locator("#sight-score-profile"), radar, phone = false)
        captureEvidence("sight-score-detail-wide")
        expandPublicExplanation(phone = false)
        captureEvidence("score-explanation-wide", stable = true)
        page.navigate("$webBaseUrl/#/explore/e2a21283-f9b7-26e7-864c-b426d39a2a7e")
        assertThat(page.locator("#experience-solar-arc")).isVisible()
        assertThat(page.locator("#experience-daypart-pointer")).isVisible()
        assertThat(page.locator("#experience-solar-phase-golden_hour")).isVisible()
        frameEvidence(page.locator("#experience-daypart-chart"), phone = false)
        captureEvidence("place-experience-sun-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `visit destination score and sunlight on phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore/22f15065-3bc4-97bd-2b76-040f298ada45")
        page.locator("#entity-mark-visited").clickComposeInMainList()
        val choice = page.locator("#entity-visit-choice")
        assertThat(choice).containsText("Lower Antelope Canyon")
        frameEvidence(choice, phone = true)
        captureEvidence("sight-visit-choice-phone")
        page.locator("#entity-visit-parts").getByText("Upper Antelope Canyon").clickComposeInMainList()
        assertThat(page.locator("#entity-hero-score")).containsText("8.2")
        val radar = page.locator("#sight-score-radar")
        assertThat(radar).isVisible()
        frameGroupOrChild(page.locator("#sight-score-profile"), radar, phone = true)
        captureEvidence("sight-score-detail-phone")
        expandPublicExplanation(phone = true)
        captureEvidence("score-explanation-phone", stable = true)
        page.navigate("$webBaseUrl/#/explore/e2a21283-f9b7-26e7-864c-b426d39a2a7e")
        assertThat(page.locator("#experience-solar-arc")).isVisible()
        assertThat(page.locator("#experience-daypart-pointer")).isVisible()
        assertThat(page.locator("#experience-solar-phase-golden_hour")).isVisible()
        frameEvidence(page.locator("#experience-daypart-chart"), phone = true)
        captureEvidence("place-experience-sun-phone")
    }

    @Test
    @Tag("smoke")
    fun `achievement checklist shows prep hint for high-severity conditions and scrolls to plan your visit`() = withFailureArtifact {
        openColosseumAndVerifyPrepHint(phone = false)
        captureEvidence("sightach-prep-hint-wide")
        clickPrepHintAndVerifyScroll(phone = false)
        openMatterhornAndVerifyNoPrepHint(phone = false)
        captureEvidence("sightach-no-prep-hint-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone achievement checklist shows prep hint above navigation`() = withFailureArtifact {
        openColosseumAndVerifyPrepHint(phone = true)
        captureEvidence("sightach-prep-hint-phone")
        clickPrepHintAndVerifyScroll(phone = true)
        openMatterhornAndVerifyNoPrepHint(phone = true)
        captureEvidence("sightach-no-prep-hint-phone")
    }

    private fun openColosseumAndVerifyPrepHint(phone: Boolean) {
        page.navigate("$webBaseUrl/#/explore/a1a0a188-efdc-6a1d-2abe-b9980c45fb1c")
        page.locator("#place-experience-card").waitFor()
        val hint = page.locator("#sightach-prep-hint")
        hint.waitFor()
        assertThat(hint).containsText("Booking demand")
        assertThat(hint).containsText("Plan your visit")
        frameEvidence(hint, phone)
    }

    private fun clickPrepHintAndVerifyScroll(phone: Boolean) {
        val hint = page.locator("#sightach-prep-hint")
        val bottomInset = if (phone) {
            assertThat(page.locator("#navigation-explore")).hasCount(0)
            assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
            val viewportHeight = requireNotNull(page.viewportSize()).height.toDouble()
            val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            assertTrue(list.y + list.height >= viewportHeight - 8.0, "Phone detail must reclaim navigation space: $list")
            viewportHeight - phoneUsableBottom() + 8.0
        } else 0.0
        hint.clickComposeInMainList(browserBottomInset = bottomInset)
        val card = page.locator("#place-experience-card")
        page.waitForCondition {
            val box = card.boundingBox()
            val viewport = page.viewportSize()
            val list = page.locator("#main-scroll-list").boundingBox()
            box != null && viewport != null && list != null &&
                box.y < minOf(viewport.height.toDouble(), list.y + list.height) &&
                box.y + box.height > maxOf(0.0, list.y)
        }
    }

    private fun openMatterhornAndVerifyNoPrepHint(phone: Boolean) {
        page.navigate("about:blank")
        page.navigate("$webBaseUrl/#/explore/d6347f0c-a9dc-8e1b-dc49-837ce4a3035e")
        page.locator("#place-experience-card").waitFor()
        page.locator("#sight-score-radar").waitFor()
        val checklist = page.locator("#sightach-checklist")
        checklist.waitFor()
        // The negative fixture must have a loaded checklist, not a particular editorial milestone slug.
        val progress = page.locator("#sightach-progress")
        progress.waitFor()
        val firstConfirm = page.locator("[id^='sightach-confirm-']").first()
        firstConfirm.waitFor()
        frameEvidence(firstConfirm, phone)
        assertThat(page.locator("#sightach-load-failed")).hasCount(0)
        assertThat(page.locator("#sightach-prep-hint")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `smart alternatives chips navigate to canonical place and hide when empty`() = withFailureArtifact {
        verifySmartAlternatives(phone = false) {
            captureEvidence("place-experience-alternatives-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `smart alternatives chips wrap cleanly on phone`() = withFailureArtifact {
        verifySmartAlternatives(phone = true) {
            captureEvidence("place-experience-alternatives-phone")
        }
    }

    private fun verifySmartAlternatives(phone: Boolean, capture: () -> Unit) {
        val eiffelId = "e2a21283-f9b7-26e7-864c-b426d39a2a7e"
        val tajId = "a494e8bb-5f78-b203-ff89-cfa334def8c9"
        val colosseumId = "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c"
        page.route("**/api/v1/places/*/experience") { route ->
            if (!route.request().url().contains(colosseumId)) {
                route.fallback()
                return@route
            }
            val real = route.fetch()
            val json = JsonParser.parseString(real.text()).asJsonObject
            val alternatives = com.google.gson.JsonArray().apply {
                add(com.google.gson.JsonObject().apply {
                    addProperty("targetAttractionId", eiffelId)
                    addProperty("targetName", "Eiffel Tower")
                    addProperty("reason", "EASIER_BOOKING")
                    addProperty("note", "Same-day tickets available")
                    add("sourceUrls", com.google.gson.JsonArray().apply { add("https://www.toureiffel.paris/en") })
                    addProperty("verifiedOn", "2026-12-01")
                    addProperty("stale", false)
                })
                add(com.google.gson.JsonObject().apply {
                    addProperty("targetAttractionId", tajId)
                    addProperty("targetName", "Taj Mahal")
                    addProperty("reason", "LOWER_CROWDS")
                    addProperty("note", "Quiet at sunrise")
                    add("sourceUrls", com.google.gson.JsonArray().apply { add("https://www.tajmahal.gov.in/") })
                    addProperty("verifiedOn", "2026-12-01")
                    addProperty("stale", false)
                })
            }
            json.add("alternatives", alternatives)
            route.fulfill(
                com.microsoft.playwright.Route.FulfillOptions()
                    .setResponse(real)
                    .setBody(json.toString()),
            )
        }
        try {
            page.navigate("$webBaseUrl/#/explore/$colosseumId")
            val section = page.locator("#place-experience-alternatives")
            section.waitFor()
            frameEvidence(section, phone)
            val eiffelChip = page.locator("#place-experience-alternative-$eiffelId")
            val tajChip = page.locator("#place-experience-alternative-$tajId")
            assertThat(eiffelChip).isVisible()
            assertThat(eiffelChip).containsText("Eiffel Tower")
            assertThat(eiffelChip).containsText("Easier booking")
            assertThat(eiffelChip).containsText("Same-day tickets available")
            assertThat(tajChip).isVisible()
            val viewportWidth = requireNotNull(page.viewportSize()).width.toDouble()
            val eiffelBox = checkNotNull(eiffelChip.boundingBox())
            val tajBox = checkNotNull(tajChip.boundingBox())
            assertTrue(eiffelBox.height >= 47.5, "Expected >= 48dp touch height, got ${eiffelBox.height}")
            assertTrue(tajBox.height >= 47.5, "Expected >= 48dp touch height, got ${tajBox.height}")
            assertTrue(eiffelBox.x + eiffelBox.width <= viewportWidth + 1.0)
            assertTrue(tajBox.x + tajBox.width <= viewportWidth + 1.0)
            assertTrue(kotlin.math.abs(eiffelBox.width - tajBox.width) <= 2.0, "Alternative cards use equal responsive widths")
            if (phone) {
                assertTrue(kotlin.math.abs(eiffelBox.x - tajBox.x) <= 2.0)
                assertTrue(tajBox.y >= eiffelBox.y + eiffelBox.height - 1.0)
            } else {
                assertTrue(kotlin.math.abs(eiffelBox.y - tajBox.y) <= 2.0)
                assertTrue(tajBox.x >= eiffelBox.x + eiffelBox.width - 1.0)
            }
            capture()
            val eiffelDetailResponse = page.waitForResponse(
                { it.url().endsWith("/api/v1/places/$eiffelId/experience") && it.request().method() == "GET" },
                { eiffelChip.clickComposeInMainList() },
            )
            assertTrue(eiffelDetailResponse.ok(), "Expected 200 experience guide for $eiffelId, got ${eiffelDetailResponse.status()}")
            page.waitForCondition { page.url().endsWith("#/explore/$eiffelId") }
            assertThat(page.locator("#entity-name")).hasText("Eiffel Tower")
            assertThat(page.locator("#place-experience-card")).isVisible()
            assertThat(page.locator("#place-experience-alternatives")).hasCount(0)
        } finally {
            page.unroute("**/api/v1/places/*/experience")
        }
    }
}
