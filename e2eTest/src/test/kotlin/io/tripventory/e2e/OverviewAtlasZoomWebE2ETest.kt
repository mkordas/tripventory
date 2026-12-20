package io.tripventory.e2e

import com.microsoft.playwright.Page
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.math.abs

class OverviewAtlasZoomWebE2ETest : WebE2ESupport() {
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
}
