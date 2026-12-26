package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.math.abs

class OverviewAtlasZoomWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("mobile")
    @Tag("touch")
    fun `tapping the Falklands again opens a usable country profile link on a phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/overview")
        dismissFirstAtlasForEmptyAccount()
        val map = page.locator("#country-map-canvas")
        val panel = page.locator("#atlas-country")
        fun tapIslands() {
            map.scrollComposeIntoView(bottomInset = 104.0)
            val bounds = checkNotNull(map.boundingBox())
            page.touchscreen().tap(bounds.x + bounds.width * 0.365, bounds.y + bounds.height * 0.803)
            assertThat(panel.locator("#overview-country-open-profile")).containsText("Falkland")
        }
        tapIslands()
        page.waitForCondition {
            val card = panel.boundingBox() ?: return@waitForCondition false
            card.y >= 0 && card.y + card.height <= checkNotNull(page.viewportSize()).height - 152
        }
        assertThat(panel.locator("#overview-country-population")).containsText("Population")
        assertThat(panel.locator("#overview-country-visitors")).containsText("Visitors a year")
        captureEvidence("country-card-summary-phone", stable = true)
        val affected = panel.locator("#overview-country-definition-which")
        affected.tapCompose(bottomInset = 152.0)
        assertThat(panel.locator("#overview-country-definition-affected")).containsText("Falkland")
        assertThat(panel.locator("#overview-country-definition-include")).isVisible()
        affected.tapCompose(bottomInset = 152.0)
        panel.locator("#overview-country-close").tapCompose(bottomInset = 104.0)
        assertThat(panel).hasCount(0)
        tapIslands()
        val profile = panel.locator("#overview-country-open-profile")
        profile.scrollComposeIntoView(bottomInset = 104.0)
        val link = checkNotNull(profile.boundingBox())
        assertTrue(link.y >= 0 && link.y + link.height <= checkNotNull(page.viewportSize()).height - 104)
        profile.tapCompose(bottomInset = 104.0)
        assertThat(page.locator("#country-profile-screen")).containsText("Falkland")
        assertTrue(page.url().contains("#/country/FLK"))
    }

    @Test
    @Tag("smoke")
    fun `Overview atlas visibly zooms rather than scrolling the page`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/overview")
        val map = page.locator("#country-map-canvas")
        map.scrollComposeIntoView(bottomInset = 20.0)
        val bounds = checkNotNull(map.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        val left = maxOf(0.0, bounds.x)
        val top = maxOf(0.0, bounds.y)
        val right = minOf(viewport.width.toDouble(), bounds.x + bounds.width)
        val bottom = minOf(viewport.height.toDouble(), bounds.y + bounds.height)
        assertTrue(right - left >= 160 && bottom - top >= 120, "Atlas must be visibly rendered before zoom")
        val clip = Page.ScreenshotOptions().setClip(left, top, right - left, bottom - top)
        page.mouse().move(left + (right - left) * 0.53, top + (bottom - top) * 0.36)
        page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
        val before = page.screenshot(clip)
        captureEvidence("overview-atlas-before-zoom-wide")
        repeat(5) {
            page.mouse().wheel(0.0, -120.0)
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
        }
        val afterBounds = checkNotNull(map.boundingBox())
        assertTrue(abs(afterBounds.x - bounds.x) <= 2 && abs(afterBounds.y - bounds.y) <= 2,
            "The atlas should zoom without scrolling the surrounding page")
        assertTrue(!before.contentEquals(page.screenshot(clip)), "Wheel input must visibly change the atlas")
        captureEvidence("overview-atlas-after-zoom-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `Overview atlas responds to its zoom control on a phone`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/overview")
        val map = page.locator("#country-map-canvas")
        map.scrollComposeIntoView(bottomInset = 96.0)
        val button = page.locator("[aria-label='Zoom in']")
        button.waitFor()
        val bounds = checkNotNull(map.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        val left = maxOf(0.0, bounds.x)
        val top = maxOf(0.0, bounds.y)
        val right = minOf(viewport.width.toDouble(), bounds.x + bounds.width)
        val bottom = minOf(viewport.height.toDouble() - 96, bounds.y + bounds.height)
        assertTrue(right - left >= 160 && bottom - top >= 120, "Atlas must be visible above mobile navigation")
        // Compare only the map interior; showing the zoom-reset control is not enough.
        val clip = Page.ScreenshotOptions().setClip(left + 16, top + 16, right - left - 32, (bottom - top) / 2)
        captureEvidence("overview-atlas-before-zoom-phone", stable = true)
        val before = page.screenshot(clip)
        repeat(2) { button.tapCompose(bottomInset = 96.0) }
        page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
        val afterBounds = checkNotNull(map.boundingBox())
        assertTrue(abs(afterBounds.x - bounds.x) <= 2 && abs(afterBounds.y - bounds.y) <= 2,
            "Tapping zoom must not scroll the surrounding page")
        assertTrue(!before.contentEquals(page.screenshot(clip)), "Tapping zoom must visibly redraw the atlas interior")
        captureEvidence("overview-atlas-after-zoom-phone", stable = true)
    }
}
