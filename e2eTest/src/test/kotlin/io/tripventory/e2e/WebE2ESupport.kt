package io.tripventory.e2e

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.microsoft.playwright.Mouse
import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserContext
import com.microsoft.playwright.Page
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.options.BoundingBox
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.extension.ExtendWith
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.regex.Pattern

/** These exact POST endpoints are read-only queries, including the rolled-back country-impact dry run. */
internal fun isSupersededApiRead(method: String, url: String, failure: String?): Boolean {
    val cancelled = failure == "net::ERR_ABORTED" || failure == "Load request cancelled"
    if (!cancelled) return false
    return method == "GET" || (method == "POST" && URI.create(url).path in setOf(
        "/api/v1/collections/progress", "/api/v1/achievements/place-impact", "/api/v1/flights/country-impact",
    ))
}

/** Identify interrupted reads during disconnect for diagnostics. They still fail the test. */
internal fun isDisconnectedSnapshotRead(method: String, url: String, failure: String?, expectedUrl: String?): Boolean =
    expectedUrl != null && url == expectedUrl && method == "GET" && failure == "net::ERR_INTERNET_DISCONNECTED"

internal fun isDisconnectedSnapshotConsole(url: String, message: String, expectedUrl: String?): Boolean =
    expectedUrl != null && url == expectedUrl && message == "Failed to load resource: net::ERR_INTERNET_DISCONNECTED"

/** Actual dock-free Trips phone canvas, with the normal 8px vertical framing margin. */
internal data class TripPhoneEvidenceFrame(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    fun contains(box: BoundingBox): Boolean = box.width > 0.0 && box.height > 0.0 &&
        box.x >= left && box.y >= top && box.x + box.width <= right && box.y + box.height <= bottom
}

internal fun tripPhoneEvidenceFrame(
    list: BoundingBox, navigation: BoundingBox, width: Int, height: Int, captureDockPresent: Boolean,
): TripPhoneEvidenceFrame? {
    if (captureDockPresent || width <= 0 || height <= 0) return null
    if (listOf(list.x, list.y, list.width, list.height, navigation.x, navigation.y,
            navigation.width, navigation.height).any { !it.isFinite() }) return null
    if (list.width <= 0.0 || list.height <= 0.0 || navigation.width <= 0.0 || navigation.height <= 0.0 ||
        navigation.y <= height / 2.0 || navigation.y + navigation.height > height + 2.0 ||
        kotlin.math.abs(list.y + list.height - navigation.y) > 2.0) return null
    val left = maxOf(0.0, list.x)
    val top = maxOf(0.0, list.y) + 8.0
    val right = minOf(width.toDouble(), list.x + list.width)
    val bottom = minOf(height.toDouble(), list.y + list.height, navigation.y) - 8.0
    if (left >= right || top >= bottom || navigation.x > left + 2.0 ||
        navigation.x + navigation.width < right - 2.0) return null
    return TripPhoneEvidenceFrame(left, top, right, bottom)
}

/** Crop a real CSS viewport only when the complete target is in the image. */
internal fun completeCssViewportCrop(
    frame: java.awt.image.BufferedImage, x: Double, y: Double, width: Double, height: Double,
): java.awt.image.BufferedImage? {
    if (!listOf(x, y, width, height).all { it.isFinite() } || x < 0 || y < 0 || width <= 0 || height <= 0 ||
        x + width > frame.width || y + height > frame.height) return null
    val left = kotlin.math.floor(x).toInt()
    val top = kotlin.math.floor(y).toInt()
    val right = kotlin.math.ceil(x + width).toInt()
    val bottom = kotlin.math.ceil(y + height).toInt()
    if (right <= left || bottom <= top) return null
    return frame.getSubimage(left, top, right - left, bottom - top)
}

internal data class OverviewDisclosureRect(val x: Double, val y: Double, val width: Double, val height: Double) {
    fun inside(clip: OverviewDisclosureRect): Boolean = width > 0.0 && height > 0.0 &&
        x >= clip.x && x + width <= clip.x + clip.width && y >= clip.y && y + height <= clip.y + clip.height

    fun unchanged(before: OverviewDisclosureRect?): Boolean = before != null &&
        kotlin.math.abs(before.x - x) < 1.0 && kotlin.math.abs(before.y - y) < 1.0 &&
        kotlin.math.abs(before.width - width) < 1.0 && kotlin.math.abs(before.height - height) < 1.0
}

/** Native semantics identify an enabled trigger; its rectangle is diagnostic only.
 * The Compose layout witness is the physical pointer authority. */
internal data class OverviewDisclosureWitness(
    val route: String,
    val actual: OverviewDisclosureRect?,
    val mirror: OverviewDisclosureRect?,
    val list: OverviewDisclosureRect?,
    val clip: OverviewDisclosureRect?,
    val enabled: Boolean,
)

internal fun revalidateOverviewDisclosure(
    previous: OverviewDisclosureWitness, current: OverviewDisclosureWitness,
): OverviewDisclosureRect? {
    val target = current.actual ?: return null
    val clip = current.clip ?: return null
    val list = current.list ?: return null
    if (previous.route != "#/overview" || current.route != previous.route ||
        !previous.enabled || !current.enabled || !target.unchanged(previous.actual) ||
        !list.unchanged(previous.list) || !clip.unchanged(previous.clip) ||
        !target.inside(clip) || previous.actual?.inside(previous.clip ?: return null) != true) return null
    return target
}

/** Flight rows have a dark filled shell and both long horizontal outline edges.
 * A stale rectangle shifted down onto the lower half of a row cannot pass. */
internal fun hasPaintedFlightListCard(image: java.awt.image.BufferedImage): Boolean {
    val w = image.width
    val h = image.height
    if (w < 80 || h < 40) return false
    fun near(rgb: Int, expected: Int) = listOf(0, 8, 16).all { shift ->
        kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 8
    }
    val xs = (w * 15 / 100 until w * 85 / 100 step maxOf(1, w / 100)).toList()
    val ys = (h / 5 until h * 4 / 5 step maxOf(1, h / 60)).toList()
    // A real clickable card can retain its hover/focus state layer while the
    // pointer is parked inside it. The paired colors are the base theme and
    // the actual dark-theme state-layer composite, not a generic variance gate.
    return listOf(0x171E2D to 0x343D52, 0x272E3C to 0x424A5F).any { (surface, outline) ->
        fun rim(y: Int) = xs.count { x -> near(image.getRGB(x, y), outline) } * 100 >= xs.size * 70
        val fill = ys.sumOf { y -> xs.count { x -> near(image.getRGB(x, y), surface) } }
        (0..h / 10).any(::rim) && (h - h / 10 - 1 until h).any(::rim) &&
            fill * 100 >= xs.size * ys.size * 65
    }
}

/** Identify the actual five ascending English-practicality bars, not a stale semantic tile.
 * The common baseline and ordered columns are stronger than generic color variance. */
internal fun hasPaintedLanguageBars(image: java.awt.image.BufferedImage): Boolean {
    val w = image.width
    val h = image.height
    if (w < 40 || h < 40) return false
    val palette = listOf(0x48B591, 0x879CF3, 0xFFB96D, 0x4B5670, 0x2B364D)
    fun ink(x: Int, y: Int): Boolean {
        val rgb = image.getRGB(x, y)
        return palette.any { color -> listOf(0, 8, 16).all { shift ->
            kotlin.math.abs(((rgb shr shift) and 255) - ((color shr shift) and 255)) <= 5
        } }
    }
    for (y in h / 5 until h * 4 / 5) {
        val runs = mutableListOf<IntRange>()
        var start = -1
        for (x in w / 5..w * 4 / 5) {
            if (ink(x, y) && start < 0) start = x
            if ((!ink(x, y) || x == w * 4 / 5) && start >= 0) {
                val end = if (ink(x, y)) x else x - 1
                if (end - start + 1 >= 2) runs += start..end
                start = -1
            }
        }
        if (runs.size != 5) continue
        val widths = runs.map { it.last - it.first + 1 }
        val width = widths.sorted()[2]
        if (widths.any { kotlin.math.abs(it - width) > maxOf(1, width / 3) }) continue
        val centers = runs.map { (it.first + it.last) / 2 }
        if (kotlin.math.abs(centers[2] - w / 2) > w / 12) continue
        val gaps = runs.zipWithNext { a, b -> b.first - a.last - 1 }
        if(gaps.any { it !in 1..width }) continue
        val spans = centers.map { x ->
            var top = y; var bottom = y
            while (top > 0 && ink(x, top - 1)) top--
            while (bottom + 1 < h && ink(x, bottom + 1)) bottom++
            top to bottom
        }
        val heights = spans.map { (top, bottom) -> bottom - top + 1 }
        if (spans.maxOf { it.second } - spans.minOf { it.second } <= maxOf(1, width / 3) &&
            heights.first() >= width && heights.zipWithNext().all { (a, b) -> b > a }) return true
    }
    return false
}

/** The actual outlined disclosure has a continuous contrasting rim on both long edges. */
internal fun hasOverviewDisclosureOutline(image: java.awt.image.BufferedImage): Boolean {
    val width = image.width
    val height = image.height
    if (width < 30 || height < 12) return false
    fun luma(rgb: Int) = ((rgb shr 16 and 255) * 299 + (rgb shr 8 and 255) * 587 + (rgb and 255) * 114) / 1000
    val columns = (width * 15 / 100 until width * 85 / 100 step maxOf(1, width / 100)).toList()
    // Material's 48 dp touch target includes a 4 dp vertical inset around
    // its painted 40 dp outline. The rim is at offset 4, not within 0..3.
    // Include the boundary; still require both high-coverage contrasting edges.
    val edgeRows = 0..maxOf(2, height / 10)
    fun edge(bottom: Boolean): Boolean {
        val interior = if (bottom) height * 84 / 100 else height * 16 / 100
        return edgeRows.any { distance ->
            val row = if (bottom) height - 1 - distance else distance
            columns.count { column -> kotlin.math.abs(luma(image.getRGB(column, row)) -
                luma(image.getRGB(column, interior))) >= 10 } * 100 >= columns.size * 85
        }
    }
    return edge(false) && edge(true)
}

/**
 * Browser E2E for the actual Compose Multiplatform Wasm UI. Android and iOS reuse this same App()
 * composable and shared reducer/API client; this suite verifies the shared UI flow through a real browser.
 */
@ExtendWith(WebE2ERunExtension::class)
abstract class WebE2ESupport {
    /** Explicit manual visits carry the durable intent ID on the real HTTP request. */
    protected fun requireManualVisitMutationId(url: String): String =
        java.util.UUID.fromString(java.net.URI.create(url).rawQuery.orEmpty().split('&')
            .single { it.startsWith("clientMutationId=") }.substringAfter('=')).toString()

    protected lateinit var context: BrowserContext
    protected lateinit var page: Page
    protected var currentTestName = "unnamed"
    protected open val recordBrowserEvidence: Boolean = true
    internal lateinit var sessionBrowser: Browser
    internal lateinit var httpClient: HttpClient
    internal var fixtureOrigin: String? = null
    protected val webBaseUrl: String
        get() = fixtureOrigin ?: System.getProperty("tripventory.web.baseUrl", "http://127.0.0.1:8080")

    protected fun backendRequest(path: String): HttpRequest.Builder =
        HttpRequest.newBuilder(URI.create("$backendBaseUrl$path")).apply {
            fixtureOrigin?.let { header("Origin", it) }
        }

    protected fun fixtureRequestOptions(): com.microsoft.playwright.options.RequestOptions =
        com.microsoft.playwright.options.RequestOptions.create().apply {
            fixtureOrigin?.let { setHeader("Origin", it) }
        }
    private var evidence = BrowserEvidencePlan(false, false, false)
    private var traceStarted = false
    private var closingContext = false
    private var teardownStartNs = 0L
    private var failed = true
    private var startedNs = 0L
    private var resetNs = 0L
    private var bodyStartNs = 0L
    private var bodyEndNs = 0L
    private var timingLabel = "unnamed"

    internal fun beginLifecycle(className: String, methodName: String) {
        startedNs = System.nanoTime()
        timingLabel = "$className.$methodName".replace(Regex("[\\t\\r\\n]"), " ")
        currentTestName = "$className-$startedNs"
        Files.createDirectories(artifactsDirectory().resolve(currentTestName))
    }

    internal fun bodyStarted() {
        bodyStartNs = System.nanoTime()
    }

    internal fun bodyFinished(testFailed: Boolean) {
        failed = testFailed
        bodyEndNs = System.nanoTime()
    }

    internal fun finishLifecycle(testFailed: Boolean) {
        if (startedNs == 0L) return
        failed = failed || testFailed
        val end = System.nanoTime()
        val setupEnd = if (bodyStartNs != 0L) bodyStartNs else if (teardownStartNs != 0L) teardownStartNs else end
        val bodyEnd = if (bodyStartNs == 0L) setupEnd else if (bodyEndNs != 0L) bodyEndNs else end
        val timing = listOf(
            timingLabel,
            if (failed) "failed" else "passed",
            resetNs / 1_000_000,
            (setupEnd - startedNs) / 1_000_000,
            (bodyEnd - setupEnd) / 1_000_000,
            (end - bodyEnd) / 1_000_000,
            (end - startedNs) / 1_000_000
        ).joinToString("\t")
        println("E2E_TIMING $timing")
        bestEffortCapture {
            Files.writeString(artifactsDirectory().resolve(currentTestName).resolve("timing.tsv"), "$timing\n")
        }
    }

    internal open fun evidenceMode(): E2eEvidenceMode =
        E2eEvidenceMode.parse(System.getenv("TRIPVENTORY_E2E_EVIDENCE"))
    protected val pageErrors = mutableListOf<String>()
    protected val consoleErrors = mutableListOf<String>()
    private val flightHistoryStages = ArrayDeque<String>()
    protected val failedApiRequests = mutableListOf<String>()
    protected val serverErrorResponses = mutableListOf<String>()
    private val apiConflicts = ApiConflictDiagnostics()
    protected var allowExpectedConflictConsoleError = false
    // Only the test that deliberately cuts the connection sets this, and only until offline UI acknowledgement.
    protected var disconnectSnapshotUrl: String? = null

    /** Console fragments a test deliberately provokes (e.g. a blocked third-party host); API failures stay fatal. */
    protected val allowedConsoleErrorFragments = mutableSetOf<String>()
    /** Server 5xx fragments a test deliberately provokes (e.g. a one-shot 503 save-retry test). */
    protected val allowedServerErrorFragments = mutableSetOf<String>()
    protected val expectedNotFoundResourceUrls = mutableSetOf<String>()
    protected val expectedForbiddenResourceUrls = mutableSetOf<String>()
    protected val expectedBadRequestResourceUrls = mutableSetOf<String>()

    @BeforeEach
    fun openBrowserContext(testInfo: TestInfo) {
        val artifacts = artifactsDirectory().resolve(currentTestName)
        val resetStart = System.nanoTime()
        try {
            resetDemoTravelData()
        } finally {
            resetNs = System.nanoTime() - resetStart
        }
        pageErrors.clear()
        consoleErrors.clear()
        flightHistoryStages.clear()
        failedApiRequests.clear()
        serverErrorResponses.clear()
        apiConflicts.clear()
        allowExpectedConflictConsoleError = false
        disconnectSnapshotUrl = null
        allowedConsoleErrorFragments.clear()
        allowedServerErrorFragments.clear()
        expectedNotFoundResourceUrls.clear()
        expectedForbiddenResourceUrls.clear()
        expectedBadRequestResourceUrls.clear()
        val hiDpi = "hidpi" in testInfo.tags
        val narrowMobile = "narrow-mobile" in testInfo.tags
        val mobile = hiDpi || narrowMobile || "mobile" in testInfo.tags
        // The large logo sweep has its own compact PNG evidence; avoid huge redundant videos/traces.
        evidence = BrowserEvidencePlan.forTest(
            evidenceMode(),
            recordBrowserEvidence && "airline-visual" !in testInfo.tags
        )
        val mobilePinch = "mobile-pinch" in testInfo.tags
        val options = Browser.NewContextOptions()
            .setHasTouch("touch" in testInfo.tags || mobilePinch)
            .setIsMobile(mobilePinch)
            .setViewportSize(if (narrowMobile) 320 else if (mobile) 390 else 1440, if (mobile) 844 else 1000)
            .setDeviceScaleFactor(if (hiDpi) 3.0 else 1.0)
            .setLocale(if ("polish" in testInfo.tags) "pl-PL" else "en-GB")
            .setTimezoneId(if ("honolulu" in testInfo.tags) "Pacific/Honolulu" else "Europe/Warsaw")
            .setColorScheme(com.microsoft.playwright.options.ColorScheme.LIGHT)
            .setReducedMotion(
                if (recordBrowserEvidence) com.microsoft.playwright.options.ReducedMotion.REDUCE
                else com.microsoft.playwright.options.ReducedMotion.NO_PREFERENCE
            )
        if (evidence.video) options.setRecordVideoDir(Files.createDirectories(artifacts.resolve("video")))
        // Tests injecting an unavailable bundled resource must intercept the
        // actual request before the offline service worker can satisfy it.
        // Offline/restart and all ordinary browser tests retain service workers.
        if ("no-service-worker" in testInfo.tags) {
            options.setServiceWorkers(com.microsoft.playwright.options.ServiceWorkerPolicy.BLOCK)
        }
        context = sessionBrowser.newContext(options)
        if (evidence.trace) {
            context.tracing().start(
                com.microsoft.playwright.Tracing.StartOptions()
                    .setScreenshots(evidence.fullTrace)
                    .setSnapshots(evidence.fullTrace)
                    .setSources(evidence.fullTrace)
            )
            traceStarted = true
        }
        if ("performance" !in testInfo.tags) {
            // Weather is incidental to most flows; CI must not depend on Open-Meteo's quota.
            // Test-specific Page routes take precedence. Performance probes remain unrouted
            // here because Playwright disables HTTP caching when routing is enabled.
            context.route("https://api.open-meteo.com/v1/forecast?**") { route ->
                route.fulfill(Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
            }
        }
        page = context.newPage()
        attachBrowserDiagnostics(page, artifacts)
    }

    private fun unexpectedConsoleErrors(): List<String> = consoleErrors.filterNot {
        (allowExpectedConflictConsoleError && it.contains("409")) ||
            allowedConsoleErrorFragments.any { fragment -> it.contains(fragment) }
    }

    private fun unexpectedServerErrors(): List<String> = serverErrorResponses.filterNot {
        allowedServerErrorFragments.any { fragment -> it.contains(fragment) }
    }

    private fun hasBrowserErrors(): Boolean =
        pageErrors.isNotEmpty() || unexpectedConsoleErrors().isNotEmpty() ||
            failedApiRequests.isNotEmpty() || unexpectedServerErrors().isNotEmpty()

    @AfterEach
    fun closeBrowserContext() {
        teardownStartNs = System.nanoTime()
        if (!::context.isInitialized) return
        val artifacts = artifactsDirectory().resolve(currentTestName)
        val tracePath = artifacts.resolve("trace.zip")
        try {
            try {
                // Export lightweight traces before deciding whether to keep them: protocol
                // events can still arrive during trace export or context shutdown.
                if (traceStarted) {
                    bestEffortCapture {
                        context.tracing().stop(com.microsoft.playwright.Tracing.StopOptions().setPath(tracePath))
                    }
                }
                failed = failed || hasBrowserErrors()
                if (::page.isInitialized && evidence.retain(failed)) {
                    bestEffortCapture { page.screenshot(Page.ScreenshotOptions().setPath(artifacts.resolve("final.png"))) }
                }
            } finally {
                closingContext = true
                context.close()
            }
            // Read the live diagnostic lists only after all browser operations have completed.
            assertTrue(pageErrors.isEmpty(), "Uncaught browser page errors: ${pageErrors.joinToString(" | ")}")
            val unexpected = unexpectedConsoleErrors()
            assertTrue(
                unexpected.isEmpty(),
                "Browser console errors: ${unexpected.joinToString(" | ")}${apiConflicts.suffix()}",
            )
            assertTrue(failedApiRequests.isEmpty(), "Failed API requests: ${failedApiRequests.joinToString(" | ")}")
            val unexpected5xx = unexpectedServerErrors()
            assertTrue(unexpected5xx.isEmpty(), "API 5xx responses: ${unexpected5xx.joinToString(" | ")}")
            if (!evidence.retain(failed)) {
                bestEffortCapture { Files.deleteIfExists(tracePath) }
            }
        } catch (failure: Throwable) {
            failed = true
            throw failure
        }
    }


    /**
     * Compose Web exposes accessibility/semantics nodes as DOM overlays while pointer input is
     * delivered through the Compose canvas. Scrolling via DOM `scrollIntoViewIfNeeded()` moves
     * the overlay immediately while Compose smoothly animates the canvas ~350ms behind, causing
     * forced clicks to miss on slower runners. Wheel-scrolling the canvas instead updates Compose
     * first and flushes the overlay coordinates afterward, keeping canvas and overlay aligned.
     */
    protected fun Locator.scrollComposeIntoView(bottomInset: Double = 10.0, minimumStableMillis: Long = 0L) {
        settleComposeTarget(bottomInset, requireWholeBounds = true, minimumStableMillis = minimumStableMillis)
    }

    /** Height that the bottom navigation of a phone really covers; a wide window has its navigation at the side. */
    protected fun bottomNavigationInset(): Double {
        val height = requireNotNull(page.viewportSize()).height
        val top = requireNotNull(page.locator("#navigation-achievements").boundingBox()).y
        return if (top > height / 2) height - top else 10.0
    }

    private fun Locator.settleComposeTarget(
        bottomInset: Double,
        requireWholeBounds: Boolean,
        minimumStableMillis: Long = 0L,
    ): com.microsoft.playwright.options.BoundingBox {
        require(minimumStableMillis >= 0L)
        waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        val deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos()
        var lastBounds = "unavailable"
        var attempts = 0
        var stableAnchor: com.microsoft.playwright.options.BoundingBox? = null
        var stableSinceNs = 0L
        fun unchanged(before: com.microsoft.playwright.options.BoundingBox, after: com.microsoft.playwright.options.BoundingBox) =
            kotlin.math.abs(after.y - before.y) < 1.0 && kotlin.math.abs(after.x - before.x) < 1.0 &&
                kotlin.math.abs(after.width - before.width) < 1.0 && kotlin.math.abs(after.height - before.height) < 1.0

        fun fits(box: com.microsoft.playwright.options.BoundingBox): Boolean {
            val viewport = requireNotNull(page().viewportSize())
            val bottom = viewport.height - bottomInset
            val centerX = box.x + box.width / 2.0
            val centerY = box.y + box.height / 2.0
            if (box.width <= 0 || box.height <= 0 || centerX < 0 || centerX >= viewport.width) return false
            if (!requireWholeBounds) return centerY >= 0 && centerY < bottom
            return if (box.height <= bottom) box.y >= 0 && box.y + box.height <= bottom
            else box.y >= 0 && box.y < bottom / 2.0
        }
        while (System.nanoTime() < deadline) {
            page().evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val viewport = requireNotNull(page().viewportSize())
            val bottom = viewport.height - bottomInset
            val box = boundingBox()
            if (box == null) {
                stableAnchor = null
                continue
            }
            lastBounds = "x=${box.x}, y=${box.y}, w=${box.width}, h=${box.height}, viewport=${viewport.width}x${viewport.height}"
            if (fits(box)) {
                page().evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                val settled = boundingBox()
                if (settled != null && fits(settled) && unchanged(box, settled)) {
                    // Comparing consecutive frames alone can accept an overlay before wheel
                    // inertia finishes. Keep a fixed anchor throughout the requested interval.
                    if (stableAnchor?.let { unchanged(it, settled) } != true) {
                        stableAnchor = settled
                        stableSinceNs = System.nanoTime()
                    }
                    if (System.nanoTime() - stableSinceNs >= minimumStableMillis * 1_000_000L) return settled
                } else {
                    stableAnchor = null
                }
                continue
            }
            stableAnchor = null
            val targetY = box.y + minOf(box.height / 2.0, bottom / 2.0)
            val delta = (targetY - bottom / 2.0).coerceIn(-viewport.height.toDouble(), viewport.height.toDouble())
            // The center of a page may be a zoomable map or a nested scroller. Start near the
            // content's lower edge, then alternate positions if that region consumes the wheel.
            val left = (box.x + 12.0).coerceIn(12.0, viewport.width - 12.0)
            val right = (box.x + box.width - 12.0).coerceIn(12.0, viewport.width - 12.0)
            val (wheelX, wheelY) = when (attempts++ % 4) {
                0 -> right to (bottom - 40.0)
                1 -> left to (bottom - 40.0)
                2 -> right to (bottom / 2.0)
                else -> viewport.width / 2.0 to (bottom / 2.0)
            }
            page().mouse().move(wheelX, wheelY)
            page().mouse().wheel(0.0, if (kotlin.math.abs(delta) < 60.0) {
                if (box.y < 0.0) -60.0 else 60.0
            } else delta)
            runCatching {
                page().waitForCondition(
                    {
                        val current = boundingBox()
                        current != null && kotlin.math.abs(current.y - box.y) >= 1.0
                    },
                    Page.WaitForConditionOptions().setTimeout(650.0)
                )
            }
        }
        error("Compose target did not settle inside the viewport: $this, last bounds=$lastBounds")
    }

    /**
     * A main-list control can be inside the browser window but clipped by the actual
     * Compose scroll viewport or covered by navigation. Scroll through the padded
     * list gutter, not the interactive map in the middle of the canvas. Wait for
     * settled coordinates and deliver one real pointer click; never retry a toggle.
     */
    protected fun Locator.clickComposeInMainList(
        horizontalFraction: Double = 0.5,
        browserBottomInset: Double = 0.0,
        minimumStableMillis: Long = 0L,
        timeout: Duration = Duration.ofSeconds(15),
    ) {
        require(minimumStableMillis >= 0L && !timeout.isZero && !timeout.isNegative)
        require(horizontalFraction in 0.0..1.0) { "Invalid horizontal click fraction: $horizontalFraction" }
        require(browserBottomInset.isFinite() && browserBottomInset >= 0.0)
        val target = settleInMainList(horizontalFraction, browserBottomInset = browserBottomInset,
            minimumStableMillis = minimumStableMillis, timeout = timeout)
        check(isEnabled()) { "Compose target is disabled: $this" }
        page().mouse().click(target.x + target.width * horizontalFraction, target.y + target.height / 2.0)
    }

    /** Touch the stable canvas coordinate without substituting a desktop mouse click. */
    protected fun Locator.tapComposeInMainList(
        horizontalFraction: Double = 0.5,
        browserBottomInset: Double = 0.0,
        minimumStableMillis: Long = 0L,
    ) {
        require(horizontalFraction in 0.0..1.0) { "Invalid horizontal tap fraction: $horizontalFraction" }
        require(browserBottomInset.isFinite() && browserBottomInset >= 0.0 && minimumStableMillis >= 0L)
        val target = settleInMainList(horizontalFraction, browserBottomInset = browserBottomInset, minimumStableMillis = minimumStableMillis)
        check(isEnabled()) { "Compose target is disabled: $this" }
        page().touchscreen().tap(target.x + target.width * horizontalFraction, target.y + target.height / 2.0)
    }

    /** A timed, real input gesture. Do not retry or replace the touch with a DOM click. */
    protected fun holdCopyCode(code: Locator, touch: Boolean = false, bottomInset: Double = 8.0) {
        // The browser dock reduces bottom clearance, not the top of the list.
        val box = code.settleInMainList(browserBottomInset = bottomInset)
        val x = box.x + box.width / 2
        val y = box.y + box.height / 2
        val holdMs = 800L
        if (!touch) {
            page.mouse().click(x, y, Mouse.ClickOptions().setDelay(holdMs.toDouble()))
            return
        }
        val devtools = context.newCDPSession(page)
        try {
            devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
                addProperty("type", "touchStart")
                add("touchPoints", JsonArray().apply {
                    add(JsonObject().apply {
                        addProperty("x", x)
                        addProperty("y", y)
                    })
                })
            })
            // The interval is the press duration, not a sleep for application state.
            val start = System.nanoTime()
            page.waitForCondition { System.nanoTime() - start >= holdMs * 1_000_000L }
            devtools.send("Input.dispatchTouchEvent", JsonObject().apply {
                addProperty("type", "touchEnd")
                add("touchPoints", JsonArray())
            })
        } finally {
            devtools.detach()
        }
    }

    /** Frame the real canvas viewport, including the bottom navigation clearance.
     * [timeout] bounds software-rendered 3x canvases, whose every frame can take half a second in CI. */
    protected fun Locator.scrollComposeInMainList(
        verticalInset: Double = 8.0,
        browserBottomInset: Double = 0.0,
        minimumStableMillis: Long = 0L,
        minimumTargetHeight: Double = 0.0,
        timeout: Duration = Duration.ofSeconds(15),
        gutterOnly: Boolean = false,
    ) {
        require(browserBottomInset.isFinite() && browserBottomInset >= 0.0 && minimumStableMillis >= 0L)
        require(minimumTargetHeight.isFinite() && minimumTargetHeight >= 0.0)
        settleInMainList(verticalInset = verticalInset, browserBottomInset = browserBottomInset, minimumStableMillis = minimumStableMillis,
            minimumTargetHeight = minimumTargetHeight, timeout = timeout, gutterOnly = gutterOnly)
    }

    private data class MainListBounds(val x: Double, val y: Double, val width: Double, val height: Double)

    private fun Locator.settleInMainList(
        horizontalFraction: Double = 0.5,
        verticalInset: Double = 8.0,
        browserBottomInset: Double = 0.0,
        minimumStableMillis: Long = 0L,
        minimumTargetHeight: Double = 0.0,
        timeout: Duration = Duration.ofSeconds(15),
        gutterOnly: Boolean = false,
    ): com.microsoft.playwright.options.BoundingBox {
        val list = page().locator("#main-scroll-list")
        list.waitFor()
        waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        val deadline = System.nanoTime() + timeout.toNanos()
        val targetAndList = or(list)
        // Playwright's locator union pierces Compose's open shadow roots. Read both
        // rectangles on the same display frame, without separate element-handle RPCs.
        // Slow browser transports previously exhausted the deadline after only three
        // valid samples, even though the entire target already fit in its viewport.
        fun sample(): Pair<MainListBounds, MainListBounds>? {
            val raw = targetAndList.evaluateAll(
                """nodes => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => {
                    const lists = nodes.filter(node => node.id === 'main-scroll-list');
                    const targets = nodes.filter(node => node.id !== 'main-scroll-list');
                    if (lists.length !== 1 || targets.length !== 1 ||
                        !lists[0].isConnected || !targets[0].isConnected) {
                        resolve([]);
                        return;
                    }
                    const visible = node => node.getClientRects().length > 0 &&
                        getComputedStyle(node).visibility === 'visible';
                    if (!visible(lists[0]) || !visible(targets[0])) {
                        resolve([]);
                        return;
                    }
                    const rect = node => {
                        const b = node.getBoundingClientRect();
                        return [b.x, b.y, b.width, b.height];
                    };
                    resolve([...rect(lists[0]), ...rect(targets[0])]);
                })))""",
            ) as? List<*> ?: return null
            if (raw.size != 8) return null
            val values = raw.map { (it as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null }
            fun bounds(offset: Int) = MainListBounds(values[offset], values[offset + 1], values[offset + 2], values[offset + 3])
            return bounds(0) to bounds(4)
        }
        var previous: MainListBounds? = null
        var previousViewport: MainListBounds? = null
        fun unchanged(before: MainListBounds?, after: MainListBounds) =
            before != null && kotlin.math.abs(before.x - after.x) < 1.0 &&
                kotlin.math.abs(before.y - after.y) < 1.0 && kotlin.math.abs(before.width - after.width) < 1.0 &&
                kotlin.math.abs(before.height - after.height) < 1.0

        var stableFrames = 0
        var stableSinceNs = 0L
        var attempts = 0
        var lastBounds = "unavailable"
        while (System.nanoTime() < deadline) {
            val geometry = sample()
            if (System.nanoTime() >= deadline) break
            if (geometry != null) {
                val (viewport, target) = geometry
                val top = viewport.y + verticalInset
                val listBottom = viewport.y + viewport.height - verticalInset
                // Keep mobile chrome clear without adding a matching inset at the top of the list.
                val bottom = if (browserBottomInset > 0) {
                    minOf(listBottom, requireNotNull(page().viewportSize()).height - browserBottomInset)
                } else listBottom
                val clickX = target.x + target.width * horizontalFraction
                lastBounds = "target=(x=${target.x}, y=${target.y}, w=${target.width}, h=${target.height}), " +
                    "list=(x=${viewport.x}, y=${viewport.y}, w=${viewport.width}, h=${viewport.height}), bottomInset=$verticalInset"
                if (target.width > 0 && target.height > 0 && target.height >= minimumTargetHeight &&
                    target.y >= top && target.y + target.height <= bottom &&
                    clickX >= viewport.x && clickX < viewport.x + viewport.width
                ) {
                    stableFrames = if (unchanged(previous, target) && unchanged(previousViewport, viewport)) {
                        stableFrames + 1
                    } else {
                        stableSinceNs = System.nanoTime()
                        0
                    }
                    if (stableFrames >= 3 && System.nanoTime() - stableSinceNs >= minimumStableMillis * 1_000_000L) {
                        // Keep the immutable, single-frame sample internally; return the existing
                        // Playwright CSS box contract without taking another browser sample.
                        return com.microsoft.playwright.options.BoundingBox().apply {
                            x = target.x; y = target.y; width = target.width; height = target.height
                        }
                    }
                    previous = target
                    previousViewport = viewport
                } else {
                    previous = null
                    previousViewport = null
                    stableFrames = 0
                    // A wheel event is animated by Compose. Send one bounded step, then wait for
                    // the target to move before issuing another; avoid accumulating stale deltas.
                    val delta = (target.y + target.height / 2.0 - (top + bottom) / 2.0)
                        .coerceIn(-viewport.height * 0.6, viewport.height * 0.6)
                    val wheelX = when (attempts++ % (if (gutterOnly) 2 else 3)) {
                        0 -> viewport.x + 12.0
                        1 -> viewport.x + viewport.width - 12.0
                        else -> viewport.x + viewport.width / 2.0
                    }
                    page().mouse().move(wheelX, (top + bottom) / 2.0)
                    page().mouse().wheel(0.0, delta)
                    runCatching {
                        page().waitForCondition({
                            val moved = sample()?.second
                            moved != null && kotlin.math.abs(moved.y - target.y) >= 1.0
                        }, Page.WaitForConditionOptions().setTimeout(650.0))
                    }
                }
            } else {
                previous = null
                previousViewport = null
                stableFrames = 0
            }
        }
        error("Compose control never settled inside the main scroll viewport: $this, last bounds=$lastBounds, unchangedSamples=$stableFrames")
    }

    protected fun Locator.tapCompose(bottomInset: Double, minimumStableMillis: Long = 0L) {
        val box = settleComposeTarget(bottomInset, requireWholeBounds = true, minimumStableMillis = minimumStableMillis)
        page().touchscreen().tap(box.x + box.width / 2.0, box.y + box.height / 2.0)
    }

    protected fun Locator.clickCompose(
        bottomInset: Double = 10.0,
        requireWholeBounds: Boolean = false,
        minimumStableMillis: Long = 0L,
    ) {
        val box = settleComposeTarget(bottomInset, requireWholeBounds, minimumStableMillis)
        check(isEnabled()) { "Compose target is disabled: $this" }
        // The semantic DOM mirrors the canvas; send pointer input to the validated canvas location.
        page().mouse().click(box.x + box.width / 2.0, box.y + box.height / 2.0)
    }

    /** The first-atlas layout container is not reliably exported by Compose Web semantics.
     * Require actual first-run controls instead; neither exists on the standard Overview.
     */
    protected fun waitForFirstAtlasControls() {
        page.locator("#first-atlas-import").waitFor()
        page.locator("#first-atlas-skip").waitFor()
    }

    protected fun openResetOverviewAfterFirstAtlas() {
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" &&
                java.net.URI(response.url()).path == "/api/v1/dashboard/summary"
        }) { page.navigate("$webBaseUrl/#/overview") }
        assertTrue(summary.ok(), "Expected the real reset account summary")
        val body = com.google.gson.JsonParser.parseString(summary.text()).asJsonObject
        for (field in listOf("totalFlights", "visitedPlaces", "visitedCountries", "totalRoadTrips", "activeRecordings")) {
            assertEquals(0, body.get(field).asInt, "Reset fixture must start with zero $field")
        }
        // A fresh browser with the verified empty summary must mount its chooser.
        // Ordinary stats and even the retry button can appear before hydration
        // completes. Use the actual Compose shadow-root skip, never that placeholder.
        dismissFirstAtlasForEmptyAccount()
    }

    /** A reset account lands on the real first-atlas entry. Skip using its actual control,
     * then wait for the standard Overview; never inject preferences or hidden navigation.
     */
    protected fun dismissFirstAtlasForEmptyAccount() = dismissFirstAtlasIfShown(requireChooser = true)

    /** Non-onboarding tests require a real ready Overview, with a physical skip only if the chooser is shown. */
    protected fun dismissFirstAtlasIfShown(requireChooser: Boolean = false): Boolean {
        data class Bounds(val x: Double, val y: Double, val width: Double, val height: Double)
        data class State(val skip: Bounds?, val pane: Bounds?, val dpr: Double,
                         val viewportWidth: Double, val viewportHeight: Double, val ready: Boolean)
        data class PendingWheel(val before: State, val delta: Double, val sentAt: Long)
        fun sample(): State? {
            val result = page.evaluate(
                """
        () => {
            const app = document.getElementById('tripventory-app');
            const hosts = Array.from(app?.querySelectorAll('compose-component') ?? []);
            const roots = [...new Set([app, ...hosts.map(h =>
                h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
            const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
            const box = node => {
                if (!node?.isConnected || !node.getClientRects().length) return null;
                for (let p = node; p; p = p.parentElement ?? p.getRootNode().host ?? null) {
                    const style = getComputedStyle(p);
                    if (p.matches('[inert],[hidden],[aria-hidden="true"]') ||
                        style.display === 'none' || style.visibility !== 'visible') return null;
                }
                const r = node.getBoundingClientRect();
                return r.width > 0 && r.height > 0 && [r.x,r.y,r.width,r.height].every(Number.isFinite)
                    ? [r.x,r.y,r.width,r.height] : null;
            };
            const skip = find('first-atlas-skip');
            const enabled = skip.length === 1 && skip[0].getAttribute('role') === 'button' &&
                !skip[0].matches(':disabled,[aria-disabled="true"]');
            const lists = find('main-scroll-list');
            const list = lists.length === 1 ? box(lists[0]) : null;
            const navs = find('main-bottom-navigation');
            const nav = navs.length === 1 ? box(navs[0]) : null;
            let pane = null;
            if (list && navs.length <= 1) {
                const left = Math.max(0, list[0]), top = Math.max(0, list[1]);
                const right = Math.min(innerWidth, list[0] + list[2]);
                let bottom = Math.min(innerHeight, list[1] + list[3]);
                if (nav && nav[1] > top && nav[0] < right && nav[0] + nav[2] > left)
                    bottom = Math.min(bottom, nav[1]);
                if (right > left && bottom > top) pane = [left,top,right-left,bottom-top];
            }
            const overview = find('overview-stats');
            const settled = find('overview-first-atlas-decision-settled');
            const ready = settled.length === 1 && overview.length === 1 && !!box(overview[0]) &&
                !document.getElementById('tripventory-startup') &&
                skip.length === 0 && find('first-atlas-entry').length === 0 &&
                find('first-atlas-import').length === 0 && (location.hash === '#/overview' || location.hash === '');
            return {skip: enabled ? box(skip[0]) : null, pane, dpr: devicePixelRatio,
                viewportWidth: innerWidth, viewportHeight: innerHeight, ready};
        }
                """.trimIndent(),
            ) as? Map<*, *> ?: return null
            fun bounds(key: String) = (result[key] as? List<*>)?.takeIf { it.size == 4 }
                ?.map { (it as Number).toDouble() }?.let { Bounds(it[0], it[1], it[2], it[3]) }
            val dpr = (result["dpr"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: return null
            val width = (result["viewportWidth"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: return null
            val height = (result["viewportHeight"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it > 0 } ?: return null
            return State(bounds("skip"), bounds("pane"), dpr, width, height, result["ready"] == true)
        }
        fun same(a: Bounds?, b: Bounds) = a != null &&
            kotlin.math.abs(a.x - b.x) < 1 && kotlin.math.abs(a.y - b.y) < 1 &&
            kotlin.math.abs(a.width - b.width) < 1 && kotlin.math.abs(a.height - b.height) < 1
        fun wheelFrame(state: State): WheelCssFrame {
            fun Bounds.css() = WheelCssRect(x, y, width, height)
            return WheelCssFrame(requireNotNull(state.pane).css(), state.viewportWidth, state.viewportHeight,
                state.dpr, listOf(state.skip?.css()))
        }
        fun sameFrame(a: State?, b: State): Boolean = a != null && b.skip != null && b.pane != null &&
            same(a.skip, b.skip) && same(a.pane, b.pane) && a.dpr == b.dpr &&
            a.viewportWidth == b.viewportWidth && a.viewportHeight == b.viewportHeight
        fun moved(a: State, b: State, delta: Double): Boolean {
            val x = a.skip ?: return false
            val y = b.skip ?: return false
            val pa = a.pane ?: return false
            val pb = b.pane ?: return false
            val displacement = (x.y - pa.y) - (y.y - pb.y)
            return same(pa, pb) && a.dpr == b.dpr && a.viewportWidth == b.viewportWidth &&
                a.viewportHeight == b.viewportHeight && kotlin.math.abs(x.x - y.x) < 1 &&
                kotlin.math.abs(x.width - y.width) < 1 && kotlin.math.abs(x.height - y.height) < 1 &&
                kotlin.math.abs(displacement) >= 1 && displacement * delta > 0
        }
        val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()
        val wheel = ObservedCssWheel()
        var anchor: Bounds? = null
        var oldPane: Bounds? = null
        var stable = 0L
        var samples = 0
        var pendingWheel: PendingWheel? = null
        var motionAnchor: State? = null
        var motionSince = 0L
        var motionSamples = 0
        var step = 0
        var clicked = false
        var readyAt = 0L
        page.waitForCondition({
            if (System.nanoTime() >= deadline) return@waitForCondition false
            val state = sample() ?: return@waitForCondition false
            val target = state.skip
            val pane = state.pane
            if (target != null && pane != null && !clicked) {
                readyAt = 0L
                val now = System.nanoTime()
                pendingWheel?.let { pending ->
                    if (!sameFrame(motionAnchor, state)) {
                        motionAnchor = state; motionSince = now; motionSamples = 0
                    } else motionSamples++
                    // Wait for this one physical wheel's actual settled CSS motion.
                    // A no-motion gutter gets 900ms within the existing deadline;
                    // a responsive reflow is never treated as measured displacement.
                    if (motionSamples < 2 || now - motionSince < 350_000_000L ||
                        (!moved(pending.before, state, pending.delta) && now - pending.sentAt < 900_000_000L))
                        return@waitForCondition false
                    wheel.observe(wheelFrame(pending.before), wheelFrame(state), pending.delta)
                    pendingWheel = null; motionAnchor = null; motionSamples = 0
                }
                val horizontallyInside = target.x >= pane.x && target.x + target.width <= pane.x + pane.width
                val inside = horizontallyInside && target.y >= pane.y && target.y + target.height <= pane.y + pane.height
                if (!inside) {
                    anchor = null
                    oldPane = null
                    samples = 0
                    // Vertical wheel cannot repair horizontal clipping or a target
                    // larger than the actual pane. Wait for the real responsive layout.
                    if (!horizontallyInside || target.height > pane.height) return@waitForCondition false
                    check(step < 20) { "First-atlas skip never entered the actual list viewport" }
                    val limit = pane.height * 0.6
                    val desiredCss = target.y + target.height / 2 - (pane.y + pane.height / 2)
                    val delta = wheel.command(desiredCss, limit)
                    if (kotlin.math.abs(delta) < 1.0 || System.nanoTime() >= deadline) return@waitForCondition false
                    val x = if (step++ % 2 == 0) pane.x + 8.0 else pane.x + pane.width - 8.0
                    page.mouse().move(x, pane.y + pane.height / 2)
                    if (System.nanoTime() >= deadline) return@waitForCondition false
                    page.mouse().wheel(0.0, delta)
                    pendingWheel = PendingWheel(state, delta, System.nanoTime())
                } else {
                    if (!same(anchor, target) || !same(oldPane, pane)) {
                        anchor = target
                        oldPane = pane
                        stable = System.nanoTime()
                        samples = 0
                    } else samples++
                    if (samples >= 2 && System.nanoTime() - stable >= 350_000_000L &&
                        System.nanoTime() < deadline) {
                        page.mouse().click(target.x + target.width / 2, target.y + target.height / 2)
                        clicked = true
                    }
                }
                return@waitForCondition false
            }
            anchor = null
            oldPane = null
            samples = 0
            motionAnchor = null
            motionSamples = 0
            if (!state.ready || (requireChooser && !clicked)) {
                readyAt = 0L
                return@waitForCondition false
            }
            if (readyAt == 0L) readyAt = System.nanoTime()
            System.nanoTime() - readyAt >= 350_000_000L && System.nanoTime() < deadline
        }, Page.WaitForConditionOptions().setTimeout(30_000.0))
        return clicked
    }


    /**
     * Clicks a transient Compose suggestion or dropdown option and waits for it to disappear from
     * the accessibility DOM so post-collapse sibling coordinates are flushed before the next click.
     */
    protected fun Locator.clickComposeAndDismiss() {
        clickCompose()
        waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
    }

    /**
     * Wait for authoritative flight history before clicking a header control.
     * The loading/empty transition changes the lazy-list geometry above Import
     * and Airport Tools; a visible semantics node alone is not a ready canvas.
     */
    protected fun Page.waitForReadyFlightHistory(
        totalLabel: java.util.regex.Pattern = java.util.regex.Pattern.compile("[0-9]+ flights?"),
    ) {
        locator("#tripventory-startup").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED)
        )
        locator("#flight-history-header").waitFor()
        // A mounted header still shows a dash while history is loading. Await the
        // existing readiness signal before checking the authoritative count.
        locator("#flight-history-availability").waitFor(
            Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN)
        )
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(locator("#flight-history-total"))
            .hasText(totalLabel)
    }

    /** Open imports only after the history hydration can no longer move the action. */
    protected fun Page.openFlightImport() {
        waitForReadyFlightHistory()
        locator("#open-flight-import").clickComposeInMainList()
        locator("#flight-import-back").waitFor()
    }

    /** The caller proves the actual tools destination, which may be composed lazily. */
    protected fun Page.openAirportTools() {
        waitForReadyFlightHistory()
        locator("#flight-airport-tools").clickComposeInMainList()
    }

    /** Open the capture editor from an initialized, real flight-history screen. */
    protected fun Page.openFlightEditor() {
        waitForReadyFlightHistory()
        // One real click, never retry a toggle. Require the actual editor transition
        // and focus handoff before sending input or interacting with its date picker.
        locator("#open-flight-editor").clickComposeInMainList()
        locator("#close-flight-editor").waitFor()
        locator("#origin-airport-field").waitFor()
        locator("#flight-origin-focus-ready").waitFor()
    }

    protected fun Page.selectAirportSuggestion(label: String) {
        getByRole(com.microsoft.playwright.options.AriaRole.BUTTON, Page.GetByRoleOptions().setName(label))
            .clickComposeAndDismiss()
    }

    protected fun Page.openVisits() {
        locator("#navigation-road_trips").clickCompose()
        locator("#trips-visits").clickComposeInMainList()
        locator("#visit-place-search").waitFor()
    }

    /** The actual outlined disclosure has a continuous contrasting rim on both long edges. */
    private fun hasStoryShareOutline(image: java.awt.image.BufferedImage): Boolean {
        val width = image.width
        val height = image.height
        if (width < 30 || height < 12) return false
        fun luma(rgb: Int) = ((rgb shr 16 and 255) * 299 + (rgb shr 8 and 255) * 587 + (rgb and 255) * 114) / 1000
        val columns = (width * 15 / 100 until width * 85 / 100 step maxOf(1, width / 100)).toList()
        val edgeRows = 0 until maxOf(2, height / 10)
        fun edge(bottom: Boolean): Boolean {
            val interior = if (bottom) height * 84 / 100 else height * 16 / 100
            return edgeRows.any { distance ->
                val row = if (bottom) height - 1 - distance else distance
                // On the sole dark theme the outline is brighter than its transparent
                // interior on BOTH edges. Absolute contrast also accepts the bright
                // passenger progress bar and dark lower edge of an airport card.
                columns.count { column -> luma(image.getRGB(column, row)) -
                    luma(image.getRGB(column, interior)) >= 10 } * 100 >= columns.size * 85
            }
        }
        // The real pill has a continuous bright rim around its left and right center,
        // not just two horizontal boundaries. A filled card can match long edges.
        fun side(right: Boolean): Boolean {
            val rows = height * 40 / 100..height * 60 / 100
            return rows.count { row ->
                val rim = (0..2).maxOf { distance ->
                    luma(image.getRGB(if (right) width - 1 - distance else distance, row))
                }
                val inside = luma(image.getRGB(if (right) width - 7 else 6, row))
                rim - inside >= 10
            } * 100 >= rows.count() * 85
        }
        return edge(false) && edge(true) && side(false) && side(true)
    }

    /** Material's 48dp accessible target can surround a shorter outlined button.
     * Require the actual continuous rim even when the touch target adds vertical padding. */
    protected fun Locator.requirePaintedStoryShare(): PaintBounds {
        scrollComposeInMainList(minimumStableMillis = 350L)
        check(isEnabled()) { "Story share action is disabled: $this" }
        return requireStablePaintedBounds(paintReady = { image ->
            (0..image.height / 6).any { inset ->
                hasStoryShareOutline(image.getSubimage(0, inset, image.width, image.height - 2 * inset))
            }
        })
    }

    protected fun Page.openOverviewDetails(countries: Boolean = false) {
        locator("#navigation-overview").clickCompose()
        waitForCondition { url().endsWith("#/overview") }
        val toggleId = if (countries) "overview-countries" else "overview-sets"
        val contentId = if (countries) "explore-section-countries" else "explore-omni-search"
        val content = locator("#$contentId")
        locator("#main-scroll-list").waitFor()
        val geometry = locator(listOf(
            "main-scroll-list", toggleId, contentId, "explore-hub", "explore-map-screen",
            "first-atlas-skip", "explore-ledger-screen", "explore-ledger-loading", "navigation-overview",
            "overview-disclosure-predecessors-ready", "overview-disclosure-shelf-ready",
            "overview-unvisited-airports-loading", "offline-copy-notice", "experience-wow-calendar",
        ).joinToString(", ") { "#$it" })
        data class Node(val id: String, val rect: OverviewDisclosureRect?, val enabled: Boolean)
        data class Snapshot(val nodes: List<Node>, val width: Double, val height: Double, val route: String,
                            val actualDisclosure: OverviewDisclosureRect?)
        fun sample(deadline: Long): Snapshot? {
            val remainingMillis = (deadline - System.nanoTime()) / 1_000_000L
            if (remainingMillis <= 0L) return null
            // The accessibility mirror can be slow to resolve individual handles.
            // One shadow-aware locator query samples all live witnesses atomically,
            // without repeatedly timing out while resolving a list we can already see.
            val result = geometry.evaluateAll(
                """
                async (nodes, waitMillis) => {
                    const framed = await new Promise(resolve => {
                        let done = false;
                        let first = 0, second = 0;
                        function finish(ok) {
                            if (done) return;
                            done = true;
                            clearTimeout(timer);
                            cancelAnimationFrame(first);
                            cancelAnimationFrame(second);
                            resolve(ok);
                        }
                        const timer = setTimeout(() => finish(false), waitMillis);
                        first = requestAnimationFrame(() => { second = requestAnimationFrame(() => finish(true)); });
                    });
                    if (!framed) return null;
                    function enabled(node) {
                        for (let parent = node; parent; parent = parent.parentElement || parent.getRootNode()?.host) {
                            if (parent.matches(':disabled,[aria-disabled="true"],[inert],[aria-hidden="true"]')) return false;
                        }
                        return true;
                    }
                    const trigger = nodes.find(node => node.id === 'overview-sets' || node.id === 'overview-countries');
                    const actual = trigger && window.__tripventoryOverviewDisclosureLayout?.[trigger.id];
                    return {
                        width: innerWidth, height: innerHeight, route: location.hash,
                        actualDisclosure: actual?.route === location.hash ? actual.rect : null,
                        rows: nodes.filter(node => node.isConnected).map(node => {
                            const r = node.getBoundingClientRect();
                            const style = getComputedStyle(node);
                            const visible = node.getClientRects().length > 0 &&
                                style.visibility !== 'hidden' && style.visibility !== 'collapse' &&
                                style.display !== 'none' && r.width > 0 && r.height > 0 &&
                                [r.x, r.y, r.width, r.height].every(Number.isFinite);
                            return {
                                id: node.id, rect: visible ? [r.x, r.y, r.width, r.height] : null,
                                enabled: enabled(node),
                            };
                        }),
                    };
                }
                """.trimIndent(),
                minOf(1_000L, remainingMillis).toDouble(),
            ) as? Map<*, *> ?: return null
            val rows = result["rows"] as List<*>
            val nodes = rows.map { row ->
                val data = row as Map<*, *>
                val values = (data["rect"] as? List<*>)?.map { (it as Number).toDouble() }
                Node(data["id"] as String, values?.let { OverviewDisclosureRect(it[0], it[1], it[2], it[3]) }, data["enabled"] == true)
            }
            val actual = (result["actualDisclosure"] as? List<*>)?.map { (it as Number).toDouble() }
                ?.takeIf { it.size == 4 && it.all { value -> value.isFinite() } && it[2] > 0 && it[3] > 0 }
                ?.let { OverviewDisclosureRect(it[0], it[1], it[2], it[3]) }
            return Snapshot(nodes, (result["width"] as Number).toDouble(), (result["height"] as Number).toDouble(),
                result["route"] as String, actual)
        }
        fun List<Node>.count(id: String) = count { it.id == id }
        fun List<Node>.bounds(id: String) = singleOrNull { it.id == id }?.rect
        fun List<Node>.contentMounted() = count("explore-map-screen") == 0 &&
            count("explore-hub") == 1 && count(contentId) == 1
        fun OverviewDisclosureRect.placedWithin(viewport: OverviewDisclosureRect): Boolean =
            // A lazy precomposed but unplaced node can export bounds at the list
            // origin. Do not treat it as an action target OR a direction witness.
            kotlin.math.abs(x - viewport.x) >= 1.0 || kotlin.math.abs(y - viewport.y) >= 1.0
        fun clippedViewport(viewport: OverviewDisclosureRect, snapshot: Snapshot): OverviewDisclosureRect {
            val nav = snapshot.nodes.bounds("navigation-overview")
            val phoneDockTop = nav?.y?.takeIf { it >= snapshot.height / 2.0 } ?: snapshot.height
            val left = maxOf(0.0, viewport.x - 1.0)
            val top = maxOf(0.0, viewport.y + 8.0)
            val right = minOf(snapshot.width, viewport.x + viewport.width + 1.0)
            val bottom = minOf(snapshot.height, phoneDockTop, viewport.y + viewport.height) - 8.0
            return OverviewDisclosureRect(left, top, right - left, bottom - top)
        }
        fun Snapshot.witness(): OverviewDisclosureWitness {
            val viewport = nodes.bounds("main-scroll-list")
            return OverviewDisclosureWitness(route, actualDisclosure, nodes.bounds(toggleId), viewport,
                viewport?.let { clippedViewport(it, this) }, nodes.singleOrNull { it.id == toggleId }?.enabled == true)
        }

        fun sameOptional(before: OverviewDisclosureRect?, after: OverviewDisclosureRect?) =
            if (after == null) before == null else after.unchanged(before)

        fun Snapshot.predecessorsSettled() =
            nodes.count("overview-disclosure-predecessors-ready") == 1 &&
            nodes.count("overview-disclosure-shelf-ready") == 1 &&
            nodes.count("overview-unvisited-airports-loading") == 0

        fun stablePredecessors(before: Snapshot, after: Snapshot) =
            before.predecessorsSettled() && after.predecessorsSettled() &&
            sameOptional(before.nodes.bounds("offline-copy-notice"), after.nodes.bounds("offline-copy-notice")) &&
            sameOptional(before.nodes.bounds("explore-hub"), after.nodes.bounds("explore-hub")) &&
            sameOptional(before.nodes.bounds("experience-wow-calendar"), after.nodes.bounds("experience-wow-calendar"))

        fun reveal(opened: Boolean): Snapshot {
            val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()
            var stableTarget: OverviewDisclosureRect? = null
            var stableViewport: OverviewDisclosureRect? = null
            var stableClip: OverviewDisclosureRect? = null
            var stableFrames = 0
            var stableSinceNs = 0L
            var nextWheelNs = 0L
            var lastSample = ""
            var lastGate = "awaiting placed target"
            var nudgedUnpaintedTrigger = false
            var previousPaint: ByteArray? = null
            var matchingPaintFrames = 0
            var paintStableSince = 0L
            fun resetPaint() { previousPaint = null; matchingPaintFrames = 0; paintStableSince = 0L }
            while (System.nanoTime() < deadline) {
                val snapshot = sample(deadline)
                if (snapshot == null) {
                    resetPaint()
                    stableTarget = null
                    stableViewport = null
                    stableClip = null
                    stableFrames = 0
                    continue
                }
                if (System.nanoTime() >= deadline) break
                check(snapshot.route == "#/overview") { "Overview disclosure left its route" }
                val nodes = snapshot.nodes
                if (opened && nodes.singleOrNull { it.id == "main-scroll-list" }?.enabled == false) {
                    error("Overview disclosure opened an unrelated modal; the main list is inert")
                }
                if (!opened && nodes.contentMounted()) return snapshot
                if (!opened && nodes.count("first-atlas-skip") == 1) {
                    dismissFirstAtlasForEmptyAccount()
                    continue
                }
                val viewport = nodes.bounds("main-scroll-list")
                val target = viewport?.let { list ->
                    (if (opened) nodes.bounds(contentId) else snapshot.actualDisclosure)?.takeIf {
                        it.placedWithin(list) && (!opened || nodes.contentMounted())
                    }
                }
                val clip = viewport?.let { clippedViewport(it, snapshot) }
                lastSample = "list=$viewport target=$target clip=$clip"
                if (viewport != null && target != null && clip != null && target.inside(clip)) {
                    if (!opened && (nodes.singleOrNull { it.id == toggleId }?.enabled != true || !snapshot.predecessorsSettled())) {
                        lastGate = "semantic trigger absent, duplicate, disabled or predecessors unsettled"
                        resetPaint()
                        stableTarget = null
                        stableViewport = null
                        stableClip = null
                        stableFrames = 0
                        continue
                    }
                    if (target.unchanged(stableTarget) && viewport.unchanged(stableViewport) && clip.unchanged(stableClip)) {
                        stableFrames++
                    } else {
                        resetPaint()
                        stableTarget = target
                        stableViewport = viewport
                        stableClip = clip
                        stableFrames = 0
                        stableSinceNs = System.nanoTime()
                    }
                    if (stableFrames >= 3 && System.nanoTime() - stableSinceNs >= 350_000_000L &&
                        System.nanoTime() < deadline
                    ) {
                        if (!opened) {
                            // The real Compose bounds, not the native accessibility mirror, are the
                            // pointer witness. A stale mirror can overlap a similarly outlined airport card.
                            // Confirm that the real outlined control is painted and still stable.
                            val pixels = paintFrame(deadline, PaintBounds(target.x, target.y, target.width, target.height))
                            val painted = pixels?.let { javax.imageio.ImageIO.read(it.inputStream()) }
                            val live = sample(deadline)
                            val liveTarget = live?.let { revalidateOverviewDisclosure(snapshot.witness(), it.witness()) }
                            if (pixels == null || painted == null || !hasOverviewDisclosureOutline(painted) ||
                                live == null || liveTarget == null || !stablePredecessors(snapshot, live)) {
                                lastGate = "initial paint/current-frame rejected: paint=${painted != null && hasOverviewDisclosureOutline(painted)} " +
                                    "before=${snapshot.witness()} live=${live?.witness()}"
                                resetPaint()
                                stableTarget = null; stableViewport = null; stableClip = null; stableFrames = 0
                                // One bounded real scroll below the preceding airport cards allows the
                                // layout to rebind; never click an unverified rectangle or retry a click.
                                if (!nudgedUnpaintedTrigger && toggleId == "overview-sets" && painted != null &&
                                    !hasOverviewDisclosureOutline(painted) && System.nanoTime() < deadline) {
                                    mouse().move(viewport.x + 12.0, viewport.y + viewport.height / 2.0)
                                    mouse().wheel(0.0, minOf(180.0, viewport.height / 5.0))
                                    nudgedUnpaintedTrigger = true
                                }
                                continue
                            }
                            // Require three identical real frames over at least 350 ms plus
                            // the original and final actual Compose geometry witnesses.
                            if (previousPaint?.contentEquals(pixels) == true) matchingPaintFrames++ else {
                                matchingPaintFrames = 0; paintStableSince = System.nanoTime()
                            }
                            previousPaint = pixels
                            if (matchingPaintFrames < 2 || System.nanoTime() - paintStableSince < 350_000_000L) continue
                            // Do all potentially slow semantics queries BEFORE the last
                            // paint witness. The last failing trace had >1s between its
                            // exact, correctly painted pill and the eventual click; a late
                            // Compose reflow moved the control by hundreds of pixels.
                            val lastSampled = sample(deadline)
                            val finalTarget = lastSampled?.witness()?.let { finalWitness ->
                                // Anchor against the original paint too, not a series
                                // of individually small but cumulative shifts.
                                revalidateOverviewDisclosure(snapshot.witness(), finalWitness)?.takeIf {
                                    revalidateOverviewDisclosure(live.witness(), finalWitness) != null &&
                                        lastSampled != null && stablePredecessors(snapshot, lastSampled) && stablePredecessors(live, lastSampled)
                                }
                            }
                            // The final sample must use the SAME actual Compose authority
                            // as the first paint, never the stale native mirror rectangle.
                            if (finalTarget == null) {
                                resetPaint()
                                lastGate = "final actual-frame rejected: live=${live.witness()} final=${lastSampled?.witness()}"
                                stableTarget = null; stableViewport = null; stableClip = null; stableFrames = 0
                                continue
                            }
                            val finalPixels = paintFrame(deadline, PaintBounds(finalTarget.x, finalTarget.y, finalTarget.width, finalTarget.height))
                            if (finalPixels == null || !pixels!!.contentEquals(finalPixels) ||
                                System.nanoTime() >= deadline) {
                                resetPaint()
                                lastGate = "final paint bytes rejected: captured=${finalPixels != null} " +
                                    "equal=${finalPixels != null && pixels?.contentEquals(finalPixels) == true}"
                                stableTarget = null; stableViewport = null; stableClip = null; stableFrames = 0
                                continue
                            }
                            // Immediately use the last actual painted geometry, without a
                            // round trip or artifact I/O between the witness and click.
                            // Preserve the exact bytes even when the subsequent click fails.
                            try {
                                mouse().click(finalTarget.x + finalTarget.width / 2.0, finalTarget.y + finalTarget.height / 2.0)
                            } finally {
                                bestEffortCapture {
                                    Files.write(artifactsDirectory().resolve(currentTestName).resolve("overview-disclosure-before-click.png"), finalPixels)
                                }
                            }
                        }
                        return snapshot
                    }
                    continue
                }
                resetPaint()
                stableTarget = null
                stableViewport = null
                stableClip = null
                stableFrames = 0
                // Never accumulate wheel motions around a stale geometry sample.
                // Reacquire on real animation frames, allowing a bounded interval
                // for a previous wheel to move the actual canvas first.
                if (viewport == null || System.nanoTime() < nextWheelNs) continue
                val step = viewport.height / 4.0
                check(step > 0) { "Overview list is not measurable" }
                val trigger = snapshot.actualDisclosure?.takeIf { it.placedWithin(viewport) }
                val ledger = sequenceOf("explore-ledger-screen", "explore-ledger-loading")
                    .mapNotNull { nodes.bounds(it) }
                    .firstOrNull { it.placedWithin(viewport) }
                val ledgerInView = ledger != null && ledger.y < viewport.y + viewport.height &&
                    ledger.y + ledger.height > viewport.y
                val delta = if (target != null) {
                    (target.y + target.height / 2.0 - (viewport.y + viewport.height / 2.0)).coerceIn(-step, step)
                } else if (trigger != null) {
                    val offset = trigger.y - (viewport.y + viewport.height / 3.0)
                    if (kotlin.math.abs(offset) >= 24.0) offset.coerceIn(-step, step) else step / 2.0
                } else if (ledgerInView) -step else step
                if (System.nanoTime() >= deadline) break
                mouse().move(viewport.x + 12.0, viewport.y + viewport.height / 2.0)
                if (System.nanoTime() >= deadline) break
                mouse().wheel(0.0, delta)
                nextWheelNs = System.nanoTime() + 700_000_000L
            }
            error("Overview disclosure ${if (opened) "content did not settle visibly" else "button did not mount"}: $lastSample lastGate=$lastGate")
        }
        reveal(opened = false)
        // Exactly one physical disclosure click; never toggle again or DOM-click.
        val opened = reveal(opened = true)
        assertTrue(url().endsWith("#/overview") && opened.nodes.contentMounted() && content.isVisible,
            "The requested Overview disclosure content must be visible after one real click on the Overview route")
    }

    /**
     * Picks a date with the app's tap-only step picker (Year, Month, Day, optional Until). [tag] is the field's header tag; the chips are
     * `<tag>-year-N`, `<tag>-month-N`, `<tag>-day-N` and `<tag>-end-<iso>`. Years outside the recent chips go through *Earlier* and their decade.
     * Assumes the field does not already hold a date in the same year (tapping a chosen value clears it).
     */
    protected fun Page.selectDate(
        tag: String, isoDate: String, until: String? = null, closesOnEndSelection: Boolean = false,
        openFromMainList: Boolean = false, openingStableMillis: Long = 200L,
    ) {
        val (year, month, day) = isoDate.split("-").map { it.toInt() }
        val field = locator("#$tag")
        if (openFromMainList && tag == "road-trip-dates") {
            // A receipt notice can move the picker by a whole row after it scrolls into view.
            field.scrollComposeInMainList(minimumStableMillis = openingStableMillis)
            field.clickPaintedControl("main-scroll-list")
        } else if (openFromMainList) field.clickComposeInMainList(minimumStableMillis = openingStableMillis)
        else field.clickCompose()
        locator("#$tag-step-year").clickCompose()
        val yearChip = locator("#$tag-year-$year")
        locator("#$tag-earlier").waitFor()
        if (yearChip.count() == 0) {
            locator("#$tag-earlier").clickCompose()
            locator("#$tag-decade-${year / 10 * 10}").clickCompose()
        }
        yearChip.clickCompose()
        locator("#$tag-month-$month").clickCompose()
        locator("#$tag-day-$day").clickCompose()
        if (until != null) locator("#$tag-end-$until").clickCompose()
        val done = locator("#$tag-done")
        if (closesOnEndSelection) {
            require(until != null)
            // StepDateRangeField closes itself when its final day is selected.
            // A stale Done semantic node may still be mounted above the bottom navigation.
            done.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        } else if (done.count() > 0) {
            done.clickCompose()
        }
    }

    /** Changes only the day of a field that already holds a date (it opens on its day grid). */
    protected fun Page.selectDay(tag: String, day: Int) {
        locator("#$tag").clickCompose()
        locator("#$tag-day-$day").clickCompose()
    }

    protected fun Locator.containsActiveElement(): Boolean =
        evaluate(
            "element => element === document.activeElement || element.contains(document.activeElement) || " +
                "element.getAttribute('aria-label') === document.activeElement?.getAttribute('aria-label')"
        ) as Boolean

    /** Compose Web routes keyboard input through the focused backing input, not the
     * accessibility mirror itself. Click the semantic node to focus Compose, then send
     * keyboard events through the page so focus remains on Compose's backing input.
     */
    protected fun Page.fillCompose(
        label: String,
        value: String,
        testTagOverride: String? = null,
        inMainList: Boolean = false,
    ) {
        // Stable Compose testTag values render as DOM id attributes inside the shadow tree.
        val testTag = testTagOverride ?: when (label) {
            "Origin airport" -> "origin-airport-field"
            "Destination airport" -> "destination-airport-field"
            "Trip name (optional)" -> "road-trip-title"
            "Find a place" -> "road-trip-city-search"
            "Search country or territory" -> "country-search"
            "CSV content" -> "flight-csv-input"
            "Search a city, attraction or place", "Where have you been?" -> "visit-place-search"
            "New collection" -> "collection-name"
            "Add a place" -> "collection-place-search"
            "Booking code" -> "flight-detail-booking-field"
            "Search airports" -> "airport-search"
            "Search flights" -> "flight-filter-search"
            "Search countries, cities, sights or airports", "Search sights and UNESCO places" -> "explore-omni-search"
            else -> error("No stable Compose test tag mapped for field '$label'")
        }
        val field = locator("#$testTag")
        val expected = value.trim()
        if (field.evaluate("element => element instanceof HTMLInputElement") == true) {
            if (field.inputValue().trim() == expected) return
            if (inMainList) field.scrollComposeInMainList()
            field.click()
            keyboard().press("ControlOrMeta+A")
            keyboard().insertText(value)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(field).hasValue(value)
            return
        }
        val browserName = context().browser()?.browserType()?.name()
        for (attempt in 1..3) {
            if (field.textContent().orEmpty().trim() == expected) return
            if (inMainList) field.clickComposeInMainList() else field.clickCompose()
            evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
            val existing = field.textContent().orEmpty()
            if (existing.isNotEmpty()) {
                keyboard().press("Control+A")
                evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                // WebKit and Firefox replace the Control+A selection atomically on insertText without
                // emptying Compose's contenteditable SPAN (Backspace empties it and drops focus on
                // Firefox, while Chromium clears cleanly with Backspace).
                if (browserName != "webkit" && browserName != "firefox") {
                    keyboard().press("Backspace")
                    evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                }
                keyboard().insertText(value)
            } else {
                keyboard().insertText(value)
            }
            val synced = runCatching {
                com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(field).hasText(
                    expected,
                    com.microsoft.playwright.assertions.LocatorAssertions.HasTextOptions().setTimeout(3000.0)
                )
            }.isSuccess
            if (synced) return
        }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(field).hasText(expected)
    }

    protected fun enableManualCountryMarking() {
        val request = backendRequest("/__test/manual-country-marking")
            .timeout(Duration.ofSeconds(5))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.discarding())
        assertEquals(204, response.statusCode(), "Local test hook must switch on marking countries by hand")
    }

    /** Seeds one flight through the real API so list and detail tests do not depend on provider search. */
    protected fun seedManualFlight(number: String, origin: String, destination: String, departure: String, arrival: String, timePrecision: String = "EXACT_INSTANT", status: String = "COMPLETED"): String {
        val body = """{"clientMutationId":"${java.util.UUID.randomUUID()}","flight":{"flightNumber":"$number","originIata":"$origin","destinationIata":"$destination","departure":{"localDateTime":"$departure"},"arrival":{"localDateTime":"$arrival"},"status":"$status","timePrecision":"$timePrecision"}}"""
        val request = backendRequest("/api/v1/flights/manual")
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(201, response.statusCode(), "Seeding a flight must succeed: ${response.body()}")
        return response.body()
    }

    protected open fun resetDemoTravelData() {
        val request = backendRequest("/__test/reset")
            .timeout(Duration.ofSeconds(5))
            .POST(HttpRequest.BodyPublishers.noBody())
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.discarding())
        assertEquals(204, response.statusCode(), "E2E test isolation endpoint must clear the local demo user's travel data")
    }

    protected fun attachBrowserDiagnostics(targetPage: Page, artifacts: Path) {
        targetPage.onPageError { errorMessage ->
            pageErrors += errorMessage
            Files.writeString(artifacts.resolve("page-errors.log"), errorMessage + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
        }
        targetPage.onConsoleMessage { message ->
            if (message.text().matches(Regex("TV_OFFLINE_COPY scope=[a-z-]+ outcome=[A-Za-z-]+"))) println(message.text())
            // Capture only fixed stage names. No request URLs, identifiers or payloads.
            val historyStage = message.text().removePrefix("TV_HISTORY_STAGE ")
            if (message.text().startsWith("TV_HISTORY_STAGE ") && historyStage in setOf(
                    "START", "TIMED_READ", "TIMED_OK", "TIMED_FAILED", "TIMED_CHECKED",
                    "DATE_READ", "DATE_OK", "DATE_FAILED", "DATE_CHECKED", "TIMED_CACHE_DONE",
                    "DATE_CACHE_DONE", "SETTLED_READY", "SETTLED_CACHED", "SETTLED_PARTIAL", "SETTLED_UNAVAILABLE",
                    "UI_HEADER_LOADING", "UI_HEADER_READY", "UI_HEADER_CACHED", "UI_HEADER_PARTIAL", "UI_HEADER_UNAVAILABLE",
                )) {
                if (flightHistoryStages.size >= 24) flightHistoryStages.removeFirst()
                flightHistoryStages.addLast(historyStage)
            }
            if (message.type() == "error") {
                // Chromium can omit the HTTP reason phrase ("404 ()"). Accept only a
                // deliberately requested resource at its exact observed URL, not arbitrary 404s.
                val sourceUrl = message.location().replace(Regex(":\\d+:\\d+$"), "")
                val expectedNotFound = sourceUrl in expectedNotFoundResourceUrls &&
                    message.text().startsWith("Failed to load resource: the server responded with a status of 404 ")
                val expectedForbidden = sourceUrl in expectedForbiddenResourceUrls &&
                    message.text().startsWith("Failed to load resource: the server responded with a status of 403 ")
                val snapshotDisconnected = isDisconnectedSnapshotConsole(sourceUrl, message.text(), disconnectSnapshotUrl)
                if (snapshotDisconnected) println("AIRPORT_OFFLINE_SNAPSHOT_CONSOLE phase=disconnecting")
                val expectedBadRequest = sourceUrl in expectedBadRequestResourceUrls &&
                    message.text().startsWith("Failed to load resource: the server responded with a status of 400 ")
                if (!expectedNotFound && !expectedForbidden && !expectedBadRequest) consoleErrors += message.text()
                Files.writeString(artifacts.resolve("console-errors.log"), message.text() + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
        targetPage.onRequestFailed { request ->
            // Superseded read queries are cancelled by the app on purpose; actual mutation failures stay red.
            val cancelled = request.failure() == "net::ERR_ABORTED" || request.failure() == "Load request cancelled"
            val supersededRead = isSupersededApiRead(request.method(), request.url(), request.failure())
            val cancelledByClose = closingContext && (cancelled || request.failure() == "NS_BINDING_ABORTED")
            // Closing a context intentionally cancels outstanding requests; other errors and all 5xx still fail.
            if (request.url().contains("/api/") && !supersededRead && !cancelledByClose) {
                val detail = "${request.method()} ${request.url()}: ${request.failure()}"
                if (isDisconnectedSnapshotRead(request.method(), request.url(), request.failure(), disconnectSnapshotUrl)) {
                    println("AIRPORT_OFFLINE_SNAPSHOT_FAILED phase=disconnecting")
                }
                failedApiRequests += detail
                Files.writeString(artifacts.resolve("failed-api-requests.log"), detail + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
        targetPage.onResponse { response ->
            if (response.status() == 409) apiConflicts.record(response.request().method(), response.url())
            if (response.url().contains("/api/") && response.status() >= 500) {
                val detail = "${response.status()} ${response.request().method()} ${response.url()}"
                serverErrorResponses += detail
                Files.writeString(artifacts.resolve("api-5xx-responses.log"), detail + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND)
            }
        }
    }

    protected fun withFailureArtifact(block: () -> Unit) {
        try {
            block()
        } catch (failure: Throwable) {
            bestEffortCapture { page.screenshot(Page.ScreenshotOptions().setFullPage(true).setPath(artifactsDirectory().resolve(currentTestName).resolve("failure.png"))) }
            // Printed so the CI job log alone shows what was on screen when the test failed.
            bestEffortCapture {
                println("FAILURE-DIAG [$currentTestName] url=${page.url()}")
                println("FAILURE-DIAG visible text: " + page.locator("body").innerText().replace('\n', '|').take(1500))
            }
            bestEffortCapture { println("FAILURE-DIAG semantics: " + page.collectFailureSemantics()) }
            if (flightHistoryStages.isNotEmpty()) println("FAILURE-DIAG flight-history-stages: " + flightHistoryStages.joinToString(","))
            throw failure
        }
    }

    /** Snapshot bounded, known control IDs only; do not log arbitrary DOM identifiers or suffixes. */
    protected fun Page.collectFailureSemantics(): String = evaluate(
        """
        () => {
            const knownIds = new Set([
                'explore-omni-search', 'explore-filter-toggle', 'explore-facet-search',
                'explore-facet-search-reset', 'explore-facet-done', 'entity-history-retry',
                'wrapped-tab-cards', 'wrapped-tab-video', 'wrapped-period-lifetime',
                'motion-play', 'motion-pause', 'motion-replay', 'motion-geography',
                'motion-settings-toggle', 'motion-keyboard', 'flight-airport-tools-focused',
                'record-airport-north-focused', 'record-airport-south-focused',
                'record-observed-highest-focused', 'record-observed-lowest-focused',
                'record-place-north-focused', 'record-place-south-focused',
                'record-place-highest-focused', 'origin-airport-field', 'destination-airport-field',
                'personal-records-data-settled', 'personal-records-data-loading'
            ]);
            const knownFamilies = [
                'explore-filter-status', 'explore-filter-category', 'explore-filter-rarity',
                'explore-filter-set', 'explore-filter-country', 'explore-filter-continent',
                'wrapped-period'
            ];
            const tags = new Set(['button', 'canvas', 'div', 'input', 'select', 'textarea']);
            const roles = new Set(['button', 'checkbox', 'combobox', 'option', 'radio',
                'searchbox', 'slider', 'switch', 'tab', 'textbox']);
            const known = (allowed, value) => allowed.has(value) ? value : null;
            // Keep a known family only, even when its suffix looks like a valid safe token.
            const controlId = id => known(knownIds, id) ??
                knownFamilies.find(family => id.startsWith(family + '-')) ?? null;
            const describe = node => node ? {
                tag: known(tags, node.localName), id: controlId(node.id), role: known(roles, node.getAttribute("role"))
            } : null;
            let focus = document.activeElement;
            for (let depth = 0; depth < 12 && focus?.shadowRoot?.activeElement; depth++) {
                focus = focus.shadowRoot.activeElement;
            }
            // Compose 1.13 creates its eagerly enabled semantics mirror in an open
            // shadow root; paint can succeed before this DOM is populated. Count the
            // mirror and exact public controls, without recording text or arbitrary IDs.
            const startupIds = new Set([
                'first-atlas-entry', 'first-atlas-story-voice', 'first-atlas-story-text',
                'first-atlas-import', 'first-atlas-add-manual', 'first-atlas-skip',
                'navigation-overview', 'navigation-flights', 'navigation-road_trips',
                'navigation-explore', 'navigation-achievements', 'navigation-settings',
                'main-bottom-navigation', 'main-scroll-list',
                'overview-worldmark', 'overview-worldmark-rings', 'overview-stats',
                'home-sights-browse-all', 'country-map-canvas'
            ]);
            const startupControls = Object.fromEntries(Array.from(startupIds, id => [id, {count: 0, matches: []}]));
            const worldmarkNameMatches = [];
            let worldmarkNameCount = 0;
            const composeRoots = [];
            const composeRootByElement = new Map();
            const canvasFrames = [];
            let composeHosts = 0, composeRootCount = 0, canvasCount = 0, openShadows = 0;
            let shadowDepthTruncated = false;
            const rect = node => {
                const box = node.getBoundingClientRect();
                return [box.x, box.y, box.width, box.height].map(value =>
                    Number.isFinite(value) ? Math.round(value * 10) / 10 : null);
            };
            const ancestry = node => {
                let inert = false, ariaHidden = false, layoutHidden = false, depth = 0;
                let current = node;
                for (; current && depth < 64; depth++) {
                    inert ||= current.hasAttribute('inert');
                    ariaHidden ||= current.getAttribute('aria-hidden') === 'true';
                    const style = getComputedStyle(current);
                    layoutHidden ||= current.hasAttribute('hidden') || style.display === 'none' ||
                        style.visibility === 'hidden' || style.visibility === 'collapse';
                    current = current.parentElement ?? current.getRootNode().host ?? null;
                }
                // Opacity zero is intentional for the Compose semantics mirror, not
                // evidence that its nodes are unavailable to accessibility tools.
                return { inert, ariaHidden, layoutHidden, ancestryTruncated: current !== null };
            };
            const findMarked = '[aria-selected="true"][id], [aria-checked="true"][id], [aria-pressed="true"][id]';
            const selected = [];
            const recordFocus = [];
            const recordState = [];
            const walker = root => document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
            const stack = [walker(document)];
            let visited = 0;
            while (stack.length && visited < 2048) {
                const node = stack[stack.length - 1].nextNode();
                if (!node) { stack.pop(); continue; }
                visited++;
                if (node.localName === 'compose-component') composeHosts++;
                if (node.id === 'cmp_a11y_root') {
                    composeRootCount++;
                    if (composeRoots.length < 4) {
                        const report = {
                            children: node.childElementCount, descendantsVisited: 0,
                            roles: {}, bounds: rect(node), ...ancestry(node)
                        };
                        composeRoots.push(report);
                        composeRootByElement.set(node, report);
                    }
                } else {
                    const owner = composeRootByElement.get(node.closest('#cmp_a11y_root'));
                    if (owner) {
                        owner.descendantsVisited++;
                        const role = node.getAttribute('role');
                        if (role !== null) {
                            const bucket = known(roles, role) ?? 'other';
                            owner.roles[bucket] = (owner.roles[bucket] ?? 0) + 1;
                        }
                    }
                }
                // Match only the known English UI title, never report an arbitrary
                // accessibility label (it may include a private travel summary).
                const label = node.getAttribute('aria-label') ?? '';
                if (label === 'Your Worldmark' || label.startsWith('Your Worldmark. ')) {
                    worldmarkNameCount++;
                    if (worldmarkNameMatches.length < 2) worldmarkNameMatches.push({
                        expectedId: node.id === 'overview-worldmark',
                        tag: known(tags, node.localName), role: known(roles, node.getAttribute('role')),
                        bounds: rect(node), ...ancestry(node),
                        inComposeRoot: node.closest('#cmp_a11y_root') !== null
                    });
                }
                if (startupIds.has(node.id)) {
                    const report = startupControls[node.id];
                    report.count++;
                    if (report.matches.length < 2) {
                        report.matches.push({
                            tag: known(tags, node.localName), role: known(roles, node.getAttribute('role')),
                            bounds: rect(node), ...ancestry(node),
                            inComposeRoot: node.closest('#cmp_a11y_root') !== null
                        });
                    }
                }
                if (node.localName === 'canvas') {
                    canvasCount++;
                    if (canvasFrames.length < 4) canvasFrames.push({
                        width: node.width, height: node.height, clientWidth: node.clientWidth,
                        clientHeight: node.clientHeight, bounds: rect(node)
                    });
                }
                if (knownIds.has(node.id) && node.id.endsWith('-focused') && recordFocus.length < 12) {
                    recordFocus.push(describe(node));
                }
                if (node.id === 'personal-records-data-settled' || node.id === 'personal-records-data-loading') {
                    if (recordState.length < 2) recordState.push(node.id);
                }
                if (selected.length < 12 && node.matches(findMarked)) {
                    const control = describe(node);
                    if (control.id !== null) selected.push(control);
                }
                if (node.shadowRoot) {
                    openShadows++;
                    if (stack.length < 12) stack.push(walker(node.shadowRoot));
                    else shadowDepthTruncated = true;
                }
            }
            return JSON.stringify({
                focus: describe(focus), selected, recordFocus, recordState,
                startup: {
                    visibility: known(new Set(['visible', 'hidden', 'prerender']), document.visibilityState),
                    focused: document.hasFocus(), dpr: window.devicePixelRatio,
                    viewport: [window.innerWidth, window.innerHeight], visited,
                    truncated: stack.length > 0 || shadowDepthTruncated,
                    openShadows, composeHosts, composeRootCount, composeRoots,
                    canvasCount, canvasFrames, controls: startupControls,
                    worldmarkNameCount, worldmarkNameMatches
                }
            });
        }
        """.trimIndent(),
    ) as String

    /** Permanent, reusable review checkpoint. No request means no review images. */
    protected fun evidenceRequested(view: String): Boolean =
        System.getenv("TRIPVENTORY_SCREENSHOT_VIEWS").orEmpty().split(",").contains(view)

    private fun remainingPaintRpcMillis(deadline: Long, capMillis: Double): Double? {
        val remaining = (deadline - System.nanoTime()) / 1_000_000.0
        return if (remaining > 0.0) minOf(capMillis, remaining).coerceAtLeast(1.0) else null
    }

    private fun Locator.paintBounds(deadline: Long): com.microsoft.playwright.options.BoundingBox? {
        val timeout = remainingPaintRpcMillis(deadline, 500.0) ?: return null
        return try { boundingBox(Locator.BoundingBoxOptions().setTimeout(timeout)) }
        catch (_: com.microsoft.playwright.TimeoutError) { null }
    }

    protected data class PaintBounds(val x: Double, val y: Double, val width: Double, val height: Double)

    // One browser snapshot avoids four independent element-handle lookups per frame.
    // Locator unions preserve Playwright's traversal of Compose's open shadow roots.
    private data class PaintLayout(val target: PaintBounds, val pane: PaintBounds, val notice: PaintBounds?)

    private fun Locator.paintLayout(
        containerId: String, deadline: Long, allowSettledNotice: Boolean, nationalParksLayoutWitness: Boolean,
        seasonalOptionLayoutWitness: Boolean,
    ): PaintLayout? {
        if (System.nanoTime() >= deadline) return null
        val raw = evaluateAll(
            """(nodes, args) => {
                const {containerId, allowSettledNotice, nationalParksLayoutWitness, seasonalOptionLayoutWitness} = args;
                if (nodes.length < 2 || nodes.length > 3 || nodes.some(n => !n.id || !n.isConnected || !n.getClientRects().length ||
                    getComputedStyle(n).visibility !== 'visible')) return [];
                const containers = nodes.filter(n => n.id === containerId);
                const notices = nodes.filter(n => n.id === 'offline-copy-notice');
                const targets = nodes.filter(n => n.id !== containerId && n.id !== 'offline-copy-notice');
                if (containers.length !== 1 || targets.length !== 1 || notices.length > 1 ||
                    (notices.length && !allowSettledNotice)) return [];
                const rect = n => {
                    const b = n.getBoundingClientRect();
                    return [b.x, b.y, b.width, b.height];
                };
                let target = rect(targets[0]);
                if (nationalParksLayoutWitness) {
                    const actual = window.__tripventoryNationalParksChoiceLayout;
                    if (targets[0].id !== 'collection-select-WORLD_NATIONAL_PARKS' ||
                        location.hash !== '#/explore/collections' || actual?.route !== location.hash ||
                        !Array.isArray(actual.rect) || actual.rect.length !== 4 ||
                        !actual.rect.every(Number.isFinite) || actual.rect[2] <= 0 || actual.rect[3] <= 0) return [];
                    for (let parent = targets[0]; parent; parent = parent.parentElement || parent.getRootNode()?.host) {
                        if (parent.matches(':disabled,[aria-disabled="true"],[inert],[aria-hidden="true"]')) return [];
                    }
                    // The native mirror identifies the enabled tile but must never supply its click or crop coordinates.
                    target = actual.rect;
                }
                const targetNode = targets[0];
                if (seasonalOptionLayoutWitness) {
                    const id = targetNode.id;
                    if (id !== 'collection-add-a1a0a188-efdc-6a1d-2abe-b9980c45fb1c' &&
                        id !== 'collection-add-e2a21283-f9b7-26e7-864c-b426d39a2a7e') return [];
                    const actual = window.__tripventorySeasonalCollectionOptionLayout?.[id.slice('collection-add-'.length)];
                    if (location.hash !== '#/explore/collections' || actual?.route !== location.hash ||
                        !Array.isArray(actual.rect) || actual.rect.length !== 4 ||
                        !actual.rect.every(Number.isFinite) || actual.rect[2] <= 0 || actual.rect[3] <= 0) return [];
                    for (let parent = targetNode; parent; parent = parent.parentElement || parent.getRootNode()?.host) {
                        if (parent.matches(':disabled,[aria-disabled="true"],[inert],[aria-hidden="true"]')) return [];
                    }
                    // Use the mirror only for semantic identity; the real Compose rectangle is authoritative.
                    target = actual.rect;
                }
                return [...target, ...rect(containers[0]), ...(notices.length ? rect(notices[0]) : [])];
            }""", mapOf("containerId" to containerId, "allowSettledNotice" to allowSettledNotice,
                "nationalParksLayoutWitness" to nationalParksLayoutWitness,
                "seasonalOptionLayoutWitness" to seasonalOptionLayoutWitness),
        ) as? List<*> ?: return null
        if (raw.size !in setOf(8, 12) || System.nanoTime() >= deadline) return null
        val values = raw.map { (it as? Number)?.toDouble()?.takeIf { it.isFinite() } ?: return null }
        fun bounds(i: Int) = PaintBounds(values[i], values[i + 1], values[i + 2], values[i + 3])
        return PaintLayout(bounds(0), bounds(4), if (raw.size == 12) bounds(8) else null)
    }

    private fun Page.paintFrame(deadline: Long, clip: PaintBounds? = null): ByteArray? {
        // GPU screenshot encoding can take longer than a geometry RPC, but must
        // never outlive the one end-to-end admission deadline.
        val timeout = remainingPaintRpcMillis(deadline, 2500.0) ?: return null
        val options = Page.ScreenshotOptions().setTimeout(timeout)
        clip?.let { options.setClip(it.x, it.y, it.width, it.height) }
        return try { screenshot(options) }
        catch (_: com.microsoft.playwright.TimeoutError) { null }
    }

    /**
     * A semantic rectangle can remain unchanged while the Compose canvas is one layout behind.
     * For the few map-adjacent actions with a demonstrated stale hit, require three actual
     * identical painted target frames over at least 350 ms, and re-read the complete geometry
     * after each capture. This runs even when no screenshot publication was requested.
     */
    protected fun Locator.clickPaintedControl(
        containerId: String, reframeMainList: Boolean = false, nationalParksLayoutWitness: Boolean = false,
        seasonalOptionLayoutWitness: Boolean = false,
        allowStableNotice: Boolean = false, reframeOnShift: Boolean = false,
    ) {
        check(isEnabled()) { "Compose target is disabled: $this" }
        val box = requireStablePaintedBounds(
            verticalInset = if (nationalParksLayoutWitness || seasonalOptionLayoutWitness) 8.0 else 0.0,
            containerId = containerId, reframeMainList = reframeMainList,
            nationalParksLayoutWitness = nationalParksLayoutWitness,
            seasonalOptionLayoutWitness = seasonalOptionLayoutWitness,
            allowStableNotice = allowStableNotice, reframeOnShift = reframeOnShift,
        )
        page().mouse().click(box.x + box.width / 2.0, box.y + box.height / 2.0)
    }

    /**
     * Admit one real, seated pointer press on an identified canvas control.
     * Recheck its painted bounds after pointer entry, before issuing any down/up.
     * A moved frame may reseat the pointer, but the caller never retries the press.
     */
    protected fun Locator.seatPaintedControl(
        allowStableNotice: Boolean = false,
        paintReady: (java.awt.image.BufferedImage) -> Boolean,
    ): PaintBounds {
        fun painted() = requireStablePaintedBounds(
            verticalInset = 8.0, reframeOnShift = true, allowStableNotice = allowStableNotice, paintReady = paintReady,
        )
        repeat(3) {
            check(isEnabled()) { "Compose target is disabled: $this" }
            val before = painted()
            val x = before.x + before.width / 2.0
            val y = before.y + before.height / 2.0
            page().mouse().move(x, y)
            val after = painted()
            if (kotlin.math.abs(after.x + after.width / 2.0 - x) < 1.0 &&
                kotlin.math.abs(after.y + after.height / 2.0 - y) < 1.0 &&
                kotlin.math.abs(after.width - before.width) < 1.0 &&
                kotlin.math.abs(after.height - before.height) < 1.0) {
                check(isEnabled()) { "Compose target became disabled: $this" }
                return after
            }
        }
        error("Compose target moved after pointer seating; refusing to press a different control: $this")
    }

    private data class SeatedPaintTarget(val target: PaintBounds, val x: Double, val y: Double, val deadline: Long)

    private fun samePaintBounds(a: PaintBounds, b: PaintBounds): Boolean =
        kotlin.math.abs(a.x - b.x) < 1.0 && kotlin.math.abs(a.y - b.y) < 1.0 &&
            kotlin.math.abs(a.width - b.width) < 1.0 && kotlin.math.abs(a.height - b.height) < 1.0

    private fun Locator.seatPaintedControlUntil(
        allowStableNotice: Boolean,
        browserBottomInset: Double,
        verticalInset: Double,
        containerId: String,
        fullCssFrames: Boolean,
        slowTwoPhaseAdmission: Boolean,
        paintReady: (java.awt.image.BufferedImage) -> Boolean,
    ): SeatedPaintTarget {
        // Country Memories previously used independent 30s pre/post passes.
        // Keep their combined 60s ceiling (including the final proof) only for
        // that slow control; ordinary and desktop Full list remain 30s total.
        val deadline = System.nanoTime() + Duration.ofSeconds(if (slowTwoPhaseAdmission) 60L else 30L).toNanos()
        fun painted(reframe: Boolean): PaintBounds {
            // Reserve a bounded chance to reseat after a moved hover frame,
            // without extending the original end-to-end admission budget.
            val phaseSeconds = if (slowTwoPhaseAdmission || reframe) 30L else if (fullCssFrames) 15L else 10L
            val segmentDeadline = minOf(deadline, System.nanoTime() + Duration.ofSeconds(phaseSeconds).toNanos())
            return requireStablePaintedBoundsUntil(
                browserBottomInset = browserBottomInset, verticalInset = verticalInset, containerId = containerId,
                reframeOnShift = reframe && containerId == "main-scroll-list", allowStableNotice = allowStableNotice,
                deadline = segmentDeadline, fullCssFrames = fullCssFrames, paintReady = paintReady,
            )
        }
        repeat(3) {
            val enabledTimeout = remainingPaintRpcMillis(deadline, 500.0) ?: error("Painted control admission expired: $this")
            check(isEnabled(Locator.IsEnabledOptions().setTimeout(enabledTimeout))) { "Compose target is disabled: $this" }
            val before = painted(reframe = true)
            val x = before.x + before.width / 2.0
            val y = before.y + before.height / 2.0
            page().mouse().move(x, y)
            // Post-entry proof must not scroll or move the pointer to a gutter.
            // If it cannot settle without reframing, start a new seating pass;
            // this is not a second press. Only an actual timeout is recoverable.
            val after = try { painted(reframe = false) }
            catch (_: com.microsoft.playwright.TimeoutError) {
                if (System.nanoTime() >= deadline) error("Painted control seating expired: $this")
                return@repeat
            }
            if (kotlin.math.abs(after.x + after.width / 2.0 - x) < 1.0 &&
                kotlin.math.abs(after.y + after.height / 2.0 - y) < 1.0 &&
                kotlin.math.abs(after.width - before.width) < 1.0 &&
                kotlin.math.abs(after.height - before.height) < 1.0) {
                val timeout = remainingPaintRpcMillis(deadline, 500.0) ?: error("Painted control seating expired: $this")
                check(isEnabled(Locator.IsEnabledOptions().setTimeout(timeout))) { "Compose target became disabled: $this" }
                return SeatedPaintTarget(after, x, y, deadline)
            }
        }
        error("Compose target moved after pointer seating; refusing to press a different control: $this")
    }

    /**
     * Prepare a single physical press. The caller may register an HTTP observer,
     * but must not send any intervening pointer input. The returned action
     * rechecks the full CSS viewport and target/pane/notice just before down/up.
     * It never reframes, moves, or retries the press.
     */
    protected fun Locator.prepareSeatedPaintedPress(
        allowStableNotice: Boolean = false,
        browserBottomInset: Double = 0.0,
        verticalInset: Double = 8.0,
        containerId: String = "main-scroll-list",
        fullCssFrames: Boolean = false,
        slowTwoPhaseAdmission: Boolean = false,
        paintReady: (java.awt.image.BufferedImage) -> Boolean,
    ): () -> Unit {
        require(browserBottomInset.isFinite() && browserBottomInset >= 0.0)
        require(verticalInset.isFinite() && verticalInset >= 0.0)
        require(!slowTwoPhaseAdmission || fullCssFrames)
        require(containerId == "main-scroll-list" || containerId == "global-header")
        val seated = seatPaintedControlUntil(allowStableNotice, browserBottomInset, verticalInset, containerId,
            fullCssFrames, slowTwoPhaseAdmission, paintReady)
        var consumed = false
        return {
            check(!consumed) { "A seated press is single-use: $this" }
            consumed = true
            val deadline = seated.deadline
            val enabledTimeout = remainingPaintRpcMillis(deadline, 500.0) ?: error("Seated press admission expired: $this")
            check(isEnabled(Locator.IsEnabledOptions().setTimeout(enabledTimeout))) { "Seated control is disabled: $this" }
            val pair = or(page().locator("#$containerId")).or(page().locator("#offline-copy-notice"))
            fun sample() = pair.paintLayout(containerId, deadline, allowStableNotice,
                nationalParksLayoutWitness = false, seasonalOptionLayoutWitness = false)
            fun inside(layout: PaintLayout, w: Int, h: Int): Boolean {
                val t = layout.target
                val p = layout.pane
                val n = layout.notice
                return t.width > 0 && t.height > 0 &&
                    t.x >= maxOf(0.0, p.x) && t.x + t.width <= minOf(w.toDouble(), p.x + p.width) &&
                    t.y >= maxOf(0.0, p.y + verticalInset) &&
                    t.y + t.height <= minOf(h - browserBottomInset, p.y + p.height - verticalInset) &&
                    (n == null || !(t.x < n.x + n.width && n.x < t.x + t.width &&
                        t.y < n.y + n.height && n.y < t.y + t.height))
            }
            fun matching(a: PaintLayout, b: PaintLayout): Boolean =
                samePaintBounds(a.target, b.target) && samePaintBounds(a.pane, b.pane) &&
                    (if (a.notice == null) b.notice == null else b.notice != null && samePaintBounds(a.notice, b.notice))
            val before = checkNotNull(sample()) { "Seated layout became unavailable: $this" }
            val viewport = checkNotNull(page().viewportSize())
            check(samePaintBounds(seated.target, before.target) && inside(before, viewport.width, viewport.height) &&
                kotlin.math.abs(before.target.x + before.target.width / 2.0 - seated.x) < 1.0 &&
                kotlin.math.abs(before.target.y + before.target.height / 2.0 - seated.y) < 1.0) {
                "Seated control moved or is clipped: $this"
            }
            val remaining = remainingPaintRpcMillis(deadline, if (fullCssFrames) 6000.0 else 2500.0) ?: error("Seated frame admission expired: $this")
            val bytes = page().screenshot(Page.ScreenshotOptions().setTimeout(remaining)
                .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS))
            val frame = checkNotNull(javax.imageio.ImageIO.read(bytes.inputStream()))
            check(frame.width == viewport.width && frame.height == viewport.height) { "Unexpected CSS viewport size" }
            val after = checkNotNull(sample()) { "Seated layout disappeared during capture: $this" }
            val currentViewport = checkNotNull(page().viewportSize())
            check(currentViewport.width == viewport.width && currentViewport.height == viewport.height &&
                matching(before, after) && inside(after, frame.width, frame.height)) {
                "Seated layout moved during final CSS frame: $this"
            }
            val crop = checkNotNull(completeCssViewportCrop(frame, after.target.x, after.target.y,
                after.target.width, after.target.height))
            val colors = mutableSetOf<Int>()
            for (y in 0 until crop.height step 2) for (x in 0 until crop.width step 2) colors.add(crop.getRGB(x, y))
            check(colors.size >= 8 && paintReady(crop) && System.nanoTime() < deadline) {
                "Seated target no longer has the required painted identity: $this"
            }
            // Actual pointer dwell, not a sleep used to wait for UI readiness.
            // No mouse.click here: that API sends another pointer move.
            page().mouse().down()
            try {
                val pressedAt = System.nanoTime()
                page().waitForCondition({ System.nanoTime() - pressedAt >= 100_000_000L },
                    Page.WaitForConditionOptions().setTimeout(1_000.0))
            } finally { page().mouse().up() }
        }
    }

    /** Both failing traces click at y=380 after an 88px layout shift; the final
     * captures show the Tune icon at y=292. Admit exactly one click only after
     * the actual centered icon and its containing pane agree. */
    protected fun Locator.clickPaintedAtlasLayers() {
        fun painted() = requireStablePaintedBounds(verticalInset = 0.0, reframeOnShift = true) { image ->
            // Dark theme Tune icon occupies the central 20dp of the 48dp target.
            // The empty stale rectangle from both failing captures has zero bright pixels.
            val x0 = image.width * 3 / 10
            val x1 = image.width * 7 / 10
            val y0 = image.height * 3 / 10
            val y1 = image.height * 7 / 10
            var ink = 0
            for (y in y0 until y1) for (x in x0 until x1) {
                val rgb = image.getRGB(x, y)
                if (minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145) ink++
            }
            ink >= maxOf(8, (x1 - x0) * (y1 - y0) / 25)
        }
        repeat(3) {
            check(isEnabled()) { "Atlas layers control is disabled" }
            val before = painted()
            val x = before.x + before.width / 2.0
            val y = before.y + before.height / 2.0
            page().mouse().move(x, y)
            val after = painted()
            if (kotlin.math.abs(after.x + after.width / 2.0 - x) < 1.0 &&
                kotlin.math.abs(after.y + after.height / 2.0 - y) < 1.0) {
                page().mouse().down()
                page().mouse().up()
                return
            }
        }
        error("Atlas layers moved after pointer seating; refusing to click a different painted control")
    }

    protected fun requireSeededAirportEmblem(): PaintBounds {
        // A country alone can make the globe available. Require the flight
        // endpoints and real airport catalogue before input or evidence.
        val entry = page.locator("#overview-worldmark")
        val airports = java.util.regex.Pattern.compile("Airports:[\\s\\u00a0\\u202f]*2[\\s\\u00a0\\u202f]*/[\\s\\u00a0\\u202f]*[1-9][0-9]*(?=\\.|$)")
        // The catalogue is fetched asynchronously after the emblem mounts.
        // Match the existing 30 s page condition budget for the real label.
        page.waitForCondition { airports.matcher(entry.getAttribute("aria-label").orEmpty()).find() }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(entry).hasAttribute("aria-label", airports)
        return entry.requireStablePaintedBounds(verticalInset = 0.0)
    }

    protected fun Locator.requireStablePaintedBounds(
        browserBottomInset: Double = 0.0,
        verticalInset: Double = 8.0,
        minimumTargetHeight: Double = 0.0,
        minimumColors: Int = 8,
        minimumStableMillis: Long = 350L,
        containerId: String = "main-scroll-list",
        allowSettledNotice: Boolean = false,
        reframeMainList: Boolean = false,
        nationalParksLayoutWitness: Boolean = false,
        seasonalOptionLayoutWitness: Boolean = false,
        allowStableNotice: Boolean = false,
        reframeOnShift: Boolean = false,
        paintReady: (java.awt.image.BufferedImage) -> Boolean = { true },
    ): PaintBounds = requireStablePaintedBoundsUntil(
        browserBottomInset, verticalInset, minimumTargetHeight, minimumColors, minimumStableMillis,
        containerId, allowSettledNotice, reframeMainList, nationalParksLayoutWitness, seasonalOptionLayoutWitness,
        allowStableNotice, reframeOnShift, System.nanoTime() + Duration.ofSeconds(30).toNanos(), false, paintReady,
    )

    private fun Locator.requireStablePaintedBoundsUntil(
        browserBottomInset: Double = 0.0,
        verticalInset: Double = 8.0,
        minimumTargetHeight: Double = 0.0,
        minimumColors: Int = 8,
        minimumStableMillis: Long = 350L,
        containerId: String = "main-scroll-list",
        allowSettledNotice: Boolean = false,
        reframeMainList: Boolean = false,
        nationalParksLayoutWitness: Boolean = false,
        seasonalOptionLayoutWitness: Boolean = false,
        allowStableNotice: Boolean = false,
        reframeOnShift: Boolean = false,
        deadline: Long,
        fullCssFrames: Boolean = false,
        paintReady: (java.awt.image.BufferedImage) -> Boolean = { true },
    ): PaintBounds {
        require(minimumStableMillis >= 0L)
        require(!reframeMainList || containerId == "main-scroll-list")
        require(!(nationalParksLayoutWitness || seasonalOptionLayoutWitness) || containerId == "main-scroll-list")
        require(!(nationalParksLayoutWitness && seasonalOptionLayoutWitness))
        // The storage receipt banner appears asynchronously and shifts the content by
        // a full row. By default any notice invalidates the sample until it clears.
        // For an unrelated control, a stable nonoverlapping notice may remain visible.
        // Observe the whole notice in any language, including quota and failure.
        val transientNotice = page().locator("#offline-copy-notice")
        val pair = this.or(page().locator("#$containerId")).or(transientNotice)
        var previousFrame: ByteArray? = null
        var previousTarget: PaintBounds? = null
        var previousList: PaintBounds? = null
        var previousNotice: PaintBounds? = null
        var result: PaintBounds? = null
        var equalFrames = 0
        var stableSince = 0L
        var wheelAttempts = 0
        var lastWheelAt = 0L
        fun same(a: PaintBounds?, b: PaintBounds) =
            a != null && kotlin.math.abs(a.x - b.x) < 1.0 && kotlin.math.abs(a.y - b.y) < 1.0 &&
                kotlin.math.abs(a.width - b.width) < 1.0 && kotlin.math.abs(a.height - b.height) < 1.0
        fun sameNotice(a: PaintBounds?, b: PaintBounds?) = if (b == null) a == null else same(a, b)
        fun overlaps(a: PaintBounds, b: PaintBounds) =
            a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height
        fun reset() {
            previousFrame = null; previousTarget = null; previousList = null; previousNotice = null; equalFrames = 0; stableSince = 0L
        }
        page().waitForCondition({
            val (target, pane, notice) = pair.paintLayout(containerId, deadline, allowSettledNotice || allowStableNotice, nationalParksLayoutWitness, seasonalOptionLayoutWitness) ?: run {
                reset(); return@waitForCondition false
            }
            val viewport = checkNotNull(page().viewportSize())
            val top = maxOf(0.0, pane.y + verticalInset)
            val bottom = minOf(pane.y + pane.height - verticalInset, viewport.height - browserBottomInset)
            val horizontallyFramed = target.x >= maxOf(0.0, pane.x) &&
                target.x + target.width <= minOf(viewport.width.toDouble(), pane.x + pane.width)
            val validTarget = target.width > 0.0 && target.height > 0.0 &&
                target.height >= minimumTargetHeight && horizontallyFramed &&
                (notice == null || !overlaps(notice, target))
            if (!validTarget || target.y < top || target.y + target.height > bottom) {
                reset()
                // Reload can restore a saved scroll offset *after* initial framing.
                // Reframe only opt-in list controls, with a paced real gutter wheel,
                // never a DOM click or a second toggle click. Preserve the paint gate.
                val now = System.nanoTime()
                if ((reframeMainList || reframeOnShift) && validTarget && target.height <= bottom - top &&
                    pane.width > 24.0 && wheelAttempts < 6 && now < deadline &&
                    (wheelAttempts == 0 || now - lastWheelAt >= 650_000_000L)
                ) {
                    val delta = (target.y + target.height / 2.0 - (top + bottom) / 2.0)
                        .coerceIn(-pane.height * 0.6, pane.height * 0.6)
                    val wheelX = if (wheelAttempts % 2 == 0) pane.x + 12.0 else pane.x + pane.width - 12.0
                    page().mouse().move(wheelX, (top + bottom) / 2.0)
                    page().mouse().wheel(0.0, delta)
                    wheelAttempts++
                    lastWheelAt = System.nanoTime()
                }
                return@waitForCondition false
            }
            val frame = if (fullCssFrames) {
                val budget = remainingPaintRpcMillis(deadline, 6000.0)
                val bytes = budget?.let {
                    try {
                        page().screenshot(Page.ScreenshotOptions().setTimeout(it)
                            .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS))
                    } catch (_: com.microsoft.playwright.TimeoutError) { null }
                }
                val image = bytes?.let { javax.imageio.ImageIO.read(it.inputStream()) }
                if (image == null || image.width != viewport.width || image.height != viewport.height) null
                else completeCssViewportCrop(image, target.x, target.y, target.width, target.height)?.let {
                    java.io.ByteArrayOutputStream().apply { javax.imageio.ImageIO.write(it, "png", this) }.toByteArray()
                }
            } else page().paintFrame(deadline, target)
            val (currentTarget, currentList, currentNotice) = pair.paintLayout(containerId, deadline, allowSettledNotice || allowStableNotice, nationalParksLayoutWitness, seasonalOptionLayoutWitness) ?: run {
                reset(); return@waitForCondition false
            }
            if (frame == null || !same(target, currentTarget) || !same(pane, currentList) || !sameNotice(notice, currentNotice)) {
                reset(); return@waitForCondition false
            }
            val currentViewport = checkNotNull(page().viewportSize())
            if (currentViewport.width != viewport.width || currentViewport.height != viewport.height) {
                reset(); return@waitForCondition false
            }
            val matches = same(previousTarget, target) && same(previousList, pane) && sameNotice(previousNotice, notice) && previousFrame?.contentEquals(frame) == true
            if (matches) equalFrames++ else { equalFrames = 0; stableSince = System.nanoTime() }
            previousFrame = frame; previousTarget = target; previousList = pane; previousNotice = notice
            if (equalFrames < 2 || System.nanoTime() - stableSince < minimumStableMillis * 1_000_000L) return@waitForCondition false
            val painted = javax.imageio.ImageIO.read(frame.inputStream()) ?: return@waitForCondition false
            val colors = mutableSetOf<Int>()
            for (y in 0 until painted.height step 2) {
                for (x in 0 until painted.width step 2) colors.add(painted.getRGB(x, y))
            }
            if (colors.size < minimumColors || !paintReady(painted)) return@waitForCondition false
            if (System.nanoTime() >= deadline) return@waitForCondition false
            result = currentTarget
            true
        }, Page.WaitForConditionOptions().setTimeout(remainingPaintRpcMillis(deadline, 30_000.0) ?: 1.0))
        return checkNotNull(result)
    }

    /**
     * Text/outlined actions on these lazy shelves can have stale semantic
     * rectangles over entirely different painted cards. Require centered label
     * ink, and for outlined actions both actual horizontal border edges.
     * The dark theme colors are intentional test witnesses, not coordinates.
     */
    protected fun Locator.requirePaintedShelfAction(
        labelColor: Int,
        outlined: Boolean = false,
        browserBottomInset: Double = 0.0,
        scrollTowardShelf: Double,
        fillColor: Int? = null,
    ): PaintBounds {
        require(scrollTowardShelf == 1.0 || scrollTowardShelf == -1.0)
        fun matches(image: java.awt.image.BufferedImage): Boolean {
            fun near(rgb: Int, expected: Int): Boolean =
                listOf(0, 8, 16).all { shift ->
                    kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 8
                }
            val w = image.width
            val h = image.height
            val rows = (h / 4 until h * 3 / 4).map { y ->
                (w / 10 until w * 9 / 10).count { x -> near(image.getRGB(x, y), labelColor) }
            }
            // Real text spans multiple rows; a progress bar or incidental
            // single icon cannot satisfy the centered label witness.
            if (rows.count { it >= 2 } < 7 || rows.sum() < maxOf(24, w * h / 125)) return false
            if (rows.any { it > w / 2 }) return false
            if (fillColor != null) {
                // The colored member pill is not interchangeable with a nearby
                // transparent share action bearing the same primary label tint.
                val xs = w / 10 until w * 9 / 10
                val ys = h / 4 until h * 3 / 4
                val area = xs.count() * ys.count()
                if (area == 0 || ys.sumOf { y -> xs.count { x ->
                        near(image.getRGB(x, y), fillColor)
                    } } * 100 < area * 65) return false
            }
            if (!outlined) return true
            fun edge(y: Int) = (0 until w).count { x -> near(image.getRGB(x, y), 0x343D52) }
            return (0 until h / 3).any { edge(it) >= w / 3 } &&
                (h * 2 / 3 until h).any { edge(it) >= w / 3 }
        }
        fun frame() = page().screenshot(Page.ScreenshotOptions()
            .setScale(com.microsoft.playwright.options.ScreenshotScale.CSS))
        fun same(a: com.microsoft.playwright.options.BoundingBox, b: com.microsoft.playwright.options.BoundingBox) =
            kotlin.math.abs(a.x - b.x) < 1.0 && kotlin.math.abs(a.y - b.y) < 1.0 &&
                kotlin.math.abs(a.width - b.width) < 1.0 && kotlin.math.abs(a.height - b.height) < 1.0
        fun insidePane(box: com.microsoft.playwright.options.BoundingBox, pane: com.microsoft.playwright.options.BoundingBox,
                       image: java.awt.image.BufferedImage) =
            box.x >= maxOf(0.0, pane.x) && box.x + box.width <= minOf(image.width.toDouble(), pane.x + pane.width) &&
                box.y >= maxOf(0.0, pane.y) && box.y + box.height <= minOf(image.height - browserBottomInset, pane.y + pane.height)
        val list = page().locator("#main-scroll-list")
        // Repair the stale mirror using real physical wheel input, not a
        // speculative click. The test-specific direction follows the actual
        // shelf's order; successful matching controls never scroll again.
        for (attempt in 0 until 12) {
            val settled = settleInMainList(browserBottomInset = browserBottomInset, minimumStableMillis = 350L)
            val rect = com.microsoft.playwright.options.BoundingBox().apply {
                x = settled.x; y = settled.y; width = settled.width; height = settled.height
            }
            val paneBefore = list.boundingBox() ?: continue
            // A late layout can move a previously framed target outside the
            // browser image. Capture the full real viewport, never an unchecked
            // Playwright clip, and discard this sample if its geometry moved.
            val before = frame()
            val image = javax.imageio.ImageIO.read(before.inputStream()) ?: continue
            val current = boundingBox() ?: continue
            val pane = list.boundingBox() ?: continue
            if (!same(rect, current) || !same(paneBefore, pane) || !insidePane(rect, paneBefore, image) ||
                !insidePane(current, pane, image)) continue
            val target = completeCssViewportCrop(image, rect.x, rect.y, rect.width, rect.height) ?: continue
            if (completeCssViewportCrop(image, current.x, current.y, current.width, current.height) == null) continue
            if (matches(target)) break
            page().mouse().move(pane.x + 12.0, pane.y + pane.height / 2.0)
            page().mouse().wheel(0.0, scrollTowardShelf * pane.height * 0.4)
            page().waitForCondition { !frame().contentEquals(before) }
        }
        val box = requireStablePaintedBounds(browserBottomInset = browserBottomInset,
            verticalInset = 0.0, reframeOnShift = true, paintReady = ::matches)
        check(isEnabled()) { "Shelf action must be enabled before the real click" }
        return box
    }

    /** One physical gutter scroll must change both painted pixels and this target's position. */
    protected fun Locator.advancePaintedList(delta: Double) {
        val list = page().locator("#main-scroll-list")
        val deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos()
        val pane = checkNotNull(list.paintBounds(deadline))
        val before = checkNotNull(paintBounds(deadline))
        val frame = checkNotNull(page().paintFrame(deadline))
        page().mouse().move(pane.x + 12.0, pane.y + pane.height / 2.0)
        val towardCenter = if (before.y + before.height / 2.0 >= pane.y + pane.height / 2.0) delta else -delta
        page().mouse().wheel(0.0, towardCenter)
        page().waitForCondition({
            val moved = paintBounds(deadline)
            if (moved == null || kotlin.math.abs(moved.y - before.y) < 1.0) return@waitForCondition false
            val painted = page().paintFrame(deadline) ?: return@waitForCondition false
            System.nanoTime() < deadline && !frame.contentEquals(painted)
        }, Page.WaitForConditionOptions().setTimeout(checkNotNull(remainingPaintRpcMillis(deadline, 15_000.0))))
    }

    protected fun captureEvidence(view: String, stable: Boolean = false) {
        if (!evidenceRequested(view)) return
        require(view.matches(Regex("[a-z0-9][a-z0-9-]*")))
        val directory = Paths.get(requireNotNull(System.getenv("TRIPVENTORY_SCREENSHOT_DIR")))
        Files.createDirectories(directory)
        val target = directory.resolve("$view.png")
        check(!Files.exists(target)) { "Duplicate screenshot checkpoint: $view" }
        val expectedViewport = requestedScreenshotViewports?.let {
            checkNotNull(it[view]) { "Missing trusted viewport for $view" }
        }
        fun validateViewport() {
            if (expectedViewport != null) {
                val actual = page.viewportSize()
                val scale = (page.evaluate("() => window.devicePixelRatio") as? Number)?.toDouble()
                expectedViewport.requireMatches(view, actual?.width, actual?.height, scale)
            }
        }
        // Compose draws asynchronously. Flush the frame queue before taking the requested image.
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        validateViewport()
        if (stable) {
            // Compose draws animation on the canvas, not through CSS. Wait for identical
            // rendered frames rather than trusting DOM visibility or disabling CSS animations.
            var previous: ByteArray? = null
            var matches = 0
            page.waitForCondition {
                validateViewport()
                val frame = page.screenshot()
                matches = if (previous?.contentEquals(frame) == true) matches + 1 else 0
                previous = frame
                matches >= 2
            }
            Files.write(target, checkNotNull(previous))
        } else {
            page.screenshot(Page.ScreenshotOptions().setPath(target))
        }
    }

    protected fun captureResponsiveEvidence(
        wide: String,
        phone: String,
        ready: Locator,
        phoneBottomInset: Double = 10.0,
        restoreListGeometry: Boolean = true,
        phoneFrame: Locator = ready,
        phoneTripsWithoutDock: Boolean = false,
    ) {
        require(!phoneTripsWithoutDock || phoneBottomInset == 10.0)
        if (evidenceRequested(wide)) {
            ready.scrollComposeIntoView()
            captureEvidence(wide)
        }
        if (evidenceRequested(phone)) {
            val viewport = requireNotNull(page.viewportSize())
            val mainList = page.locator("#main-scroll-list")
            // Dialog checkpoints may not expose the underlying main list. For
            // ordinary screens record the actual Compose layout, not the browser
            // viewport alone: resizing the browser does not synchronously remeasure
            // the canvas or replace the mobile navigation with the desktop rail.
            val originalListBounds = if (mainList.isVisible) mainList.boundingBox() else null
            page.setViewportSize(390, 844)
            if (originalListBounds != null && viewport.width != 390) {
                page.waitForCondition {
                    val bounds = mainList.boundingBox()
                    bounds != null && bounds.width <= 391.0
                }
            }
            if (phoneTripsWithoutDock) {
                // Trips moved capture into its header. The old 156px dock reserve
                // rejected the visible Done button (654..694, actual nav at 764).
                // Require the real no-dock contract, not a smaller guessed inset.
                val dock = page.locator("#global-action-dock")
                val nav = page.locator("#main-bottom-navigation")
                nav.waitFor()
                fun currentFrame(): TripPhoneEvidenceFrame? {
                    val listBounds = mainList.boundingBox() ?: return null
                    val navBounds = nav.boundingBox() ?: return null
                    val size = requireNotNull(page.viewportSize())
                    return tripPhoneEvidenceFrame(listBounds, navBounds, size.width, size.height, dock.count() != 0)
                }
                page.waitForCondition { currentFrame() != null }
                val framed = checkNotNull(currentFrame())
                val inset = requireNotNull(page.viewportSize()).height - framed.bottom
                phoneFrame.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
                fun assertTargetsFramed() {
                    val frame = checkNotNull(currentFrame()) { "Trips must have a real dock-free list above navigation" }
                    for (target in listOf(ready, phoneFrame).distinct()) {
                        val bounds = checkNotNull(target.boundingBox())
                        check(frame.contains(bounds)) {
                            "Both selected place and final action must be fully visible in actual Trips list: $bounds, $frame"
                        }
                    }
                }
                assertTargetsFramed()
                captureEvidence(phone, stable = true)
                assertTargetsFramed()
            } else {
                phoneFrame.scrollComposeIntoView(bottomInset = phoneBottomInset)
                if (phoneFrame != ready) {
                    val visibleBottom = requireNotNull(page.viewportSize()).height.toDouble() - phoneBottomInset
                    for (target in listOf(ready, phoneFrame)) {
                        val frame = requireNotNull(target.boundingBox())
                        check(frame.y >= 0.0 && frame.y + frame.height <= visibleBottom + 1.0) {
                            "Both the selected place and final action must be fully visible above the phone dock: $frame"
                        }
                    }
                }
                captureEvidence(phone)
            }
            page.setViewportSize(viewport.width, viewport.height)
            ready.waitFor()
            if (restoreListGeometry && originalListBounds != null) {
                var stableFrames = 0
                page.waitForCondition {
                    page.evaluate("() => new Promise(r => requestAnimationFrame(r))")
                    val bounds = mainList.boundingBox()
                    val restored = bounds != null &&
                        kotlin.math.abs(bounds.x - originalListBounds.x) < 1.0 &&
                        kotlin.math.abs(bounds.y - originalListBounds.y) < 1.0 &&
                        kotlin.math.abs(bounds.width - originalListBounds.width) < 1.0 &&
                        kotlin.math.abs(bounds.height - originalListBounds.height) < 1.0
                    stableFrames = if (restored) stableFrames + 1 else 0
                    stableFrames >= 3
                }
            }
        }
    }

    protected open fun artifactsDirectory(): Path = Paths.get(
        System.getProperty("tripventory.e2e.artifacts", "build/e2e-artifacts")
    ).toAbsolutePath().normalize()

    /** Editorial subject ids contain ':' and break `#id` selectors; use a quoted attribute instead. */
    protected fun Locator.exploreOpenButton(placeId: String): Locator =
        locator("""[id="explore-place-open-$placeId"]""")

    /** Pin the actual catalogue UUID, but not the row's art-dependent test tag.
     * Loading PlaceArt renames the row; its nested details action retains a stable UUID. */
    protected fun Page.catalogueExploreAction(matchingText: String, expectedId: String? = null): Pair<String, Locator> {
        val rows = locator("#explore-place-list [id^='explore-result-']")
            .filter(Locator.FilterOptions().setHasText(matchingText))
        var resolvedId: String? = null
        waitForCondition {
            // Resolve the complete row and its nested details action in one sample.
            // Do not accept transient suggestions, editorial-only subjects or mutable nth locators.
            val ids = rows.evaluateAll("""elements => elements.map(row => [row.id,
                Array.from(row.querySelectorAll('[id^="explore-place-open-"]')).map(button => button.id)])""") as List<*>
            resolvedId = ids.firstNotNullOfOrNull { raw ->
                val pair = raw as? List<*> ?: return@firstNotNullOfOrNull null
                val rowId = pair.getOrNull(0) as? String ?: return@firstNotNullOfOrNull null
                val actions = pair.getOrNull(1) as? List<*> ?: return@firstNotNullOfOrNull null
                val id = catalogueExploreActionId(rowId, actions.filterIsInstance<String>())
                id?.takeIf { expectedId == null || it == expectedId }
            }
            resolvedId != null
        }
        val id = checkNotNull(resolvedId)
        return id to locator(catalogueExploreResultSelector(id)).exploreOpenButton(id)
    }

    companion object {
        internal val backendBaseUrl = System.getProperty("tripventory.backend.baseUrl", "http://127.0.0.1:8081")
    }
}

/**
 * Teardown step that captures evidence (screenshots, traces, diagnostics). A failure here must never replace the real
 * test failure, so it is dropped; the failure itself is the one JUnit reports.
 */
internal inline fun bestEffortCapture(block: () -> Unit) {
    try {
        block()
    } catch (ignored: Throwable) {
        // Intentionally empty: see the KDoc above.
    }
}
