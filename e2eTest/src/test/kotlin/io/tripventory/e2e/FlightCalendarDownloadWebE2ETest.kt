package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files

class FlightCalendarDownloadWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `a historical date-only flight downloads an all-day calendar file on desktop`() = withFailureArtifact {
        downloadHistoricalFlight()
        captureEvidence("flight-date-only-calendar-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `a historical date-only flight downloads an all-day calendar file on phone`() = withFailureArtifact {
        downloadHistoricalFlight()
        captureEvidence("flight-date-only-calendar-phone")
    }

    private fun downloadHistoricalFlight() {
        val response = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01", "2020-05-01", timePrecision = "DATE_ONLY")
        val id = java.util.UUID.fromString(page.evaluate("raw => JSON.parse(raw).id", response) as String)
        page.navigate("$webBaseUrl/#/flights/$id")
        page.locator("#flight-detail-date-only-note").waitFor()
        val download = page.waitForDownload { page.locator("#flight-detail-calendar").clickComposeInMainList() }
        assertEquals("tripventory-flight.ics", download.suggestedFilename())
        val calendar = Files.readString(download.path())
        assertTrue(calendar.contains("DTSTART;VALUE=DATE:20200501"))
        assertTrue(calendar.contains("DTEND;VALUE=DATE:20200502"))
        assertTrue(calendar.contains("TRANSP:TRANSPARENT"))
        assertFalse(calendar.contains("DTSTART:"))
        assertFalse(calendar.contains("Booking"))
        val notice = page.locator("#flight-detail-notice")
        assertThat(notice).hasText("Calendar file ready. Open it to add the flight.")
        notice.scrollComposeInMainList(verticalInset = 88.0)
    }
}
