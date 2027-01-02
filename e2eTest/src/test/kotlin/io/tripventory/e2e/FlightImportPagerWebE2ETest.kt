package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.FilePayload
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class FlightImportPagerWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `selected CSV can recover a timed commit without another write`() = withFailureArtifact {
        reviewCsv(
            { captureEvidence("flight-import-review-wide") },
            { captureEvidence("flight-import-result-wide") },
        )
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `selected CSV can recover on phone`() = withFailureArtifact {
        reviewCsv(
            { captureEvidence("flight-import-review-phone") },
            { captureEvidence("flight-import-result-phone") },
        )
    }

    @Test
    @Tag("smoke")
    fun `calendar requires a passenger on desktop`() = withFailureArtifact {
        calendar { captureEvidence("flight-import-passenger-wide") }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `calendar requires a passenger on phone`() = withFailureArtifact {
        calendar { captureEvidence("flight-import-passenger-phone") }
    }

    @Test
    @Tag("smoke")
    fun `oversized ASCII file stops before preview`() = withFailureArtifact {
        var requests = 0
        page.route("**/api/v1/imports/flights/*/preview") { requests++; it.json("{}") }
        choose("a".repeat(5_000_001))
        assertThat(page.getByText("This file is too large to import", com.microsoft.playwright.Page.GetByTextOptions()
            .setExact(false))).isVisible()
        assertEquals(0, requests)
    }

    @Test
    @Tag("smoke")
    fun savedTimedCsvRowOpensItsOwnFlight() = withFailureArtifact {
        val header = "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone," +
            "scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset"
        val row = "LO601,KRK,FRA,2025-08-01T08:00,Europe/Warsaw,+02:00,2025-08-01T09:40,Europe/Berlin,+02:00"
        choose("$header\r\n$row")
        page.locator("#flight-csv-commit").clickComposeInMainList()
        val reveal = page.locator("#world-reveal-modal")
        reveal.waitFor()
        assertThat(page.locator("#world-reveal-pending")).containsText("1")
        assertThat(page.locator("#world-reveal-next")).containsText("Review pending flights")
        page.locator("#world-reveal-close").clickComposeInMainList()
        reveal.waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        val open = page.locator("#import-flight-2")
        open.waitFor()
        assertThat(page.locator("#import-outcome")).containsText("Timed, awaiting confirmation: 1")
        open.clickComposeInMainList()
        page.locator("#flight-detail-number").waitFor()
        page.getByText("LO601", Page.GetByTextOptions().setExact(true)).waitFor()
        assertTrue(listOf("LO601", "KRK", "FRA", "flight_number").none { it in page.url() })
    }

    private fun choose(text: String) {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        val pick = page.locator("#flight-import-pick-file")
        page.waitForFileChooser { pick.clickComposeInMainList() }
            .setFiles(FilePayload("TEST.csv", "text/csv", text.toByteArray()))
        assertTrue("SYNTH" !in page.url())
    }

    private fun show(tag: String) {
        val target = page.locator("#$tag")
        val viewport = requireNotNull(page.viewportSize())
        // FlightImport is now a focused fullscreen destination, without phone navigation.
        if (viewport.width < 600) assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
        val inset = 12.0
        target.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 250)
        val box = requireNotNull(target.boundingBox())
        assertTrue(box.height > 0 && box.y >= 0 && box.y + box.height <= viewport.height - inset)
    }

    private fun Route.json(body: String, status: Int = 200) {
        fulfill(Route.FulfillOptions().setStatus(status).setContentType("application/json").setBody(body))
    }

    private fun reviewCsv(review: () -> Unit, result: () -> Unit) {
        val base = "**/api/v1/imports/flights/csv"
        var writes = 0
        var reloads = 0
        var coldRestore: Route? = null
        var restored = false
        fun batch(cursor: Int? = null): String {
            val state = if (restored) "COMMITTED" else "READY"
            val status = if (restored) "COMMITTED" else "PREVIEWED"
            val link = if (restored) ""","flightStatus":"UNCONFIRMED","activityId":"00000000-0000-4000-8000-000000000329"""" else ""
            val rows = (2..52).filter { cursor == null || it > cursor }.take(if (cursor == null) 51 else 50)
            val payload = rows.joinToString(",") { n ->
                if (n < 52) """{"rowNumber":$n,"originalRow":"SYNTH","state":"DUPLICATE","flightNumber":"LO123"}"""
                else """{"rowNumber":52,"originalRow":"SYNTH","state":"$state","flightNumber":"LO123",
                    "originIata":"WAW","destinationIata":"LHR","departureLocal":"2024-02-01T10:00:00",
                    "arrivalLocal":"2024-02-01T12:00:00"$link}"""
            }
            return """{"batchId":"TEST-csv","status":"$status","rows":[$payload]}"""
        }
        page.route("$base/preview") { it.json(batch()) }
        page.route("$base/TEST-csv/rows?*") {
            val cursor = it.request().url().substringAfter("cursor=").substringBefore("&").toInt()
            it.json(batch(cursor))
        }
        allowedConsoleErrorFragments += "408 (Request Timeout)"
        page.route("$base/TEST-csv/commit") {
            writes++
            it.json("""{"status":408,"title":"Request Timeout"}""", 408)
        }
        page.route("$base/TEST-csv") {
            reloads++
            if (reloads == 1) it.json("""{"status":408,"title":"Request Timeout"}""", 408)
            else coldRestore = it
        }
        choose("\uFEFFflight_number,origin_iata,destination_iata\r\nSYNTH,WAW,LHR")
        page.locator("#flight-csv-page-next").clickComposeInMainList()
        page.locator("#flight-csv-skip-52").waitFor()
        val picker = page.waitForFileChooser { page.locator("#flight-import-pick-file").clickComposeInMainList() }
        picker.setFiles(emptyArray<FilePayload>())
        page.locator("input[type=file]").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED))
        show("flight-csv-commit")
        show("flight-csv-skip-52")
        review()
        page.locator("#flight-csv-commit").clickComposeInMainList()
        page.locator("#flight-csv-retry").waitFor()
        for (tag in listOf("flight-csv-new", "flight-csv-commit", "flight-import-pick-file", "flight-import-tab-ics")) {
            assertThat(page.locator("#$tag")).isDisabled()
        }
        page.locator("#flight-csv-reload").clickComposeInMainList()
        page.waitForCondition { reloads == 1 }
        page.locator("#flight-csv-loading").waitFor(com.microsoft.playwright.Locator.WaitForOptions()
            .setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertThat(page.locator("#flight-csv-new")).isDisabled()
        assertEquals(1, writes)
        // Recreate the screen from the durable marker, not from stale in-memory state.
        page.reload()
        page.waitForCondition { coldRestore != null }
        assertThat(page.locator("#flight-import-pick-file")).isDisabled()
        assertThat(page.locator("#flight-import-tab-ics")).isDisabled()
        assertThat(page.locator("#flight-csv-commit")).hasCount(0)
        restored = true
        requireNotNull(coldRestore).json(batch())
        assertEquals(2, reloads)
        assertThat(page.locator("#import-outcome")).containsText("Timed, awaiting confirmation: 1")
        // A cold reload restores the batch, not the previously open UI page.
        // Row 52 is on the second 50-row page; open it with the real paging control.
        assertThat(page.locator("#flight-csv-page-previous")).isDisabled()
        assertThat(page.locator("#import-flight-52")).hasCount(0)
        val recoveredPage = page.waitForResponse({ response ->
            response.request().method() == "GET" &&
                response.url().contains("/api/v1/imports/flights/csv/TEST-csv/rows?") &&
                response.url().contains("cursor=51")
        }) {
            page.locator("#flight-csv-page-next").clickComposeInMainList()
        }
        assertTrue(recoveredPage.ok(), "The recovered batch's second page must load")
        assertThat(page.locator("#flight-csv-page-range")).hasText("51 / 51")
        show("import-flight-52")
        assertThat(page.locator("#flight-csv-commit")).hasCount(0)
        assertEquals(1, writes)
        result()
    }

    private fun calendar(capture: () -> Unit) {
        val base = "**/api/v1/imports/flights/ics"
        val body = """{"batchId":"TEST-ics","status":"PREVIEWED","requiresPassengerConfirmation":true,
            "rows":[{"rowNumber":1,"originalRow":"SYNTH","state":"READY","passengerHint":"Test Passenger",
            "flightNumber":"LO123","originIata":"WAW","destinationIata":"LHR"}]}"""
        page.route("$base/preview") { it.json(body) }
        page.route("$base/TEST-ics/rows?*") { it.json(body) }
        choose("\uFEFFBEGIN:VCALENDAR\r\nSUMMARY:SYNTH\r\nEND:VCALENDAR")
        show("flight-ics-passenger-confirm")
        val commit = page.locator("#flight-ics-commit")
        assertThat(commit).isDisabled()
        if (requireNotNull(page.viewportSize()).width >= 600) {
            // Frame the actual disabled action together with the identity controls on desktop.
            // Merely finding the disabled button below the viewport is not visual evidence.
            show("flight-ics-commit")
            val framed = page.locator("#flight-ics-passenger-name,#flight-ics-passenger-confirm,#flight-ics-commit")
                .evaluateAll("""els => els.length === 3 && els.every(el => {
                    const r = el.getBoundingClientRect();
                    return r.width > 0 && r.height > 0 && r.x >= 0 && r.y >= 0 &&
                        r.right <= window.innerWidth && r.bottom <= window.innerHeight - 12;
                })""") as Boolean
            assertTrue(framed, "Desktop passenger identification and disabled import must share the visible viewport")
            assertThat(commit).isDisabled()
        }
        capture()
    }
}
