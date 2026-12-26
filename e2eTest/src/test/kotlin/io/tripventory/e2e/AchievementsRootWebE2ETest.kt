package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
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
        verifyAirlineCabinet(touch = true)
        captureEvidence("achievements-airlines-phone", stable = true)
        verifyTravelPatternCabinet(touch = true)
        captureEvidence("achievements-patterns-phone", stable = true)
        verifyAircraftCabinet(touch = true, capture50 = { captureEvidence("achievements-cabin-50-phone", stable = true) }, capture5 = { captureEvidence("achievements-cabin-5-phone", stable = true) }, captureDetail50 = { captureEvidence("achievements-cabin-detail-50-phone", stable = true) })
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
        verifyAircraftCabinet(touch = false, capture50 = { captureEvidence("achievements-cabin-50-wide", stable = true) }, capture5 = { captureEvidence("achievements-cabin-5-wide", stable = true) }, captureDetail50 = { captureEvidence("achievements-cabin-detail-50-wide", stable = true) })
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

    private fun verifyAircraftCabinet(touch: Boolean, capture50: () -> Unit, capture5: () -> Unit, captureDetail50: () -> Unit) {
        val cabinet = page.locator("#trophy-cabinet")
        val aircraft = cabinet.locator("#cabinet-domain-aircraft")
        cabinet.locator("#cabinet-filter-all").scrollComposeInMainList()
        if (touch) {
            revealDomainOnPhone(aircraft)
            aircraft.tapComposeInMainList()
        } else aircraft.clickComposeInMainList()
        assertThat(aircraft).hasAttribute("aria-selected", "true")
        val nav = if (touch) checkNotNull(page.locator("#navigation-achievements").boundingBox()) else null
        val inset = nav?.let { requireNotNull(page.viewportSize()).height - it.y + 8.0 } ?: 0.0
        for ((seats, tier, title) in listOf(
            Triple(100, "uncommon", "Regional Flyer"),
            Triple(50, "rare", "Small Cabin"),
            Triple(25, "epic", "Intimate Skies"),
            Triple(15, "legendary", "Flying Minibus"),
            Triple(5, "mythic", "Pocket Wings"),
        )) {
            val card = cabinet.locator("#trophy-cabin_under_$seats-$tier")
            card.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
            assertThat(card).containsText(title)
            assertThat(cabinet.locator("#trophy-art-cabin_under_$seats")).isVisible()
            if (seats == 50 || seats == 5) {
                val bounds = checkNotNull(card.boundingBox())
                val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
                check(bounds.y >= list.y && bounds.y + bounds.height <= minOf(list.y + list.height, nav?.y ?: Double.MAX_VALUE))
                if (seats == 50) capture50() else capture5()
            }
            val action = card.locator("[id^='trophy-open-']")
            assertThat(action).hasAttribute("role", "button")
            if (touch) action.tapComposeInMainList() else action.clickComposeInMainList(minimumStableMillis = 350L)
            val dialog = page.locator("#trophy-detail-dialog")
            assertThat(dialog).isVisible()
            assertThat(dialog.locator("#trophy-detail-title")).containsText(title)
            assertThat(dialog.locator("#trophy-progress-unit")).containsText("Flights")
            val how = dialog.locator("#trophy-detail-how")
            assertThat(how).containsText("fewer than $seats passenger seats")
            assertThat(how).isVisible()
            if (seats == 50) {
                val howBounds = checkNotNull(how.boundingBox())
                val dialogBounds = checkNotNull(dialog.boundingBox())
                check(howBounds.y >= dialogBounds.y && howBounds.y + howBounds.height <= dialogBounds.y + dialogBounds.height)
                captureDetail50()
            }
            val close = dialog.locator("#trophy-detail-close")
            if (touch) close.tapCompose(bottomInset = 0.0) else close.clickCompose(requireWholeBounds = true)
            assertThat(dialog).hasCount(0)
        }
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

    /** The domain chips form a horizontal Compose scroller, not the vertical main list. */
    private fun revealDomainOnPhone(target: Locator) {
        val width = requireNotNull(page.viewportSize()).width.toDouble()
        val devtools = context.newCDPSession(page)
        try {
            repeat(4) {
                val box = requireNotNull(target.boundingBox())
                if (box.x >= 0.0 && box.x + box.width <= width) return
                val y = box.y + box.height / 2.0
                val from = if (box.x < 0.0) width * 0.15 else width * 0.85
                val to = width - from
                fun dispatch(type: String, x: Double? = null) {
                    devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
                        addProperty("type", type)
                        add("touchPoints", JsonArray().apply {
                            if (x != null) add(JsonObject().apply {
                                addProperty("x", x)
                                addProperty("y", y)
                            })
                        })
                    })
                }
                dispatch("touchStart", from)
                try {
                    for (step in 1..8) {
                        dispatch("touchMove", from + (to - from) * step / 8.0)
                        page.evaluate("() => new Promise(requestAnimationFrame)")
                    }
                } finally {
                    dispatch("touchEnd")
                }
                page.waitForCondition { target.boundingBox()?.let { kotlin.math.abs(it.x - box.x) > 1.0 } == true }
                page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            }
            val box = requireNotNull(target.boundingBox())
            check(box.x >= 0.0 && box.x + box.width <= width) { "Airline domain was never revealed by the horizontal touch gesture" }
        } finally {
            devtools.detach()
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
        val wrapped = root.locator("#wrapped-open")
        assertThat(wrapped).isVisible()
        assertThat(wrapped).hasText("Travel Wrapped")
        val banner = root.locator("#achievements-banner")
        assertThat(banner).containsText("Trophy Points")
        assertThat(banner).containsText("Collection")
        assertThat(banner).containsText("Trophies")
    }
}
