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
        download("wide", "openflights", "OpenFlights", "2020-05-01,KRK,FRA,LH1363")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun myFr24Download() = withFailureArtifact {
        download("phone", "myfr24", "myFlightradar24", "2020-05-01,LH1363,KRK,FRA")
    }

    private fun download(view: String, slug: String, label: String, expected: String) {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01", "2020-05-01", timePrecision = "DATE_ONLY")
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#open-flight-export").clickComposeInMainList()
        val button = page.locator("#flight-export-$slug")
        assertThat(button).hasText("$label · 1 flight")
        button.scrollComposeIntoView(bottomInset = 88.0)
        captureEvidence("flight-csv-export-$view")
        val file = page.waitForDownload { button.clickCompose(requireWholeBounds = true) }
        assertEquals("tripventory-$slug.csv", file.suggestedFilename())
        val row = Files.readAllLines(file.path()).drop(1).single()
        assertEquals(expected, row.split(',').take(4).joinToString(","))
    }
}
