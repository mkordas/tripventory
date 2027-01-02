package io.tripventory.e2e

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Playwright
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.AfterTestExecutionCallback
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ArrayBlockingQueue

/** The serial suite owns one browser/HTTP client, but every test still owns a fresh context. */
internal class WebE2ERunExtension : BeforeEachCallback, BeforeTestExecutionCallback,
    AfterTestExecutionCallback, AfterEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        val test = context.requiredTestInstance as WebE2ESupport
        test.beginLifecycle(context.requiredTestClass.simpleName, context.requiredTestMethod.name)
        // Keep performance probes isolated from other classes' warmed browser processes.
        val performance = "performance" in context.tags
        val nativeCdpInput = "native-cdp-input" in context.tags
        val parallel = System.getProperty("tripventory.e2e.workers", "1") == "2"
        val classScope = context.parent.orElseThrow()
        val namespace = ExtensionContext.Namespace.create(WebE2ERunExtension::class.java)
        // Each concurrent class owns its account and Playwright process for its entire lifetime.
        // Methods within the class run on the same thread. Ordinary serial runs retain root reuse.
        val scope = if (performance || parallel || nativeCdpInput) classScope else context.root
        if (parallel) {
            val slots = context.root.getStore(namespace)
                .computeIfAbsent("fixture-slots", {
                    E2eFixtureSlots().also { it.verifyBackend() }
                }, E2eFixtureSlots::class.java)
            val lease = classScope.getStore(namespace)
                .computeIfAbsent("fixture-lease", { slots.acquire() }, E2eFixtureSlots.Lease::class.java)
            test.fixtureOrigin = lease.origin
        }
        val label = if (nativeCdpInput) "native-cdp-input" else if (performance) "performance" else if (parallel) "worker-${classScope.requiredTestClass.simpleName}" else "standard"
        val pool = scope.getStore(namespace)
            .computeIfAbsent(label, { BrowserSessionPool(label, Paths.get(
                System.getProperty("tripventory.e2e.artifacts", "build/e2e-artifacts")
            ), nativeCdpInput) }, BrowserSessionPool::class.java)
        val session = pool.acquire()
        test.sessionBrowser = session.browser
        test.httpClient = session.httpClient
    }

    override fun beforeTestExecution(context: ExtensionContext) {
        (context.requiredTestInstance as WebE2ESupport).bodyStarted()
    }

    override fun afterTestExecution(context: ExtensionContext) {
        (context.requiredTestInstance as WebE2ESupport).bodyFinished(context.executionException.isPresent)
    }

    override fun afterEach(context: ExtensionContext) {
        (context.requiredTestInstance as WebE2ESupport).finishLifecycle(context.executionException.isPresent)
    }
}

/** Bounded leases, returned by JUnit's class store even after a failing test. */
internal class E2eFixtureSlots {
    private val available = ArrayBlockingQueue<String>(2).apply {
        add("http://127.0.0.1:8080")
        add("http://localhost:8080")
    }

    fun verifyBackend() {
        val backend = System.getProperty("tripventory.backend.baseUrl", "http://127.0.0.1:8081")
        require(backend == "http://127.0.0.1:8081") { "Parallel E2E requires the standard local backend" }
        HttpClient.newHttpClient().use { client ->
            fun identify(origin: String?): HttpResponse<String> {
                val request = HttpRequest.newBuilder(URI.create("$backend/__test/fixture"))
                    .timeout(Duration.ofSeconds(10))
                if (origin != null) request.header("Origin", origin)
                return client.send(request.GET().build(), HttpResponse.BodyHandlers.ofString())
            }
            val first = identify("http://127.0.0.1:8080")
            val second = identify("http://localhost:8080")
            check(first.statusCode() == 200 && second.statusCode() == 200 &&
                first.body().isNotBlank() && second.body().isNotBlank() && first.body() != second.body() &&
                identify(null).statusCode() == 401) {
                "Parallel E2E requires two distinct local fixture accounts and rejection of an absent origin"
            }
        }
    }

    fun acquire(): Lease {
        val origin = checkNotNull(available.poll()) { "No isolated E2E fixture slot available" }
        return Lease(origin, available)
    }

    class Lease(val origin: String, private val available: ArrayBlockingQueue<String>) : AutoCloseable {
        private var closed = false
        override fun close() {
            if (!closed) {
                closed = true
                check(available.offer(origin)) { "E2E fixture slot returned twice" }
            }
        }
    }
}

/** Recreate a disconnected session only for the next test; never rerun a failed test. */
internal class BrowserSessionPool(
    private val label: String,
    private val artifacts: Path,
    private val nativeCdpInput: Boolean = false,
) : AutoCloseable {
    private var current: BrowserSession? = null

    fun acquire(): BrowserSession {
        val existing = current
        if (existing != null && existing.browser.isConnected) return existing
        current = null
        if (existing != null) {
            try {
                existing.close()
            } catch (failure: Exception) {
                println("E2E_BROWSER_CLEANUP $label: ${failure.message}")
            }
        }
        val started = System.nanoTime()
        var outcome = "failed"
        try {
            return BrowserSession(nativeCdpInput).also {
                current = it
                outcome = "passed"
            }
        } finally {
            val elapsed = (System.nanoTime() - started) / 1_000_000
            println("E2E_BROWSER_LAUNCH $label $outcome ${elapsed}ms")
            bestEffortCapture {
                val dir = Files.createDirectories(artifacts.resolve("browser-launches"))
                Files.writeString(dir.resolve("browser-launch-$started.tsv"), "$label\t$outcome\t$elapsed\n")
            }
        }
    }

    override fun close() {
        val existing = current
        current = null
        existing?.close()
    }
}

internal class BrowserSession(private val nativeCdpInput: Boolean = false) : AutoCloseable {
    private val playwright = Playwright.create()
    val browser: Browser = try {
        launch()
    } catch (failure: Throwable) {
        try {
            playwright.close()
        } catch (cleanup: Throwable) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
    val httpClient: HttpClient = HttpClient.newHttpClient()

    private fun launch(): Browser {
        val browserName = System.getenv("TRIPVENTORY_E2E_BROWSER") ?: "chromium"
        val executable = System.getenv("PLAYWRIGHT_CHROMIUM_EXECUTABLE")
        val options = BrowserType.LaunchOptions().setHeadless(true)
        if (!executable.isNullOrBlank()) options.setExecutablePath(Paths.get(executable))
        val launchArgs = mutableListOf<String>()
        if (System.getProperty("os.name").lowercase().contains("linux") &&
            System.getProperty("user.name") == "root" &&
            browserName.equals("chromium", ignoreCase = true)
        ) {
            launchArgs += listOf("--no-sandbox", "--disable-dev-shm-usage")
        }
        if (nativeCdpInput) {
            require(browserName.equals("chromium", ignoreCase = true)) { "Native CDP input requires the Chromium fixture browser" }
            // Keep Playwright's automation pipe and temporary profile. Only this isolated
            // synthetic test browser has a second loopback transport on an ephemeral port.
            // Chromium requires explicit automation opt-in for Browser.getBrowserCommandLine.
            launchArgs += listOf("--enable-automation", "--remote-debugging-address=127.0.0.1", "--remote-debugging-port=0")
        }
        if (launchArgs.isNotEmpty()) options.setArgs(launchArgs)
        if (browserName.equals("firefox", ignoreCase = true)) {
            options.setFirefoxUserPrefs(
                mapOf(
                    "webgl.force-enabled" to true,
                    "webgl.disabled" to false,
                    "layers.acceleration.force-enabled" to true,
                    "gfx.webrender.software" to true
                )
            )
        }
        return browserType(playwright, browserName).launch(options)
    }

    private fun browserType(playwright: Playwright, name: String): BrowserType = when (name.lowercase()) {
        "chromium" -> playwright.chromium()
        "firefox" -> playwright.firefox()
        "webkit" -> playwright.webkit()
        else -> error("Unsupported E2E browser '$name'. Use chromium, firefox or webkit.")
    }

    override fun close() {
        try {
            browser.close()
        } finally {
            try {
                playwright.close()
            } finally {
                httpClient.close()
            }
        }
    }
}

internal enum class E2eEvidenceMode {
    STANDARD, DEBUG, VISUAL;

    companion object {
        fun parse(value: String?): E2eEvidenceMode = when (value?.trim()?.lowercase()) {
            null, "", "standard" -> STANDARD
            "debug" -> DEBUG
            "visual" -> VISUAL
            else -> error("Unknown TRIPVENTORY_E2E_EVIDENCE: '$value' (standard, debug, visual)")
        }
    }
}

/** Visual checkpoints have their own explicit request; performance and logo sweeps opt out of trace/video. */
internal data class BrowserEvidencePlan(val trace: Boolean, val video: Boolean, val fullTrace: Boolean) {
    fun retain(failed: Boolean): Boolean = fullTrace || failed

    companion object {
        fun forTest(mode: E2eEvidenceMode, eligible: Boolean): BrowserEvidencePlan {
            val debug = eligible && mode == E2eEvidenceMode.DEBUG
            return BrowserEvidencePlan(trace = eligible, video = debug, fullTrace = debug)
        }
    }
}
