package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import java.net.http.HttpResponse
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.math.abs

class OverviewAtlasZoomWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `tapping the Falklands again opens a usable country profile link on a phone`() = withFailureArtifact {
        // The country definition interaction is independent of empty-account
        // onboarding. As on desktop, one real saved landing provides a painted
        // witness that the canonical country model (including FLK) has arrived.
        openPopulatedAtlas()
        val map = page.locator("#country-map-canvas")
        val panel = page.locator("#atlas-country")
        fun tapIslands() {
            map.scrollComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
            val bounds = map.requireStablePaintedBounds(browserBottomInset = 104.0, verticalInset = 0.0,
                minimumTargetHeight = 120.0, minimumColors = 24, reframeOnShift = true,
                paintReady = ::hasExactVisitedGermanyInk)
            assertTrue(bounds.width >= 160.0, "The atlas must be visibly painted before a country hit")
            // The very same bundled FLK interior point used on desktop;
            // compute the actual physical touch from the final settled frame.
            page.touchscreen().tap(bounds.x + bounds.width * 0.3618587, bounds.y + bounds.height * 0.8026088)
            assertThat(panel.locator("#overview-country-open-profile")).containsText("Falkland")
        }
        tapIslands()
        panel.scrollComposeIntoView(bottomInset = 104.0)
        page.waitForCondition {
            val card = panel.boundingBox() ?: return@waitForCondition false
            val navigation = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
            card.y >= 0 && card.y + card.height <= navigation.y
        }
        assertThat(panel.locator("#overview-country-population")).containsText("Population")
        assertThat(panel.locator("#overview-country-visitors")).containsText("Visitors a year")
        captureEvidence("country-card-summary-phone", stable = true)
        val affected = panel.locator("#overview-country-definition-which")
        affected.tapCompose(bottomInset = 152.0)
        assertThat(panel.locator("#overview-country-definition-affected")).containsText("Falkland")
        assertThat(panel.locator("#overview-country-definition-include")).isVisible()
        // Opening the disclosure should reveal the enlarged docked card itself,
        // not require a separate outer-page scroll just to reach Log visit.
        val controls = listOf("overview-country-definition-affected", "overview-country-definition-include", "overview-mark-visited")
        page.waitForCondition {
            val phoneFrame = panel.boundingBox() ?: return@waitForCondition false
            val navigation = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
            controls.all { tag ->
                val control = panel.locator("#$tag").boundingBox() ?: return@all false
                control.y >= maxOf(0.0, phoneFrame.y) && control.y + control.height <=
                    minOf(phoneFrame.y + phoneFrame.height, navigation.y) &&
                    (tag != "overview-mark-visited" || control.height >= 48.0)
            }
        }
        fun assertDefinitionControls() {
            val phoneFrame = checkNotNull(panel.boundingBox())
            val navigation = checkNotNull(page.locator("#main-bottom-navigation").boundingBox())
            for (tag in controls) {
                val control = checkNotNull(panel.locator("#$tag").boundingBox())
                assertTrue(control.y >= maxOf(0.0, phoneFrame.y) && control.y + control.height <=
                    minOf(phoneFrame.y + phoneFrame.height, navigation.y),
                    "Expanded definition and separate visit action must be visible above navigation: $tag")
                if (tag == "overview-mark-visited") assertTrue(control.height >= 48.0, "Visit action must keep a 48dp target")
            }
        }
        assertDefinitionControls()
        captureEvidence("country-card-definition-phone", stable = true)
        // Scroll the actual bounded list with a physical touch; the card must keep its visit action visible.
        val list = panel.locator("#overview-country-definition-affected")
        val box = checkNotNull(list.boundingBox())
        val cardBeforeScroll = checkNotNull(panel.boundingBox())
        val clip = Page.ScreenshotOptions().setClip(box.x + 4, box.y + 4, box.width - 8, box.height - 8)
        val before = page.screenshot(clip)
        val touch = page.context().newCDPSession(page)
        try {
            fun send(type: String, y: Double?) = touch.send("Input.dispatchTouchEvent", JsonObject().apply {
                addProperty("type", type)
                add("touchPoints", JsonArray().apply {
                    if (y != null) add(JsonObject().apply {
                        addProperty("id", 0); addProperty("x", box.x + box.width / 2); addProperty("y", y)
                    })
                })
            })
            val start = box.y + box.height - 8
            val end = box.y + 8
            send("touchStart", start)
            try {
                for (step in 1..8) {
                    send("touchMove", start + (end - start) * step / 8.0)
                    page.evaluate("() => new Promise(resolve => requestAnimationFrame(resolve))")
                }
            } finally { send("touchEnd", null) }
        } finally { touch.detach() }
        page.waitForCondition { !before.contentEquals(page.screenshot(clip)) }
        val afterScroll = checkNotNull(list.boundingBox())
        val cardAfterScroll = checkNotNull(panel.boundingBox())
        assertTrue(listOf(abs(afterScroll.x - box.x), abs(afterScroll.y - box.y),
            abs(afterScroll.width - box.width), abs(afterScroll.height - box.height),
            abs(cardAfterScroll.y - cardBeforeScroll.y)).all { it <= 1.0 },
            "Touch must scroll only the affected list, not the surrounding card or page")
        assertDefinitionControls()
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

    private fun openPopulatedAtlas() {
        // Both desktop interactions require a real populated dashboard, not onboarding or
        // the separate Worldmark semantics node (which can be absent while the icon is painted).
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        lateinit var summary: com.microsoft.playwright.Response
        val progress = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/countries")
        }) {
            summary = page.waitForResponse({ response ->
                response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
            }) { page.navigate("$webBaseUrl/#/overview") }
        }
        check(summary.ok()) { "Expected the real populated dashboard before opening the atlas country card" }
        check(progress.ok()) { "Expected the real country progress response, not just numeric dashboard statistics" }
        // Chromium can evict a Page Response body while the route settles. Keep
        // both actual UI response witnesses and verify the same URLs against the
        // same real seeded backend independently, without a mocked response.
        val summaryPayload = page.request().get(summary.url(), fixtureRequestOptions())
        val progressPayload = page.request().get(progress.url(), fixtureRequestOptions())
        check(summaryPayload.ok() && progressPayload.ok()) { "Expected both real payload readbacks" }
        check(JsonParser.parseString(summaryPayload.text()).asJsonObject.get("totalFlights").asInt == 1)
        val countries = JsonParser.parseString(progressPayload.text()).asJsonObject.getAsJsonArray("countries").map { it.asJsonObject }
        assertTrue(countries.any { it.get("mapKey").asString == "FLK" && !it.get("visited").asBoolean },
            "Canonical Falkland map identity must be available and remain unvisited")
        assertTrue(countries.any { it.get("mapKey").asString == "DEU" && it.get("visited").asBoolean },
            "Real saved landing supplies Germany's visited map ink")
        // The verified populated dashboard and the actual atlas are the prerequisites,
        // not the independent Worldmark header semantics.
        page.locator("#overview-stats").waitFor()
        assertThat(page.locator("#overview-stats-flights")).hasAttribute("aria-label", "Flights flown, All time: 1")
        assertThat(page.locator("#first-atlas-header")).isHidden()
        assertThat(page.locator("#overview-stats-flights")).hasAttribute("aria-label", "Flights flown, All time: 1")
    }

    @Test
    @Tag("smoke")
    fun `desktop country card reveals verified facts and opens the same country profile`() = withFailureArtifact {
        openPopulatedAtlas()
        val atlas = page.locator("#country-map-canvas")
        atlas.waitFor()
        val panel = page.locator("#atlas-country")
        val bounds = atlas.requireStablePaintedBounds(browserBottomInset = 20.0, verticalInset = 0.0,
            minimumTargetHeight = 120.0, minimumColors = 24,
            paintReady = ::hasExactVisitedGermanyInk)
        assertTrue(bounds.width >= 160.0, "The atlas must be visibly painted before a country hit")
        // Interior point in the bundled FLK ring (-59.81694, -51.64175), projected by
        // the Robinson table in WorldMapProjection. The old point was near the coast.
        page.mouse().click(bounds.x + bounds.width * 0.3618587, bounds.y + bounds.height * 0.8026088)
        val link = panel.locator("#overview-country-open-profile")
        assertThat(link).containsText("Falkland")
        assertThat(panel.locator("#overview-country-population")).containsText("Population")
        assertThat(panel.locator("#overview-country-visitors")).containsText("Visitors a year")
        val frame = checkNotNull(panel.boundingBox())
        val viewport = checkNotNull(page.viewportSize())
        assertTrue(frame.x >= 0 && frame.y >= 0 && frame.x + frame.width <= viewport.width &&
            frame.y + frame.height <= viewport.height, "The complete atlas country card must fit")
        captureEvidence("atlas-country-summary-wide", stable = true)
        panel.locator("#overview-country-definition-which").clickCompose()
        assertThat(panel.locator("#overview-country-definition-affected")).containsText("Falkland")
        assertThat(panel.locator("#overview-country-definition-include")).isVisible()
        panel.locator("#overview-country-definition-affected").scrollComposeIntoView(bottomInset = 20.0)
        val definitionFrame = checkNotNull(panel.boundingBox())
        for (tag in listOf("overview-country-definition-affected", "overview-country-definition-include")) {
            val control = checkNotNull(panel.locator("#$tag").boundingBox())
            assertTrue(control.y >= maxOf(0.0, definitionFrame.y) && control.y + control.height <=
                minOf(definitionFrame.y + definitionFrame.height, viewport.height.toDouble()),
                "Expanded desktop definition controls must fit")
        }
        captureEvidence("country-card-definition-wide", stable = true)
        link.clickCompose()
        assertThat(page.locator("#country-profile-screen")).containsText("Falkland")
        assertTrue(page.url().contains("#/country/FLK"))
        val population = page.locator("#cp-country-population")
        val visitors = page.locator("#cp-country-visitors")
        assertThat(population).containsText("Population")
        assertThat(visitors).containsText("Visitors a year")
        population.scrollComposeIntoView()
        for (fact in listOf(population, visitors)) {
            val box = checkNotNull(fact.boundingBox())
            assertTrue(box.y >= 0 && box.y + box.height <= viewport.height, "Profile facts must be fully visible")
        }
        assertTrue(Regex("\\d").containsMatchIn(population.innerText()), "Falklands population is a known fixture fact")
        captureEvidence("country-card-profile-facts-wide", stable = true)
    }

    /** Actual Robinson interior of Germany (9.5E/51.2N), using the dark
     * Overview's visited land color. A grey atlas can stably paint before the
     * canonical country model exists, so it is not sufficient for a tap. */
    private fun hasExactVisitedGermanyInk(frame: java.awt.image.BufferedImage): Boolean {
        val x = (frame.width * 0.5220137).toInt()
        val y = (frame.height * 0.1998798).toInt()
        var visitedPixels = 0
        for (py in (y - 5).coerceAtLeast(0)..(y + 5).coerceAtMost(frame.height - 1))
            for (px in (x - 5).coerceAtLeast(0)..(x + 5).coerceAtMost(frame.width - 1))
                if ((frame.getRGB(px, py) and 0xffffff) == 0x248875) visitedPixels++
        return visitedPixels >= 4
    }

    // Stats and the route can both paint before countriesProgress supplies the
    // interactive country list. A grey atlas ignores taps, even on an island's
    // exact centre. Require the KRK–FRA destination fill in central Europe on
    // the same stable canvas used for input (Robinson projection, no legend).
    private fun hasVisitedGermany(frame: java.awt.image.BufferedImage): Boolean {
        var tealPixels = 0
        for (y in frame.height * 16 / 100 until frame.height * 24 / 100) {
            for (x in frame.width * 51 / 100 until frame.width * 54 / 100) {
                val color = java.awt.Color(frame.getRGB(x, y))
                if (color.green > color.red + 50 && color.green > color.blue &&
                    color.blue > color.red + 30) {
                    tealPixels++
                    if (tealPixels >= 12) return true
                }
            }
        }
        return false
    }

    @Test
    @Tag("smoke")
    fun `Overview atlas visibly zooms rather than scrolling the page`() = withFailureArtifact {
        openPopulatedAtlas()
        assertThat(page.locator("#first-atlas-header")).isHidden()
        val map = page.locator("#country-map-canvas")
        map.waitFor()
        // An offline-copy warning must not prevent an otherwise fully framed map
        // from responding to wheel input. Track its geometry rather than hiding it.
        val bounds = map.requireStablePaintedBounds(browserBottomInset = 20.0, verticalInset = 0.0,
            minimumTargetHeight = 120.0, minimumColors = 24, allowStableNotice = true, paintReady = ::hasVisitedGermany)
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
        // The seeded flight supplies a Worldmark. Require the populated header before input.
        page.locator("#overview-worldmark").waitFor()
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
