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
        requireOverviewFlightCount(flightCount)
        assertThat(page.locator("#navigation-flights")).isVisible()
        page.waitForFunction("() => document.querySelector('#tv-debug')?.textContent.includes('READY')")
        requireVisibleFrame("Initial populated Overview")
        val originalUrl = page.url()
        val canvas = page.locator("#tripventory-app canvas").first()
        // @Tag("hidpi") selects a real 3x browser context. Prove the initial
        // physical canvas, rather than accepting any DPR that happens to recover.
        check(canvas.evaluate(
            """c => {
                const densityProperty = Object.getOwnPropertyDescriptor(window, 'devicePixelRatio');
                const canDownscale = densityProperty ? densityProperty.configurable : Object.isExtensible(window);
                const metrics = {dpr: devicePixelRatio, cssWidth: c.clientWidth, cssHeight: c.clientHeight,
                    width: c.width, height: c.height, expectedRecoveredDpr: canDownscale ? 2 : 3};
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
        // The production recovery deliberately lowers DPR from 3 to 2 when the browser
        // permits redefining that property; only a non-overridable browser retains native 3.
        // Verify the policy selected before loss, physical backing and unchanged CSS viewport.
        val recovered = JsonParser.parseString(canvas.evaluate(
            """c => {
                const before = window.__originalCanvasMetrics;
                const after = {dpr: devicePixelRatio, cssWidth: c.clientWidth, cssHeight: c.clientHeight,
                    width: c.width, height: c.height};
                const context = c.getContext('webgl2');
                const sameDocument = window.__originalDocument === document;
                const replaced = Boolean(window.__originalCanvas) && !window.__originalCanvas.isConnected &&
                    c !== window.__originalCanvas && c.isConnected;
                const healthy = Boolean(context) && !context.isContextLost();
                const trustedLoss = window.__observedRealLoss === true;
                const ok = sameDocument && replaced && healthy && trustedLoss && Boolean(before) &&
                    before.dpr === 3 && after.dpr === before.expectedRecoveredDpr &&
                    after.cssWidth > 0 && after.cssHeight > 0 &&
                    after.cssWidth === before.cssWidth && after.cssHeight === before.cssHeight &&
                    after.width === after.cssWidth * after.dpr &&
                    after.height === after.cssHeight * after.dpr;
                return JSON.stringify({ok, sameDocument, replaced, healthy, trustedLoss, before, after});
            }"""
        ) as String).asJsonObject
        check(recovered.get("ok").asBoolean) { "Recovered canvas violates the density/rebuild contract: $recovered" }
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
        requireOverviewFlightCount(flightCount)
        requireVisibleFrame("Recovered populated Overview")
        page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
        page.waitForReadyFlightHistory()
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        val flight = page.locator("#flight-item-$flightId")
        flight.scrollComposeInMainList(browserBottomInset = 88.0)
        assertThat(flight).containsText("LH1363")
        requireVisibleFrame("Recovered flight history")
    }

    private fun requireOverviewFlightCount(flightCount: com.microsoft.playwright.Locator) {
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        val deadline = System.nanoTime() + java.time.Duration.ofSeconds(15).toNanos()
        var step = 0
        var lastBounds = "unavailable"
        fun sample(): com.google.gson.JsonObject = JsonParser.parseString(list.evaluate(
            """pane => {
                const root = pane.getRootNode();
                const rect = node => {
                    const r = node.getBoundingClientRect();
                    return [r.x, r.y, r.width, r.height];
                };
                const box = id => {
                    const node = root.querySelector('#' + id);
                    return node?.isConnected ? rect(node) : null;
                };
                return JSON.stringify({pane: rect(pane), tile: box('overview-stats-flights'),
                    anchors: ['overview-stats', 'overview-worldmark', 'overview-worldmark-rings'].map(box),
                    viewport: [innerWidth, innerHeight]});
            }"""
        ) as String).asJsonObject
        fun geometry(value: com.google.gson.JsonElement): List<Double?> = when {
            value.isJsonNull -> listOf(null)
            value.isJsonArray -> value.asJsonArray.flatMap(::geometry)
            else -> listOf(value.asDouble)
        }
        fun sameNumbers(left: List<Double?>, right: List<Double?>): Boolean =
            left.size == right.size && left.zip(right).all { (x, y) ->
                if (x == null || y == null) x == y else kotlin.math.abs(x - y) < 1.0
            }
        fun sameScroll(a: com.google.gson.JsonObject, b: com.google.gson.JsonObject): Boolean =
            sameNumbers(geometry(a.get("tile")) + geometry(a.get("anchors")),
                geometry(b.get("tile")) + geometry(b.get("anchors")))
        fun sameGeometry(a: com.google.gson.JsonObject, b: com.google.gson.JsonObject): Boolean =
            sameScroll(a, b) && sameNumbers(geometry(a.get("pane")) + geometry(a.get("viewport")),
                geometry(b.get("pane")) + geometry(b.get("viewport")))
        // A wheel starts asynchronous Compose scrolling. Do not accumulate more
        // physical inputs while the semantic mirror still reports an old position.
        // Require motion (or a bounded no-motion interval), then a settled frame.
        fun settle(beforeWheel: com.google.gson.JsonObject? = null): com.google.gson.JsonObject {
            var current = sample()
            var stableReference = current
            var stableSince = System.nanoTime()
            val began = stableSince
            var moved = beforeWheel == null || !sameScroll(beforeWheel, current)
            var stableFrames = 0
            while (System.nanoTime() < deadline) {
                page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
                val next = sample()
                val now = System.nanoTime()
                if (beforeWheel != null && !sameScroll(beforeWheel, next)) moved = true
                if (!sameGeometry(stableReference, next)) {
                    stableReference = next
                    stableSince = now
                    stableFrames = 0
                } else {
                    stableFrames++
                }
                current = next
                // A wheel over an edge can be a no-op. Wait long enough for an
                // actual scroll to become observable before trying the other gutter.
                if (stableFrames >= 3 && now - stableSince >= 350_000_000L &&
                    (moved || now - began >= 700_000_000L)) return current
            }
            error("Overview geometry did not settle: $current")
        }
        var state = settle()
        // StatTile has 84dp content + 20dp padding (1 CSS px rounding tolerance).
        // Each decision uses one settled, atomic sample of the actual list and tile.
        while (System.nanoTime() < deadline && step < 20) {
            val pane = state.getAsJsonArray("pane").map { it.asDouble }
            val box = state.get("tile").takeIf { it.isJsonArray }?.asJsonArray?.map { it.asDouble }
            val viewport = state.getAsJsonArray("viewport").map { it.asDouble }
            val top = maxOf(0.0, pane[1] + 8.0)
            val bottom = minOf(pane[1] + pane[3] - 8.0, viewport[1] - 88.0)
            check(pane[2] > 0 && bottom > top) { "Overview pane is not usable: $state" }
            lastBounds = state.toString()
            if (box != null && box[2] > 0 && box[3] >= 103.0 &&
                box[0] >= maxOf(0.0, pane[0]) && box[0] + box[2] <= minOf(viewport[0], pane[0] + pane[2]) &&
                box[1] >= top && box[1] + box[3] <= bottom
            ) {
                assertThat(flightCount).hasText(Pattern.compile("^1\\s*Flights flown$"))
                return
            }
            val limit = (bottom - top) * 0.45
            val delta = if (box == null) limit else
                (box[1] + box[3] / 2.0 - (top + bottom) / 2.0).coerceIn(-limit, limit)
            val gutter = if (step++ % 2 == 0) pane[0] + 12.0 else pane[0] + pane[2] - 12.0
            page.mouse().move(gutter, (top + bottom) / 2.0)
            page.mouse().wheel(0.0, delta)
            state = settle(state)
        }
        error("The actual flight-count tile never became fully visible: $lastBounds")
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
