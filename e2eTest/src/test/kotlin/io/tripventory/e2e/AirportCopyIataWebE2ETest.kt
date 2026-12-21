package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Mouse
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals

class AirportCopyIataWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `copy puts the public IATA code on the clipboard, not the ICAO code`() {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            page.navigate("$webBaseUrl/#/flights")
            page.locator("#flight-airport-tools").clickComposeInMainList()
            page.locator("#flight-history-header").waitFor()
            page.locator("#airport-search").scrollComposeInMainList()
            page.fillCompose("Search airports", "EPKK")
            val profile = page.waitForResponse(
                { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
                { page.locator("#airport-result-KRK").clickComposeInMainList() },
            )
            kotlin.test.assertTrue(profile.ok(), "Airport profile must load successfully for the IATA result")
            assertThat(page.locator("#airport-passport-header")).containsText("Kraków")

            val copy = page.locator("#airport-copy-iata")
            assertThat(copy).isVisible()
            val result = page.locator("#airport-copy-iata-result")
            assertThat(copy).hasText("KRK")
            assertThat(page.getByText("Copy IATA code", com.microsoft.playwright.Page.GetByTextOptions().setExact(true))).hasCount(0)
            page.evaluate("() => navigator.clipboard.writeText('ordinary tap')")
            dragWhileHeld(copy)
            assertEquals("ordinary tap", page.evaluate("() => navigator.clipboard.readText()"))
            assertThat(result).hasCount(0)
            copy.clickComposeInMainList()
            assertEquals("ordinary tap", page.evaluate("() => navigator.clipboard.readText()"))
            assertThat(result).hasText("Hold to copy")
            holdWithMouse(copy)
            assertThat(result).hasText("IATA code copied")
            assertEquals("KRK", page.evaluate("() => navigator.clipboard.readText()"))

            page.evaluate("() => navigator.clipboard.writeText('unchanged')")
            page.evaluate("""
                () => Object.defineProperty(navigator.clipboard, 'writeText', {
                    configurable: true,
                    value: () => new Promise((_, reject) => {
                        window.rejectIataClipboard = () => reject(new DOMException('Denied', 'NotAllowedError'));
                    })
                })
            """.trimIndent())
            try {
                holdWithMouse(copy)
                assertThat(copy).isDisabled()
                assertThat(copy).hasText("KRK")
                assertThat(result).hasCount(0)
                page.evaluate("() => window.rejectIataClipboard()")
                assertThat(result).hasText("Couldn’t copy IATA code")
                assertThat(copy).isEnabled()
                assertEquals("unchanged", page.evaluate("() => navigator.clipboard.readText()"))
            } finally {
                page.evaluate("() => { window.rejectIataClipboard?.(); delete window.rejectIataClipboard; delete navigator.clipboard.writeText; }")
            }
            holdWithMouse(copy)
            assertThat(result).hasText("IATA code copied")
            assertEquals("KRK", page.evaluate("() => navigator.clipboard.readText()"))
            captureEvidence("airport-copy-iata-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `hold the airport code itself to copy on a phone`() = withFailureArtifact {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "touch hold uses Chromium DevTools input")
        context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-airport-tools").clickComposeInMainList()
        page.locator("#flight-history-header").waitFor()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()
        val copy = page.locator("#airport-copy-iata")
        copy.scrollComposeInMainList(verticalInset = 104.0)
        assertThat(copy).hasText("KRK")
        page.evaluate("() => navigator.clipboard.writeText('before hold')")
        val box = requireNotNull(copy.boundingBox())
        val devtools = context.newCDPSession(page)
        try {
            devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
                addProperty("type", "touchStart")
                add("touchPoints", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("x", box.x + box.width / 2)
                        addProperty("y", box.y + box.height / 2)
                    })
                })
            })
            // This duration is the gesture under test, not a wait for app readiness.
            val start = System.nanoTime()
            page.waitForCondition { System.nanoTime() - start >= 800_000_000L }
            devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
                addProperty("type", "touchEnd")
                add("touchPoints", JsonArray())
            })
        } finally {
            devtools.detach()
        }
        assertThat(page.locator("#airport-copy-iata-result")).hasText("IATA code copied")
        assertEquals("KRK", page.evaluate("() => navigator.clipboard.readText()"))
        captureEvidence("airport-copy-iata-phone")
    }

    private fun dragWhileHeld(code: Locator) {
        code.scrollComposeInMainList()
        val box = requireNotNull(code.boundingBox())
        val y = box.y + box.height / 2
        page.mouse().move(box.x + box.width * 0.15, y)
        page.mouse().down()
        try {
            page.mouse().move(box.x + box.width * 0.85, y)
            val start = System.nanoTime()
            page.waitForCondition { System.nanoTime() - start >= 800_000_000L }
        } finally {
            page.mouse().up()
        }
    }

    private fun holdWithMouse(code: Locator) {
        code.scrollComposeInMainList()
        val box = requireNotNull(code.boundingBox())
        page.mouse().click(box.x + box.width / 2, box.y + box.height / 2, Mouse.ClickOptions().setDelay(800.0))
    }
}
