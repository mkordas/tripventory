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
        page.locator("[id='flight-item-$flightId']").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/flights/$flightId") }
        page.locator("#flight-detail-header").waitFor()

        assertEquals(0, page.locator("#main-bottom-navigation").count(), "Mobile flight detail must hide bottom navigation")
        assertEquals(0, page.locator("#global-action-dock").count(), "Mobile flight detail must leave no empty FAB dock")
        assertEquals(0, page.locator("#global-quick-capture").count(), "Mobile flight detail must suppress global Quick Capture")
        assertEquals(0, page.locator("#navigation-options").count(), "Mobile flight detail must suppress global Settings gear")
        val flightBack = checkNotNull(page.locator("#flight-detail-back").boundingBox())
        val flightHero = checkNotNull(page.locator("#flight-detail-header").boundingBox())
        val flightList = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        assertTrue(flightBack.height >= 47.5, "Flight detail back button must meet 48 dp target: $flightBack")
        assertTrue(flightHero.y <= 96.0, "Flight hero should start near the top of the first viewport: $flightHero")
        assertTrue(flightList.y + flightList.height >= 836.0, "Flight detail scroll list must reclaim bottom navigation height: $flightList")

        page.locator("#flight-detail-back").clickCompose()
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
        val placeBack = checkNotNull(page.locator("#entity-back").boundingBox())
        val placeCard = checkNotNull(page.locator("#entity-card").boundingBox())
        val placeList = checkNotNull(page.locator("#main-scroll-list").boundingBox())
        assertTrue(placeBack.height >= 47.5, "Place detail back button must meet 48 dp target: $placeBack")
        assertTrue(placeCard.y <= 96.0, "Place card should start near the top of the first viewport: $placeCard")
        assertTrue(placeList.y + placeList.height >= 732.0, "Place detail scroll list must reclaim bottom navigation height: $placeList")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 360)

        page.locator("#entity-back").clickCompose()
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
}
