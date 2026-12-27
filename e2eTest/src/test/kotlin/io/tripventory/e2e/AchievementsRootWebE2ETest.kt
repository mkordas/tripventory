package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import java.util.regex.Pattern
import org.junit.jupiter.api.Test

/** The Achievements root, captured at phone and wide sizes for the screenshot registry. */
class AchievementsRootWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `achievements root shows its page on a phone`() = withFailureArtifact {
        val blockedTrophies = blockStandaloneTrophyArtwork()
        openLoadedAchievements()
        captureEvidence("achievements-phone")
        page.locator("#global-quick-capture").tapComposeInMainList()
        val sheet = page.locator("#quick-capture-sheet")
        assertThat(sheet).isVisible()
        sheet.locator("#quick-capture-close").tapCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(sheet).hasCount(0)
        verifyAirlineCabinet(touch = true)
        captureEvidence("achievements-airlines-phone", stable = true)
        verifyTravelPatternCabinet(touch = true)
        captureEvidence("achievements-patterns-phone", stable = true)
        verifyAircraftCabinet(
            touch = true,
            capture50 = { captureEvidence("achievements-cabin-50-phone", stable = true) },
            capture5 = { captureEvidence("achievements-cabin-5-phone", stable = true) },
            captureDetail50 = { captureEvidence("achievements-cabin-detail-50-phone", stable = true) },
            captureMaker = { captureEvidence("achievements-airbus-phone", stable = true) },
            captureMakerDetail = { captureEvidence("achievements-boeing-detail-phone", stable = true) },
        )
        assertTrue(blockedTrophies.isEmpty(), "Trophy artwork must never require network: ${blockedTrophies.size} requests")
    }

    @Test
    @Tag("smoke")
    fun `achievements root shows its page on a wide screen`() = withFailureArtifact {
        val blockedTrophies = blockStandaloneTrophyArtwork()
        openLoadedAchievements()
        captureEvidence("achievements-wide")
        verifyAirlineCabinet(touch = false)
        captureEvidence("achievements-airlines-wide", stable = true)
        verifyTravelPatternCabinet(touch = false)
        captureEvidence("achievements-patterns-wide", stable = true)
        verifyAircraftCabinet(
            touch = false,
            capture50 = { captureEvidence("achievements-cabin-50-wide", stable = true) },
            capture5 = { captureEvidence("achievements-cabin-5-wide", stable = true) },
            captureDetail50 = { captureEvidence("achievements-cabin-detail-50-wide", stable = true) },
            captureMaker = { captureEvidence("achievements-airbus-wide", stable = true) },
            captureMakerDetail = { captureEvidence("achievements-boeing-detail-wide", stable = true) },
        )
        assertTrue(blockedTrophies.isEmpty(), "Trophy artwork must never require network: ${blockedTrophies.size} requests")
    }

    /** Deny the standalone artwork resource before entering the real cabinet.
     * API data remains real; only per-trophy resource fetches are unavailable.
     */
    private fun blockStandaloneTrophyArtwork(): List<String> {
        val blocked = mutableListOf<String>()
        context.route(Pattern.compile(".*/trophy_[^/?]+(?:[?].*)?$")) { route ->
            blocked += route.request().url()
            route.abort("internetdisconnected")
        }
        return blocked
    }

    private fun verifyTravelPatternCabinet(touch: Boolean) {
        val cabinet = page.locator("#trophy-cabinet")
        val flights = cabinet.locator("#cabinet-domain-flights")
        if (touch) {
            revealDomainOnPhone(flights)
            flights.tapComposeInMainList()
        } else flights.clickComposeInMainList()
        assertThat(flights).hasAttribute("aria-selected", "true")
        val toggle = cabinet.locator("#cabinet-filters-toggle")
        if (touch) toggle.tapComposeInMainList() else toggle.clickComposeInMainList()
        assertThat(flights).hasCount(0)
        assertThat(cabinet.locator("#cabinet-clear")).isVisible()
        val family = cabinet.locator("#trophy-family-continental_weave")
        val card = family.locator("[id^='trophy-continental_weave-']").first()
        val nav = if (touch) checkNotNull(page.locator("#navigation-achievements").boundingBox()) else null
        val bottomInset = nav?.let { requireNotNull(page.viewportSize()).height - it.y + 8.0 } ?: 0.0
        card.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
        assertThat(card).containsText("Continental Weave")
        assertThat(card).not().containsText("M49")
        assertThat(cabinet.locator("#trophy-family-domestic_window")).hasCount(1)
        assertThat(cabinet.locator("#trophy-family-parallel_paths")).hasCount(1)
        val bounds = checkNotNull(card.boundingBox())
        val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        check(bounds.y >= list.y && bounds.y + bounds.height <= minOf(list.y + list.height, nav?.y ?: Double.MAX_VALUE)) {
            "The complete pattern trophy must be above the fixed navigation before capture"
        }
    }

    private fun verifyAircraftCabinet(
        touch: Boolean,
        capture50: () -> Unit,
        capture5: () -> Unit,
        captureDetail50: () -> Unit,
        captureMaker: () -> Unit,
        captureMakerDetail: () -> Unit,
    ) {
        val cabinet = page.locator("#trophy-cabinet")
        val clear = cabinet.locator("#cabinet-clear")
        if (touch) clear.tapComposeInMainList() else clear.clickComposeInMainList()
        assertThat(clear).hasCount(0)
        val toggle = cabinet.locator("#cabinet-filters-toggle")
        if (touch) toggle.tapComposeInMainList() else toggle.clickComposeInMainList()
        assertThat(cabinet.locator("#cabinet-domain-all")).hasAttribute("aria-selected", "true")
        val aircraft = cabinet.locator("#cabinet-domain-aircraft")
        cabinet.locator("#cabinet-filter-all").scrollComposeInMainList()
        if (touch) {
            revealDomainOnPhone(aircraft)
            aircraft.tapComposeInMainList()
        } else aircraft.clickComposeInMainList()
        assertThat(aircraft).hasAttribute("aria-selected", "true")
        val nav = if (touch) checkNotNull(page.locator("#navigation-achievements").boundingBox()) else null
        val inset = nav?.let { requireNotNull(page.viewportSize()).height - it.y + 8.0 } ?: 0.0
        fun checkTrophy(family: String, tier: String, title: String, requirement: String) {
            val card = cabinet.locator("#trophy-$family-$tier")
            card.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
            assertThat(card).containsText(title)
            assertThat(cabinet.locator("#trophy-art-$family")).isVisible()
            if (family in setOf("cabin_under_50", "cabin_under_5", "first_airbus")) {
                val bounds = checkNotNull(card.boundingBox())
                val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
                check(bounds.y >= list.y && bounds.y + bounds.height <= minOf(list.y + list.height, nav?.y ?: Double.MAX_VALUE))
                when (family) {
                    "first_airbus" -> captureMaker()
                    "cabin_under_50" -> capture50()
                    else -> capture5()
                }
            }
            val action = card.locator("[id^='trophy-open-']")
            assertThat(action).hasAttribute("role", "button")
            if (touch) action.tapComposeInMainList() else action.clickComposeInMainList(minimumStableMillis = 350L)
            val dialog = page.locator("#trophy-detail-dialog")
            assertThat(dialog).isVisible()
            assertThat(dialog.locator("#trophy-detail-title")).containsText(title)
            assertThat(dialog.locator("#trophy-progress-unit")).containsText("Flights")
            val how = dialog.locator("#trophy-detail-how")
            assertThat(how).containsText(requirement)
            assertThat(how).isVisible()
            if (family == "cabin_under_50" || family == "first_boeing") {
                val howBounds = checkNotNull(how.boundingBox())
                val dialogBounds = checkNotNull(dialog.boundingBox())
                check(howBounds.y >= dialogBounds.y && howBounds.y + howBounds.height <= dialogBounds.y + dialogBounds.height)
                if (family == "first_boeing") captureMakerDetail() else captureDetail50()
            }
            val close = dialog.locator("#trophy-detail-close")
            if (touch) close.tapCompose(bottomInset = 0.0) else close.clickCompose(requireWholeBounds = true)
            assertThat(dialog).hasCount(0)
        }
        for ((seats, tier, title) in listOf(
            Triple(100, "uncommon", "Regional Flyer"),
            Triple(50, "rare", "Small Cabin"),
            Triple(25, "epic", "Intimate Skies"),
            Triple(15, "legendary", "Sky Taxi"),
            Triple(5, "mythic", "Pocket Wings"),
        )) {
            checkTrophy("cabin_under_$seats", tier, title, "fewer than $seats passenger seats")
        }
        checkTrophy("first_airbus", "common", "Flying Bus", "first flight on an aircraft made by Airbus")
        checkTrophy("first_boeing", "common", "Boing, Boeing!", "first flight on an aircraft made by Boeing")
    }

    private fun verifyAirlineCabinet(touch: Boolean) {
        val cabinet = page.locator("#trophy-cabinet")
        val toggle = cabinet.locator("#cabinet-filters-toggle")
        if (touch) toggle.tapComposeInMainList() else toggle.clickComposeInMainList()
        val airlineDomain = cabinet.locator("#cabinet-domain-airlines")
        cabinet.locator("#cabinet-domain-all").scrollComposeInMainList()
        if (touch) {
            revealDomainOnPhone(airlineDomain)
            airlineDomain.tapComposeInMainList()
        } else {
            airlineDomain.clickComposeInMainList()
        }
        assertThat(airlineDomain).hasAttribute("aria-selected", "true")
        val passport = cabinet.locator("#trophy-airline_passport-common")
        passport.scrollComposeInMainList()
        assertThat(passport).isVisible()
        val action = passport.locator("[id^='trophy-open-']")
        assertThat(action).hasAttribute("role", "button")
        if (touch) action.tapComposeInMainList() else action.clickComposeInMainList(minimumStableMillis = 350L)
        val dialog = page.locator("#trophy-detail-dialog")
        assertThat(dialog).isVisible()
        assertThat(dialog.locator("#trophy-detail-title")).containsText("Airline passport")
        assertThat(dialog.locator("#trophy-progress-unit")).containsText("Airlines")
        assertThat(dialog.locator("#trophy-detail-how")).isVisible()
        assertThat(dialog.locator("#trophy-detail-milestones")).isVisible()
        val close = dialog.locator("#trophy-detail-close")
        if (touch) close.tapCompose(bottomInset = 0.0) else close.clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        assertThat(cabinet.locator("#trophy-flight_timeline-common")).hasCount(0)
        // Show actual chosen filter and the compact grouped cabinet, not its tail.
        airlineDomain.scrollComposeInMainList()
        assertThat(airlineDomain).hasAttribute("aria-selected", "true")
    }

    /** All domains must wrap within the phone. No sideways gesture to uncover a clipped target. */
    private fun revealDomainOnPhone(target: Locator) {
        target.scrollComposeInMainList(minimumStableMillis = 350L)
        val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        val nav = checkNotNull(page.locator("#navigation-achievements").boundingBox())
        val box = checkNotNull(target.boundingBox())
        check(box.y >= list.y && box.y + box.height <= nav.y) { "Selected filter is obscured" }
        val domains = page.locator("[id^='cabinet-domain-']")
        for (index in 0 until domains.count()) {
            val bounds = checkNotNull(domains.nth(index).boundingBox())
            check(bounds.x >= list.x && bounds.x + bounds.width <= list.x + list.width) {
                "Domain filter $index is clipped horizontally"
            }
        }
    }

    private fun openLoadedAchievements() {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/achievements") },
            { page.navigate("$webBaseUrl/#/achievements") }
        )
        check(response.ok()) { "Achievements API returned HTTP ${response.status()}" }
        val root = page.locator("#achievements-page")
        root.locator("#achievements-tp").waitFor()
        assertThat(page.locator("#global-header #global-quick-capture")).hasCount(1)
        assertThat(page.locator("#global-quick-capture")).hasCount(1)
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        val wrapped = root.locator("#wrapped-open")
        assertThat(wrapped).isVisible()
        assertThat(wrapped).hasText("Travel Wrapped")
        val banner = root.locator("#achievements-banner")
        assertThat(banner).containsText("Trophy Points")
        assertThat(banner).containsText("Collection")
        assertThat(banner).containsText("Trophies")
    }
}
