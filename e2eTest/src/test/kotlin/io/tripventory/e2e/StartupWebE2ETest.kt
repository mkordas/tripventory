package io.tripventory.e2e

import com.microsoft.playwright.ConsoleMessage
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.options.WaitUntilState
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.function.Consumer

@Tag("smoke")
class StartupWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("webkit-recovery")
    @Tag("cross-browser")
    @Tag("hidpi")
    @Tag("touch")
    fun `GPU loss rebuilds visible responsive content without navigation`() = withFailureArtifact {
        page.navigate(webBaseUrl.trimEnd('/') + "/?debug=1")
        waitForFirstAtlasControls()
        page.waitForFunction("() => document.querySelector('#tv-debug')?.textContent.includes('READY')")
        val originalUrl = page.url()
        val canvas = page.locator("#tripventory-app canvas").first()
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
        check(canvas.evaluate(
            """c => window.__originalDocument === document && window.__originalCanvas && !window.__originalCanvas.isConnected &&
                c !== window.__originalCanvas && !c.getContext('webgl2').isContextLost() &&
                c.width === c.clientWidth * 2 && devicePixelRatio === 2"""
        ) == true)
        // Chromium can emit complete Skia shader dumps only while the context is deliberately lost.
        // Keep all pre-loss, unrelated and post-recovery console errors subject to the normal assertions.
        val observedLossErrors = lossDiagnostics.map { it.text }
        check(consoleErrors.drop(priorErrors).take(observedLossErrors.size) == observedLossErrors &&
            ForcedGpuLossDiagnostics.onlyLostContextShaderDumps(lossDiagnostics, bundleUrl)) {
            "Unexpected browser error during deliberate GPU loss"
        }
        repeat(observedLossErrors.size) { consoleErrors.removeAt(priorErrors) }
        check(page.url() == originalUrl) { "GPU recovery changed the current route" }
        // The recovered first-run controls must be real, visible and usable before leaving the route.
        dismissFirstAtlasForEmptyAccount()
        page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
        page.locator("#flight-history-header").waitFor()
        // The semantic tree alone still navigates on a blank WebKit surface.
        val frame = javax.imageio.ImageIO.read(page.screenshot().inputStream())
        val colors = mutableSetOf<Int>()
        for (y in frame.height / 10 until frame.height * 8 / 10 step 5) {
            for (x in 0 until frame.width step 5) colors.add(frame.getRGB(x, y))
        }
        check(colors.size > 16) { "Recovered flight history is blank" }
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
