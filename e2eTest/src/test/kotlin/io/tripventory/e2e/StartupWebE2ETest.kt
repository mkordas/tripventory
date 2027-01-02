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
        // A runtime error just before the first successful frame must not use
        // up the rebuild needed by the subsequent real GPU loss.
        page.addInitScript("""
            (() => {
                const mark = performance.mark;
                performance.mark = function(name, ...args) {
                    if (name === "tv:first-compose-frame") {
                        performance.mark = mark;
                        window.lateFrameHost = document.querySelector("#tripventory-app compose-component");
                        window.dispatchEvent(new ErrorEvent("error"));
                        window.retryQueued = document.querySelector("#tv-debug").textContent.includes("RECOVERING");
                    }
                    return mark.call(this, name, ...args);
                };
            })();
        """.trimIndent())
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
        check(page.evaluate("window.retryQueued && window.lateFrameHost?.isConnected") == true)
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
        val wheel = ObservedCssWheel()
        fun wheelFrame(state: com.google.gson.JsonObject): WheelCssFrame {
            fun rect(value: com.google.gson.JsonElement): WheelCssRect? = value.takeIf { it.isJsonArray }
                ?.asJsonArray?.map { it.asDouble }?.let { WheelCssRect(it[0], it[1], it[2], it[3]) }
            val viewport = state.getAsJsonArray("viewport")
            return WheelCssFrame(requireNotNull(rect(state.get("pane"))), viewport[0].asDouble, viewport[1].asDouble,
                state.get("dpr").asDouble, listOf(rect(state.get("tile"))) + state.getAsJsonArray("anchors").map(::rect))
        }
        // Sample and settle inside one browser evaluation: a locator RPC for each
        // frame can itself take seconds on a busy GPU runner. This does not change
        // the physical wheel, the required real frames, or the shared 15s budget.
        fun settle(beforeWheel: com.google.gson.JsonObject? = null, wheelDelta: Double = 0.0): com.google.gson.JsonObject {
            val remainingMs = (deadline - System.nanoTime()).coerceAtLeast(0L) / 1_000_000.0
            check(remainingMs > 0.0) { "Overview geometry did not settle: $lastBounds" }
            // Playwright's Java object-map bridge does not preserve a null map
            // value on every engine. Pass one non-null serialized envelope instead.
            val requestJson = com.google.gson.JsonObject().apply {
                add("before", beforeWheel ?: com.google.gson.JsonNull.INSTANCE)
                addProperty("budgetMs", remainingMs)
                addProperty("wheelDelta", wheelDelta)
            }.toString()
            val result = JsonParser.parseString(page.evaluate(
                """requestJson => new Promise(resolve => {
                    if (typeof requestJson !== 'string') throw new Error('Invalid Overview geometry request');
                    const request = JSON.parse(requestJson);
                    if (!request || typeof request !== 'object' || Array.isArray(request) ||
                        !Object.prototype.hasOwnProperty.call(request, 'before') ||
                        !Number.isFinite(request.budgetMs) || request.budgetMs <= 0 ||
                        !Number.isFinite(request.wheelDelta))
                        throw new Error('Invalid Overview geometry envelope');
                    const before = request.before, budgetMs = request.budgetMs, wheelDelta = request.wheelDelta;
                    if ((before === null) !== (wheelDelta === 0)) throw new Error('Invalid Overview wheel envelope');
                    const rectangle = value => Array.isArray(value) && value.length === 4 && value.every(Number.isFinite);
                    const optionalRectangle = value => value === null || rectangle(value);
                    if (before !== null && (!before || typeof before !== 'object' ||
                        !rectangle(before.pane) || !optionalRectangle(before.tile) ||
                        !Array.isArray(before.anchors) || before.anchors.length !== 3 ||
                        !before.anchors.every(optionalRectangle) ||
                        !Array.isArray(before.viewport) || before.viewport.length !== 2 ||
                        !before.viewport.every(Number.isFinite) || !Number.isFinite(before.dpr) || before.dpr <= 0))
                        throw new Error('Invalid Overview geometry baseline');
                    const began = performance.now(), end = began + budgetMs;
                    let current = null, stableReference = null, stableSince = began;
                    let moved = before === null, stableFrames = 0, finished = false, frame = 0;
                    const rect = node => {
                        const r = node.getBoundingClientRect();
                        return [r.x, r.y, r.width, r.height];
                    };
                    const sample = () => {
                        // Same pinned Compose shadow host as the actual semantic locators.
                        // Rediscover the current root so a detached lazy node cannot count.
                        const app = document.getElementById('tripventory-app');
                        const hosts = Array.from(app?.querySelectorAll('compose-component') ?? []);
                        // Include the bootstrap's light-DOM app fallback. A Set prevents
                        // re-counting a root, while simultaneous distinct panes fail closed.
                        const roots = [...new Set([app, ...hosts.map(h =>
                            h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
                        const panes = roots.flatMap(root => Array.from(root.querySelectorAll('#main-scroll-list')));
                        if (panes.length !== 1 || !panes[0].isConnected) return null;
                        const pane = panes[0], root = pane.getRootNode();
                        const box = id => {
                            const nodes = root.querySelectorAll('#' + id);
                            return nodes.length === 1 && nodes[0].isConnected ? rect(nodes[0]) : null;
                        };
                        // Summary and period analytics arrive independently. A mounted tile
                        // with Unknown is not ready to measure. Keep the same settle deadline.
                        const tile = root.getElementById('overview-stats-flights');
                        if (tile && tile.getAttribute('aria-label') !== 'Flights flown, All time: 1') return null;
                        return {pane: rect(pane), tile: box('overview-stats-flights'),
                            anchors: ['overview-stats', 'overview-worldmark', 'overview-worldmark-rings'].map(box),
                            viewport: [innerWidth, innerHeight], dpr: devicePixelRatio};
                    };
                    const flat = value => Array.isArray(value) ? value.flat(Infinity) : [value];
                    const equal = (a, b) => a.length === b.length && a.every((x, i) =>
                        x === null || b[i] === null ? x === b[i] : Math.abs(x - b[i]) < 1);
                    const sameScroll = (a, b) => equal([...flat(a.tile), ...flat(a.anchors)],
                        [...flat(b.tile), ...flat(b.anchors)]);
                    const sameGeometry = (a, b) => sameScroll(a, b) &&
                        equal([...a.pane, ...a.viewport, a.dpr], [...b.pane, ...b.viewport, b.dpr]);
                    const actualScroll = (a, b) => {
                        if (!equal([...a.pane, ...a.viewport, a.dpr], [...b.pane, ...b.viewport, b.dpr])) return false;
                        const as = [a.tile, ...a.anchors], bs = [b.tile, ...b.anchors];
                        return as.some((rect, i) => {
                            const next = bs[i];
                            if (!rect || !next || !equal([rect[0], rect[2], rect[3]], [next[0], next[2], next[3]])) return false;
                            const displacement = (rect[1]-a.pane[1]) - (next[1]-b.pane[1]);
                            return Math.abs(displacement) >= 1 && displacement * wheelDelta > 0;
                        });
                    };
                    let timer;
                    const finish = settled => {
                        if (finished) return;
                        finished = true;
                        clearTimeout(timer);
                        cancelAnimationFrame(frame);
                        resolve(JSON.stringify({settled, state: current}));
                    };
                    const observe = now => {
                        if (finished) return;
                        if (now >= end) { finish(false); return; }
                        const next = sample();
                        if (next === null) {
                            stableReference = null;
                            stableFrames = 0;
                        } else {
                            // A growing dashboard, absent anchor or unrelated reflow
                            // is not evidence that the physical wheel moved the list.
                            if (before !== null && actualScroll(before, next)) moved = true;
                            if (stableReference === null || !sameGeometry(stableReference, next)) {
                                stableReference = next;
                                stableSince = now;
                                stableFrames = 0;
                            } else stableFrames++;
                            current = next;
                            if (stableFrames >= 3 && now - stableSince >= 350 &&
                                (moved || now - began >= 900)) { finish(true); return; }
                        }
                        frame = requestAnimationFrame(observe);
                    };
                    // Also terminate when a real frame temporarily cannot be scheduled.
                    timer = setTimeout(() => finish(false), budgetMs);
                    observe(began);
                })""",
                requestJson,
            ) as String).asJsonObject
            check(result.get("settled").asBoolean && System.nanoTime() < deadline) {
                "Overview geometry did not settle: ${result.get("state")}"
            }
            return result.getAsJsonObject("state")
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
                // The tile speaks its figure and period as one label (TV-1023).
                assertThat(flightCount).hasAttribute("aria-label", Pattern.compile("^Flights flown, All time: 1$"))
                return
            }
            val limit = (bottom - top) * 0.45
            val desiredCss = if (box == null) limit else box[1] + box[3] / 2.0 - (top + bottom) / 2.0
            val delta = wheel.command(desiredCss, limit)
            check(kotlin.math.abs(delta) >= 1.0) { "Overview tile cannot be framed by vertical scrolling: $state" }
            val gutter = if (step++ % 2 == 0) pane[0] + 12.0 else pane[0] + pane[2] - 12.0
            if (System.nanoTime() >= deadline) break
            page.mouse().move(gutter, (top + bottom) / 2.0)
            if (System.nanoTime() >= deadline) break
            // One real bounded wheel. Recalibrate only from corresponding settled
            // browser CSS displacement, not a guessed backing-canvas DPR conversion.
            page.mouse().wheel(0.0, delta)
            val before = state
            state = settle(before, delta)
            wheel.observe(wheelFrame(before), wheelFrame(state), delta)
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
        var dashboardResponse: com.microsoft.playwright.Response? = null
        page.onResponse { response ->
            if (response.ok() && response.request().method() == "GET" &&
                response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")) dashboardResponse = response
        }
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
        // Let the real empty-account dashboard settle before querying Compose controls.
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" &&
                response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
        }) {
            checkNotNull(pending).resume()
            page.unroute("**/composeApp.js")
        }
        check(summary.ok()) { "Startup must load the live summary" }
        check(com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt == 0)
        shell.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(WaitForSelectorState.DETACHED))
        page.waitForCondition { dashboardResponse != null }
        val dashboard = JsonParser.parseString(checkNotNull(dashboardResponse).text()).asJsonObject
        for (field in listOf("totalFlights", "visitedPlaces", "visitedCountries", "totalRoadTrips", "activeRecordings"))
            check(dashboard.get(field).asInt == 0) { "Expected a genuine reset account: $field" }
        dismissFirstAtlasIfShown()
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
    @Tag("webkit-recovery")
    @Tag("hidpi")
    @Tag("touch")
    fun `interrupted first frame rebuilds real Compose and accepts input`() = withFailureArtifact {
        // Signal the error during real GPU setup, leaving Compose and browser callbacks intact.
        page.addInitScript("""
            (() => {
                const getContext = HTMLCanvasElement.prototype.getContext;
                window.rebuilds = 0;
                window.addEventListener("tripventory-recreate-viewport", () => window.rebuilds++);
                HTMLCanvasElement.prototype.getContext = function(type, ...args) {
                    const context = getContext.call(this, type, ...args);
                    const host = document.querySelector("#tripventory-app compose-component");
                    if (type === "webgl2" && this.isConnected && host && context) {
                        HTMLCanvasElement.prototype.getContext = getContext;
                        window.interruptedHost = host;
                        window.dispatchEvent(new ErrorEvent("error", {error: new RangeError("SYNTH_TEST")}));
                    }
                    return context;
                };
            })();
        """.trimIndent())
        page.navigate(webBaseUrl.trimEnd('/') + "/?debug=1")
        page.waitForFunction("() => document.querySelector('#tv-debug')?.textContent.includes('RECOVERED')")
        val diagnostic = page.locator("#tv-debug").innerText()
        check("RUNTIME-RANGE-HOST" in diagnostic && "SYNTH_TEST" !in diagnostic)
        check(page.evaluate(
            """window.rebuilds === 1 && window.interruptedHost && !window.interruptedHost.isConnected &&
                !document.getElementById('tripventory-app').inert && !document.getElementById('tripventory-startup')"""
        ) == true)
        dismissFirstAtlasForEmptyAccount()
        page.getByText("Your travel in numbers").waitFor()
        requireVisibleFrame("Recovered first frame")
        page.locator("#navigation-flights").clickCompose(minimumStableMillis = 350L)
        page.locator("#flight-history-header").waitFor()
    }

    @Test
    @Tag("webkit-recovery")
    @Tag("hidpi")
    @Tag("touch")
    fun `first render runtime error retries once and preserves the failure code`() = withFailureArtifact {
        page.route("**/composeApp.js") { route ->
            route.fulfill(Route.FulfillOptions().setContentType("application/javascript").setBody(
                """
                for (const mark of ["wasm-main", "storage-ready", "ui-strings-ready", "territories-ready"]) {
                    performance.mark("tv:" + mark);
                }
                const app = document.getElementById("tripventory-app");
                window.rebuilds = 0;
                function interrupt() {
                    app.append(document.createElement("compose-component"));
                    window.dispatchEvent(new ErrorEvent("error"));
                }
                window.addEventListener("tripventory-recreate-viewport", () => {
                    window.rebuilds++;
                    window.oldHostRemoved = !app.childElementCount;
                    if (window.rebuilds === 1) interrupt();
                });
                interrupt();
                """.trimIndent(),
            ))
        }
        page.navigate(webBaseUrl)
        page.getByText("TV-RUNTIME / RENDER").waitFor(com.microsoft.playwright.Locator.WaitForOptions().setTimeout(5000.0))
        check(page.evaluate("window.rebuilds === 1 && window.oldHostRemoved && devicePixelRatio === 2") == true)
        assertThat(page.locator("#startup-retry")).isVisible()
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
