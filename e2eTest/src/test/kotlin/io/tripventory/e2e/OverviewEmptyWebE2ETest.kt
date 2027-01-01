package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

/** Overview for a fresh account with no travel. Every test starts from a reset account. */
class OverviewEmptyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `fresh account overview shows one invitation and no tiles`() = withFailureArtifact {
        val dashboard = Pattern.compile("/api/v1/dashboard/summary(?:\\?.*)?$")
        val held = mutableListOf<Route>()
        var hold = true
        page.route(dashboard) { route ->
            if (hold && route.request().method() == "GET") held += route else route.resume()
        }
        try {
            page.navigate("$webBaseUrl/#/overview")
            page.waitForCondition { held.isNotEmpty() }
            page.locator("#main-scroll-list").waitFor()
            val list = checkNotNull(page.locator("#main-scroll-list").boundingBox())
            page.mouse().move(list.x + 12.0, list.y + list.height / 2)
            page.waitForCondition {
                if (page.locator("#dashboard-loading").isVisible()) true
                else {
                    page.mouse().wheel(0.0, list.height / 3)
                    false
                }
            }
            assertThat(page.locator("#dashboard-loading")).isVisible()
            assertThat(page.locator("#first-atlas-entry")).hasCount(0)
            assertThat(page.locator("#overview-sets")).hasCount(0)
            assertThat(page.locator("#overview-countries")).hasCount(0)
            hold = false
            val response = page.waitForResponse(
                { it.request().method() == "GET" && dashboard.matcher(it.url()).find() },
                { held.toList().forEach { it.resume() }; held.clear() },
            )
            assertTrue(response.ok(), "The real empty dashboard response must succeed")
            // Loading can leave the lazy list scrolled below the new welcome panel.
            // Reacquire the actual entry before checking visibility and the empty state.
            val entry = page.locator("#first-atlas-entry")
            page.waitForCondition {
                if (entry.isVisible) true else {
                    page.mouse().wheel(0.0, -list.height / 3)
                    false
                }
            }
            assertThat(entry).isVisible()
            waitForFirstAtlasControls()
            assertThat(page.locator("#overview-sets")).hasCount(0)
            assertThat(page.locator("#overview-countries")).hasCount(0)
            // The loading panel may have required scrolling. Restore the actual welcome header
            // before capturing the untouched first atlas (no injected dismissal/preferences).
            val welcomeHeader = page.locator("#first-atlas-header")
            page.waitForCondition {
                val viewport = checkNotNull(page.locator("#main-scroll-list").boundingBox())
                val header = if (welcomeHeader.isVisible) welcomeHeader.boundingBox() else null
                if (header != null && header.y >= viewport.y &&
                    header.y + header.height <= viewport.y + viewport.height) true
                else {
                    page.mouse().move(viewport.x + 12.0, viewport.y + viewport.height / 2)
                    page.mouse().wheel(0.0, -viewport.height / 3)
                    false
                }
            }
            captureEvidence("overview-first-atlas-phone")
        } finally {
            hold = false
            held.forEach { runCatching { it.resume() } }
            page.unroute(dashboard)
        }
        dismissFirstAtlasForEmptyAccount()
        assertThat(page.locator("#overview-stats")).isVisible()
        val invitation = page.locator("#overview-empty-invitation")
        assertThat(invitation).isVisible()
        assertThat(page.locator("#overview-stats-flights")).hasCount(0)
        assertThat(page.locator("#overview-stats-airports")).hasCount(0)
        // A busy runner can spend seconds per separate geometry RPC even though the
        // invitation is already fully visible. Read the target and pane together and
        // require its actual primary button ink before using the screenshot as evidence.
        page.locator("#overview-empty-capture").requireStablePaintedBounds(verticalInset = 24.0,
            minimumTargetHeight = 47.5, reframeOnShift = true, paintReady = { image ->
                var matching = 0
                var samples = 0
                for (y in image.height / 4 until image.height * 3 / 4 step 2) {
                    for (x in image.width / 5 until image.width * 4 / 5 step 2) {
                        val rgb = image.getRGB(x, y)
                        if (kotlin.math.abs((rgb shr 16 and 255) - 135) <= 5 &&
                            kotlin.math.abs((rgb shr 8 and 255) - 156) <= 5 &&
                            kotlin.math.abs((rgb and 255) - 243) <= 5) matching++
                        samples++
                    }
                }
                samples > 0 && matching * 2 > samples
            })
        assertThat(page.getByText("Your saved flight and visit history is incomplete")).hasCount(0)
        assertThat(page.getByText("Standout airports from your travels")).hasCount(0)
        assertThat(page.getByText("Top Sights Collection")).hasCount(0)
        captureEvidence("overview-empty-phone")
        // The normal heading must return when the first-run hero is dismissed. Use the
        // shadow-aware locator union so an unmounted lazy header never blocks scrolling.
        val headerAndList = page.locator("#global-header, #main-scroll-list")
        val list = page.locator("#main-scroll-list")
        page.waitForCondition {
            val visible = headerAndList.evaluateAll(
                """nodes => {
                    const headers = nodes.filter(node => node.id === "global-header");
                    const lists = nodes.filter(node => node.id === "main-scroll-list");
                    if (headers.length !== 1 || lists.length !== 1) return false;
                    const header = headers[0].getBoundingClientRect();
                    const list = lists[0].getBoundingClientRect();
                    return header.width > 0 && header.height > 0 &&
                        header.top >= list.top && header.bottom <= list.bottom;
                }""",
            ) as Boolean
            if (visible) true
            else {
                val viewport = checkNotNull(list.boundingBox())
                page.mouse().move(viewport.x + 12.0, viewport.y + viewport.height / 2)
                page.mouse().wheel(0.0, -viewport.height / 3)
                false
            }
        }
        assertThat(page.locator("#first-atlas-entry")).hasCount(0)
        assertThat(page.getByText("Collect the world.", Page.GetByTextOptions().setExact(true))).hasCount(1)
        page.openOverviewDetails()
        assertThat(page.locator("#explore-omni-search")).isVisible()
        page.openOverviewDetails(countries = true)
        assertThat(page.locator("#explore-section-countries")).isVisible()
    }
}
