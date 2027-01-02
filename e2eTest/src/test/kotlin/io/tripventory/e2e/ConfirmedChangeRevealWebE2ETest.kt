package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.FilePayload
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ConfirmedChangeRevealWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `date-only CSV shows First Stamp and opens the cabinet`() = withFailureArtifact {
        reviewFirstStamp("TV332A")
        captureEvidence("confirmed-change-reveal-wide")
        val why = page.locator("[id='world-reveal-why-FIRST_ITEM:FIRST_STAMP']")
        assertThat(why).isEnabled()
        why.clickComposeInMainList()
        assertThat(page.locator("[id='world-reveal-explanation-FIRST_ITEM:FIRST_STAMP']")).isVisible()
        page.locator("#world-reveal-next").clickComposeInMainList()
        page.locator("#achievements-page").waitFor()
        assertThat(page.locator("[id='achievements-batch-FIRST_ITEM:FIRST_STAMP']")).isVisible()
        val cabinetWhy = page.locator("[id='achievements-batch-why-FIRST_ITEM:FIRST_STAMP']")
        assertThat(cabinetWhy).isEnabled()
        cabinetWhy.clickComposeInMainList()
        assertThat(page.locator("[id='achievements-batch-explanation-FIRST_ITEM:FIRST_STAMP']")).isVisible()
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
        assertThat(page.locator("[id='achievements-batch-FIRST_ITEM:FIRST_STAMP']")).isVisible()
        captureEvidence("confirmed-change-cabinet-phone")
    }

    @Test
    @Tag("smoke")
    fun `review denial hides old data and explicit retry recovers the same cabinet`() = withFailureArtifact {
        reviewFirstStamp("TV332C")
        val routePattern = java.util.regex.Pattern.compile(".*/api/v1/imports/flights/confirmed-change/revalidate$")
        var denials = 0
        page.route(routePattern) { route ->
            if (route.request().method() == "POST") {
                denials++
                expectedForbiddenResourceUrls += route.request().url()
                route.fulfill(com.microsoft.playwright.Route.FulfillOptions()
                    .setStatus(403).setContentType("application/problem+json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"status":403,"code":"forbidden","detail":"Forbidden"}"""))
            } else route.resume()
        }
        page.locator("#world-reveal-next").clickComposeInMainList()
        val retry = page.locator("#screen-state-retry-action")
        assertThat(retry).isVisible()
        assertThat(page.locator("#achievements-batch-review")).hasCount(0)
        org.junit.jupiter.api.Assertions.assertEquals(1, denials)
        page.unroute(routePattern)
        val response = page.waitForResponse({ response ->
            val path = java.net.URI.create(response.url()).path
            path == "/api/v1/achievements" && response.request().method() == "GET" && response.status() == 200
        }) { retry.clickComposeInMainList() }
        org.junit.jupiter.api.Assertions.assertTrue(response.ok())
        assertThat(retry).hasCount(0)
        assertThat(page.locator("#achievements-loading")).hasCount(0)
        assertThat(page.locator("#trophy-cabinet")).isVisible()
        assertThat(page.locator("#achievements-batch-review")).hasCount(0)
    }

    private fun reviewFirstStamp(flightNumber: String) {
        // The local E2E reference catalogue has KRK and FRA, not WAW or LHR.
        // This is the same real OpenFlights route as the backend First Stamp fixture.
        val csv = "Date,From,To,Flight_Number,Airline,Distance,Duration\n2018-04-12,KRK,FRA,$flightNumber,LOT,900,02:00"
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        val pick = page.locator("#flight-import-pick-file")
        val chooser = page.waitForFileChooser { pick.clickComposeInMainList() }
        val preview = page.waitForResponse({ response ->
            response.request().method() == "POST" &&
                java.net.URI.create(response.url()).path == "/api/v1/imports/flights/csv/preview"
        }) { chooser.setFiles(FilePayload("TEST.csv", "text/csv", csv.toByteArray())) }
        assertEquals(201, preview.status())
        val batch = JsonParser.parseString(preview.text()).asJsonObject
        assertEquals("OPENFLIGHTS", batch.get("sourceSchema").asString)
        val row = batch.getAsJsonArray("rows").single().asJsonObject
        assertEquals("READY", row.get("state").asString)
        assertEquals("DATE_ONLY", row.get("timePrecision").asString)
        assertEquals("KRK", row.get("originIata").asString)
        assertEquals("FRA", row.get("destinationIata").asString)
        assertEquals(flightNumber, row.get("flightNumber").asString)
        val commit = page.locator("#flight-csv-commit")
        assertThat(commit).containsText("Import reviewed rows (1)")
        assertThat(commit).isEnabled()
        val result = page.waitForResponse({ response ->
            val uri = java.net.URI.create(response.url())
            response.request().method() == "POST" &&
                uri.path == "/api/v1/imports/flights/csv/${batch.get("batchId").asString}/commit" &&
                uri.query == "view=result"
        }) { commit.clickComposeInMainList() }
        assertTrue(result.ok(), "The real confirmed import must succeed")
        val change = JsonParser.parseString(result.text()).asJsonObject
        assertEquals(1, change.get("accepted").asInt)
        assertEquals("AVAILABLE", change.get("attribution").asString)
        assertTrue(change.getAsJsonArray("discoveries").any { discovery ->
            discovery.asJsonObject.get("key").asString == "FIRST_ITEM:FIRST_STAMP"
        }, "The actual import response must carry First Stamp")
        page.locator("#world-reveal-modal").waitFor()
        assertThat(page.locator("#world-reveal-accepted")).containsText("1")
        assertThat(page.locator("#world-reveal-title")).containsText("First Stamp")
        assertThat(page.locator("[id='world-reveal-discovery-FIRST_ITEM:FIRST_STAMP']")).isVisible()
        assertThat(page.locator("[id='world-reveal-why-FIRST_ITEM:FIRST_STAMP']")).isEnabled()
        assertThat(page.locator("#world-reveal-next")).isVisible()
        assertThat(page.locator("#world-reveal-close")).isVisible()
    }
}
