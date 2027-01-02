package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.parallel.Isolated
import org.junit.jupiter.api.TestInfo
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@Tag("smoke")
@Isolated
class WebE2ELifecycleTest {
    @TempDir
    lateinit var artifacts: Path

    @Test
    fun onlyExactReadOnlyPostQueriesMayBeCancelled() {
        val progress = "https://fixture.invalid/api/v1/collections/progress"
        assertTrue(isSupersededApiRead("POST", progress, "net::ERR_ABORTED"))
        assertTrue(isSupersededApiRead("POST", progress, "Load request cancelled"))
        assertTrue(isSupersededApiRead("GET", "https://fixture.invalid/api/v1/visits", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("POST", progress, "net::ERR_CONNECTION_RESET"))
        assertFalse(isSupersededApiRead("POST", "https://fixture.invalid/api/v1/visits", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("POST", "$progress/extra", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("DELETE", progress, "net::ERR_ABORTED"))
        // CollectionController POST /evidence only queries MemberEvidenceService.explainMembers
        // in a read-only transaction. Changing or leaving the visible set may supersede this read.
        val evidence = "https://fixture.invalid/api/v1/collections/evidence"
        assertTrue(isSupersededApiRead("POST", evidence, "net::ERR_ABORTED"))
        assertTrue(isSupersededApiRead("POST", evidence, "Load request cancelled"))
        assertFalse(isSupersededApiRead("POST", evidence, "net::ERR_CONNECTION_RESET"))
        assertFalse(isSupersededApiRead("POST", evidence, "net::ERR_INTERNET_DISCONNECTED"))
        assertFalse(isSupersededApiRead("POST", "$evidence/extra", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("POST", "https://fixture.invalid/api/v1/collections", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("PUT", evidence, "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("PATCH", evidence, "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("DELETE", evidence, "net::ERR_ABORTED"))
        val impact = "https://fixture.invalid/api/v1/achievements/place-impact"
        assertTrue(isSupersededApiRead("POST", impact, "net::ERR_ABORTED"))
        assertTrue(isSupersededApiRead("POST", impact, "Load request cancelled"))
        assertFalse(isSupersededApiRead("POST", impact, "net::ERR_CONNECTION_RESET"))
        assertFalse(isSupersededApiRead("POST", "$impact/extra", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("DELETE", impact, "net::ERR_ABORTED"))
        val countryImpact = "https://fixture.invalid/api/v1/flights/country-impact"
        assertTrue(isSupersededApiRead("POST", countryImpact, "net::ERR_ABORTED"))
        assertTrue(isSupersededApiRead("POST", countryImpact, "Load request cancelled"))
        assertFalse(isSupersededApiRead("POST", countryImpact, "net::ERR_CONNECTION_RESET"))
        assertFalse(isSupersededApiRead("POST", countryImpact, "net::ERR_INTERNET_DISCONNECTED"))
        assertFalse(isSupersededApiRead("POST", "$countryImpact/extra", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("POST", "https://fixture.invalid/api/v1/flights", "net::ERR_ABORTED"))
        assertFalse(isSupersededApiRead("PUT", countryImpact, "net::ERR_ABORTED"))
    }

    @Test
    fun disconnectDiagnosticIsExactAndTransitionScoped() {
        val url = "https://fixture.invalid/api/v1/places/snapshot"
        val error = "net::ERR_INTERNET_DISCONNECTED"
        val console = "Failed to load resource: $error"
        assertTrue(isDisconnectedSnapshotRead("GET", url, error, url))
        assertTrue(isDisconnectedSnapshotConsole(url, console, url))
        assertFalse(isDisconnectedSnapshotRead("GET", url, error, null))
        assertFalse(isDisconnectedSnapshotConsole(url, console, null))
        assertFalse(isDisconnectedSnapshotRead("POST", url, error, url))
        assertFalse(isDisconnectedSnapshotRead("GET", "$url/extra", error, url))
        assertFalse(isDisconnectedSnapshotRead("GET", url, "net::ERR_CONNECTION_RESET", url))
        assertFalse(isDisconnectedSnapshotConsole("$url/extra", console, url))
        assertFalse(isDisconnectedSnapshotConsole(url, "Uncaught $error", url))
    }

    @Test
    fun viewportCropRejectsTheLateOffscreenShelfRectangle() {
        val image = java.awt.image.BufferedImage(1440, 1000, java.awt.image.BufferedImage.TYPE_INT_RGB)
        image.setRGB(645, 920, 0xff879cf3.toInt())
        // The real failing trace reported this complete target below the viewport.
        assertEquals(null, completeCssViewportCrop(image, 645.0, 1008.0, 111.0, 48.0))
        assertEquals(null, completeCssViewportCrop(image, 645.0, 960.0, 111.0, 48.0))
        assertEquals(null, completeCssViewportCrop(image, -1.0, 920.0, 111.0, 48.0))
        assertEquals(null, completeCssViewportCrop(image, 645.0, 920.0, 0.0, 48.0))
        assertEquals(null, completeCssViewportCrop(image, Double.NaN, 920.0, 111.0, 48.0))
        val crop = checkNotNull(completeCssViewportCrop(image, 645.0, 920.0, 111.0, 48.0))
        assertEquals(111, crop.width)
        assertEquals(48, crop.height)
        assertEquals(image.getRGB(645, 920), crop.getRGB(0, 0))
    }

    @Test
    fun resetFailureIsMeasuredWithoutBrowser(info: TestInfo) {
        val fixture = Fixture(artifacts, failReset = true)
        fixture.beginLifecycle("fixture", "reset failure")
        val failure = assertFailsWith<IllegalStateException> { fixture.openBrowserContext(info) }
        assertEquals("reset failed", failure.message)
        fixture.closeBrowserContext()
        fixture.finishLifecycle(true)
        val timing = Files.readString(fixture.evidenceDirectory().resolve("timing.tsv")).trim().split('\t')
        assertEquals("failed", timing[1])
        assertEquals("0", timing[4])
        assertFalse(Files.exists(fixture.evidenceDirectory().resolve("trace.zip")))
    }

    @Test
    fun contextsAreIsolatedEvidenceRetainedAndBrowserRecovers(info: TestInfo) {
        BrowserSessionPool("regression", artifacts).use { pool ->
            val session = pool.acquire()
            val first = openFixture(session, info, "failed")
            try {
                first.browserPage().evaluate("() => localStorage.setItem('test', 'private')")
                assertEquals(12.0, requestWeather(first.browserPage()))
                first.browserPage().route("https://api.open-meteo.com/v1/forecast?**") { route ->
                    route.fulfill(Route.FulfillOptions().setContentType("application/json")
                        .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                        .setBody("""{"current":{"temperature_2m":4.0}}"""))
                }
                assertEquals(4.0, requestWeather(first.browserPage()))
                first.bodyFinished(true)
            } finally {
                first.closeBrowserContext()
                first.finishLifecycle(true)
            }
            assertTrue(Files.size(first.evidenceDirectory().resolve("trace.zip")) > 0)
            assertTrue(Files.size(first.evidenceDirectory().resolve("final.png")) > 0)
            assertSame(session, pool.acquire())

            val second = openFixture(session, info, "passed")
            try {
                assertEquals(null, second.browserPage().evaluate("() => localStorage.getItem('test')"))
                assertEquals(12.0, requestWeather(second.browserPage()))
                second.bodyFinished(false)
            } finally {
                second.closeBrowserContext()
                second.finishLifecycle(false)
            }
            assertFalse(Files.exists(second.evidenceDirectory().resolve("trace.zip")))
            assertFalse(Files.exists(second.evidenceDirectory().resolve("final.png")))

            val late = openFixture(session, info, "late error")
            // Emulate an API diagnostic delivered by Playwright during context shutdown.
            late.browserPage().onClose { late.recordLateApiError() }
            late.bodyFinished(false)
            val failure = assertFailsWith<AssertionError> { late.closeBrowserContext() }
            assertTrue(failure.message.orEmpty().contains("API 5xx"))
            late.finishLifecycle(true)
            assertTrue(Files.size(late.evidenceDirectory().resolve("trace.zip")) > 0)

            session.browser.close()
            val recovered = pool.acquire()
            assertNotSame(session, recovered)
            assertTrue(recovered.browser.isConnected)
            val afterCrash = openFixture(recovered, info, "recovered")
            try {
                assertEquals("fixture", afterCrash.browserPage().title())
                afterCrash.bodyFinished(false)
            } finally {
                afterCrash.closeBrowserContext()
                afterCrash.finishLifecycle(false)
            }
        }
    }

    private fun requestWeather(page: Page): Double =
        (page.evaluate("""async () => {
            const response = await fetch('https://api.open-meteo.com/v1/forecast?latitude=50&longitude=19');
            if (!response.ok) throw new Error('Weather fixture returned ' + response.status);
            return (await response.json()).current.temperature_2m;
        }""") as Number).toDouble()

    private fun openFixture(session: BrowserSession, info: TestInfo, name: String): Fixture =
        Fixture(artifacts).also { fixture ->
            fixture.beginLifecycle("fixture", name)
            fixture.sessionBrowser = session.browser
            fixture.httpClient = session.httpClient
            try {
                fixture.openBrowserContext(info)
                fixture.bodyStarted()
                fixture.browserPage().route("https://fixture.invalid/**") { route ->
                    route.fulfill(Route.FulfillOptions().setContentType("text/html")
                        .setBody("<html><title>fixture</title><body>fixture</body></html>"))
                }
                fixture.browserPage().navigate("https://fixture.invalid/")
            } catch (failure: Throwable) {
                try {
                    fixture.closeBrowserContext()
                } catch (cleanup: Throwable) {
                    failure.addSuppressed(cleanup)
                } finally {
                    fixture.finishLifecycle(true)
                }
                throw failure
            }
        }

    private class Fixture(private val root: Path, private val failReset: Boolean = false) : WebE2ESupport() {
        override fun resetDemoTravelData() {
            if (failReset) error("reset failed")
        }
        override fun artifactsDirectory(): Path = root
        override fun evidenceMode(): E2eEvidenceMode = E2eEvidenceMode.STANDARD
        fun evidenceDirectory(): Path = root.resolve(currentTestName)
        fun browserPage(): Page = page
        fun recordLateApiError() {
            serverErrorResponses += "500 GET /api/fixture"
        }
    }
}
