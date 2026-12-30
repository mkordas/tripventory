package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Page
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
        check(JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt == 1)
        check(progress.ok()) { "Expected the real country progress response, not just numeric dashboard statistics" }
        val countries = JsonParser.parseString(progress.text()).asJsonObject.getAsJsonArray("countries").map { it.asJsonObject }
        assertTrue(countries.any { it.get("mapKey").asString == "FLK" }, "Canonical Falkland map identity must be available")
        assertTrue(countries.any { it.get("mapKey").asString == "DEU" && it.get("visited").asBoolean },
            "Real saved landing supplies Germany's visited map ink")
        // The verified populated dashboard and the actual atlas are the prerequisites,
        // not the independent Worldmark header semantics.
        page.locator("#overview-stats").waitFor()
        assertThat(page.locator("#overview-stats-flights")).hasText(java.util.regex.Pattern.compile("^1\\s*Flights flown$"))
        assertThat(page.locator("#first-atlas-header")).isHidden()
        assertThat(page.locator("#overview-stats-flights")).hasText(java.util.regex.Pattern.compile("^1\\s*Flights flown$"))
    }

    @Test
    @Tag("smoke")
    fun `desktop country card reveals verified facts and opens the same country profile`() = withFailureArtifact {
        openPopulatedAtlas()
        val atlas = page.locator("#country-map-canvas")
        atlas.waitFor()
        val panel = page.locator("#atlas-country")
