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
        prepareConnectOff()
        captureEvidence("connect-settings-off-wide")
    }

    private fun prepareConnectOff() {
        page.navigate("$webBaseUrl/#/overview")
        // The local backend's DEV status arrives asynchronously and inserts a
        // header row above the phone gear. Wait for the real local chrome and
        // loaded Overview before measuring the canvas coordinate, not a delay.
        if (java.net.URI(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        dismissFirstAtlasForEmptyAccount()
        assertThat(page.locator("#overview-stats")).isVisible()
        val settings = page.locator("#navigation-options")
        if (requireNotNull(page.viewportSize()).width <= 600) {
            // The first-run header is edge to edge; ordinary Overview adds 20dp content padding.
            // Wait for that real layout transition before a single pointer click.
            page.waitForCondition {
                val box = settings.boundingBox() ?: return@waitForCondition false
                box.x + box.width <= requireNotNull(page.viewportSize()).width - 12.0
            }
        }
        settings.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/connect/assistants") },
            { page.locator("#settings-group-privacy").clickCompose() },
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
