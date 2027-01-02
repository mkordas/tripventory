package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.FilePayload
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ConfirmedChangeRevealWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `date-only CSV shows First Stamp and opens the cabinet`() = withFailureArtifact {
        reviewFirstStamp("TV332A")
        captureEvidence("confirmed-change-reveal-wide")
        page.locator("#world-reveal-next").clickComposeInMainList()
        page.locator("#achievements-page").waitFor()
        captureEvidence("confirmed-change-cabinet-wide")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `date-only CSV shows First Stamp on phone`() = withFailureArtifact {
        reviewFirstStamp("TV332B")
        captureEvidence("confirmed-change-reveal-phone")
        page.locator("#world-reveal-next").clickComposeInMainList()
        page.locator("#achievements-page").waitFor()
        captureEvidence("confirmed-change-cabinet-phone")
    }

    private fun reviewFirstStamp(flightNumber: String) {
        val csv = "Date,From,To,Flight_Number,Airline,Distance,Duration\n2018-04-12,WAW,LHR,$flightNumber,LOT,900,02:00"
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        val pick = page.locator("#flight-import-pick-file")
        page.waitForFileChooser { pick.clickComposeInMainList() }
            .setFiles(FilePayload("TEST.csv", "text/csv", csv.toByteArray()))
        page.locator("#flight-csv-commit").waitFor()
        page.locator("#flight-csv-commit").clickComposeInMainList()
        page.locator("#world-reveal-modal").waitFor()
        assertThat(page.locator("#world-reveal-accepted")).containsText("1")
        assertThat(page.locator("#world-reveal-next")).isVisible()
        assertThat(page.locator("#world-reveal-close")).isVisible()
    }
}
