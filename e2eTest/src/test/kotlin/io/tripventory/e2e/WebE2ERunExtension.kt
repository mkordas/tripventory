package io.tripventory.e2e

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Playwright
import org.junit.jupiter.api.extension.AfterEachCallback
import org.junit.jupiter.api.extension.AfterTestExecutionCallback
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback
import org.junit.jupiter.api.extension.BeforeEachCallback
import org.junit.jupiter.api.extension.ExtensionContext
import java.net.http.HttpClient
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

/** The serial suite owns one browser/HTTP client, but every test still owns a fresh context. */
internal class WebE2ERunExtension : BeforeEachCallback, BeforeTestExecutionCallback,
    AfterTestExecutionCallback, AfterEachCallback {
    override fun beforeEach(context: ExtensionContext) {
        val test = context.requiredTestInstance as WebE2ESupport
        test.beginLifecycle(context.requiredTestClass.simpleName, context.requiredTestMethod.name)
        // Keep performance probes isolated from other classes' warmed browser processes.
        val performance = "performance" in context.tags
        val scope = if (performance) context.parent.orElseThrow() else context.root
        val label = if (performance) "performance" else "standard"
        val pool = scope.getStore(ExtensionContext.Namespace.create(WebE2ERunExtension::class.java))
            .computeIfAbsent(label, { BrowserSessionPool(label, Paths.get(
                System.getProperty("tripventory.e2e.artifacts", "build/e2e-artifacts")
            )) }, BrowserSessionPool::class.java)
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

/** Recreate a disconnected session only for the next test; never rerun a failed test. */
internal class BrowserSessionPool(private val label: String, private val artifacts: Path) : AutoCloseable {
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
            return BrowserSession().also {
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

internal class BrowserSession : AutoCloseable {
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
        if (System.getProperty("os.name").lowercase().contains("linux") &&
            System.getProperty("user.name") == "root" &&
            browserName.equals("chromium", ignoreCase = true)
        ) {
            options.setArgs(listOf("--no-sandbox", "--disable-dev-shm-usage"))
        }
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
