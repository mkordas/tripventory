package io.tripventory.e2e

import com.microsoft.playwright.ConsoleMessage
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.google.gson.JsonParser
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.options.WaitUntilState
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.function.Consumer
import java.util.regex.Pattern

@Tag("smoke")
class StartupWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("webkit-recovery")
    @Tag("cross-browser")
    @Tag("hidpi")
    @Tag("touch")
    fun `GPU loss rebuilds visible responsive content without navigation`() = withFailureArtifact {
        // GPU reconstruction must preserve an ordinary, populated route; onboarding
        // is independently exercised by the two startup tests below.
        val seeded = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val flightId = JsonParser.parseString(seeded).asJsonObject.get("id").asString
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
        }) {
            page.navigate(webBaseUrl.trimEnd('/') + "/?debug=1")
        }
        check(summary.ok()) { "Expected real dashboard summary before GPU loss" }
        check(JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt == 1)
        val flightCount = page.locator("#overview-stats-flights")
        flightCount.scrollComposeInMainList(browserBottomInset = 88.0, timeout = Duration.ofSeconds(60))
        assertThat(flightCount).hasText(Pattern.compile("^1\\s*Flights flown$"))
        assertThat(page.locator("#navigation-flights")).isVisible()
        page.waitForFunction("() => document.querySelector('#tv-debug')?.textContent.includes('READY')")
        requireVisibleFrame("Initial populated Overview")
        val originalUrl = page.url()
        val canvas = page.locator("#tripventory-app canvas").first()
        // @Tag("hidpi") selects a real 3x browser context. Prove the initial
        // physical canvas, rather than accepting any DPR that happens to recover.
        check(canvas.evaluate(
            """c => {
                const metrics = {dpr: devicePixelRatio, cssWidth: c.clientWidth, cssHeight: c.clientHeight,
                    width: c.width, height: c.height};
                window.__originalCanvasMetrics = metrics;
                return metrics.dpr === 3 && metrics.cssWidth > 0 && metrics.cssHeight > 0 &&
                    metrics.width === metrics.cssWidth * metrics.dpr &&
                    metrics.height === metrics.cssHeight * metrics.dpr;
            }"""
        ) == true) { "Initial HiDPI canvas must match the configured 3x viewport" }
        val priorErrors = consoleErrors.size
        val lossDiagnostics = mutableListOf<ForcedGpuLossDiagnostics.Entry>()
        val bundleUrl = webBaseUrl.trimEnd('/') + "/composeApp.js"
        val listener = Consumer<ConsoleMessage> { message ->
            if (message.type() == "error") {
                lossDiagnostics += ForcedGpuLossDiagnostics.Entry(
                    message.location().replace(Regex(":\\d+:\\d+$"), ""), message.text(),
                )
            }
        }
        page.onConsoleMessage(listener)
        try {
            canvas.evaluate(
                """c => {
                    const gl = c.getContext('webgl2');
                    const ext = gl.getExtension('WEBGL_lose_context');
                    if (!ext) throw new Error('WEBGL_lose_context unavailable');
                    window.__originalCanvas = c;
                    window.__originalDocument = document;
                    window.__observedRealLoss = false;
                    c.addEventListener('webglcontextlost', e => {
                        window.__observedRealLoss = e.isTrusted && gl.isContextLost();
                    }, { once: true });
                    ext.loseContext();
                }"""
            )
            page.waitForFunction("() => window.__observedRealLoss === true && document.querySelector('#tv-debug')?.textContent.includes('RECOVERED')")
        } finally {
            page.offConsoleMessage(listener)
        }
        // index.html deliberately remounts a denser screen at 2x, so the replacement
        // needs less GPU memory than the canvas that was just lost.
        check(canvas.evaluate(
            """c => {
                const before = window.__originalCanvasMetrics;
                return window.__originalDocument === document && window.__originalCanvas &&
                    !window.__originalCanvas.isConnected && c !== window.__originalCanvas &&
                    !c.getContext('webgl2').isContextLost() && before &&
                    before.dpr === 3 && devicePixelRatio === 2 &&
                    c.clientWidth > 0 && c.clientHeight > 0 &&
                    c.clientWidth === before.cssWidth && c.clientHeight === before.cssHeight &&
                    c.width === c.clientWidth * devicePixelRatio &&
                    c.height === c.clientHeight * devicePixelRatio;
            }"""
        ) == true) { "Recovered canvas must keep the document and CSS size at the reduced 2x density" }
        // Chromium can emit complete Skia shader dumps only while the context is deliberately lost.
        // Keep all pre-loss, unrelated and post-recovery console errors subject to the normal assertions.
        val observedLossErrors = lossDiagnostics.map { it.text }
        check(consoleErrors.drop(priorErrors).take(observedLossErrors.size) == observedLossErrors &&
            ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(lossDiagnostics, bundleUrl)) {
            "Unexpected browser error during deliberate GPU loss"
        }
        repeat(observedLossErrors.size) { consoleErrors.removeAt(priorErrors) }
        check(page.url() == originalUrl) { "GPU recovery changed the current route" }
        // The recovered route must still expose the real seeded travel data and
        // paint visible content, not merely publish semantic nodes on a blank canvas.
        flightCount.scrollComposeInMainList(browserBottomInset = 88.0, timeout = Duration.ofSeconds(60))
        assertThat(flightCount).hasText(Pattern.compile("^1\\s*Flights flown$"))
        requireVisibleFrame("Recovered populated Overview")
        page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
        page.waitForReadyFlightHistory()
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        val flight = page.locator("#flight-item-$flightId")
        flight.scrollComposeInMainList(browserBottomInset = 88.0, timeout = Duration.ofSeconds(60))
        assertThat(flight).containsText("LH1363")
        requireVisibleFrame("Recovered flight history")
    }

    private fun requireVisibleFrame(label: String) {
        // Exclude the debug overlay at the bottom. A semantic tree alone is not
        // evidence of actual painted content on a recovered WebKit surface.
        val frame = javax.imageio.ImageIO.read(page.screenshot().inputStream())
        val colors = mutableSetOf<Int>()
        for (y in frame.height / 10 until frame.height * 8 / 10 step 5) {
            for (x in 0 until frame.width step 5) colors.add(frame.getRGB(x, y))
        }
        check(colors.size > 16) { "$label is blank" }
    }

    @Test
    fun `branded startup remains visible until real app is ready`() = withFailureArtifact {
        // Hold the real script request while capturing the actual initial HTML.
        // No artificial sleep, no mocked application, and resume the same request.
        var pending: Route? = null
        page.route("**/composeApp.js") { pending = it }
        page.navigate(webBaseUrl, Page.NavigateOptions().setWaitUntil(WaitUntilState.COMMIT))
        page.waitForCondition { pending != null }
        val shell = page.locator("#tripventory-startup")
        shell.waitFor()
        captureEvidence("web-startup-wide")
        if (evidenceRequested("web-startup-phone")) {
            val viewport = requireNotNull(page.viewportSize())
            page.setViewportSize(390, 844)
            captureEvidence("web-startup-phone")
            page.setViewportSize(viewport.width, viewport.height)
        }
        checkNotNull(pending).resume()
        page.unroute("**/composeApp.js")
        shell.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        dismissFirstAtlasForEmptyAccount()
        page.getByText("Your travel in numbers").waitFor()
        if (java.net.URI(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        page.locator("#overview-stats").waitFor()
        page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
        page.locator("#flight-history-header").waitFor()
        page.openFlightEditor()
        // Context loss is non-bubbling and may occur well after first paint.
        page.locator("#tripventory-app canvas").first().dispatchEvent("webglcontextlost")
        page.getByText("TV-WEBGL-LOST / FRAME").waitFor()
        page.locator("#startup-retry").waitFor()
    }

    @Test
    fun `startup failure explains the error and reload recovers`() = withFailureArtifact {
        // Inject the same failure event used by the real bootstrap; do not
        // generate an unrelated console or API error in the smoke suite.
        page.route("**/composeApp.js") { route ->
            route.fulfill(Route.FulfillOptions()
                .setContentType("application/javascript")
                .setBody("window.dispatchEvent(new Event('tripventory-startup-failed'));"))
        }
        page.navigate(webBaseUrl)
        page.getByText("Could not start Tripventory.").waitFor()
        val retry = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName("Reload"))
        retry.waitFor()
        page.getByText("TV-INIT / BOOT").waitFor()
        captureEvidence("web-startup-error")
        page.unroute("**/composeApp.js")
        retry.click()
        page.locator("#tripventory-startup").waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        // Recovery returns to the real empty-account chooser, not the pre-redesign dashboard.
        dismissFirstAtlasForEmptyAccount()
        page.getByText("Your travel in numbers").waitFor()
    }
}
