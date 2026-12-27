package io.tripventory.e2e

import com.microsoft.playwright.Browser
import com.microsoft.playwright.BrowserType
import com.microsoft.playwright.Page
import com.microsoft.playwright.Playwright
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * TV-543: dev/test-only browser capability probe for local WebCodecs H.264 encoding at the exact TV-539 native
 * profiles. Synthetic numbered frames only; no backend, no user data, no muxer dependency, no network.
 *
 * A capability API answer is never encoding evidence, so the full run (600 distinct frames per profile) writes a
 * report to `build/reports/motion-encoding-probe.json` and must meet the native-profile rules or report a
 * reproducible UNSUPPORTED/INCONCLUSIVE finding. A finding other than VERIFIED does not enable export (TV-546).
 *
 * The fast fixtures run with the tag; the 600-frame run needs `TRIPVENTORY_MOTION_PROBE=1`.
 */
@Tag("motion-probe")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MotionEncodingProbeWebTest {
    private lateinit var playwright: Playwright
    private lateinit var browser: Browser
    private lateinit var probeUrl: String

    @BeforeAll
    fun launch() {
        playwright = Playwright.create()
        val options = BrowserType.LaunchOptions().setHeadless(true)
        System.getenv("TRIPVENTORY_E2E_CHROME_CHANNEL")?.takeIf { it.isNotBlank() }?.let { options.setChannel(it) }
        browser = playwright.chromium().launch(options)
        val dir = Files.createTempDirectory("motion-probe")
        val target = dir.resolve("probe.html")
        checkNotNull(javaClass.getResourceAsStream("/motion-encoding-probe/probe.html")) { "probe.html missing" }
            .use { Files.copy(it, target, StandardCopyOption.REPLACE_EXISTING) }
        probeUrl = target.toUri().toString()
    }

    @AfterAll
    fun close() {
        browser.close()
        playwright.close()
    }

    private fun spec(name: String, width: Int, height: Int, frames: Int, cancelAfter: Int? = null) =
        buildString {
            append("{name:'$name',width:$width,height:$height,fps:60,frames:$frames")
            if (cancelAfter != null) append(",cancelAfter:$cancelAfter")
            append("}")
        }

    private class Run(val cases: List<Map<String, Any?>>, val networkAttempts: List<*>, val requests: List<String>, val json: String)

    @Suppress("UNCHECKED_CAST")
    private fun run(specs: List<String>, initScript: String? = null): Run {
        val context = browser.newContext()
        try {
            val page: Page = context.newPage()
            val requests = mutableListOf<String>()
            page.onRequest { requests += it.url() }
            val errors = mutableListOf<String>()
            page.onPageError { errors += it }
            if (initScript != null) page.addInitScript(initScript)
            page.navigate(probeUrl)
            val json = page.evaluate("async () => JSON.stringify(await runProbe([${specs.joinToString(",")}]))") as String
            val parsed = page.evaluate("() => window.__probeReport") as Map<String, Any?>
            assertTrue(errors.isEmpty(), "unexpected page errors: $errors")
            return Run(parsed["cases"] as List<Map<String, Any?>>, parsed["networkAttempts"] as List<*>, requests, json)
        } finally {
            context.close()
        }
    }

    private fun assertNoUpload(run: Run) {
        assertEquals(emptyList<Any?>(), run.networkAttempts, "frames must never be sent anywhere")
        assertTrue(run.requests.all { it.startsWith("file:") }, "only the local fixture may be requested: ${run.requests}")
    }

    @Test
    fun `missing WebCodecs reports explicit UNSUPPORTED without silent fallback`() {
        val run = run(listOf(spec("story", 2160, 3840, 60)), "delete window.VideoEncoder;")
        assertEquals("UNSUPPORTED", run.cases.single()["status"])
        assertEquals(0, (run.cases.single()["encodedFrames"] as Number).toInt())
        assertNoUpload(run)
    }

    @Test
    fun `rejected configuration reports explicit UNSUPPORTED`() {
        val run = run(
            listOf(spec("portrait", 2160, 2700, 60)),
            "VideoEncoder.isConfigSupported = async () => ({ supported: false });",
        )
        assertEquals("UNSUPPORTED", run.cases.single()["status"])
        assertEquals("isConfigSupported=false", run.cases.single()["reason"])
        assertNoUpload(run)
    }

    @Test
    fun `cancellation closes the encoder and leaves no partial output`() {
        val run = run(listOf(spec("story-cancel", 2160, 3840, 600, cancelAfter = 20)))
        val case = run.cases.single()
        assertNoUpload(run)
        println("TV-543 fixture cancel: ${run.json}")
        if (case["status"] == "UNSUPPORTED") return // an honest unsupported browser has nothing to cancel
        assertEquals("CANCELLED_CLEAN", case["status"], run.json)
        @Suppress("UNCHECKED_CAST")
        val cancel = case["cancel"] as Map<String, Any?>
        assertEquals("closed", cancel["closedState"])
        assertEquals(0, (cancel["outputsAfterClose"] as Number).toInt())
        assertEquals(0, (cancel["retainedChunks"] as Number).toInt())
    }

    @Test
    fun `decoded identity detects repeated content with distinct presentation timestamps`() {
        // Use the real codec on a small synthetic fixture; alter ONLY one decoded image.
        val run = run(listOf(spec("repeated-content", 320, 240, 60)), """
            if (window.VideoDecoder) {
                const RealDecoder = window.VideoDecoder;
                window.VideoDecoder = function(init) {
                    let first = null, seen = 0;
                    return new RealDecoder({
                        error: init.error,
                        output(frame) {
                            if (++seen === 1) { first = frame.clone(); init.output(frame); }
                            else if (seen === 2) {
                                const repeated = new VideoFrame(first, {timestamp: frame.timestamp, duration: frame.duration ?? 16667});
                                first.close(); frame.close(); init.output(repeated);
                            } else init.output(frame);
                        }
                    });
                };
            }
        """.trimIndent())
        assertNoUpload(run)
        val case = run.cases.single()
        println("TV-543 fixture repeated-content: ${run.json}")
        if (case["status"] == "UNSUPPORTED") return
        assertEquals("INCONCLUSIVE", case["status"], run.json)
        assertEquals(60, (case["encodedFrames"] as Number).toInt())
        assertEquals(60, (case["decodedFrames"] as Number).toInt())
        assertEquals(true, case["decodedCadenceExact"])
        assertEquals(true, case["decodedDimensionsExact"])
        assertEquals(false, case["decodedIdentityExact"])
        assertEquals(59, (case["decodedDistinctVisualIds"] as Number).toInt())
    }

    @Test
    fun `decoded display dimensions cannot be inferred from encoder configuration`() {
        val run = run(listOf(spec("wrong-resolution", 320, 240, 60)), """
            if (window.VideoDecoder) {
                const RealDecoder = window.VideoDecoder;
                window.VideoDecoder = function(init) {
                    let seen = 0;
                    return new RealDecoder({
                        error: init.error,
                        output(frame) {
                            if (++seen === 2) {
                                const canvas = new OffscreenCanvas(160, 120);
                                // An uninitialized OffscreenCanvas is not a valid VideoFrame source in Chrome.
                                // Draw this real decoded frame at the deliberately wrong display size first.
                                const context = canvas.getContext("2d");
                                context.drawImage(frame, 0, 0, 160, 120);
                                const wrong = new VideoFrame(canvas, {timestamp: frame.timestamp, duration: frame.duration ?? 16667});
                                frame.close(); init.output(wrong);
                            } else init.output(frame);
                        }
                    });
                };
            }
        """.trimIndent())
        assertNoUpload(run)
        val case = run.cases.single()
        println("TV-543 fixture wrong-resolution: ${run.json}")
        if (case["status"] == "UNSUPPORTED") return
        assertEquals("INCONCLUSIVE", case["status"], run.json)
        assertEquals(60, (case["encodedFrames"] as Number).toInt())
        assertEquals(60, (case["decodedFrames"] as Number).toInt())
        assertEquals(true, case["decodedCadenceExact"])
        assertEquals(false, case["decodedDimensionsExact"])
        assertEquals(setOf("320x240", "160x120"), (case["decodedDisplaySizes"] as List<*>).toSet())
        assertEquals(60, (case["decodedDistinctTimestamps"] as Number).toInt())
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "TRIPVENTORY_MOTION_PROBE", matches = "1")
    fun `native profiles encode 600 distinct frames at 60 fps or report a reproducible finding`() {
        val run = run(
            listOf(
                spec("native-4k60-story-9-16", 2160, 3840, 600),
                spec("native-4k60-portrait-4-5", 2160, 2700, 600),
                // The 3,600-frame ceiling: capability answer only, recorded separately and never presented as encoding evidence.
                spec("ceiling-3600-story-capability", 2160, 3840, 0),
            ),
        )
        val path = Path.of("build", "reports", "motion-encoding-probe.json")
        Files.createDirectories(path.parent)
        Files.writeString(path, run.json)
        for (case in run.cases.take(2)) {
            val status = case["status"] as String
            assertTrue(status in setOf("VERIFIED", "UNSUPPORTED", "INCONCLUSIVE"), "unexpected status $status")
            if (status == "VERIFIED") {
                assertEquals(600, (case["encodedFrames"] as Number).toInt())
                assertEquals(600, (case["decodedFrames"] as Number).toInt())
                assertEquals(0, (case["dropped"] as Number).toInt())
                assertEquals(0, (case["duplicated"] as Number).toInt())
                assertEquals(true, case["cadenceOk"])
                assertEquals(true, case["decodedDimensionsExact"])
                assertEquals(true, case["decodedCadenceExact"])
                assertEquals(true, case["decodedIdentityExact"])
                assertEquals(true, case["decoderConfigExact"])
                assertEquals(listOf("${(case["width"] as Number).toInt()}x${(case["height"] as Number).toInt()}"), case["decodedDisplaySizes"])
                assertEquals(600, (case["decodedDistinctVisualIds"] as Number).toInt())
                assertEquals(600, (case["decodedDistinctTimestamps"] as Number).toInt())
            } else {
                assertTrue((case["reason"] as String).isNotBlank(), "a non-verified finding must name its reason")
            }
        }
        assertNoUpload(run)
        println("TV-543 probe report: ${run.json}")
    }
}
