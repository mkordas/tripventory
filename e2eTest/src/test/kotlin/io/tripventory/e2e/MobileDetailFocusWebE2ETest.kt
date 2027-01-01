package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class MobileDetailFocusWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone flight and place detail reclaim global chrome and restore root navigation on back`() = withFailureArtifact {
        val seededJson = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val flightId = page.evaluate("raw => JSON.parse(raw).id", seededJson) as String

        // 1. Root Flights -> FlightDetail -> Back to Flights at 390 px.
        page.navigate("$webBaseUrl/#/flights")
        assertThat(page.locator("#main-bottom-navigation")).isVisible()
        assertThat(page.locator("#global-quick-capture")).isVisible()
        val row = page.locator("[id='flight-item-$flightId']")
        assertThat(page.locator("#flight-history-total")).containsText("1 flight")
        assertThat(page.locator("#flight-history-first-recorded-legend")).isVisible()
        assertThat(row).containsText("LH1363")
        // The real row can shift when the asynchronous history header settles. The
        // central hit region must still be the actual painted card, not the page below it.
        val rowBounds = row.requireStablePaintedBounds(browserBottomInset = 80.0,
            minimumTargetHeight = 100.0, reframeOnShift = true, paintReady = { image ->
                var matching = 0
                var samples = 0
                for (y in image.height / 2 - 8 until image.height / 2 + 8 step 2) {
                    for (x in image.width / 2 - 12 until image.width / 2 + 12 step 2) {
                        val rgb = image.getRGB(x, y)
                        if (kotlin.math.abs((rgb shr 16 and 255) - 23) <= 5 &&
                            kotlin.math.abs((rgb shr 8 and 255) - 30) <= 5 &&
                            kotlin.math.abs((rgb and 255) - 45) <= 5) matching++
                        samples++
                    }
                }
                samples > 0 && matching * 2 > samples
            })
        check(row.isEnabled()) { "The seeded flight row must be enabled" }
        page.mouse().click(rowBounds.x + rowBounds.width / 2.0, rowBounds.y + rowBounds.height / 2.0)
        page.waitForCondition { page.url().endsWith("#/flights/$flightId") }
        page.locator("#flight-detail-header").waitFor()

        assertEquals(0, page.locator("#main-bottom-navigation").count(), "Mobile flight detail must hide bottom navigation")
        assertEquals(0, page.locator("#global-action-dock").count(), "Mobile flight detail must leave no empty FAB dock")
        assertEquals(0, page.locator("#global-quick-capture").count(), "Mobile flight detail must suppress global Quick Capture")
        assertEquals(0, page.locator("#navigation-options").count(), "Mobile flight detail must suppress global Settings gear")
        awaitCompactHero("flight-detail-back", "flight-detail-header")
        val flightBack = checkNotNull(page.locator("#flight-detail-back").boundingBox())
        val flightHero = checkNotNull(page.locator("#flight-detail-header").boundingBox())
        val flightList = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        assertTrue(flightBack.height >= 47.5, "Flight detail back button must meet 48 dp target: $flightBack")
        assertTrue(flightHero.y <= 97.0 && flightHero.y - (flightBack.y + flightBack.height) <= 9.0,
            "Flight hero y=${flightHero.y}, back bottom=${flightBack.y + flightBack.height}; expected 96 dp top budget and 8 dp gap (one pixel rounding tolerance)")
        assertTrue(flightList.y + flightList.height >= 836.0, "Flight detail scroll list must reclaim bottom navigation height: $flightList")

        // Exercise the real edge of the 48 dp target, not only its center.
        page.mouse().click(flightBack.x + flightBack.width / 2.0, flightBack.y + flightBack.height - 3.0)
        page.waitForCondition { page.url().endsWith("#/flights") }
        assertThat(page.locator("#main-bottom-navigation")).isVisible()

        // 2. Direct link to Place detail at smaller 360 px phone viewport, then Back to Explore.
        page.setViewportSize(360, 740)
        val placeId = "22f15065-3bc4-97bd-2b76-040f298ada45"
        page.navigate("$webBaseUrl/#/explore/$placeId")
        page.locator("#entity-card").waitFor()

        assertEquals(0, page.locator("#main-bottom-navigation").count(), "Mobile place detail must hide bottom navigation")
        assertEquals(0, page.locator("#global-action-dock").count(), "Mobile place detail must leave no empty FAB dock")
        assertEquals(0, page.locator("#global-quick-capture").count(), "Mobile place detail must suppress global Quick Capture")
        assertEquals(0, page.locator("#navigation-options").count(), "Mobile place detail must suppress global Settings gear")
        awaitCompactHero("entity-back", "entity-card")
        val placeBack = checkNotNull(page.locator("#entity-back").boundingBox())
        val placeCard = checkNotNull(page.locator("#entity-card").boundingBox())
        val placeList = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        assertTrue(placeBack.height >= 47.5, "Place detail back button must meet 48 dp target: $placeBack")
        assertTrue(placeCard.y <= 97.0 && placeCard.y - (placeBack.y + placeBack.height) <= 9.0,
            "Place card y=${placeCard.y}, back bottom=${placeBack.y + placeBack.height}; expected 96 dp top budget and 8 dp gap (one pixel rounding tolerance)")
        assertTrue(placeList.y + placeList.height >= 732.0, "Place detail scroll list must reclaim bottom navigation height: $placeList")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 360)

        page.mouse().click(placeBack.x + placeBack.width / 2.0, placeBack.y + placeBack.height - 3.0)
        page.waitForCondition { page.url().endsWith("#/explore") }
        assertThat(page.locator("#main-bottom-navigation")).isVisible()

        // 3. Direct link to Flight detail + local back and browser back/exit.
        page.navigate("$webBaseUrl/#/flights/$flightId")
        page.locator("#flight-detail-header").waitFor()
        assertEquals(0, page.locator("#main-bottom-navigation").count())
        page.locator("#flight-detail-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights") }
        assertThat(page.locator("#main-bottom-navigation")).isVisible()

        // Browser back from direct-linked detail restores root navigation.
        page.navigate("$webBaseUrl/#/flights/$flightId")
        page.locator("#flight-detail-header").waitFor()
        assertEquals(0, page.locator("#main-bottom-navigation").count())
        page.goBack()
        page.waitForCondition { page.url().endsWith("#/flights") }
        assertThat(page.locator("#main-bottom-navigation")).isVisible()
    }
    private fun awaitCompactHero(backTag: String, heroTag: String) {
        // Compose route and font/layout settle asynchronously. The real rendered
        // geometry must satisfy both top budget and adjacent touch-target gap.
        var lastGeometry = "not yet measured"
        try {
            page.waitForCondition {
                val back = page.locator("#$backTag").boundingBox()
                val hero = page.locator("#$heroTag").boundingBox()
                fun bounds(b: com.microsoft.playwright.options.BoundingBox?) =
                    b?.let { "(x=${it.x}, y=${it.y}, width=${it.width}, height=${it.height})" } ?: "missing"
                lastGeometry = "back=${bounds(back)}, hero=${bounds(hero)}"
                back != null && hero != null && back.height >= 47.5 &&
                    hero.y <= 97.0 && hero.y - (back.y + back.height) in -1.0..9.0
            }
        } catch (timeout: com.microsoft.playwright.TimeoutError) {
            throw AssertionError("Compact hero geometry: $lastGeometry", timeout)
        }
    }
}
