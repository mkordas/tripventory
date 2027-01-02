package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.LocatorAssertions
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.FilePayload
import io.tripventory.shared.domain.timeline.TimelineDemo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.file.Files
import java.util.regex.Pattern

/** An invented Google Timeline file becomes a film on this device, and nothing else happens until the person asks for it. */
class TimelineWebE2ETest : WebE2ESupport() {
    private val sent = mutableListOf<String>()
    private fun tap(tag: String) = page.locator("#$tag").clickCompose(requireWholeBounds = true, minimumStableMillis = 250)

    /** What lies below the window is not in the page until it is scrolled near. The pointer already rests on the scrolled column. */
    private fun reveal(target: Locator): Locator {
        repeat(30) {
            if (target.count() > 0 && target.first().isVisible) return target
            page.mouse().wheel(0.0, 240.0); page.waitForTimeout(250.0)
        }
        return target.also { it.first().waitFor() }
    }

    private fun open() {
        page.onRequest { if (it.method() != "GET") sent += "${it.method()} ${URI.create(it.url()).path} ${it.postData().orEmpty()}" }
        page.navigate("$webBaseUrl/#/timeline")
        page.locator("#timeline-ability").waitFor()
        assertThat(page.locator("#timeline-choose")).isEnabled()
        sent.clear()
        val picker = page.waitForFileChooser { tap("timeline-choose") }
        picker.setFiles(FilePayload("Timeline.json", "application/json", TimelineDemo.export().text().toByteArray()))
        assertThat(page.locator("#timeline-preview")).hasAccessibleName(Pattern.compile("2026[\\s\\S]*Italy"), LocatorAssertions.HasAccessibleNameOptions().setTimeout(60_000.0))
    }

    private fun noneOfTheFileLeft() {
        for (piece in listOf("latLng", "placeId", "semanticType", "41.89", "51.77", "Timeline.json")) assertFalse(sent.any { piece in it }, "$piece left the device: $sent")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a guest sees the film of a Timeline file without an account and nothing is sent`() = withFailureArtifact {
        val origin = webBaseUrl.trimEnd('/')
        page.route("$origin/") { route ->
            val response = route.fetch()
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(response.text().replace("""name="google-signin-client_id" content=""""", """name="google-signin-client_id" content="SYNTH-TIMELINE"""")))
        }
        page.route("$origin/api/v1/auth/sessions/demo") { route ->
            route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("""{"enabled":false,"accountId":null,"sessionBinding":null,"importEnabled":false}"""))
        }
        page.route("**/api/v1/auth/sessions/refresh") { route ->
            val preflight = route.request().method() == "OPTIONS"
            if (!preflight) expectedForbiddenResourceUrls += route.request().url()
            route.fulfill(Route.FulfillOptions().setStatus(if (preflight) 204 else 403).setHeaders(mapOf(
                "Access-Control-Allow-Origin" to origin, "Access-Control-Allow-Credentials" to "true",
                "Access-Control-Allow-Methods" to "POST, OPTIONS", "Access-Control-Allow-Headers" to "Content-Type, X-Tripventory-Session",
            )))
        }
        open()
        captureEvidence("timeline-film-phone", stable = true)
        tap("timeline-short"); tap("timeline-story")
        tap("timeline-import")
        reveal(page.locator("#timeline-sign-in"))
        assertEquals(0, page.locator("#timeline-compare").count())
        noneOfTheFileLeft()
        assertFalse(page.url().contains("2026")); assertEquals("{}", page.evaluate("() => JSON.stringify(Object.fromEntries(Object.entries(localStorage).filter(([k, v]) => /timeline|Rome|41\\.89/i.test(k + v))))"))
    }

    @Test
    @Tag("smoke")
    fun `chosen visits are added once and one tap takes them back`() = withFailureArtifact {
        open()
        captureEvidence("timeline-film-wide", stable = true)
        tap("timeline-import"); tap("timeline-mode-chosen")
        val rome = page.locator("[id^='timeline-visit-']").filter(Locator.FilterOptions().setHasText("Rome"))
        assertThat(reveal(rome)).hasCount(2)
        rome.first().clickCompose(requireWholeBounds = true, minimumStableMillis = 250)
        noneOfTheFileLeft()
        assertFalse(sent.any { "/stories/commit" in it || "/stories/timeline/commit" in it })
        reveal(page.locator("#timeline-compare")); tap("timeline-compare")
        val add = page.locator("#timeline-add-visits")
        reveal(add)
        captureEvidence("timeline-import-wide", stable = true)
        assertFalse(sent.any { "/stories/commit" in it || "/stories/timeline/commit" in it }, "Comparing saves nothing")
        val saved = page.waitForResponse({ it.request().method() == "POST" && URI.create(it.url()).path == "/api/v1/stories/timeline/commit" }) { tap("timeline-add-visits") }
        assertTrue(saved.ok(), saved.text())
        reveal(page.locator("#timeline-import-undo"))
        assertFalse(""""flights":[{""" in saved.request().postData().orEmpty())
        val undone = page.waitForResponse({ it.request().method() == "POST" && Regex("/api/v1/stories/timeline/receipts/[^/]+/undo").matches(URI.create(it.url()).path) }) { tap("timeline-import-undo") }
        assertTrue(undone.ok(), undone.text())
        noneOfTheFileLeft()
    }

    /** Takes about seven minutes on a runner without a graphics card, so the full scheduled run has it and the one of a pull request has not. */
    @Test
    fun `the browser writes a real MP4 or says before the file that it cannot`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/timeline")
        page.locator("#timeline-ability").waitFor()
        tap("timeline-demo")
        page.locator("#timeline-preview").waitFor()
        if (page.locator("#timeline-save").count() == 0) { page.locator("#timeline-unable").waitFor(); return@withFailureArtifact }
        tap("timeline-short")
        val film = page.waitForDownload(Page.WaitForDownloadOptions().setTimeout(900_000.0)) { tap("timeline-save") }
        assertEquals("tripventory-2026-24s.mp4", film.suggestedFilename())
        val bytes = Files.readAllBytes(film.path())
        assertEquals("ftyp", bytes.copyOfRange(4, 8).decodeToString())
        val text = String(bytes, Charsets.ISO_8859_1)
        // The index stands before the pictures, so a player can begin at once, and there is no sound and no place in the file.
        assertTrue(text.indexOf("moov") in 1 until text.indexOf("mdat")); assertTrue("avc1" in text); assertFalse("soun" in text); assertFalse("©xyz" in text)
        // BT.709 in limited range, whether the graphics card or the processor painted it. Players show anything else washed out.
        val colour = text.indexOf("nclx") + 4
        assertTrue(colour > 4); assertEquals(listOf(0, 1, 0, 1, 0, 1, 0), bytes.slice(colour until colour + 7).map { it.toInt() and 255 })
    }
}
