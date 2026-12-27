package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.nio.file.Files

class FlightCsvExportWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun openFlightsDownload() = withFailureArtifact {
        download("openflights", "OpenFlights", "2020-05-01,KRK,FRA,LH1363") {
            captureEvidence("flight-csv-export-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun myFr24Download() = withFailureArtifact {
        download("myfr24", "myFlightradar24", "2020-05-01,LH1363,KRK,FRA") {
            captureEvidence("flight-csv-export-phone")
        }
    }

    private fun download(slug: String, label: String, expected: String, capture: () -> Unit) {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01", "2020-05-01", timePrecision = "DATE_ONLY")
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        assertThat(page.locator("#open-flight-export")).hasCount(0)
        page.openFlightImport()
        // Import is a full-screen destination, not the normal Flights list.
        assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
        val importRoute = page.url()
        val disclosure = page.locator("#open-flight-export")
        val panel = page.locator("#flight-export-panel")
        val group = page.locator("#flight-export-disclosure-group")
        val button = page.locator("#flight-export-$slug")
        assertThat(disclosure).hasText("Export CSV")
        assertThat(panel).hasCount(0)
        disclosure.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(disclosure).hasText("Export CSV")
        assertThat(button).hasText("$label · 1 flight")
        disclosure.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(disclosure).hasText("Export CSV")
        assertThat(panel).hasCount(0)
        assertEquals(importRoute, page.url())
        disclosure.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(disclosure).hasText("Export CSV")
        assertThat(button).hasText("$label · 1 flight")
        assertEquals(importRoute, page.url())
        group.scrollComposeInMainList(verticalInset = 16.0, minimumStableMillis = 350L)
        capture()
        val file = page.waitForDownload { button.clickComposeInMainList() }
        assertEquals("tripventory-$slug.csv", file.suggestedFilename())
        val row = Files.readAllLines(file.path()).drop(1).single()
        assertEquals(expected, row.split(',').take(4).joinToString(","))
    }
}
