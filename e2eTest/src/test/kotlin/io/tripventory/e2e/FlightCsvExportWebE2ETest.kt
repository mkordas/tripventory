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
        download("openflights", "OpenFlights", "2020-05-01,KRK,FRA,LH1363", phone = false) {
            captureEvidence("flight-csv-export-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun myFr24Download() = withFailureArtifact {
        download("myfr24", "myFlightradar24", "2020-05-01,LH1363,KRK,FRA", phone = true) {
            captureEvidence("flight-csv-export-phone")
        }
    }

    private fun download(slug: String, label: String, expected: String, phone: Boolean, capture: () -> Unit) {
        val bottomInset = if (phone) 88.0 else 0.0
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01", "2020-05-01", timePrecision = "DATE_ONLY")
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        assertThat(page.locator("#open-flight-export")).hasCount(0)
        page.openFlightImport()
        page.locator("#open-flight-export").clickComposeInMainList()
        val button = page.locator("#flight-export-$slug")
        assertThat(button).hasText("$label · 1 flight")
        page.locator("#flight-export-panel").scrollComposeInMainList(verticalInset = 16.0, browserBottomInset = bottomInset)
        capture()
        val file = page.waitForDownload { button.clickComposeInMainList(browserBottomInset = bottomInset) }
        assertEquals("tripventory-$slug.csv", file.suggestedFilename())
        val row = Files.readAllLines(file.path()).drop(1).single()
        assertEquals(expected, row.split(',').take(4).joinToString(","))
    }
}
