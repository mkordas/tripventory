package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Paths
import java.time.Duration
import java.util.UUID

class FlyTogetherWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `share sheet opens without booking fetch and shows QR session on desktop`() = withFailureArtifact {
        exerciseShareAndQr("wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `share sheet opens without booking fetch and shows QR session on phone`() = withFailureArtifact {
        exerciseShareAndQr("phone")
    }

    private fun exerciseShareAndQr(size: String) {
        val raw = seedManualFlight("LO3901", "KRK", "CDG", "2027-06-14T08:15", "2027-06-14T10:45", status = "PLANNED")
        val id = UUID.fromString(page.evaluate("raw => JSON.parse(raw).id", raw) as String)
        // Seed a private booking code on the backend; ordinary sharing must never fetch or leak it.
        val bookingReq = backendRequest("/api/v1/flights/$id/booking")
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("""{"bookingCode":"ABC123"}"""))
            .build()
        val bookingRes = httpClient.send(bookingReq, HttpResponse.BodyHandlers.discarding())
        assertEquals(200, bookingRes.statusCode(), "Seeding private booking code must succeed")

        val bookingFetches = mutableListOf<String>()
        page.onRequest { req ->
            if (req.url().contains("/booking")) bookingFetches += req.url()
        }

        page.navigate("$webBaseUrl/#/flights/$id")
        page.locator("#flight-detail-share").waitFor()
        // FlightDetailPage loads the owner's private booking card on initial navigation;
        // clear prior requests so we strictly assert Share itself never fetches /booking.
        bookingFetches.clear()
        page.locator("#flight-detail-share").clickComposeInMainList()
        page.locator("#fly-share-sheet").waitFor()
        assertTrue(bookingFetches.isEmpty(), "Opening Share sheet must never fetch /booking, saw: $bookingFetches")
        saveScreenshot("fly-share-sheet-$size")

        page.locator("#fly-action-show-qr").dispatchEvent("click")
        page.locator("#fly-qr-host-panel").waitFor()
        page.locator("#fly-qr-short-code").waitFor()
        assertTrue(bookingFetches.isEmpty(), "Creating QR session must never fetch /booking, saw: $bookingFetches")
        saveScreenshot("fly-qr-host-$size")

        // Create a real public session token through the backend API and verify guest page + privacy.
        val createReq = backendRequest("/api/v1/flights/$id/share/sessions")
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString("""{"mode":"QR_SESSION","flightIds":["$id"],"admissionMinutes":10}"""))
            .build()
        val createRes = httpClient.send(createReq, HttpResponse.BodyHandlers.ofString())
        assertEquals(201, createRes.statusCode(), createRes.body())
        val shareUrl = page.evaluate("raw => JSON.parse(raw).shareUrl", createRes.body()) as String
        val token = shareUrl.substringAfter("/f/")

        // Navigate browser directly to mobile-first standalone guest HTML page.
        page.navigate("$backendBaseUrl/f/$token")
        page.locator("[data-testid='guest-flight-card']").waitFor()
        val html = page.content()
        assertFalse(html.contains("ABC123"), "Guest HTML must never contain private booking code")
        assertTrue(html.contains("KRK") && html.contains("CDG"))
        saveScreenshot("fly-guest-web-$size")

        // Click Follow flight as unauthenticated guest.
        page.locator("[data-testid='guest-follow-btn']").click()
        page.waitForFunction("() => document.getElementById('action-result')?.textContent?.length > 0")
        assertFalse(page.content().contains("ABC123"))

        // Download guest .ics and verify zero booking leak.
        val icsRes = httpClient.send(
            backendRequest("/api/v1/public/flights/$token/calendar.ics").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, icsRes.statusCode())
        assertFalse(icsRes.body().contains("ABC123"), "Guest ICS must never contain booking code")
        assertFalse(icsRes.body().contains("Booking"))

        // Check Flights inbox join-by-code panel renders cleanly.
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#fly-open-join-code").clickComposeInMainList()
        page.locator("#fly-join-code-panel").waitFor()
        saveScreenshot("fly-join-code-$size")
    }

    private fun saveScreenshot(name: String) {
        val dir = System.getenv("TRIPVENTORY_SCREENSHOT_DIR") ?: return
        val path = Paths.get(dir)
        Files.createDirectories(path)
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        page.screenshot(com.microsoft.playwright.Page.ScreenshotOptions().setPath(path.resolve("$name.png")))
    }
}
