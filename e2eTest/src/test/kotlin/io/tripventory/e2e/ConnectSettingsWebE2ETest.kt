package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** The normal deployment has Connect disabled, without fake API or provider state. */
class ConnectSettingsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone Settings describes Connect as off`() = withFailureArtifact {
        prepareConnectOff()
        captureEvidence("connect-settings-off-phone")
    }

    @Test
    @Tag("smoke")
    fun `wide Settings describes Connect as off`() = withFailureArtifact {
        prepareConnectOff(populatedFixture = true)
        captureEvidence("connect-settings-off-wide")
    }

    private fun hasPaintedSettingsGear(image: java.awt.image.BufferedImage): Boolean {
        if (image.width < 24 || image.height < 24) return false
        val cx = image.width / 2; val cy = image.height / 2
        fun ink(x: Int, y: Int): Boolean {
            val rgb = image.getRGB(cx + x, cy + y)
            return minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145
        }
        // Material Settings gear: bright teeth and ring on all four sides but a dark
        // central hole. The adjacent + button and blank/stale header cannot qualify.
        if ((-2..1).any { y -> (-2..1).any { x -> ink(x, y) } }) return false
        fun count(xs: IntRange, ys: IntRange) = ys.sumOf { y -> xs.count { x -> ink(x, y) } }
        return count(-4..3, -10..-4) >= 14 && count(-4..3, 4..9) >= 14 &&
            count(-10..-4, -4..3) >= 14 && count(4..9, -4..3) >= 14 &&
            count(-10..-5, -10..-5) >= 3 && count(5..9, -10..-5) >= 3 &&
            count(-10..-5, 5..9) >= 3 && count(5..9, 5..9) >= 3
    }

    private fun prepareConnectOff(populatedFixture: Boolean = false) {
        if (populatedFixture) {
            // Connect's default-off controls are independent of first-launch onboarding.
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
            val summary = page.waitForResponse({ response ->
                response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
            }) {
                page.navigate("$webBaseUrl/#/overview")
            }
            check(summary.ok()) { "Expected the real populated dashboard before opening Settings" }
            check(com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt == 1)
        } else {
            page.navigate("$webBaseUrl/#/overview")
        }
        // The local backend's DEV status arrives asynchronously and inserts a
        // header row above the phone gear. Wait for the real local chrome and
        // loaded Overview before measuring the canvas coordinate, not a delay.
        if (java.net.URI(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        if (!populatedFixture) dismissFirstAtlasForEmptyAccount()
        assertThat(page.locator("#overview-stats")).isVisible()
        // The normal header is a distinct semantics/layout node from the welcome header.
        // On wide screens Settings lives in the fixed rail at y=940..996, not in scrollable content.
        assertThat(page.locator("#global-header")).isVisible()
        assertThat(page.locator("#first-atlas-header")).isHidden()
        val settings = page.locator("#navigation-options")
        if (requireNotNull(page.viewportSize()).width < 600) {
            val press = settings.prepareSeatedPaintedPress(containerId = "global-header", verticalInset = 0.0,
                fullCssFrames = true, paintReady = ::hasPaintedSettingsGear)
            check(page.url().endsWith("#/overview")) { "Settings gear admission must stay on Overview" }
            press()
        } else settings.clickCompose(bottomInset = 0.0, requireWholeBounds = true, minimumStableMillis = 350L)
        page.waitForCondition { page.url().endsWith("#/settings") }
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/connect/assistants") },
            { page.locator("#settings-group-privacy").clickPaintedControl("settings-group-list") },
        )
        check(response.ok()) { "Connect management API returned HTTP ${response.status()}" }
        val payload = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
        check(!payload.get("enabled").asBoolean) { "This scenario requires the default-off test environment" }
        check(payload.getAsJsonArray("connections").none { it.asJsonObject.get("status").asString == "ACTIVE" })
        check(payload.getAsJsonArray("availableScopes").none { it.asJsonObject.get("isWrite").asBoolean })
        val status = page.locator("#connect-disabled")
        assertThat(status).containsText("Tripventory Connect is off.")
        assertThat(page.locator("#connect-copy-url")).hasCount(0)
        assertThat(page.locator("#connect-toggle-chatgpt")).hasCount(0)
        assertThat(page.locator("#connect-active-empty")).hasCount(0)
        assertThat(page.locator("#connect-intro")).hasCount(0)
        assertThat(page.locator("#connect-privacy-note")).hasCount(0)
        status.scrollComposeIntoView(bottomInset = 24.0)
        page.waitForCondition {
            val bounds = status.boundingBox()
            bounds != null && bounds.y >= 0.0 && bounds.y + bounds.height <= requireNotNull(page.viewportSize()).height - 24.0
        }
    }
}
