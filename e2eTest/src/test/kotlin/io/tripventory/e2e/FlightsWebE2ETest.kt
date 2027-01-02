package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.BoundingBox
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.regex.Pattern

// The parallel JUnit scheduler steals from the opposite end of the class queue.
// Keep the other long class (Overview) at the front and Flights at the back.
@Order(Int.MAX_VALUE)
class FlightsWebE2ETest : WebE2ESupport() {
    override val reportViews = setOf("flight-radar-wide", "flight-radar-phone", "flight-radar-compact",
        "flight-radar-utc-wide", "flight-radar-utc-phone", "flight-radar-utc-compact",
        "flight-radar-full", "flight-radar-offline", "flight-radar-retry", "flight-pulse-gate-wide", "flight-pulse-gate-phone",
        "flight-pulse-next-wide", "flight-pulse-next-phone", "flight-pulse-outcome-wide", "flight-pulse-outcome-phone")

    @Test
    @Tag("smoke")
    @Tag("no-service-worker")
    fun `pulse terminal error retries only the batch without manual refresh`() = withFailureArtifact {
        seedManualFlight("ZZ126", "KRK", "FRA", "2028-05-01T10:00", "2028-05-01T11:40", status = "PLANNED")
        var reads = 0
        var refreshes = 0
        var restored = false
        page.onRequest { if (it.url().endsWith("/detail-times")) refreshes++ }
        page.route("**/api/v1/flights/pulse") { route ->
            reads++
            expectedNotFoundResourceUrls += route.request().url()
            route.fulfill(Route.FulfillOptions().setStatus(if (restored) 200 else 404)
                .setContentType("application/json").setBody(if (restored) """{"flights":[]}""" else "{}"))
        }
        openSeededFlight("SCHEDULED", "ZZ126")
        val retry = page.locator("#pulse-refresh")
        assertThat(retry).hasText("Try again")
        assertThat(page.locator("#pulse-rotation")).containsText("Couldn’t update aircraft data")
        retry.scrollComposeIntoView()
        captureEvidence("flight-radar-retry")
        val before = reads
        restored = true
        retry.clickComposeInMainList()
        assertThat(retry).hasText("Check AeroDataBox")
        assertThat(page.locator("#pulse-rotation")).containsText("Monitoring is off")
        assertEquals(before + 1, reads)
        assertEquals(0, refreshes)
    }

    @Test
    @Tag("smoke")
    @Tag("no-service-worker")
    fun `pulse failure leaves completed flight refresh available`() = withFailureArtifact {
        seedManualFlight("ZZ126", "KRK", "FRA", "2028-05-01T10:00", "2028-05-01T11:40", status = "PLANNED")
        val past = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val pastId = JsonParser.parseString(past).asJsonObject.get("id").asString
        mockProviderBriefing(pastId)
        var reads = 0
        page.route("**/api/v1/flights/pulse") { route ->
            reads++
            expectedNotFoundResourceUrls += route.request().url()
            route.fulfill(Route.FulfillOptions().setStatus(404).setBody("{}"))
        }
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.locator("#flight-period-history").clickComposeInMainList()
        page.locator("#flight-item-$pastId").clickComposeInMainList()
        assertThat(page.locator("#flight-detail-number")).containsText("LH1363")
        page.waitForCondition { reads > 0 }
        val refresh = page.locator("#pulse-refresh")
        assertThat(refresh).hasText("Check AeroDataBox")
        refresh.clickComposeInMainList()
        assertThat(page.locator("#flight-provider-times")).containsText("Airport local times")
    }

    @Test
    @Tag("smoke")
    fun `dated historical first recorded landing shows its country star without invented times`() = withFailureArtifact {
        val historical = com.google.gson.JsonParser.parseString(seedManualFlight(
            "LH1363", "KRK", "FRA", "1999-05-01", "1999-05-01", timePrecision = "DATE_ONLY",
        )).asJsonObject.get("id").asString
        val later = com.google.gson.JsonParser.parseString(seedManualFlight(
            "LH1364", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40",
        )).asJsonObject.get("id").asString
        val response = httpClient.send(backendRequest("/api/v1/flights/date-only")
            .header("Accept-Language", "en").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        val row = com.google.gson.JsonParser.parseString(response.body()).asJsonArray
            .map { it.asJsonObject }.single { it.get("id").asString == historical }
        assertEquals("DATE_ONLY", row.get("timePrecision").asString)
        assertEquals(listOf("Germany"), row.getAsJsonArray("firstTimeCountries").map { it.asString })
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        val laterRow = page.locator("#flight-item-$later")
        revealBelow(laterRow)
        assertThat(laterRow).not().containsText("★ Germany")
        val historicalRow = page.locator("#flight-item-$historical")
        revealBelow(historicalRow)
        assertThat(historicalRow).containsText("★ Germany")
        assertThat(historicalRow).not().containsText("00:00")
        // The clickable card merges the first-recorded country mark into its
        // accessible name; the visual child has no independent Web semantics node.
        assertThat(historicalRow).hasAccessibleName("First recorded visit: Germany")
        captureResponsiveEvidence("first-landing-wide", "first-landing-phone",
            historicalRow, phoneBottomInset = 88.0)
    }

    /** Lazy Compose rows have no DOM node until they are composed near the viewport. */
    private fun revealBelow(locator: Locator, frame: Boolean = true) {
        // Field entry performs its own Compose framing before the real pointer tap.
        // Allow those callers to mount a lazy row without settling it twice.
        val viewport = requireNotNull(page.viewportSize()) { "The E2E browser context must have a fixed viewport" }
        page.mouse().move(viewport.width / 2.0, viewport.height / 2.0)
        repeat(24) {
            if (locator.isVisible) {
                if (frame) locator.scrollComposeIntoView()
                return
            }
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                locator.waitFor(Locator.WaitForOptions().setTimeout(750.0))
                if (frame) locator.scrollComposeIntoView()
                return
            } catch (_: TimeoutError) {
                // The next wheel step composes more of the real list.
            }
        }
        locator.waitFor()
        if (frame) locator.scrollComposeIntoView()
    }

    private fun openSeededFlight(expectedStatus: String = "ARRIVED", number: String = "LH1363") {
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        // The clickable card merges its child semantics on Web. Locate the expected
        // card by its actual tag and merged text, not an independent number node.
        val card = page.locator("[id^='flight-item-']").filter(Locator.FilterOptions().setHasText(number)).first()
        revealBelow(card, frame = false)
        val id = checkNotNull(card.getAttribute("id")).removePrefix("flight-item-")
        assertEquals(0, page.getByText("Change history").count(), "The per-flight change history button was removed")
        // The readiness notice can move the list during hydration. Click its settled
        // real canvas position once and verify the actual selected flight route.
        card.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().substringBefore('?').endsWith("#/flights/$id") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText(number, Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText(expectedStatus, Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    @Tag("smoke")
    fun `opening a flight displays separate provider times and preserves a missing runway arrival`() = withFailureArtifact {
        val flight = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        mockProviderBriefing(id)
        openSeededFlight()
        assertThat(page.locator("#flight-provider-times")).hasCount(0)
        page.locator("#pulse-refresh").clickComposeInMainList()
        val panel = page.locator("#flight-provider-times")
        assertThat(panel).containsText("Airport local times")
        assertThat(panel).containsText("2020-05-01 08:15 → 2020-05-01 09:55")
        assertThat(panel).containsText("2020-05-01 08:20 → 2020-05-01 10:00")
        assertThat(panel).containsText("Takeoff and landing")
        assertThat(panel).containsText("2020-05-01 08:27 → —")
        page.locator("#airport-card-KRK").waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        assertThat(page.locator("#flight-zone-FRA")).containsText("09:40")
        assertThat(panel).containsText("11–14")
        assertThat(panel).containsText("Baggage belt")
        assertThat(panel).containsText("Example 200")
        captureResponsiveEvidence("flight-provider-stations-wide", "flight-provider-stations-phone",
            page.locator("#flight-provider-stations"), phoneBottomInset = 100.0)
        if (context.browser()?.browserType()?.name() == "chromium") {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            val registration = page.locator("#flight-provider-copy-registration, #flight-provider-copy-registration-focused")
            registration.scrollComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
            page.evaluate("() => navigator.clipboard.writeText('unchanged on tap')")
            registration.clickComposeInMainList(minimumStableMillis = 350L)
            assertEquals("unchanged on tap", page.evaluate("() => navigator.clipboard.readText()"))
            holdCopyCode(registration, bottomInset = 104.0)
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "SYNTH" }
            assertThat(registration).hasAccessibleName("Copy aircraft registration. Copied")
            tabAndEnter("flight-provider-copy-mode-s")
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "A12F00" }
        }
        assertThat(panel).not().containsText("DCT EXAMP")
        page.locator("#flight-filed-route").clickComposeInMainList()
        assertThat(panel).containsText("DCT EXAMP")
        page.locator("#flight-delay-history").clickComposeInMainList()
        val result = page.locator("#flight-delay-result")
        assertThat(result).containsText("-4 min")
        assertThat(result).containsText("n = 27")
        captureResponsiveEvidence("flight-provider-times-wide", "flight-provider-times-phone", result, phoneBottomInset = 100.0)
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `provider codes copy on intentional touch hold without copying on tap`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            val flight = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
            val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
            mockProviderBriefing(id)
            page.setViewportSize(390, 844)
            openSeededFlight()
            page.locator("#pulse-refresh").clickComposeInMainList()
            for ((tag, value) in listOf(
                "flight-provider-copy-departure-iata" to "KRK",
                "flight-provider-copy-arrival-iata" to "FRA",
                "flight-provider-copy-registration" to "SYNTH",
                "flight-provider-copy-mode-s" to "A12F00",
            )) {
                val code = page.locator("#$tag, #$tag-focused")
                code.scrollComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
                page.evaluate("() => navigator.clipboard.writeText('unchanged on tap')")
                code.tapComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
                assertEquals("unchanged on tap", page.evaluate("() => navigator.clipboard.readText()"))
                holdCopyCode(code, touch = true, bottomInset = 104.0)
                page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == value }
            }
            val mode = page.locator("#flight-provider-copy-mode-s, #flight-provider-copy-mode-s-focused")
            mode.scrollComposeInMainList(browserBottomInset = 104.0, minimumStableMillis = 350L)
            captureEvidence("flight-provider-copy-touch-phone", stable = true)
        }
    }

    @Test
    @Tag("smoke")
    fun `overview pulse selects an upcoming scheduled flight within seventy two hours`() = withFailureArtifact {
        val tomorrow = java.time.LocalDate.now(java.time.ZoneId.of("Europe/Warsaw")).plusDays(1)
        val seeded = seedManualFlight("ZZ125", "KRK", "FRA", "${tomorrow}T08:00", "${tomorrow}T09:40", status = "PLANNED")
        val id = JsonParser.parseString(seeded).asJsonObject.get("id").asString
        seedManualFlight("ZZ126", "KRK", "FRA", "${tomorrow.plusDays(4)}T08:00", "${tomorrow.plusDays(4)}T09:40", status = "PLANNED")
        var detailRequests = 0
        page.onRequest { if (it.url().contains("/detail-times")) detailRequests++ }
        val history = page.waitForResponse({ response ->
            response.request().method() == "GET" && java.net.URI(response.url()).path == "/api/v1/flights"
        }) { page.navigate("$webBaseUrl/#/overview") }
        assertTrue(history.ok())
        assertTrue(history.text().contains(id))
        val next = page.locator("#pulse-next")
        next.waitFor()
        assertThat(next).containsText("ZZ125")
        assertThat(next).not().containsText("ZZ126")
        assertThat(next).containsText("Scheduled")
        assertThat(next).containsText("Check flight details")
        // Record the baseline only after the transient loading notice has settled.
        next.requireStablePaintedBounds(verticalInset = 0.0, reframeOnShift = true)
        captureResponsiveEvidence("flight-pulse-next-wide", "flight-pulse-next-phone", next, phoneBottomInset = 100.0)
        next.clickPaintedControl("main-scroll-list", reframeOnShift = true)
        page.waitForCondition { page.url().substringBefore('?').endsWith("#/flights/$id") }
        assertThat(page.locator("#flight-detail-number")).containsText("ZZ125")
        assertEquals(0, detailRequests, "Overview and opening the flight must not spend provider quota")
    }

    @Test
    @Tag("smoke")
    fun `completed pulse compares persisted actual and scheduled instants`() = withFailureArtifact {
        val seeded = seedManualFlight("ZZ127", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        val id = JsonParser.parseString(seeded).asJsonObject.get("id").asString
        val path = "/api/v1/flights/$id"
        val original = httpClient.send(backendRequest(path).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, original.statusCode())
        val version = JsonParser.parseString(original.body()).asJsonObject.get("rowVersion").asLong
        val body = """{"expectedVersion":$version,"status":"COMPLETED",
            "actualDeparture":{"localDateTime":"2020-05-01T08:14:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
            "actualArrival":{"localDateTime":"2020-05-01T09:44:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00"}}"""
        val saved = httpClient.send(backendRequest(path).header("Content-Type", "application/json")
            .method("PATCH", HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, saved.statusCode(), saved.body())
        val stored = httpClient.send(backendRequest(path).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, stored.statusCode())
        val actual = JsonParser.parseString(stored.body()).asJsonObject
        assertEquals("COMPLETED", actual.get("status").asString)
        assertEquals("MANUAL_USER", actual.getAsJsonObject("provenance").get("actualDeparture").asString)
        assertEquals("MANUAL_USER", actual.getAsJsonObject("provenance").get("actualArrival").asString)
        var detailRequests = 0
        page.onRequest { if (it.url().endsWith("$path/detail-times")) detailRequests++ }
        openSeededFlight("ARRIVED", "ZZ127")
        val outcome = page.locator("#pulse-outcome")
        revealBelow(outcome)
        assertThat(outcome).containsText("Departure +14 min · Arrival +4 min")
        assertThat(outcome).containsText("Made up 10 min")
        captureResponsiveEvidence("flight-pulse-outcome-wide", "flight-pulse-outcome-phone", outcome, phoneBottomInset = 100.0)
        assertEquals(0, detailRequests, "Actual saved history must not require a provider lookup")
    }

    @Test
    @Tag("smoke")
    @Tag("no-service-worker")
    fun `pulse reads only on request and ignores a late gate revision`() = withFailureArtifact {
        val flight = seedManualFlight("ZZ123", "KRK", "FRA", "2028-05-01T08:00", "2028-05-01T09:40", status = "PLANNED")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        val path = "/api/v1/flights/$id/detail-times"
        val baseline = java.time.Instant.now().minusSeconds(40)
        val replies = listOf(0L to "A08", 10L to "A24", 0L to "A08")
        var requests = 0
        page.route("**$path") { route ->
            assertEquals("POST", route.request().method())
            val (seconds, gate) = replies[requests++]
            val stamp = baseline.plusSeconds(seconds)
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(
                """{"scheduledDeparture":"2028-05-01T08:00","scheduledArrival":"2028-05-01T09:40",
                   "registration":"SYN-TH","aircraftModel":"A320neo","assignedAt":${stamp.toEpochMilli()},
                   "radar":{"source":"AERODATABOX","observed":${stamp.toEpochMilli()},"inbound":true,
                     "decisionVersion":1,"active":0,"predecessor":0,
                     "legs":[{"number":"ZZ111","from":"FRA","to":"KRK","status":"DEPARTED",
                       "departure":${stamp.minusSeconds(2400).toEpochMilli()},
                       "position":{"latitude":50.1,"longitude":14.3,"reportedAt":${stamp.toEpochMilli()}}}]},
                   "receivedAtUtc":"$stamp","departure":{"iata":"KRK","gate":"$gate"}}"""
            ))
        }
        openSeededFlight("SCHEDULED", "ZZ123")
        val refresh = page.locator("#pulse-refresh")
        refresh.waitFor()
        assertEquals(0, requests)
        fun update() {
            val response = page.waitForResponse({ it.url().endsWith(path) && it.request().method() == "POST" }) {
                refresh.clickComposeInMainList()
            }
            assertEquals(200, response.status())
        }
        update()
        assertThat(page.locator("#flight-provider-stations")).containsText("A08")
        assertThat(page.locator("#pulse-gate")).hasCount(0)
        update()
        val alert = page.locator("#pulse-gate")
        assertThat(alert).containsText("A08 → A24")
        update()
        assertThat(page.locator("#flight-provider-stations")).containsText("A24")
        assertThat(alert).containsText("A08 → A24")
        assertEquals(3, requests)
        val notice = page.locator("#pulse-gate-notice")
        val places = page.locator("#next-trip-flight")
        // A current gate change must precede optional destination discovery.
        page.waitForCondition {
            val warning = notice.boundingBox() ?: return@waitForCondition false
            val link = places.boundingBox() ?: return@waitForCondition false
            warning.y + warning.height <= link.y
        }
        captureResponsiveEvidence("flight-pulse-gate-wide", "flight-pulse-gate-phone", alert,
            phoneBottomInset = 100.0, phoneFrame = notice)
        val rotation = page.locator("#pulse-rotation")
        rotation.clickComposeInMainList()
        val globe = page.locator("#radar-globe")
        globe.waitFor()
        assertThat(page.locator("#radar-occurrence")).hasText("ZZ111")
        val localFix = baseline.plusSeconds(10).atZone(java.time.ZoneId.of("Europe/Warsaw"))
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        assertThat(page.locator("#radar-position")).containsText(localFix)
        assertThat(page.locator("#radar-position")).not().containsText("ZZ111")
        val times = page.locator("#radar-times")
        val utc = page.locator("#radar-utc")
        val local = page.locator("#radar-local")
        assertThat(local).containsText("Europe/Warsaw")
        fun compact(view: String, expectedTime: String) {
            if (!evidenceRequested(view)) return
            val viewport = requireNotNull(page.viewportSize())
            val main = page.locator("#main-scroll-list")
            page.setViewportSize(360, 800)
            page.waitForCondition { (main.boundingBox()?.width ?: Double.MAX_VALUE) <= 361.0 }
            assertThat(times).containsText(expectedTime)
            times.scrollComposeIntoView(bottomInset = 56.0)
            when (view) {
                "flight-radar-compact" -> captureEvidence("flight-radar-compact")
                "flight-radar-utc-compact" -> captureEvidence("flight-radar-utc-compact")
                else -> error("Unknown compact radar view $view")
            }
            page.setViewportSize(1024, 900)
            page.waitForCondition { (main.boundingBox()?.width ?: 0.0) > 400.0 }
            globe.scrollComposeIntoView()
            assertThat(page.locator("#radar-occurrence")).hasText("ZZ111")
            page.setViewportSize(viewport.width, viewport.height)
            globe.waitFor()
        }
        captureResponsiveEvidence("flight-radar-wide", "flight-radar-phone", times, phoneBottomInset = 56.0)
        compact("flight-radar-compact", localFix)
        utc.clickComposeInMainList()
        val utcFix = baseline.plusSeconds(10).atZone(java.time.ZoneOffset.UTC)
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
        assertThat(times).containsText(utcFix)
        captureResponsiveEvidence("flight-radar-utc-wide", "flight-radar-utc-phone", times, phoneBottomInset = 56.0)
        compact("flight-radar-utc-compact", utcFix)
        page.locator("#radar-expand").clickComposeInMainList()
        val full = page.locator("#flight-route-globe")
        full.waitFor()
        captureEvidence("flight-radar-full")
        page.locator("#flight-globe-style").clickCompose()
        page.locator("#journey-style-day").clickCompose()
        page.locator("#journey-style-day").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#flight-globe-zoom-in").clickCompose()
        page.locator("#flight-globe-zoom-fit").clickCompose()
        page.keyboard().press("Escape")
        assertThat(full).hasCount(0)
        globe.waitFor()
        page.locator("#radar-expand").clickComposeInMainList()
        full.waitFor()
        page.locator("#flight-globe-close").clickCompose()
        assertThat(full).hasCount(0)
        globe.waitFor()
        assertThat(times).containsText(utcFix)
        assertThat(page.locator("#radar-position")).containsText(utcFix.takeLast(5) + " UTC")
        local.clickComposeInMainList()
        assertThat(times).containsText(localFix)
        page.context().setOffline(true)
        try {
            assertThat(rotation).containsText("Saved route")
            assertThat(page.locator("#radar-locate")).hasCount(0)
            assertThat(refresh).isDisabled()
            rotation.scrollComposeIntoView()
            captureEvidence("flight-radar-offline")
        } finally {
            page.context().setOffline(false)
        }
        assertThat(page.locator("#radar-occurrence")).hasText("ZZ111")
        assertThat(page.locator("#radar-position")).containsText(localFix)
        assertThat(alert).containsText("A08 → A24")
        page.locator("#radar-flat").clickComposeInMainList()
        page.locator("#flight-map-3d").clickComposeInMainList()
        globe.waitFor()
        rotation.clickComposeInMainList()
        assertThat(globe).hasCount(0)
        assertEquals(3, requests)
        val settings = page.waitForResponse({ it.url().endsWith("/api/v1/flights/pulse/$id") && it.request().method() == "GET" }) {
            page.locator("#pulse-alerts").clickComposeInMainList()
        }
        assertEquals(200, settings.status())
        val watch = page.locator("#pulse-watch")
        assertThat(page.getByText("Flight alerts", Page.GetByTextOptions().setExact(true))).hasCount(1)
        assertThat(page.locator("#pulse-save")).hasCount(0)
        assertThat(watch).containsText("Monitor in the background")
        assertThat(page.getByText("Background monitoring unavailable")).isVisible()
        assertEquals(3, requests)
        captureResponsiveEvidence("flight-pulse-alerts-wide", "flight-pulse-alerts-phone", watch, phoneBottomInset = 100.0)
    }

    @Test
    @Tag("smoke")
    @Tag("no-service-worker")
    fun `pulse pending reaches the saved detail through batch alone`() = withFailureArtifact {
        val flight = seedManualFlight("ZZ125", "KRK", "FRA", "2028-05-01T10:00", "2028-05-01T11:40", status = "PLANNED")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        val response = httpClient.send(backendRequest("/api/v1/flights/pulse/$id").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        val version = JsonParser.parseString(response.body()).asJsonObject.get("segmentVersion").asLong
        var refreshes = 0
        var pendingSeen = false
        var publication = 0L
        var served = 0L
        page.route("**/api/v1/flights/$id/detail-times") { route ->
            refreshes++
            route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("""{"radarPending":true}"""))
        }
        page.route("**/api/v1/flights/pulse") { route ->
            val reading = when {
                refreshes == 0 -> "null"
                !pendingSeen -> """{"radarPending":true}"""
                else -> """{"registration":"SYN-NEW","segmentVersion":$version,"receivedAtUtc":"${java.time.Instant.now()}",
                    "departure":{"iata":"KRK","gate":"C17"},"scheduledDeparture":"2028-05-01T10:00"}"""
            }
            if (pendingSeen) served = System.nanoTime()
            route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody(
                """{"flights":[{"flightId":"$id","segmentVersion":$version,"revision":1,"monitoringAvailable":true,
                    "preferences":{"enabled":true},"reading":$reading}]}"""))
            if (refreshes > 0 && !pendingSeen) {
                publication = System.nanoTime()
                pendingSeen = true
            }
        }
        openSeededFlight("SCHEDULED", "ZZ125")
        page.locator("#pulse-refresh").clickComposeInMainList()
        val rotation = page.locator("#pulse-rotation")
        assertThat(rotation).containsText("SYN-NEW")
        val visible = System.nanoTime()
        assertTrue(served >= publication && publication > 0)
        println("Radar synthetic publication-to-batch-ms=${(served-publication)/1000000} batch-to-Compose-ms=${(visible-served)/1000000}")
        assertThat(page.locator("#flight-provider-stations")).containsText("C17")
        assertEquals(1, refreshes)
    }

    @Test
    @Tag("smoke")
    fun `saved car pickup shows destination margin without a provider lookup`() = withFailureArtifact {
        val flight = seedManualFlight("ZZ124", "KRK", "FRA", "2028-05-01T20:55", "2028-05-01T22:35", status = "PLANNED")
        val id = JsonParser.parseString(flight).asJsonObject.get("id").asString
        val path = "/api/v1/flights/pulse/$id"
        val read = httpClient.send(backendRequest(path).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, read.statusCode())
        val version = JsonParser.parseString(read.body()).asJsonObject.get("segmentVersion").asLong
        val body = """{"segmentVersion":$version,"revision":0,"preferences":{"deadlines":[
            {"kind":"CAR","date":"2028-05-01","time":"23:00","zone":"Europe/Berlin","minimum":20,"maximum":35}]}}"""
        val saved = httpClient.send(backendRequest(path).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, saved.statusCode())
        var requests = 0
        page.onRequest { if (it.url().endsWith("/api/v1/flights/$id/detail-times")) requests++ }
        openSeededFlight("SCHEDULED", "ZZ124")
        page.locator("#pulse-impact").clickComposeInMainList()
        page.locator("#pulse-kind-CAR").clickComposeInMainList()
        val margin = page.locator("#pulse-margin")
        revealBelow(margin)
        assertThat(margin).containsText("Car pickup · Margin -10 to 5 min")
        captureResponsiveEvidence("flight-pulse-car-wide", "flight-pulse-car-phone", margin, phoneBottomInset = 100.0)
        // The responsive layout must still edit and persist the real saved deadline.
        page.fillCompose("Maximum time needed (min)", "30", testTagOverride = "pulse-effort-false", inMainList = true)
        assertThat(margin).containsText("Car pickup · Margin -5 to 5 min")
        val save = page.locator("#pulse-save")
        assertThat(save).isEnabled()
        val response = page.waitForResponse({ it.url().endsWith(path) && it.request().method() == "POST" }) {
            save.clickComposeInMainList()
        }
        assertEquals(200, response.status())
        val stored = httpClient.send(backendRequest(path).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, stored.statusCode())
        val deadline = JsonParser.parseString(stored.body()).asJsonObject.getAsJsonObject("preferences")
            .getAsJsonArray("deadlines").single().asJsonObject
        assertEquals("CAR", deadline.get("kind").asString)
        assertEquals("2028-05-01", deadline.get("date").asString)
        assertEquals("23:00", deadline.get("time").asString)
        assertEquals("Europe/Berlin", deadline.get("zone").asString)
        assertEquals(20, deadline.get("minimum").asInt)
        assertEquals(30, deadline.get("maximum").asInt)
        assertThat(margin).containsText("Car pickup · Margin -5 to 5 min")
        assertEquals(0, requests)
    }

    private fun mockProviderBriefing(id: String) {
        page.route("**/api/v1/flights/$id/detail-times") { route ->
            assertEquals("POST", route.request().method())
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(
                """{"scheduledDeparture":"2020-05-01T08:15","scheduledArrival":"2020-05-01T09:55",
                    "revisedDeparture":"2020-05-01T08:20","revisedArrival":"2020-05-01T10:00",
                    "departure":{"iata":"KRK","terminal":"1","gate":"A2","checkIn":"11–14"},
                    "arrival":{"iata":"FRA","terminal":"2","belt":"7"},
                    "aircraftModel":"Example 200","registration":"SYNTH","modeS":"A12F00",
                    "filedRoute":"DCT EXAMP","delaysAvailable":true,
                    "runwayDeparture":"2020-05-01T08:27"}"""
            ))
        }
        page.route("**/api/v1/flights/$id/detail-times?delays=true") { route ->
            assertEquals("POST", route.request().method())
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json").setBody(
                """{"delaysAvailable":true,"delays":[{"airport":"EDDF","departure":false,"minutes":-4,"sample":27,
                    "fromUtc":"2020-04-01","toUtc":"2020-05-01"}]}"""
            ))
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop Records shows signed personal elevation extremes`() = withFailureArtifact {
        val sight = openPersonalElevationRecords(bottomInset = 24.0, keyboardTools = true)
        // Reach the record by real keyboard traversal before moving the viewport for evidence.
        // Scrolling a giant lazy item while the disclosure holds focus can discard that focus.
        tabTo("record-observed-highest")
        // A genuine forward/reverse step must follow the record order, even after
        // the asynchronously populated grid changes its size.
        page.keyboard().press("Tab")
        assertThat(page.locator("#record-observed-lowest-focused")).isVisible()
        assertThat(page.locator("#record-observed-highest-focused")).hasCount(0)
        page.keyboard().press("Shift+Tab")
        assertThat(page.locator("#record-observed-highest-focused")).isVisible()
        assertThat(page.locator("#record-observed-lowest-focused")).hasCount(0)
        framePersonalElevationRecords(bottomInset = 24.0, keyboardTools = true)
        assertThat(page.locator("#record-observed-highest-focused")).isVisible()
        captureEvidence("personal-records-elevation-wide")
        openRecordSource(sight) { page.keyboard().press("Enter") }
        // The Records destination restores keyboard focus to its back action after navigation.
        assertThat(page.locator("#entity-back-focused")).isVisible()
        page.keyboard().press("Enter")
        assertReturnedToFlights()
    }

    @Test
    @Tag("smoke")
    fun `desktop Records keeps keyboard focus during the real elevation refresh`() = withFailureArtifact {
        var held: Route? = null
        page.route("**/api/v1/sights/achievement-elevations") { route ->
            if (route.request().method() == "GET" && held == null) held = route else route.resume()
        }
        openPersonalElevationRecords(bottomInset = 24.0, keyboardTools = true, afterRecordsOpen = {
            page.waitForCondition { held != null }
            assertThat(page.locator("#record-observed-highest")).hasCount(0)
            // The cached record is mounted and the disclosure still owns focus.
            // One real Tab must enter it, not skip the lazy grid for the form.
            assertThat(page.locator("#record-airport-north")).isVisible()
            assertThat(page.locator("#flight-airport-tools-focused")).isVisible()
            page.keyboard().press("Tab")
            assertThat(page.locator("#record-airport-north-focused")).isVisible()
            // Release the real backend request only after the user has focused the
            // already-rendered cached airport record. The production response is unchanged.
            val response = page.waitForResponse(
                { it.request().method() == "GET" && it.url().endsWith("/api/v1/sights/achievement-elevations") },
                { requireNotNull(held).resume() },
            )
            assertTrue(response.ok(), "The real observed-elevation refresh must succeed")
            page.locator("#personal-records-data-settled").waitFor()
            assertThat(page.locator("#record-observed-highest")).containsText("0 m · recorded by you")
            assertThat(page.locator("#record-airport-north-focused")).isVisible()
            page.keyboard().press("Tab")
            assertThat(page.locator("#record-airport-south-focused")).isVisible()
            page.keyboard().press("Shift+Tab")
            assertThat(page.locator("#record-airport-north-focused")).isVisible()
            // Every single Tab must follow the newly hydrated action order, not
            // skip the records to focus the manual flight form below the grid.
            for (record in listOf("airport-south", "place-north", "observed-highest", "observed-lowest")) {
                page.keyboard().press("Tab")
                assertThat(page.locator("#record-$record-focused")).isVisible()
            }
            for (record in listOf("observed-highest", "place-north", "airport-south", "airport-north")) {
                page.keyboard().press("Shift+Tab")
                assertThat(page.locator("#record-$record-focused")).isVisible()
            }
        })
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone Records shows signed personal elevation extremes above navigation`() = withFailureArtifact {
        val sight = openPersonalElevationRecords(bottomInset = 88.0)
        captureEvidence("personal-records-elevation-phone")
        openRecordSource(sight) { page.locator("#record-observed-lowest").tapCompose(bottomInset = 88.0) }
        page.locator("#entity-back").tapCompose(bottomInset = 88.0)
        assertReturnedToFlights()
    }

    private fun tabAndEnter(tag: String) {
        tabTo(tag)
        page.keyboard().press("Enter")
    }

    private fun tabTo(tag: String) {
        // Compose owns focus on the canvas and publishes its accessibility tree asynchronously.
        // Settle each real Tab before inspecting the tag; a transient semantic node is
        // not proof that Enter will still target it on the next browser frame.
        val focused = page.locator("#$tag-focused")
        // Entering the lazy records grid can take longer than an ordinary Tab.
        // Wait for its focus event before another key can skip the first record.
        val focusTimeout = if (tag.startsWith("record-")) 2_000.0 else 500.0
        repeat(48) {
            page.keyboard().press("Tab")
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
            try {
                focused.waitFor(Locator.WaitForOptions().setTimeout(focusTimeout))
                // Resolve the locator again after each frame. Compose may replace the
                // shadow DOM node while the same control stays focused during scrolling.
                var previous = focused.boundingBox(Locator.BoundingBoxOptions().setTimeout(500.0))
                var still = 0
                for (frame in 1..60) {
                    page.evaluate("() => new Promise(requestAnimationFrame)")
                    val current = focused.boundingBox(Locator.BoundingBoxOptions().setTimeout(500.0))
                    still = if (current != null && previous != null &&
                        current.x == previous.x && current.y == previous.y) still + 1 else 0
                    if (still >= 4) return
                    previous = current
                }
            } catch (_: TimeoutError) {
                return@repeat
            }
        }
        // Airport Tools intentionally includes the offline form. It is not the separate flight editor.
        val flightEditorOpen = page.locator("#close-flight-editor, #origin-airport-field").count() > 0
        val offlineOriginMounted = page.locator("#manual-origin").count() > 0
        val recordsMounted = page.locator("#personal-records").count() > 0
        val targetMounted = page.locator("#$tag").count() > 0
        error("Tab did not reach $tag on ${page.url()}; flightEditorOpen=$flightEditorOpen, " +
            "offlineOriginMounted=$offlineOriginMounted, recordsMounted=$recordsMounted, targetMounted=$targetMounted")
    }

    private fun openRecordSource(sight: String, open: () -> Unit) {
        val progress = page.waitForResponse({
            it.request().method() == "POST" && it.url().endsWith("/api/v1/collections/progress")
        }) {
            open()
            assertRecordSource(sight)
        }
        assertTrue(progress.ok(), "The real collections progress read must finish before leaving the entity")
    }

    private fun assertRecordSource(sight: String) {
        assertThat(page).hasURL("$webBaseUrl/#/explore/$sight?from=flight-records")
        // Hash routing completes before the canonical entity card is loaded and composed.
        val name = page.locator("#entity-name")
        name.filter(Locator.FilterOptions().setHasText("Matterhorn")).waitFor()
        assertThat(name).hasText("Matterhorn")
        assertThat(page.locator("#entity-back")).containsText("Flights")
    }

    private fun assertReturnedToFlights() {
        assertThat(page).hasURL("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        page.openAirportTools()
        revealBelow(page.locator("#personal-records"))
        assertThat(page.locator("#record-observed-lowest")).containsText("-430 m · recorded by you")
    }

    private fun openPersonalElevationRecords(
        bottomInset: Double,
        keyboardTools: Boolean = false,
        afterRecordsOpen: () -> Unit = {},
    ): String {
        val seededFlight = JsonParser.parseString(seedManualFlight(
            "LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40",
        )).asJsonObject.get("id").asString
        // Seed measurements before the browser reads any Explore revision.
        // The real catalogue identifies the same canonical Matterhorn without opening a stale browser view.
        val catalogue = httpClient.send(
            backendRequest("/api/v1/sights/top-1000").header("Accept-Language", "en").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, catalogue.statusCode())
        val matches = page.evaluate(
            "raw => JSON.parse(raw).filter(row => row.name === 'Matterhorn').map(row => row.geoEntityId)",
            catalogue.body(),
        ) as List<*>
        val sight = matches.single() as String
        val heights = mapOf("summit" to 0, "riffelsee-reflection" to -430)
        heights.forEach { (slug, metres) ->
            // Seed deliberately synthetic measurements through the real, authenticated confirmation API.
            val response = httpClient.send(
                backendRequest("/api/v1/sights/$sight/achievements/$slug/confirmation")
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString("""{"observedElevationMeters":$metres}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(204, response.statusCode(), "Seeding elevation $slug failed: ${response.body()}")
        }

        page.navigate("$webBaseUrl/#/flights")
        // A freshly authorized timed row may arrive before the independent date-only
        // response and durable receipt. Wait for the real complete-history signal
        // before requiring the numeric total or traversing the header by keyboard.
        page.waitForReadyFlightHistory()
        val seededRow = page.locator("#flight-item-$seededFlight")
        seededRow.waitFor()
        assertThat(seededRow).containsText("LH1363")
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        val editor = page.locator("#close-flight-editor, #origin-airport-field")
        assertThat(editor).hasCount(0)
        if (keyboardTools) {
            tabAndEnter("flight-airport-tools")
            assertThat(page.locator("#flight-airport-tools-focused")).isVisible()
        } else {
            page.openAirportTools()
        }
        assertThat(editor).hasCount(0)
        val records = page.locator("#personal-records")
        val highest = records.locator("#record-observed-highest")
        val lowest = records.locator("#record-observed-lowest")
        if (keyboardTools) {
            // Records now has its own lazy item directly after the disclosure.
            records.waitFor()
        } else revealBelow(records)
        afterRecordsOpen()
        page.locator("#personal-records-data-settled").waitFor()
        assertThat(highest).containsText("Highest you recorded")
        assertThat(highest).containsText("0 m · recorded by you")
        assertThat(lowest).containsText("Lowest you recorded")
        assertThat(lowest).containsText("-430 m · recorded by you")
        if (!keyboardTools) framePersonalElevationRecords(bottomInset)
        return sight
    }

    private fun framePersonalElevationRecords(bottomInset: Double, keyboardTools: Boolean = false) {
        val records = page.locator("#personal-records")
        val highest = records.locator("#record-observed-highest")
        val lowest = records.locator("#record-observed-lowest")
        lowest.scrollComposeIntoView(bottomInset = bottomInset)
        if (keyboardTools) {
            // Grouped Personal Records are ~360 dp shorter than before TV-1025; frame the
            // full card so desktop Tab traversal walks Personal Records instead of the offline form above.
            records.locator("#record-busiest-year").scrollComposeIntoView(bottomInset = bottomInset)
        }
        val frames = listOf(highest, lowest).map { requireNotNull(it.boundingBox()) }
        val viewport = requireNotNull(page.viewportSize())
        assertTrue(frames.all { it.y >= 0.0 && it.y + it.height <= viewport.height - bottomInset },
            "Both personal elevation tiles must be visible above navigation: $frames")
    }

    @Test
    @Tag("smoke")
    fun `rarest airport keeps visit state visible while collector details are disclosed`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        assertEquals(0, page.locator("#origin-airport-field").count(), "History opens without the flight editor")
        // The loading shell moves the tools above the search field when the seeded flight arrives.
        page.locator("[id^='flight-item-']").first().waitFor()
        page.openAirportTools()
        assertEquals(0, page.locator("#origin-airport-field").count(), "Airport tools must not open the flight editor")
        // Route controls precede the rarity panel. Reveal each destination by
        // physical gutter scrolling while it is actually in the list viewport,
        // rather than scrolling a lazy semantics node out of composition.
        val list = page.locator("#main-scroll-list")
        list.waitFor()
        fun reveal(target: Locator) {
            fun intersects(): Boolean {
                val viewport = list.boundingBox() ?: return false
                val bounds = try {
                    target.boundingBox(Locator.BoundingBoxOptions().setTimeout(250.0))
                } catch (_: TimeoutError) { null } ?: return false
                return bounds.y + bounds.height > viewport.y && bounds.y < viewport.y + viewport.height
            }
            repeat(24) {
                if (intersects()) return
                val frame = checkNotNull(list.boundingBox())
                page.mouse().move(frame.x + 12.0, frame.y + frame.height / 2.0)
                page.mouse().wheel(0.0, frame.height * 0.35)
                try {
                    page.waitForCondition({ intersects() },
                        com.microsoft.playwright.Page.WaitForConditionOptions().setTimeout(650.0))
                    return
                } catch (_: TimeoutError) {
                    // Lazy geometry may not yet be mounted; sample again after one wheel.
                }
            }
            check(intersects()) { "Airport tools target never entered the visible list: $target" }
        }
        val routes = page.locator("#flight-route-map")
        val routesToggle = page.locator("#flight-routes-toggle")
        reveal(routesToggle)
        assertThat(routes).hasCount(0)
        routesToggle.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(routes).hasCount(1)
        routesToggle.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(routes).hasCount(0)
        val panel = page.locator("#rarest-visited-airports")
        val toggle = page.locator("#rarest-airport-details-KRK")
        reveal(panel)
        panel.waitFor()
        toggle.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        val state = page.locator("#airport-collector-state-KRK")
        val counts = page.locator("#rarest-airport-counts-KRK")
        state.waitFor()
        assertEquals("Visited by air", state.innerText())
        assertEquals(0, counts.count(), "Detailed counters start collapsed")
        val card = panel.locator("#airport-card-KRK")
        val methodToggle = page.locator("#rarest-airport-method-toggle")
        val method = page.locator("#rarest-airport-method")
        assertEquals(0, method.count(), "Ranking explanation starts collapsed")
        methodToggle.clickComposeInMainList()
        method.waitFor()
        methodToggle.clickComposeInMainList()
        method.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        if (evidenceRequested("rarest-airport-summary-phone")) {
            card.scrollComposeInMainList()
            captureEvidence("rarest-airport-summary-phone")
        }
        toggle.clickComposeInMainList()
        counts.waitFor()
        assertEquals(1, state.count(), "Expansion must not duplicate collector state")
        assertTrue(counts.innerText().contains("Take-offs 1"))
        if (evidenceRequested("rarest-airport-expanded-phone")) {
            card.scrollComposeInMainList()
            captureEvidence("rarest-airport-expanded-phone")
        }
        toggle.clickComposeInMainList()
        counts.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        state.waitFor()
        assertEquals("Visited by air", state.innerText())
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    @Tag("mobile")
    fun `Polish flight detail has readable labels and header capture`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#navigation-flights").waitFor()
        assertTrue(page.locator("#navigation-flights").innerText().contains("Loty"))
        page.locator("#flight-history-header").waitFor()
        // A visible semantics card can still be clipped by the phone's capture dock.
        // Reuse the list-aware pointer path, which also verifies the exact flight route.
        openFlight("LH1363", polish = true)
        // A map label is rendered only after the atlas resource has been decoded.
        // Do not tear down the page while its initial resource request is in flight.
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        val detailUrl = page.url()
        page.reload()
        page.waitForCondition { page.url() == detailUrl }
        page.locator("#flight-detail-number").waitFor()
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        page.locator("#flight-detail-booking-edit").waitFor()
        page.locator("#airport-card-KRK").waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.locator("#airport-card-FRA").waitFor()
        assertEquals(0, page.locator("#flight-detail-navigation #global-quick-capture").count())
        assertEquals(0, page.locator("#global-action-dock").count())
        assertEquals(0, page.locator("#main-bottom-navigation").count())
        assertEquals(0, page.locator("#navigation-options").count())
        val polishBack = checkNotNull(page.locator("#flight-detail-back").boundingBox())
        assertTrue(polishBack.height >= 47.5, "Polish flight detail back target must be at least 48 dp: $polishBack")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-detail-polish-phone")
    }

    @Test
    @Tag("smoke")
    fun `flight list is compact and its page shows route time zones aircraft weather and actions without a history button`() = withFailureArtifact {
        // Keep the visual fixture independent of the current weather/provider availability.
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}""")
            )
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight()
        val airlineBadge = page.locator("#flight-detail-airline-logo")
        airlineBadge.waitFor()
        page.waitForCondition { (airlineBadge.boundingBox()?.width ?: 0.0) >= 47.0 && (airlineBadge.boundingBox()?.height ?: 0.0) >= 47.0 }
        val country = page.locator("#flight-detail-country")
        val timeZones = page.locator("#flight-detail-timezones")
        val weather = page.locator("#flight-detail-weather")
        val remove = page.locator("#flight-detail-remove")
        val departureTile = page.locator("#airport-card-KRK")
        val arrivalTile = page.locator("#airport-card-FRA")
        // The catalogue is intentionally refreshed in the background on a cold start.
        // Wait at the top rather than scrolling the as-yet-uncomposed header off-screen.
        departureTile.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        arrivalTile.waitFor()
        page.locator("#flight-detail-countdown").waitFor()
        assertTrue(page.locator("#flight-detail-countdown").textContent().orEmpty().contains("years"))
        assertEquals(0, page.locator("[id^='airport-rarity-explanation-']").count(), "Rarity explanation belongs in the airport details")
        assertEquals(0, page.locator("[id^='airport-collector-state-']").count(), "Personal airport history must not clutter the route")
        page.locator("#flight-header-wide").waitFor()
        val headerBounds = page.locator("#flight-detail-header").boundingBox()!!
        val navBounds = page.locator("#flight-detail-navigation").boundingBox()!!
        assertTrue(headerBounds.y - navBounds.y - navBounds.height <= 36, "Detail hero follows one compact navigation row")
        assertEquals(1, page.locator("#flight-detail-navigation #global-quick-capture").count(), "Quick capture belongs in navigation, not over details")
        val routeBounds = page.locator("#flight-detail-route-horizontal").boundingBox()!!
        val bookingBounds = page.locator("#flight-header-booking-region").boundingBox()!!
        val map = page.locator("#flight-detail-map")
        map.waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        val mapBounds = map.boundingBox()!!
        assertTrue(headerBounds.width >= 1100, "Wide flight detail should use the available desktop canvas")
        // Preserve the original content-height budget. The surface includes explicit 20 dp
        // top and bottom padding on wide screens; measure both, not the inner tag alone.
        val headerContent = checkNotNull(page.locator("#flight-detail-header-content").boundingBox())
        assertTrue(headerContent.height <= 300, "Combined route and map content must fit 300 dp: ${headerContent.height}")
        assertTrue(headerBounds.height <= 340, "Whole wide hero including 40 dp outer padding must fit 340 dp: ${headerBounds.height}")
        assertTrue(headerContent.y >= headerBounds.y && headerContent.y + headerContent.height <= headerBounds.y + headerBounds.height + 1,
            "The padded route and map content must remain inside the actual card surface")
        assertTrue(routeBounds.x + routeBounds.width <= mapBounds.x, "Map belongs beside the route")
        assertTrue(mapBounds.width >= 400 && mapBounds.height <= 260, "Map must use a meaningful horizontal area")
        assertTrue(bookingBounds.x + bookingBounds.width <= mapBounds.x, "Booking remains a secondary action within the route region")
        assertTrue(mapBounds.y >= headerBounds.y && mapBounds.y + mapBounds.height <= headerBounds.y + headerBounds.height + 1, "Map must be inside the hero")
        page.locator("#flight-weather-temperature-KRK").waitFor()
        page.locator("#flight-weather-temperature-FRA").waitFor()
        val weatherOrigin = page.locator("#flight-detail-weather-KRK").boundingBox()!!
        val weatherDestination = page.locator("#flight-detail-weather-FRA").boundingBox()!!
        assertTrue(weatherOrigin.x + weatherOrigin.width <= weatherDestination.x, "Desktop weather compares the two airports side by side")
        assertTrue(kotlin.math.abs(weatherOrigin.y - weatherDestination.y) < 10, "Weather readings share a row")
        val comparisonPanel = page.locator("#flight-detail-comparison-panel").boundingBox()!!
        val weatherPanel = weather.boundingBox()!!
        val timezonePanel = timeZones.boundingBox()!!
        val actionsPanel = page.locator("#flight-detail-actions-panel").boundingBox()!!
        assertTrue(weatherPanel.y - comparisonPanel.y - comparisonPanel.height in 0.0..24.0, "Weather follows its own column without a blank row")
        assertTrue(actionsPanel.y - timezonePanel.y - timezonePanel.height in 0.0..24.0, "Actions follow the supporting column without waiting for the comparison")
        assertTrue(kotlin.math.abs(weatherPanel.x - comparisonPanel.x) <= 2.0, "Primary panels align")
        assertTrue(kotlin.math.abs(actionsPanel.x - timezonePanel.x) <= 2.0, "Supporting panels align")
        page.getByText("Country visit", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("Edit flight details", Page.GetByTextOptions().setExact(true)).waitFor()
        val provenanceInfo = page.locator("#flight-detail-source-info")
        provenanceInfo.waitFor()
        assertEquals(1, provenanceInfo.count(), "One disclosure for the whole comparison")
        assertEquals(0, page.getByText("Manually updated", Page.GetByTextOptions().setExact(true)).count())
        assertEquals(0, page.locator("[id^='flight-detail-corrected-']").count(), "Audit timestamp is contextual too")
        assertEquals(0, page.locator("#flight-weather-privacy-note").count(), "Privacy note must be contextual rather than permanent")
        captureEvidence("flight-detail-wide-dark")
        provenanceInfo.clickComposeInMainList()
        val provenanceDialog = page.locator("#flight-detail-source-dialog")
        provenanceDialog.waitFor()
        assertEquals(2, provenanceDialog.getByText("Manually updated", Locator.GetByTextOptions().setExact(true)).count())
        page.locator("#flight-detail-source-close").clickComposeAndDismiss()
        provenanceDialog.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        departureTile.clickCompose()
        val airportDetails = page.locator("#flight-airport-details-KRK")
        airportDetails.waitFor()
        page.locator("#airport-collector-state-KRK").waitFor()
        page.getByText("Visited by air", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#airport-collector-stat-grid").waitFor()
        page.getByText("Landings with a stay", Page.GetByTextOptions().setExact(true)).waitFor()
        captureEvidence("flight-detail-airport-details-wide-dark")
        page.locator("#flight-airport-close-KRK").clickComposeAndDismiss()
        airportDetails.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        arrivalTile.clickCompose()
        val arrivalDetails = page.locator("#flight-airport-details-FRA")
        arrivalDetails.waitFor()
        page.locator("#flight-airport-close-FRA").clickComposeAndDismiss()
        arrivalDetails.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        revealBelow(country)
        val counted = page.locator("#flight-detail-stay-counted")
        revealBelow(counted)
        revealBelow(timeZones)
        revealBelow(page.locator("#flight-detail-tz-summary"))
        assertEquals(0, timeZones.getByText("Europe/Warsaw").count())
        assertEquals(0, timeZones.getByText("Europe/Berlin").count())
        assertThat(page.locator("#flight-detail-tz-summary")).containsText("0h")
        assertThat(timeZones.getByText("UTC+2")).hasCount(2)
        page.locator("#flight-detail-comparison-headings").waitFor()
        assertEquals(0, page.locator("[id^='flight-detail-aircraft-'], #flight-detail-aircraft").count(),
            "A flight without a type or registration should have no empty aircraft panel")
        revealBelow(weather)
        val privacyToggle = page.locator("#flight-weather-privacy-toggle")
        revealBelow(privacyToggle)
        privacyToggle.clickCompose()
        val privacyNote = page.locator("#flight-weather-privacy-note")
        privacyNote.waitFor()
        page.getByText("Only the two airports' coordinates are sent to Open-Meteo.", Page.GetByTextOptions().setExact(true)).waitFor()
        privacyToggle.clickCompose()
        privacyNote.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        captureEvidence("flight-detail-wide-dark-sections")
        revealBelow(page.locator("#flight-detail-share"))
        revealBelow(page.locator("#flight-detail-calendar"))
        revealBelow(remove)

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        page.locator("#flight-detail-route-horizontal").waitFor()
        departureTile.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        arrivalTile.waitFor()
        // Semantics for the catalogue-backed cards may be updated separately after reload.
        // Wait for the intended geometry, then retain both original layout assertions.
        page.locator("#flight-header-compact").waitFor()
        fun settledPair(
            first: Locator, second: Locator, description: String,
            aligned: (BoundingBox, BoundingBox) -> Boolean
        ): Pair<BoundingBox, BoundingBox> {
            fun sample(): Pair<BoundingBox, BoundingBox>? {
                val a = first.boundingBox() ?: return null
                val b = second.boundingBox() ?: return null
                if (a.width <= 0 || a.height <= 0 || b.width <= 0 || b.height <= 0) return null
                return a to b
            }
            fun stable(before: BoundingBox, after: BoundingBox): Boolean =
                kotlin.math.abs(before.x - after.x) < 1.0 && kotlin.math.abs(before.y - after.y) < 1.0 &&
                    kotlin.math.abs(before.width - after.width) < 1.0 && kotlin.math.abs(before.height - after.height) < 1.0

            var settled: Pair<BoundingBox, BoundingBox>? = null
            var last: Pair<BoundingBox, BoundingBox>? = null
            try {
                page.waitForCondition {
                    val before = sample() ?: return@waitForCondition false
                    last = before
                    if (!aligned(before.first, before.second)) return@waitForCondition false
                    page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
                    val after = sample() ?: return@waitForCondition false
                    last = after
                    if (!aligned(after.first, after.second) ||
                        !stable(before.first, after.first) || !stable(before.second, after.second)
                    ) return@waitForCondition false
                    settled = after
                    true
                }
            } catch (failure: TimeoutError) {
                throw AssertionError("$description: last measured bounds=$last", failure)
            }
            // Assert the exact settled geometry that satisfied the wait.
            return checkNotNull(settled)
        }
        val (originBounds, destinationBounds) = settledPair(departureTile, arrivalTile, "Mobile route endpoints") { origin, destination ->
            origin.x + origin.width <= destination.x && kotlin.math.abs(origin.y - destination.y) < 20.0
        }
        assertTrue(originBounds.x + originBounds.width <= destinationBounds.x, "Mobile route endpoints must be side by side")
        assertTrue(kotlin.math.abs(originBounds.y - destinationBounds.y) < 20.0,
            "Mobile route endpoints must share a row: origin=$originBounds destination=$destinationBounds")
        page.locator("#flight-header-compact").waitFor()
        val phoneHeader = page.locator("#flight-detail-header").boundingBox()!!
        assertEquals(0, page.locator("#navigation-options").count(), "Phone detail suppresses global Settings chrome")
        assertEquals(0, page.locator("#flight-detail-navigation #global-quick-capture").count(), "Phone detail suppresses global Quick Capture")
        assertEquals(0, page.locator("#main-bottom-navigation").count(), "Phone detail reclaims bottom navigation space")
        assertEquals(0, page.locator("#global-action-dock").count(), "Phone detail leaves no empty FAB clearance")
        val phoneBack = checkNotNull(page.locator("#flight-detail-back").boundingBox())
        assertTrue(phoneBack.height >= 47.5, "Phone flight detail back target must be at least 48 dp: $phoneBack")
        val phoneHeaderContent = checkNotNull(page.locator("#flight-detail-header-content").boundingBox())
        assertTrue(phoneHeaderContent.height <= 300, "Compact mobile route content must fit 300 dp: ${phoneHeaderContent.height}")
        assertTrue(phoneHeader.height <= 300, "Whole compact mobile hero must leave room for details: ${phoneHeader.height}")
        assertTrue(phoneHeaderContent.y >= phoneHeader.y &&
            phoneHeaderContent.y + phoneHeaderContent.height <= phoneHeader.y + phoneHeader.height + 1,
            "Compact route content must remain inside the actual card surface")
        assertTrue(originBounds.x - phoneHeader.x >= 0 && destinationBounds.x + destinationBounds.width <= phoneHeader.x + phoneHeader.width + 1, "Route stays inside the padded header")
        val mobileMap = page.locator("#flight-detail-map")
        mobileMap.waitFor()
        page.locator("#flight-map-label-KRK").waitFor()
        page.locator("#flight-map-label-FRA").waitFor()
        assertTrue(mobileMap.boundingBox()!!.y >= phoneHeader.y + phoneHeader.height, "Mobile map must remain below the route")
        val firstCountryMark = page.locator("[id^='flight-first-time-']").first()
        val bookingAction = page.locator("#flight-detail-booking-edit")
        firstCountryMark.waitFor()
        assertThat(page.locator("#flight-detail-first-recorded-legend")).containsText("First recorded visit")
        page.getByText("Booking code", Page.GetByTextOptions().setExact(true)).waitFor()
        bookingAction.waitFor()
        // The catalogue, booking lookup and Compose semantics can settle on different frames.
        // Keep the 12 px layout contract; wait for both bounds instead of mixing transient frames.
        val (mark, booking) = settledPair(firstCountryMark, bookingAction, "First-country mark and booking action") { a, b ->
            kotlin.math.abs(a.y + a.height / 2 - b.y - b.height / 2) <= 12
        }
        assertTrue(kotlin.math.abs(mark.y + mark.height / 2 - booking.y - booking.height / 2) <= 12,
            "Single first-country mark and booking action share a mobile row: mark=$mark booking=$booking")
        captureEvidence("flight-detail-phone-dark")
        revealBelow(provenanceInfo)
        assertEquals(0, page.getByText("Manually updated", Page.GetByTextOptions().setExact(true)).count())
        provenanceInfo.clickComposeInMainList()
        provenanceDialog.waitFor()
        assertEquals(2, provenanceDialog.getByText("Manually updated", Locator.GetByTextOptions().setExact(true)).count())
        captureEvidence("flight-detail-source-phone-dark")
        page.locator("#flight-detail-source-close").clickComposeAndDismiss()
        provenanceDialog.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        revealBelow(country)
        revealBelow(counted)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        revealBelow(remove)
        assertTrue(remove.isVisible)
    }

    @Test
    @Tag("smoke")
    fun `desktop Web selection includes the scheduled arrival time`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            // A touch-capable laptop can still have a mouse as its primary pointer.
            page.addInitScript("Object.defineProperty(navigator, 'maxTouchPoints', {get: () => 5})")
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T22:00", "2020-05-02T00:10", status = "PLANNED")
            page.setViewportSize(1440, 1000)
            openSeededFlight("SCHEDULED")
            val arrival = page.locator("#flight-detail-select-scheduled-arrival")
            arrival.scrollComposeInMainList(verticalInset = 100.0, minimumStableMillis = 350L)
            val bounds = arrival.requireStablePaintedBounds(verticalInset = 100.0, allowSettledNotice = true)
            val y = bounds.y + bounds.height / 2.0
            page.evaluate("() => navigator.clipboard.writeText('unchanged before selection')")
            page.mouse().move(bounds.x + bounds.width - 1, y)
            page.mouse().down()
            try {
                page.mouse().move(bounds.x + 1, y, com.microsoft.playwright.Mouse.MoveOptions().setSteps(12))
            } finally {
                page.mouse().up()
            }
            page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
            val selection = page.locator("#flight-detail-arrival-selected")
            try {
                selection.waitFor(Locator.WaitForOptions().setTimeout(5000.0))
            } catch (failure: TimeoutError) {
                val hit = page.evaluate("""() => {
                    const r = document.querySelector('#flight-detail-select-scheduled-arrival')?.getBoundingClientRect();
                    return r && [r.x, r.y, r.width, r.height, document.elementFromPoint(r.x + 1, r.y + r.height/2)?.tagName];
                }""")
                throw AssertionError("Drag did not select arrival at ${bounds.x},$y width=${bounds.width}, after=$hit", failure)
            }
            page.keyboard().press("Control+c")
            page.waitForCondition { (page.evaluate("() => navigator.clipboard.readText()") as String).contains("00:10") }
            val copied = page.evaluate("() => navigator.clipboard.readText()") as String
            assertTrue(!copied.contains("Europe/Berlin") && !copied.contains("22:00"), "Only the selected text should be copied")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `scheduled arrival copies its local date time and destination zone only after holding`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T22:00", "2020-05-02T00:10", status = "PLANNED")
            page.setViewportSize(390, 844)
            openSeededFlight("SCHEDULED")
            val schedule = page.locator("#flight-detail-schedule")
            val originName = schedule.locator("#flight-schedule-airport-departure")
            originName.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
            assertThat(originName).containsText("Kraków John Paul II International Airport")
            assertThat(schedule.locator("#flight-schedule-airport-arrival")).containsText("Frankfurt Airport")
            assertEquals(0, schedule.getByText("Europe/Warsaw").count())
            assertEquals(0, schedule.getByText("Europe/Berlin").count())
            assertThat(schedule).containsText("KRK")
            assertThat(schedule).containsText("FRA")
            assertThat(schedule).containsText("May 1, 2020")
            assertThat(schedule).containsText("May 2, 2020")
            assertEquals(0, schedule.getByText("Not recorded").count())
            val copy = page.locator("#flight-detail-copy-scheduled-arrival, #flight-detail-copy-scheduled-arrival-focused")
            copy.scrollComposeInMainList()
            page.evaluate("() => navigator.clipboard.writeText('unchanged on tap')")
            copy.tapComposeInMainList()
            assertEquals("unchanged on tap", page.evaluate("() => navigator.clipboard.readText()"))
            holdCopyCode(copy, touch = true, bottomInset = 104.0)
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "2020-05-02 00:10 (Europe/Berlin)" }
            assertThat(copy).hasAccessibleName("Copy scheduled arrival time. Copied")
            captureEvidence("flight-scheduled-arrival-copy-phone")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `check-in copy sends only the selected value and keeps the booking code private`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
            page.setViewportSize(390, 844)
            openSeededFlight("SCHEDULED")
            page.locator("#flight-header-compact").waitFor()
            val copyNumber = page.locator("#flight-detail-copy-number, #flight-detail-copy-number-focused")
            copyNumber.waitFor()
            assertEquals(0, page.locator("#flight-detail-copy-booking").count(), "No booking code must not offer a copy action")
            page.evaluate("() => navigator.clipboard.writeText('unchanged on tap')")
            copyNumber.tapComposeInMainList()
            assertEquals("unchanged on tap", page.evaluate("() => navigator.clipboard.readText()"))
            assertThat(copyNumber).hasAccessibleName("Copy flight number. Hold to copy")
            holdCopyCode(copyNumber, touch = true, bottomInset = 104.0)
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "LH1363" }

            page.locator("#flight-detail-booking-edit").clickCompose()
            page.fillCompose("Booking code", "Q7X5Z9")
            page.locator("#flight-detail-booking-save").clickCompose()
            val copyBooking = page.locator("#flight-detail-copy-booking, #flight-detail-copy-booking-focused")
            copyBooking.waitFor()
            assertEquals(0, page.getByText("Q7X5Z9", Page.GetByTextOptions().setExact(true)).count())
            assertEquals(0, page.locator("[aria-label*='Q7X5Z9']").count())
            copyBooking.scrollComposeInMainList()
            val editBooking = page.locator("#flight-detail-booking-edit")
            val editX = checkNotNull(editBooking.boundingBox()).x
            holdCopyCode(copyBooking, touch = true, bottomInset = 104.0)
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "Q7X5Z9" }
            assertThat(copyBooking).hasAccessibleName("Copy booking code. Copied")
            assertEquals(editX, checkNotNull(editBooking.boundingBox()).x, 1.0)
            assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
            captureEvidence("flight-check-in-copy-phone")

            // Start the desktop keyboard check on the saved detail, not the mobile focus tree.
            // A resize can retain the previously focused compact-layout node behind the wide layout.
            page.setViewportSize(1440, 1000)
            page.reload()
            page.locator("#flight-header-wide").waitFor()
            assertThat(copyBooking).isVisible()
            assertEquals("Q7X5Z9", page.evaluate("() => navigator.clipboard.readText()"))
            tabAndEnter("flight-detail-copy-number")
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "LH1363" }
            assertThat(copyNumber).hasAccessibleName("Copy flight number. Copied")
            captureEvidence("flight-check-in-copy-wide")

            // A denied booking-code copy must never replace what is already in the clipboard.
            page.evaluate("""
                () => {
                    window.__bookingCopyRejected = 0;
                    Object.defineProperty(navigator.clipboard, 'writeText', {
                        configurable: true,
                        value: () => {
                            window.__bookingCopyRejected++;
                            return Promise.reject(new DOMException('Denied', 'NotAllowedError'));
                        }
                    });
                }
            """.trimIndent())
            holdCopyCode(copyBooking)
            page.waitForFunction("() => window.__bookingCopyRejected === 1")
            assertThat(copyBooking).hasAccessibleName("Copy booking code. Couldn’t copy")
            assertEquals("LH1363", page.evaluate("() => navigator.clipboard.readText()"))
        }
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    fun `flight briefing shows the A380 and five marks across widths`() = withFailureArtifact {
        seedManualFlight("SQ325", "FRA", "SIN", "2026-12-31T22:00", "2027-01-01T17:00", status = "PLANNED")
        // A manual flight has no equipment field. Change only the model on the seeded segment.
        page.route("**/api/v1/flights") { route ->
            val response = route.fetch()
            assertTrue(response.ok())
            val history = JsonParser.parseString(response.text()).asJsonArray
            val segment = history.map { it.asJsonObject.getAsJsonObject("flight") }
                .single { it.get("flightNumber").asString == "SQ325" }
            segment.addProperty("aircraftTypeCode", "388")
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(history.toString()))
        }
        page.route("https://api.open-meteo.com/**") { route ->
            val frankfurt = route.request().url().contains("latitude=50")
            val temperature = if (frankfurt) 6 else 24
            val weather = if (frankfurt) 3 else 1
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":$temperature,"wind_speed_10m":10,"weather_code":$weather}}"""))
        }
        page.setViewportSize(1440, 1800)
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        openFlight("SQ325", polish = true)
        page.locator("#flight-map-label-SIN").waitFor()
        val badges = listOf("long", "cancer", "night", "super", "newyear")
        for (key in badges) assertThat(page.locator("#flight-mark-$key")).isVisible()
        assertThat(page.locator("#flight-mark-super")).containsText("A380 Superjumbo")
        assertThat(page.locator("#flight-zone-FRA")).containsText("10:00")
        assertThat(page.locator("#flight-zone-SIN")).containsText("17:00")
        assertThat(page.locator("#flight-detail-tz-summary")).containsText("+7h")
        assertThat(page.locator("#flight-mark-dateline")).hasCount(0)
        fun frameMarks(phone: Boolean) {
            // The screenshot registry validates the PNG dimensions. Scroll the marks into
            // the registered viewport instead of resizing the viewport to the content.
            if (phone) page.setViewportSize(390, 844) else page.setViewportSize(1440, 1000)
            page.locator(if (phone) "#flight-header-compact" else "#flight-header-wide").waitFor()
            if (phone) page.locator("#flight-mark-newyear").scrollComposeIntoView(bottomInset = 200.0)
            // Measure all three controls in the same frame. The stay chip can move the row
            // between successive Playwright calls while the completed flight is loading.
            val actions = page.locator("#flight-detail-share, #flight-detail-copy-route, #flight-detail-calendar")
            assertThat(actions).hasCount(3)
            val tops = (actions.evaluateAll("els => els.map(el => el.getBoundingClientRect().top)") as List<*>)
                .map { (it as Number).toDouble() }
            assertTrue(tops.max() - tops.min() < 3, "Quick actions must fit one row")
        }
        page.locator("#flight-potential-toggle").waitFor()
        if (evidenceRequested("flight-marks-wide")) {
            frameMarks(phone = false)
            captureEvidence("flight-marks-wide", stable = true)
        }
        if (evidenceRequested("flight-marks-phone")) {
            frameMarks(phone = true)
            captureEvidence("flight-marks-phone", stable = true)
        }
        page.setViewportSize(1440, 2100)
        page.locator("#flight-header-wide").waitFor()
        page.locator("#flight-map-zoom-in").clickCompose()
        page.locator("#flight-map-zoom-out").clickCompose()
        page.locator("#flight-map-zoom-fit").clickCompose()
        page.setViewportSize(1440, 1000)
        page.locator("#flight-detail-map").clickCompose()
        page.locator("#flight-route-globe").waitFor()
        captureEvidence("flight-map-globe", stable = true)
        page.locator("#flight-globe-style").clickCompose()
        page.locator("#journey-style-day").clickCompose()
        page.locator("#journey-style-day").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        page.locator("#flight-globe-flags").clickCompose()
        captureEvidence("flight-map-globe-day", stable = true)
        page.locator("#flight-globe-zoom-in").clickCompose()
        page.locator("#flight-globe-zoom-fit").clickCompose()
        page.locator("#flight-globe-close").clickCompose()
        page.setViewportSize(1440, 2400)
        val edit = page.locator("#flight-actual-toggle")
        revealBelow(edit)
        edit.clickCompose()
        for (part in listOf("local", "hour-17", "tens-10", "minute-15")) {
            val control = page.locator("#flight-actual-arrival-$part")
            revealBelow(control, frame = false)
            control.clickCompose()
        }
        val save = page.locator("#flight-actual-save")
        revealBelow(save)
        val correction = page.waitForResponse(
            { it.request().method() == "PATCH" && it.url().contains("/api/v1/flights/") },
            { save.clickCompose() }
        )
        assertTrue(correction.ok(), "Flight correction failed: ${correction.status()} ${correction.text()}")
        page.reload()
        page.locator("#flight-map-label-SIN").waitFor()
        page.locator("#flight-detail-stay-counted").waitFor()
        assertThat(page.locator("#flight-zone-SIN")).containsText("17:15")
        assertThat(page.locator("#flight-potential")).hasCount(0)
        for (key in badges) assertThat(page.locator("#flight-mark-$key")).isVisible()
        if (evidenceRequested("flight-after-wide")) {
            frameMarks(phone = false)
            captureEvidence("flight-after-wide", stable = true)
        }
        if (evidenceRequested("flight-after-phone")) {
            frameMarks(phone = true)
            captureEvidence("flight-after-phone", stable = true)
        }
    }

    @Test
    @Tag("smoke")
    fun `planned briefing reopens offline without replaying scenario totals and hides after history denial`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        openSeededFlight("SCHEDULED")
        val metric = page.locator("#flight-briefing-distance")
        metric.waitFor()
        val flightUrl = page.url()
        val flightId = flightUrl.substringAfterLast('/')
        val history = "**/api/v1/flights"
        val potential = "**/api/v1/flights/$flightId/potential"
        var historyOutages = 0
        var potentialAttempts = 0
        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        page.route(history) { route ->
            historyOutages++
            route.abort("internetdisconnected")
        }
        page.route(potential) { route ->
            potentialAttempts++
            route.abort("internetdisconnected")
        }
        page.reload()
        val cached = page.locator("#flight-potential-cached")
        cached.waitFor()
        assertThat(cached.locator("#flight-briefing-cached-notice")).isVisible()
        assertThat(cached.locator("#flight-briefing-loaded-at")).hasCount(0)
        assertThat(cached.locator("#flight-briefing-distance")).isVisible()
        assertThat(page.locator("#flight-potential-row-airport")).hasCount(0)
        page.waitForCondition { historyOutages > 0 }
        assertTrue(historyOutages > 0, "The timed history must actually be unavailable")
        assertEquals(0, potentialAttempts, "Offline cached history must not request speculative scenarios")
        page.unroute(history)
        failedApiRequests.removeAll { it.endsWith("/api/v1/flights: net::ERR_INTERNET_DISCONNECTED") }

        allowedConsoleErrorFragments += "the server responded with a status of 403"
        var denied = 0
        page.route(history) { route ->
            denied++
            route.fulfill(Route.FulfillOptions().setStatus(403).setContentType("application/json").setBody("{}"))
        }
        page.reload()
        page.waitForCondition { denied > 0 }
        assertThat(cached).hasCount(0)
        assertEquals(0, potentialAttempts, "Denied history must not request or restore a briefing")
        page.unroute(history)
        page.unroute(potential)
    }

    @Test
    @Tag("smoke")
    fun `flight detail adapts across widths and keeps booking and corrected duration coherent`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        openSeededFlight("SCHEDULED")
        val departure = page.locator("#airport-card-KRK")
        departure.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.locator("#airport-card-FRA").waitFor()
        assertThat(page.locator("#flight-detail-copy-aircraft-registration")).hasCount(0)
        val potential = page.locator("#flight-potential")
        potential.waitFor()
        assertThat(page.locator("#flight-potential-loading")).hasCount(0)
        assertThat(page.locator("#flight-potential-unavailable")).hasCount(0)
        assertThat(page.locator("#flight-potential-stale")).hasCount(0)
        val upgrades = page.locator("#flight-potential-row-airport")
        assertThat(upgrades).hasCount(0)
        val distance = page.locator("#flight-briefing-distance")
        assertThat(page.locator("#flight-zone-KRK")).containsText("09:40")
        assertThat(page.locator("#flight-zone-FRA")).containsText("09:40")
        assertThat(distance).containsText("km")
        assertThat(page.locator("#flight-distance-info")).hasCount(0)
        distance.clickCompose()
        assertThat(page.locator("#flight-distance-info")).containsText("great circle")
        distance.clickCompose()
        page.locator("#flight-potential-toggle").clickCompose()
        assertThat(upgrades.first()).containsText("KRK")
        assertThat(upgrades.first()).containsText("FRA")
        assertThat(upgrades.first()).containsText("Not recorded")
        assertThat(upgrades.first()).containsText("Transit only")
        assertThat(upgrades.first()).containsText("Visited by air")
        page.locator("#flight-potential-toggle").clickCompose()
        assertThat(upgrades).hasCount(0)
        val briefingHeading = page.locator("#flight-potential-heading")
        captureResponsiveEvidence("flight-potential-wide", "flight-potential-phone", briefingHeading, phoneBottomInset = 640.0)
        if (evidenceRequested("flight-potential-wide") || evidenceRequested("flight-potential-phone")) {
            page.locator("#flight-detail-header").scrollComposeIntoView()
        }

        page.setViewportSize(800, 900)
        page.locator("#flight-header-compact").waitFor()
        page.locator("#flight-detail-route-horizontal").waitFor()
        val header = page.locator("#flight-detail-header").boundingBox()!!
        assertTrue(header.width <= 800)
        val mediumMap = page.locator("#flight-detail-map")
        mediumMap.waitFor()
        assertTrue(mediumMap.boundingBox()!!.y >= header.y + header.height)

        page.setViewportSize(300, 844)
        page.locator("#flight-detail-route-stacked").waitFor()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 300)
        page.setViewportSize(1440, 1000)
        page.locator("#flight-header-wide").waitFor()

        page.locator("#flight-detail-booking-edit").clickCompose()
        page.locator("#flight-detail-booking-field").waitFor()
        page.locator("#flight-detail-booking-cancel").clickCompose()
        page.locator("#flight-detail-booking-edit").waitFor()
        page.locator("#flight-detail-booking-edit").clickCompose()
        page.locator("#flight-detail-booking-field").waitFor()
        page.fillCompose("Booking code", "ABC123")
        page.locator("#flight-detail-booking-save").clickCompose()
        page.locator("#flight-detail-booking").waitFor()
        assertEquals(0, page.getByText("ABC123", Page.GetByTextOptions().setExact(true)).count(), "Saved booking code is not rendered outside the explicit editor")
        page.locator("#flight-detail-copy-booking").waitFor()

        val edit = page.locator("#flight-actual-toggle")
        revealBelow(edit)
        edit.clickCompose()
        assertThat(page.locator("#flight-actual-departure-local")).containsText("08:00")
        assertThat(page.locator("#flight-actual-arrival-local")).containsText("09:40")
        for (part in listOf("local", "hour-10", "tens-10", "minute-10")) {
            val control = page.locator("#flight-actual-arrival-$part")
            revealBelow(control, frame = false)
            control.clickCompose()
        }
        assertThat(page.locator("#flight-actual-arrival-local")).containsText("10:10")
        assertThat(page.locator("#flight-actual-destination")).hasCount(0)
        page.locator("#flight-actual-diversion").clickCompose()
        revealBelow(page.locator("#flight-actual-registration"), frame = false)
        page.fillCompose("Aircraft registration (optional)", "D-AIZX", testTagOverride = "flight-actual-registration")
        val actualDestination = page.locator("#flight-actual-destination")
        revealBelow(actualDestination, frame = false)
        actualDestination.scrollComposeInMainList(minimumStableMillis = 350L)
        page.fillCompose("Destination", "CDG", testTagOverride = "flight-actual-destination", inMainList = true)
        page.locator("#flight-actual-destination-result-CDG").clickComposeInMainList()
        assertThat(page.locator("#flight-actual-destination-selected")).containsText("CDG")
        val save = page.locator("#flight-actual-save")
        revealBelow(save)
        val correction = page.waitForResponse(
            { it.request().method() == "PATCH" && it.url().contains("/api/v1/flights/") },
            { save.clickCompose() }
        )
        assertTrue(correction.ok(), "Flight correction must be accepted by the real API: ${correction.status()} ${correction.text()}")
        // A reloaded cached planned row must never issue a live potential request for this completed flight.
        var potentialRequestsAfterCorrection = 0
        page.onRequest { request ->
            if (request.method() == "GET" && request.url().substringBefore('?').endsWith("/potential")) {
                potentialRequestsAfterCorrection++
            }
        }
        // Reload only after persistence, not while the correction is in flight.
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        page.locator("#airport-card-CDG").waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        page.locator("#flight-map-label-CDG").waitFor()
        assertEquals(0, page.locator("#airport-card-FRA").count())
        page.locator("#flight-detail-duration").waitFor()
        page.getByText("2h 10m", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.locator("#flight-detail-booking").waitFor()
        if (context.browser()?.browserType()?.name() == "chromium") {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            val registration = page.locator("#flight-detail-aircraft-registration")
            assertThat(registration).containsText("D-AIZX")
            val copyRegistration = registration.getByLabel("Copy aircraft registration", Locator.GetByLabelOptions().setExact(true))
            holdCopyCode(copyRegistration, bottomInset = 104.0)
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "D-AIZX" }
            assertThat(registration.getByLabel("Copy aircraft registration. Copied", Locator.GetByLabelOptions().setExact(true))).isVisible()
            captureResponsiveEvidence("flight-copy-registration-wide", "flight-copy-registration-phone",
                registration, phoneBottomInset = 104.0,
            )
            val copyRoute = page.locator("#flight-detail-copy-route")
            val routeResult = page.locator("#flight-detail-copy-route-result")
            page.evaluate("() => navigator.clipboard.writeText('keep this clipboard text')")
            page.evaluate("""
                () => Object.defineProperty(navigator.clipboard, 'writeText', {
                    configurable: true,
                    value: () => Promise.reject(new DOMException('Denied', 'NotAllowedError'))
                })
            """.trimIndent())
            try {
                copyRoute.clickComposeInMainList()
                assertThat(routeResult).hasText("Couldn’t copy the route.")
                assertEquals("keep this clipboard text", page.evaluate("() => navigator.clipboard.readText()"))
            } finally {
                page.evaluate("() => { delete navigator.clipboard.writeText; }")
            }
            copyRoute.clickComposeInMainList()
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "KRK → CDG" }
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(routeResult).hasText("Route copied.")
            captureResponsiveEvidence("flight-copy-route-wide", "flight-copy-route-phone", routeResult)
        }
        // A longer non-English locale must still fit a normal phone route.
        page.evaluate("localStorage.setItem('tripventory.ui.language', 'de')")
        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-route-horizontal").waitFor()
        val countdown = page.locator("#flight-detail-countdown")
        countdown.waitFor()
        page.waitForCondition { countdown.textContent().orEmpty().contains("Jahren") }
        val origin = page.locator("#airport-card-KRK")
        val destination = page.locator("#airport-card-CDG")
        origin.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        destination.waitFor()
        val left = origin.boundingBox()!!
        val right = destination.boundingBox()!!
        assertTrue(left.x + left.width <= right.x && right.x + right.width <= 390, "Localized route stays within the phone viewport")
        assertThat(page.locator("#flight-potential")).hasCount(0)
        assertEquals(0, potentialRequestsAfterCorrection, "Completed flight reload must not request planned-flight potential")
    }

    @Test
    @Tag("smoke")
    fun `wide historical month and year render without invented day or time`() = withFailureArtifact {
        val (month, _) = openCoarseFlights()
        captureEvidence("flight-historical-list-wide")
        month.clickComposeInMainList(minimumStableMillis = 250L)
        val header = page.locator("#flight-detail-date-header")
        assertThat(header).hasText("March 2024")
        assertThat(page.locator("#flight-detail-duration")).hasCount(0)
        assertThat(page.locator("#flight-detail-countdown")).hasCount(0)
        // A real localized country name, never an unexpanded template parameter.
        val stayText = page.locator("#flight-detail-stay-text")
        assertThat(stayText).containsText("Germany")
        val renderedStay = checkNotNull(stayText.textContent())
        assertTrue(!renderedStay.contains("%s") && !renderedStay.contains("{0}"))
        captureEvidence("flight-historical-month-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone year flight requires an explicit month before refining precision`() = withFailureArtifact {
        val (_, year) = openCoarseFlights()
        captureEvidence("flight-historical-list-phone")
        val id = checkNotNull(year.getAttribute("id")).removePrefix("flight-item-")
        year.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 250L)
        val header = page.locator("#flight-detail-date-header")
        assertThat(header).hasText("2024")
        assertThat(page.locator("#flight-detail-duration")).hasCount(0)
        assertThat(page.locator("#flight-detail-countdown")).hasCount(0)
        // Require the real route projection before locating Edit: the narrow map
        // mounts above it and must not receive the historical precision click.
        page.locator("#flight-detail-map").waitFor()
        page.locator("#flight-map-label-CDG").waitFor()
        assertThat(page.locator("#flight-detail-map-loading")).hasCount(0)
        captureEvidence("flight-historical-year-phone")
        val edit = page.locator("#flight-detail-edit-historical")
        revealBelow(edit, frame = false)
        // The narrow flight detail keeps laying out after the scroll reveals the
        // editor action (including asynchronously loaded cards). Wait for the
        // actual button and viewport to settle before the one physical click.
        assertThat(page.locator("#flight-route-globe")).hasCount(0)
        edit.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        assertThat(page.locator("#flight-route-globe")).hasCount(0)
        assertThat(page.locator("#flight-historical-editor")).isVisible()
        val precisionMonth = page.locator("#historical-edit-precision-month")
        assertThat(precisionMonth).isVisible()
        precisionMonth.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 250L)
        val month = page.locator("#historical-edit-dep-month")
        assertThat(month).hasText("Departure month")
        assertThat(month).not().containsText("January")
        month.clickComposeInMainList(browserBottomInset = 88.0)
        page.locator("#historical-edit-dep-month-year-2024").clickComposeInMainList(browserBottomInset = 88.0)
        assertThat(page.locator("#historical-edit-dep-month-step-day")).hasCount(0)
        val march = page.locator("#historical-edit-dep-month-month-3")
        march.scrollComposeInMainList()
        captureEvidence("flight-historical-picker-phone")
        march.clickComposeInMainList(browserBottomInset = 88.0)
        assertThat(month).containsText("March 2024")
        val saved = page.waitForResponse(
            { it.request().method() == "PATCH" && it.url().endsWith("/api/v1/flights/$id") },
            { page.locator("#historical-edit-save").clickComposeInMainList(browserBottomInset = 88.0) },
        )
        assertTrue(saved.ok(), "The real historical precision correction must persist")
        assertThat(header).hasText("March 2024")
        page.reload()
        assertThat(header).hasText("March 2024")
        assertThat(page.locator("#flight-detail-duration")).hasCount(0)
    }

    private fun openCoarseFlights(): Pair<Locator, Locator> {
        fun seed(number: String, precision: String, start: String, end: String, destination: String) {
            val payload = """{"clientMutationId":"${java.util.UUID.randomUUID()}","flight":{"flightNumber":"$number","originIata":"KRK","destinationIata":"$destination","status":"COMPLETED","timePrecision":"$precision","departureSpanStart":"$start","departureSpanEnd":"$end"}}"""
            val response = httpClient.send(
                backendRequest("/api/v1/flights/manual").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload)).build(), HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(201, response.statusCode(), "Real coarse historical flight must be accepted: ${response.body()}")
        }
        seed("LO3911", "MONTH", "2024-03-01", "2024-03-31", "FRA")
        seed("LO3912", "YEAR", "2024-01-01", "2024-12-31", "CDG")
        page.navigate("$webBaseUrl/#/flights")
        val rows = page.locator("[id^='flight-item-']")
        val month = rows.filter(Locator.FilterOptions().setHasText("LO3911"))
        val year = rows.filter(Locator.FilterOptions().setHasText("LO3912"))
        // Wait for the seeded rows to load before asserting their date precision.
        month.waitFor()
        assertThat(month).containsText("March 2024")
        assertThat(month).containsText("Month-only flight")
        assertThat(year).containsText("Year-only flight")
        assertThat(year).not().containsText("January")
        return month to year
    }

    @Test
    @Tag("smoke")
    fun `date only flight remains readable with unavailable offline catalogue`() = withFailureArtifact {
        // A syntactically valid but empty snapshot is rejected by the catalogue; no fabricated airport coordinates.
        var snapshotRequests = 0
        page.route("**/api/v1/airports/snapshot") { route ->
            snapshotRequests++
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setBody("""{"version":"empty-fixture","airports":[]}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01", "2020-05-01", timePrecision = "DATE_ONLY")
        openSeededFlight()
        page.locator("#flight-detail-route-horizontal").waitFor()
        page.waitForCondition({ snapshotRequests > 0 }, Page.WaitForConditionOptions().setTimeout(100_000.0))
        assertEquals(0, page.locator("#flight-detail-duration").count())
        assertEquals(0, page.locator("#flight-detail-map").count())
        assertEquals(0, page.locator("#airport-card-KRK").count())
        revealBelow(page.locator("#flight-detail-date-only-note"))
        assertEquals(0, page.locator("#flight-actual-toggle").count())
        assertThat(page.locator("#flight-detail-copy-aircraft-registration")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `wide airline wordmark remains legible on a narrow phone`() = withFailureArtifact {
        seedManualFlight("VJ1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight(number = "VJ1363")
        val badge = page.locator("#flight-detail-airline-logo")
        badge.waitFor()
        page.waitForCondition { (badge.boundingBox()?.width ?: 0.0) >= 80.0 }
        captureEvidence("flight-detail-wordmark-wide-dark")
        page.setViewportSize(390, 844)
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        badge.waitFor()
        page.waitForCondition { (badge.boundingBox()?.width ?: 0.0) >= 80.0 }
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-detail-wordmark-phone-dark")
    }

    @Test
    @Tag("smoke")
    @Tag("hidpi")
    fun `vector wordmark stays sharp at three physical pixels per dp`() = withFailureArtifact {
        val vectorRequests = mutableListOf<String>()
        val rasterRequests = mutableListOf<String>()
        page.onRequest { request ->
            if (request.url().contains("/airline-vectors/")) vectorRequests += request.url()
            if (request.url().contains("/airline-marks/") || request.url().contains("/airline-hd/")) rasterRequests += request.url()
        }
        page.emulateMedia(Page.EmulateMediaOptions().setColorScheme(com.microsoft.playwright.options.ColorScheme.DARK))
        val seeded = seedManualFlight("VJ1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val id = JsonParser.parseString(seeded).asJsonObject.get("id").asString
        // Distinguish retrieval of the exact server row from a stalled UI/storage projection.
        val response = page.waitForResponse({ it.url().endsWith("/api/v1/flights") && it.request().method() == "GET" }) {
            page.navigate("$webBaseUrl/#/flights")
        }
        assertTrue(response.ok(), "The real timed history request must succeed")
        assertTrue(response.text().contains(id), "The real timed history must contain the exact synthetic flight")
        page.locator("#flight-history-header").waitFor()
        page.waitForReadyFlightHistory()
        val row = page.locator("#flight-item-$id")
        revealBelow(row, frame = false)
        val inset = bottomNavigationInset()
        row.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 350L)
        val target = row.requireStablePaintedBounds(browserBottomInset = inset, verticalInset = 0.0,
            allowStableNotice = true, reframeOnShift = true, paintReady = ::hasPaintedFlightListCard)
        check(row.isEnabled()) { "The exact flight row must be enabled" }
        page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0)
        page.waitForCondition { page.url().endsWith("#/flights/$id") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText("VJ1363", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("ARRIVED", Page.GetByTextOptions().setExact(true)).waitFor()
        val badge = page.locator("#flight-detail-airline-logo")
        badge.waitFor()
        page.waitForCondition { (badge.boundingBox()?.width ?: 0.0) >= 80.0 }
        assertEquals(3.0, (page.evaluate("window.devicePixelRatio") as Number).toDouble())
        assertTrue(vectorRequests.any { it.contains("fa79884ee8c718d431dcc0ffb29a46176313c1fd.tsv") },
            "VietJet must read its exact local vector")
        assertTrue(rasterRequests.isEmpty(), "A supported vector must not be replaced by a bitmap")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-detail-wordmark-phone-dark-3x")
    }

    @Test
    @Tag("smoke")
    fun `a short connection can be acknowledged and reopened on Flights`() = withFailureArtifact {
        val inbound = seedManualFlight("LH1363", "KRK", "FRA", "2028-05-01T08:00", "2028-05-01T09:40", status = "PLANNED")
        val id = JsonParser.parseString(inbound).asJsonObject.get("id").asString
        seedManualFlight("LH1028", "FRA", "CDG", "2028-05-01T10:50", "2028-05-01T12:00", status = "PLANNED")
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        val note = page.locator("#connection-risk-$id")
        val accept = page.locator("#connection-accept-$id")
        val undo = page.locator("#connection-undo-$id")
        note.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        assertThat(note).containsText("70 min at FRA before LH1028")
        assertThat(accept).containsText("I accept the risk")
        captureResponsiveEvidence("flight-connection-wide", "flight-connection-phone", accept,
            phoneBottomInset = 100.0, phoneFrame = note)
        accept.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(note).containsText("Risk accepted for LH1028")
        assertThat(undo).containsText("Undo")
        captureResponsiveEvidence("flight-connection-accepted-wide", "flight-connection-accepted-phone", undo,
            phoneBottomInset = 100.0, phoneFrame = note)
        undo.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(accept).containsText("I accept the risk")
        assertThat(note).containsText("70 min at FRA before LH1028")
        page.locator("#pulse-onward-$id").clickComposeInMainList()
        assertThat(page.locator("#flight-detail-number")).containsText("LH1028")
    }

    @Test
    @Tag("smoke")
    fun `requested flight list preview uses several seeded flights`() = withFailureArtifact {
        // Deterministic reference metadata: the backend seeds the actual flights, the snapshot
        // supplies only the three known airport labels for this visual/interaction scenario.
        page.route("**/api/v1/airports/snapshot") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setBody("""{"version":"flight-list-cities","airports":[
                    {"geoEntityId":"00000000-0000-0000-0000-000000000001","iataCode":"KRK","name":"Kraków John Paul II International Airport","cityName":"Kraków","countryName":"Poland","timeZoneId":"Europe/Warsaw","lifecycleStatus":"ACTIVE"},
                    {"geoEntityId":"00000000-0000-0000-0000-000000000002","iataCode":"FRA","name":"Frankfurt Airport","cityName":"Frankfurt","countryName":"Germany","timeZoneId":"Europe/Berlin","lifecycleStatus":"ACTIVE"},
                    {"geoEntityId":"00000000-0000-0000-0000-000000000003","iataCode":"CDG","name":"Paris Charles de Gaulle Airport","cityName":"Paris","countryName":"France","timeZoneId":"Europe/Paris","lifecycleStatus":"ACTIVE"}
                ]}"""))
        }
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val next = java.time.LocalDate.now(java.time.ZoneOffset.UTC).plusDays(14)
        val later = next.plusDays(28)
        seedManualFlight("LO3002", "FRA", "KRK", "${later}T10:00", "${later}T11:45", status = "PLANNED")
        seedManualFlight("LO3004", "KRK", "CDG", "${next}T08:00", "${next}T10:30", status = "PLANNED")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        val cards = page.locator("[id^='flight-item-']")
        val first = cards.filter(Locator.FilterOptions().setHasText("LO3004")).first()
        val second = cards.filter(Locator.FilterOptions().setHasText("LO3002")).first()
        page.waitForCondition({
            first.count() == 1 && second.count() == 1 &&
                first.textContent().orEmpty().contains("Kraków") && first.textContent().orEmpty().contains("Paris") &&
                second.textContent().orEmpty().contains("Frankfurt") && second.textContent().orEmpty().contains("Kraków")
        }, Page.WaitForConditionOptions().setTimeout(100_000.0))
        assertThat(cards.first()).containsText("LO3004")
        assertThat(cards.nth(1)).containsText("LO3002")
        assertThat(page.locator("#flight-period-upcoming")).containsText("Upcoming")
        assertThat(first).containsText("Next flight")
        captureEvidence("flight-list-wide")

        page.setViewportSize(390, 844)
        val list = page.locator("#main-scroll-list")
        // No scrolling or shrinking the cards in the test. The complete bounds must
        // fit inside the actual Compose viewport, which excludes navigation and docks.
        page.waitForCondition {
            if (first.count() != 1 || second.count() != 1) return@waitForCondition false
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val a = first.boundingBox() ?: return@waitForCondition false
            val b = second.boundingBox() ?: return@waitForCondition false
            a.y >= viewport.y && b.y >= a.y + a.height &&
                b.y + b.height <= viewport.y + viewport.height + 1
        }
        assertEquals(0, page.locator("#global-action-dock").count(), "No redundant capture dock on Flights")
        assertEquals(0, page.locator("#origin-airport-field").count())
        captureEvidence("flight-list-phone")
        page.locator("#flight-period-history").clickComposeInMainList()
        val past = cards.filter(Locator.FilterOptions().setHasText("LH1363")).first()
        past.scrollComposeInMainList()
        assertThat(cards.first()).containsText("LH1363")
        page.locator("#flight-period-upcoming").clickComposeInMainList()
        assertThat(cards.first()).containsText("LO3004")

        // The global capture menu is still accessible from the compact header.
        page.locator("#global-quick-capture").clickCompose()
        page.locator("#quick-capture-add-flight").waitFor()

    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("narrow-mobile")
    fun `German flight filters remain usable on a narrow phone`() = withFailureArtifact {
        // Start the translated UI at its target viewport, not with a resized desktop canvas.
        seedManualFlight("LO3004", "KRK", "CDG", "2025-03-12T08:00", "2025-03-12T10:30")
        page.addInitScript("localStorage.setItem('tripventory.ui.language', 'de')")
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("Meine Flüge", Page.GetByTextOptions().setExact(true)).waitFor()
        page.locator("#open-flight-editor").waitFor()
        page.locator("#flight-filter-search").waitFor()
        // The filters live in the lazy main list. Settle within that viewport before
        // clicking once; the browser-window bounds alone do not prove an unoccluded target.
        page.locator("#flight-filter-toggle").clickComposeInMainList()
        page.locator("#flight-filter-year").scrollComposeInMainList()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 320)
    }

    @Test
    @Tag("smoke")
    fun `a flight page asks its own connection question and Just transit answers it`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}""")
            )
        }
        // Landing at FRA at 09:40 and leaving again at 17:40 is an 8 hour connection: long enough to be worth a question.
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-01T17:40", "2020-05-01T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        openFlight("LH1363")
        page.waitForCondition { page.url().contains("#/flights/") }
        page.locator("#flight-detail-number").waitFor()
        val questions = page.locator("#flight-discovery-prompts")
        revealBelow(questions)
        page.locator("#flight-discovery-borderline_layover").waitFor()
        captureEvidence("flight-questions-wide-dark")

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        revealBelow(page.locator("#flight-discovery-prompts"))
        captureEvidence("flight-questions-phone-dark")
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)

        // The 8 h connection counts by default (6 h limit); answering "just transit" must refresh the country card too.
        page.locator("#flight-detail-stay-counted").waitFor()
        page.locator("#flight-discovery-transit").clickCompose()
        page.waitForCondition { page.locator("#flight-discovery-prompts").count() == 0 }
        page.waitForCondition { page.locator("#flight-detail-stay-counted").count() == 0 }
        assertTrue(page.locator("#flight-detail-stay-text").innerText().contains("just transit"))
        // The departing flight's page shows the same decision: no question is left to answer.
        openFlight("LH1364")
        page.locator("#flight-detail-number").waitFor()
        assertEquals(0, page.locator("#flight-discovery-borderline_layover").count())
    }

    @Test
    @Tag("smoke")
    fun `open jaw question shows the airport trip draft without saving it`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        val firstId = JsonParser.parseString(seedManualFlight(
            "LO501", "KRK", "CDG", "2020-05-01T08:00", "2020-05-01T10:10",
        )).asJsonObject.get("id").asString
        val secondId = JsonParser.parseString(seedManualFlight(
            "LO502", "FRA", "KRK", "2020-05-03T10:00", "2020-05-03T11:40",
        )).asJsonObject.get("id").asString
        // A separate historic record proves that the independent date lane is really
        // returned by the browser's authenticated API, not treated as an empty result.
        val datedId = JsonParser.parseString(seedManualFlight(
            "LO700", "KRK", "FRA", "2010-01-02", "2010-01-02", timePrecision = "DATE_ONLY",
        )).asJsonObject.get("id").asString
        val timedPath = "/api/v1/flights"
        val datedPath = "/api/v1/flights/date-only"
        val historyResponses = mutableMapOf<String, Int>()
        val historyRows = mutableMapOf<String, Set<String>>()
        val historyFailures = mutableListOf<String>()
        val historyPaths = setOf(timedPath, datedPath)
        // Observe the actual response-completed event, not only headers; no request
        // interception, replacement response, second HTTP request or blanket retry.
        page.onRequestFinished { request ->
            val path = java.net.URI(request.url()).path
            if (request.method() == "GET" && path in historyPaths) {
                val response = checkNotNull(request.response())
                historyResponses[path] = response.status()
                if (response.ok()) historyRows[path] = JsonParser.parseString(response.text()).asJsonArray
                    .map { it.asJsonObject.get("id").asString }.toSet()
            }
        }
        page.onRequestFailed { request ->
            val path = java.net.URI(request.url()).path
            if (request.method() == "GET" && path in historyPaths) historyFailures += "$path: ${request.failure()}"
        }
        val tripPosts = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && request.url().endsWith("/api/v1/road-trips/historical")) tripPosts += request.url()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        page.waitForCondition { historyResponses.keys.containsAll(historyPaths) || historyFailures.isNotEmpty() }
        assertTrue(historyFailures.isEmpty(), "Real browser history transport failed: $historyFailures")
        assertEquals(200, historyResponses[timedPath], "Timed history GET must succeed")
        assertEquals(200, historyResponses[datedPath], "Date-only history GET must succeed")
        assertEquals(historyPaths, historyRows.keys, "Both real response bodies must complete")
        assertEquals(setOf(firstId, secondId), historyRows[timedPath])
        assertEquals(setOf(datedId), historyRows[datedPath])
        page.waitForReadyFlightHistory(java.util.regex.Pattern.compile("3 flights"))
        openFlight("LO501")
        val question = page.locator("#flight-discovery-open_jaw_gap")
        val addTrip = question.locator("#flight-discovery-add-airport-trip")
        revealBelow(addTrip)
        captureEvidence("flight-open-jaw-prompt-wide")

        page.setViewportSize(390, 844)
        revealBelow(addTrip, frame = false)
        // Flight detail reclaims the phone dock area. At the end of the list
        // reserving another 96px makes the final action impossible to frame.
        assertThat(page.locator("#main-bottom-navigation")).hasCount(0)
        assertThat(page.locator("#global-action-dock")).hasCount(0)
        addTrip.clickComposeInMainList(minimumStableMillis = 350L)
        val editor = page.locator("#road-trip-editor")
        editor.waitFor()
        val start = editor.getByText("1. CDG", Locator.GetByTextOptions().setExact(true))
        val end = editor.getByText("2. FRA", Locator.GetByTextOptions().setExact(true))
        revealBelow(end)
        start.waitFor()
        end.waitFor()
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        captureEvidence("flight-open-jaw-draft-phone")
        assertTrue(tripPosts.isEmpty(), "Opening the prefilled editor must not write a trip")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `GPX preview shows real landmarks without attaching unrelated discovery prompts or saving`() = withFailureArtifact {
        val noWrites = mutableListOf<String>()
        page.onRequest { request ->
            if (request.method() == "POST" && (request.url().substringBefore('?').endsWith("/api/v1/visits") ||
                    request.url().endsWith("/api/v1/road-trips/historical"))) noWrites += request.url()
        }
        page.navigate(webBaseUrl)
        page.locator("#navigation-road_trips").clickCompose()
        val picker = page.locator("#road-trip-gpx-pick-file")
        // The empty state replaces the loading row above the picker and changes its tap coordinates.
        page.locator("#screen-state-empty").waitFor()
        val gpx = Files.createTempFile("wawel-preview-", ".gpx")
        try {
            // Real catalogue anchor: Dragon's Den, a component of Kraków's Wawel Castle.
            Files.writeString(gpx, """<gpx version="1.1" creator="Tripventory test" xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg><trkpt lat="50.0538" lon="19.9348"><time>2026-07-01T08:00:00Z</time></trkpt>
              <trkpt lat="50.0542" lon="19.9350"><time>2026-07-01T08:03:00Z</time></trkpt></trkseg></trk></gpx>""")
            page.waitForFileChooser { picker.clickComposeInMainList() }.setFiles(gpx)
            page.locator("#road-trip-gpx-points").waitFor()
            val candidate = page.locator("[id^='road-trip-gpx-landmark-']").first()
            revealBelow(candidate)
            candidate.waitFor()
            assertEquals(0, page.locator("#road-trip-gpx-discovery-prompts").count())
            assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
            captureEvidence("road-gpx-preview-phone")
            val cancel = page.locator("#road-trip-gpx-cancel")
            revealBelow(cancel)
            cancel.scrollComposeInMainList(minimumStableMillis = 400L)
            captureEvidence("road-gpx-cancel-phone", stable = true)
            cancel.clickComposeInMainList(minimumStableMillis = 400L)
            page.locator("#road-trip-gpx-points").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
            assertTrue(noWrites.isEmpty(), "Rendering and cancelling a GPX preview must not save a visit or a trip")
        } finally {
            Files.deleteIfExists(gpx)
        }
    }
    @Test
    @Tag("smoke")
    fun `answering in the country card clears the same connection question`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-01T17:40", "2020-05-01T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        openFlight("LH1363")
        page.locator("#flight-detail-number").waitFor()
        page.locator("#flight-discovery-borderline_layover").waitFor()
        // Marking the landing as transit from the country card decides the stay, so the question must go away.
        val transit = page.locator("#flight-stay-override-transit")
        revealBelow(transit)
        transit.clickCompose()
        page.waitForCondition { page.locator("#flight-discovery-prompts").count() == 0 }
        page.waitForCondition { page.locator("#flight-detail-stay-counted").count() == 0 }
        openFlight("LH1364")
        page.locator("#flight-detail-number").waitFor()
        assertEquals(0, page.locator("#flight-discovery-borderline_layover").count())
        openFlight("LH1363")
        val reset = page.locator("#flight-stay-override-auto")
        revealBelow(reset)
        reset.clickCompose()
        page.locator("#flight-detail-stay-counted").waitFor()
        page.locator("#flight-discovery-borderline_layover").waitFor()
        assertEquals(0, reset.count(), "Automatic mode must not offer a reset")
    }

    /** Opens a flight from the list, going back to the list first when a flight page is open. */
    private fun openFlight(number: String, polish: Boolean = false) {
        if (page.locator("#flight-detail-back").count() > 0) page.locator("#flight-detail-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights") }
        if (polish) page.waitForReadyFlightHistory(java.util.regex.Pattern.compile("[0-9]+ (lot|loty|lotów)"))
        else page.waitForReadyFlightHistory()
        val card = page.locator("[id^='flight-item-']").filter(Locator.FilterOptions().setHasText(number)).first()
        revealBelow(card, frame = false)
        val id = checkNotNull(card.getAttribute("id")).removePrefix("flight-item-")
        // A visible semantics row may still be moving while the actual list hydrates.
        // Settle both the canvas viewport and the row before clicking exactly once.
        card.clickComposeInMainList(minimumStableMillis = 350L)
        page.waitForCondition { page.url().substringBefore('?').endsWith("#/flights/$id") }
        page.locator("#flight-detail-number").waitFor()
        page.getByText(number, Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    @Tag("smoke")
    fun `nearby sights show compact explorable questions on wide and phone layouts`() = withFailureArtifact {
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions()
                    .setStatus(200)
                    .setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}""")
            )
        }
        // KRK is present in the deterministic airport fixture; the UNESCO catalogue supplies actual nearby sights.
        seedManualFlight("LH1363", "FRA", "KRK", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "KRK", "FRA", "2020-05-08T17:40", "2020-05-08T19:20")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        // Open the inbound leg explicitly: this is the arrival that generated the nearby sight suggestions.
        openFlight("LH1363")
        val question = page.locator("#flight-discovery-nearby_wonder").first()
        revealBelow(page.locator("#flight-discovery-prompts"))
        val sight = question.locator("#discovery-chip-sight")
        sight.waitFor()
        question.locator("#discovery-chip-airport-KRK").waitFor()
        // Each word of a prompt sentence is its own text node, so the page text may break lines between words.
        val questionText = question.innerText().replace(Regex("\\s+"), " ")
        assertTrue(Regex("About [0-9]+ km from").containsMatchIn(questionText), "Distance label missing: $questionText")
        assertTrue(!questionText.contains("straight line"), "Unexpected wording: $questionText")
        val visitWide = question.locator("#flight-discovery-visited")
        visitWide.waitFor()
        val titleWide = sight.boundingBox()
        val actionWide = visitWide.boundingBox()
        assertTrue(titleWide != null && actionWide != null && actionWide.x >= titleWide.x + titleWide.width,
            "Wide layout must reserve a trailing action column")
        assertEquals(1, page.locator("#flight-discovery-interval").count(), "Shared flight interval appears only once")
        captureEvidence("flight-nearby-sights-wide-dark")
        // The semantic node can be inside the window but clipped by the actual Compose list.
        sight.clickComposeInMainList()
        page.locator("#discovery-sight-card").waitFor()
        page.locator("#discovery-sight-open-full").waitFor()
        captureEvidence("flight-nearby-sight-dialog-dark", stable = true)
        page.locator("#discovery-card-close").clickCompose()

        page.setViewportSize(390, 844)
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        revealBelow(question)
        sight.waitFor()
        val bounds = sight.boundingBox()
        assertTrue(bounds != null && bounds.x >= 0 && bounds.x + bounds.width <= 390)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 390)
        assertEquals(1, page.locator("#flight-discovery-interval").count())
        val dismiss = question.locator("#flight-discovery-dismiss")
        dismiss.waitFor()
        val dismissBounds = dismiss.boundingBox()
        assertTrue(dismissBounds != null && dismissBounds.x + dismissBounds.width <= 390)
        captureEvidence("flight-nearby-sights-phone-dark")
        val visit = question.locator("#flight-discovery-visited")
        revealBelow(visit)
        visit.clickCompose()
        page.locator("#discovery-visit-save").waitFor()
        captureEvidence("flight-nearby-visit-dialog-phone-dark", stable = true)
        val sightName = sight.innerText()
        val saved = page.waitForResponse({ response ->
            response.url().substringBefore('?').endsWith("/api/v1/visits") && response.request().method() == "POST"
        }) { page.locator("#discovery-visit-save").clickCompose() }
        assertEquals(201, saved.status(), saved.text())
        val entityId = Regex(""""geoEntityId"\s*:\s*"([^"]+)"""").find(saved.text())?.groupValues?.get(1)
        assertTrue(!entityId.isNullOrBlank(), "Visit response must name the saved attraction")
        page.locator("#flight-discovery-visit-saved").waitFor()
        page.waitForCondition { page.locator("#flight-discovery-nearby_wonder").filter(Locator.FilterOptions().setHasText(sightName)).count() == 0 }
        val persisted = httpClient.send(
            backendRequest("/api/v1/visits").GET().build(),
            java.net.http.HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, persisted.statusCode())
        assertTrue(persisted.body().contains(requireNotNull(entityId)), "Saved attraction must exist in the real visits API")
        page.reload()
        page.locator("#flight-detail-number").waitFor()
        revealBelow(page.locator("#flight-discovery-prompts"))
        page.locator("#flight-discovery-nearby_wonder").first().waitFor()
        assertEquals(0, page.locator("#flight-discovery-nearby_wonder").filter(Locator.FilterOptions().setHasText(sightName)).count())
    }

    @Test
    fun `confirmed empty history shows zero and add action`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-empty").waitFor()
        assertEquals("0 flights", page.locator("#flight-history-total").textContent().orEmpty().trim())
        assertEquals(0, page.locator("#flight-history-availability").count())
        page.locator("#open-flight-editor").waitFor()
    }

    @Test
    fun `my flights opens on history with capture and advanced filters collapsed`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().waitFor()
        assertEquals(0, page.locator("#origin-airport-field").count(), "Capture must be closed by default")
        assertEquals(0, page.locator("#flight-filter-year").count(), "Advanced filters must be collapsed")
        page.locator("#flight-month-2020-05").waitFor()
        page.locator("#flight-filter-toggle").clickCompose()
        page.locator("#flight-filter-year").waitFor()
        page.locator("#flight-filter-toggle").clickCompose()
        assertEquals(0, page.locator("#flight-filter-year").count())
        page.openFlightEditor()
        page.locator("#origin-airport-field").waitFor()
        page.locator("#close-flight-editor").clickCompose()
        page.locator("#open-flight-editor").waitFor()
        assertEquals(0, page.locator("#origin-airport-field").count())
        page.fillCompose("Search flights", "ZZZ")
        page.getByText("No flights match the selected filters.").waitFor()
        page.getByText("Clear filters", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).first().waitFor()
    }

    @Test
    @Tag("smoke")
    fun `removing a flight from its page takes it out of the list`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        openSeededFlight()
        val remove = page.locator("#flight-detail-remove")
        revealBelow(remove)
        remove.clickCompose()
        page.getByText("Remove this flight?").waitFor()
        page.getByText("Remove", Page.GetByTextOptions().setExact(true)).last().clickCompose()
        page.waitForCondition { page.url().endsWith("#/flights") }
        page.locator("#flight-history-header").waitFor()
        page.waitForCondition { page.getByText("LH1363", Page.GetByTextOptions().setExact(true)).count() == 0 }
    }

    @Test
    fun `user searches airports selects flight and sees planned flight in travel log`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.locator("#origin-airport-field").waitFor()

        page.fillCompose("Origin airport", "Kraków")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")

        page.fillCompose("Destination airport", "Frankfurt")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")

        page.selectDate("departure-date-field", "2027-06-15")

        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("DEMO DATA · Not a real flight schedule").first().waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()

        page.getByText("Flight TV1001 added to your travel log").waitFor()
        assertEquals(0, page.getByText("SCHEDULED", Page.GetByTextOptions().setExact(true)).count())
        openSeededFlight(expectedStatus = "SCHEDULED", number = "TV1001")
        assertTrue(page.getByText("KRK", Page.GetByTextOptions().setExact(true)).count() > 0)
    }

    @Test
    @Tag("smoke")
    fun `a flight number in the first box finds the flight on a date without asking for a destination`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "TV1001")
        page.getByText("No destination needed", Page.GetByTextOptions().setExact(false)).waitFor()
        assertEquals(0, page.getByLabel("Destination airport").count(), "A flight number needs no destination field")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).waitFor()
    }

    @Test
    fun `planned flight remains visible after a full browser reload`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()
        page.getByText("Flight TV1001 added to your travel log").waitFor()

        page.reload()
        page.getByText("My flights").waitFor()
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        assertEquals(0, page.getByText("SCHEDULED", Page.GetByTextOptions().setExact(true)).count())
        openSeededFlight(expectedStatus = "SCHEDULED", number = "TV1001")
    }

    @Test
    fun `no matching route shows a calm empty state`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.fillCompose("Destination airport", "CDG")
        page.selectAirportSuggestion("CDG · Paris Charles de Gaulle Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("No matching flights found. Try another date or route.").waitFor()
    }

    @Test
    fun `API conflict is rendered as an actionable message`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        page.route("**/api/v1/flights") { route ->
            if (route.request().method() == "POST") {
                route.fulfill(
                    Route.FulfillOptions()
                        .setStatus(409)
                        .setContentType("application/problem+json")
                        .setBody("""{"title":"Data conflict","status":409,"detail":"This flight overlaps another activity in your timeline. Review the dates and times before adding it."}""")
                )
            } else {
                route.resume()
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Add TV1001 to my flights")).clickCompose()
        page.getByText("This flight overlaps another activity in your timeline. Review the dates and times before adding it.").waitFor()
    }

    @Test
    fun `same airport cannot be used for both ends of a flight`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("Check your search details").waitFor()
    }


    @Test
    fun `form controls expose accessible names and accept text input`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.locator("#origin-airport-field").waitFor()

        val origin = page.getByLabel("Origin airport")
        val destination = page.getByLabel("Destination airport")
        val date = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Departure date").setExact(true))
        assertEquals(1, origin.count())
        assertEquals(0, destination.count(), "Destination stays hidden until origin is entered")
        assertEquals(1, date.count())
        assertTrue(origin.isEditable, "Origin airport must be an editable control")
        assertTrue(date.isEnabled, "Departure date picker must be accessible")

        page.fillCompose("Origin airport", "KRK")
        assertEquals(1, destination.count())
        assertTrue(destination.isEditable, "Destination airport must be an editable control")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")
        page.getByText("TV1001", Page.GetByTextOptions().setExact(true)).waitFor()
    }

    @Test
    fun `a calendar date that does not exist cannot be picked so no request is sent`() = withFailureArtifact {
        var searchRequestCount = 0
        page.route("**/api/v1/flights/search") { route ->
            searchRequestCount++
            route.resume()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.locator("#departure-date-field").clickCompose()
        page.locator("#departure-date-field-year-2027").clickCompose()
        page.locator("#departure-date-field-month-2").clickCompose()
        page.locator("#departure-date-field-day-28").waitFor()
        assertEquals(0, page.locator("#departure-date-field-day-29").count(), "February 2027 has no 29th")
        assertEquals(0, searchRequestCount, "No date was completed, so the API must not be called")
    }

    @Test
    fun `changing search criteria clears previously displayed candidates`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.fillCompose("Origin airport", "KRK")
        page.selectAirportSuggestion("KRK · Kraków John Paul II International Airport")
        page.fillCompose("Destination airport", "FRA")
        page.selectAirportSuggestion("FRA · Frankfurt Airport")
        page.selectDate("departure-date-field", "2027-06-15")

        val oldCandidate = page.getByText("TV1001", Page.GetByTextOptions().setExact(true))
        oldCandidate.waitFor()
        page.selectDay("departure-date-field", 16)

        oldCandidate.waitFor(com.microsoft.playwright.Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertEquals(0, oldCandidate.count(), "A candidate must not remain visible after its search criteria change")
    }

    @Test
    fun `tapping the chosen day again clears the departure date`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        page.selectDate("departure-date-field", "2027-06-15")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .hasText(Pattern.compile(".*2027.*"))
        page.selectDay("departure-date-field", 15)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#departure-date-field"))
            .not().hasText(Pattern.compile(".*2027.*"))
    }

    @Test
    @Tag("cross-browser")
    @Tag("mobile")
    @Tag("smoke")
    fun `shared UI remains usable at a mobile viewport`() = withFailureArtifact {
        assertEquals(390, requireNotNull(page.viewportSize()).width)
        assertEquals(844, requireNotNull(page.viewportSize()).height)
        page.navigate("$webBaseUrl/#/flights")
        // Keep the loaded-empty assertion, then use the shared single-click/focus helper.
        page.locator("#flight-history-empty").waitFor()
        page.openFlightEditor()
        page.locator("#origin-airport-field").waitFor()
        // The mobile viewport must expose the complete capture form within the app's
        // own scroll surface. Scrolling the document itself would hide the Compose canvas.
        val origin = page.getByLabel("Origin airport")
        origin.waitFor()
        val departureDate = page.locator("#departure-date-field")
        departureDate.waitFor()
        assertTrue(origin.isVisible, "Origin airport must be visible at a mobile viewport")
        assertTrue(departureDate.isVisible, "Departure date must be visible at a mobile viewport")
        // Prove the controls can receive actual pointer/keyboard input inside the
        // Compose scroll pane, not just report visible semantics nodes.
        // Use the shared input helper (real framed canvas click and keyboard,
        // waiting for Compose's backing input to settle before typing). Also
        // distinguish a missing search request or server result from missing UI.
        // A single letter reveals Destination without starting the two-character
        // airport search. Verify the mobile reflow before the KRK response arrives.
        page.fillCompose("Origin airport", "K", inMainList = true)
        assertThat(origin).hasText("K")
        val destination = page.getByLabel("Destination airport")
        assertThat(destination).isVisible()
        departureDate.scrollComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        val airportSearch = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports") &&
                it.url().substringAfter('?').split('&').contains("query=KRK") },
            { page.keyboard().insertText("RK") },
        )
        assertTrue(airportSearch.ok(), "Airport search must return a successful response for KRK")
        val airports = JsonParser.parseString(airportSearch.text()).asJsonArray
        val krk = airports.singleOrNull { it.asJsonObject.get("iataCode")?.takeUnless { code -> code.isJsonNull }?.asString == "KRK" }
        assertTrue(krk != null, "Airport search must include exactly one Kraków (KRK)")
        assertEquals("Kraków John Paul II International Airport", requireNotNull(krk).asJsonObject.get("name").asString,
            "The live catalogue must return the name displayed by the editor")
        assertThat(origin).hasText("KRK")
        val suggestion = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("KRK · Kraków John Paul II International Airport"))
        // Same named real option, same physical click and selected-value assertion.
        suggestion.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        suggestion.clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        suggestion.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertThat(origin).hasText("KRK · Kraków John Paul II International Airport")

        // A second independent airport selection exercises the same actionable label
        // after changing focus. Do not retry the first click or replace it with a DOM action.
        val destinationSearch = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports") &&
                it.url().substringAfter('?').split('&').contains("query=FRA") },
            { page.fillCompose("Destination airport", "FRA", inMainList = true) },
        )
        assertTrue(destinationSearch.ok(), "Airport search must return a successful response for FRA")
        val fra = JsonParser.parseString(destinationSearch.text()).asJsonArray.singleOrNull {
            it.asJsonObject.get("iataCode")?.takeUnless { code -> code.isJsonNull }?.asString == "FRA"
        }
        assertEquals("Frankfurt Airport", requireNotNull(fra).asJsonObject.get("name").asString)
        assertThat(destination).hasText("FRA")
        departureDate.scrollComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        val destinationSuggestion = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("FRA · Frankfurt Airport"))
        destinationSuggestion.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.ATTACHED))
        destinationSuggestion.clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        destinationSuggestion.waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        assertThat(destination).hasText("FRA · Frankfurt Airport")
        assertThat(origin).hasText("KRK · Kraków John Paul II International Airport")
        departureDate.clickComposeInMainList()
        page.locator("#departure-date-field-step-year").waitFor()
        val documentWidth = (page.evaluate("document.documentElement.scrollWidth") as Number).toInt()
        assertTrue(documentWidth <= 390, "The shared UI must not overflow a 390px mobile viewport (document width: $documentWidth)")
    }

    private fun openManualEntry() {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        revealBelow(page.locator("#offline-capture"), frame = false)
        page.locator("#manual-departure-date-step-year").scrollComposeInMainList(browserBottomInset = 96.0)
        assertThat(page.locator("#manual-flight-save")).isDisabled()
    }

    @Test
    @Tag("smoke")
    fun `manual entry shows the selected route with local clocks`() = withFailureArtifact {
        openManualEntry()
        for ((tag, code) in listOf("manual-origin" to "KRK", "manual-destination" to "FRA")) {
            page.fillCompose(tag, code, testTagOverride = tag, inMainList = true)
            page.locator("#$tag-result-$code").clickComposeInMainList()
            page.locator("#$tag-selected").waitFor()
        }
        for (step in listOf("year-2025", "month-5", "day-12")) {
            page.locator("#manual-departure-date-$step").clickComposeInMainList()
        }
        page.locator("#manual-arrival-same-day").clickComposeInMainList()
        val clock = page.locator("#manual-departure-time")
        // The clock label is an action, not selectable text: use real physical clicks on its centre and digits.
        clock.clickComposeInMainList(minimumStableMillis = 350L)
        val firstHour = page.locator("#manual-departure-hour-8")
        assertThat(firstHour).isVisible()
        clock.clickComposeInMainList(horizontalFraction = 0.7, minimumStableMillis = 350L)
        assertThat(firstHour).hasCount(0)
        assertThat(clock).containsText("--:--")
        for (step in listOf("time", "hour-8", "tens-10", "minute-15")) {
            page.locator("#manual-departure-$step").clickComposeInMainList()
        }
        assertThat(clock).containsText("08:15")
        for (step in listOf("time", "hour-9", "tens-50", "minute-55")) {
            page.locator("#manual-arrival-$step").clickComposeInMainList()
        }
        assertThat(page.locator("#manual-arrival-time")).containsText("09:55")
        page.locator("#manual-flight-card").scrollComposeInMainList(minimumStableMillis = 350L)
        val depMoment = requireNotNull(page.locator("#manual-departure-moment").boundingBox())
        val arrMoment = requireNotNull(page.locator("#manual-arrival-moment").boundingBox())
        val depClock = requireNotNull(clock.boundingBox())
        val arrClock = requireNotNull(page.locator("#manual-arrival-time").boundingBox())
        assertTrue(depMoment.x + depMoment.width < arrMoment.x &&
            kotlin.math.abs(depMoment.y - arrMoment.y) <= 1.0,
            "Desktop dates and clocks must form two side-by-side endpoint groups")
        assertTrue(depClock.x >= depMoment.x && depClock.x + depClock.width <= depMoment.x + depMoment.width &&
            arrClock.x >= arrMoment.x && arrClock.x + arrClock.width <= arrMoment.x + arrMoment.width,
            "Both clocks remain in their corresponding endpoint column")
        assertTrue(kotlin.math.abs(depClock.y - arrClock.y) <= 1.0, "Closed endpoint clocks align")
        val save = requireNotNull(page.locator("#manual-flight-save").boundingBox())
        val viewport = requireNotNull(page.viewportSize())
        assertTrue(save.y >= 0 && save.y + save.height <= viewport.height,
            "The complete desktop form including the save action must fit")
        captureEvidence("manual-flight-route-wide")
        // Clear only the arrival date through its real progressive picker. The old local clock
        // must not survive when the same-day arrival is selected again; departure stays intact.
        val arrivalDate = page.locator("#manual-arrival-date")
        val arrivalClock = page.locator("#manual-arrival-time")
        arrivalDate.clickComposeInMainList(minimumStableMillis = 350L)
        page.locator("#manual-arrival-date-step-month").clickComposeInMainList()
        page.locator("#manual-arrival-date-month-5").clickComposeInMainList()
        assertThat(arrivalClock).hasCount(0)
        assertThat(clock).containsText("08:15")
        page.locator("#manual-arrival-same-day").clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(arrivalDate).containsText("May 12, 2025")
        // The arrival picker remains expanded after an external same-day selection.
        arrivalDate.clickComposeInMainList(minimumStableMillis = 350L)
        arrivalClock.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(arrivalClock).containsText("--:--")
        assertThat(clock).containsText("08:15")
        assertThat(page.locator("#manual-departure-date")).containsText("May 12, 2025")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `manual entry progressively refines a year on phone`() = withFailureArtifact {
        openManualEntry()
        for ((tag, code) in listOf("manual-origin" to "KRK", "manual-destination" to "FRA")) {
            page.fillCompose(tag, code, testTagOverride = tag, inMainList = true)
            page.locator("#$tag-result-$code").tapComposeInMainList(browserBottomInset = 96.0)
            page.locator("#$tag-selected").waitFor()
        }
        fun tap(step: String) = page.locator("#manual-departure-date-$step").tapComposeInMainList(browserBottomInset = 96.0)
        tap("year-2025")
        assertThat(page.locator("#manual-flight-save")).isEnabled()
        assertThat(page.locator("#manual-departure-date-step-year")).containsText("2025")
        tap("month-5")
        assertThat(page.locator("#manual-departure-time, #manual-arrival-time")).hasCount(0)
        tap("day-12")
        val sameDay = page.locator("#manual-arrival-same-day")
        sameDay.tapComposeInMainList(browserBottomInset = 96.0)
        val day = page.locator("#manual-departure-date")
        day.scrollComposeInMainList(browserBottomInset = 96.0)
        assertThat(day).containsText("2025")
        page.locator("#flight-impact-gain, #flight-impact-none, #flight-impact-this-transit").first().waitFor()
        val save = page.locator("#manual-flight-save")
        assertThat(save).isEnabled()
        // Center the entire reviewed range. A second single-control scroll would
        // center Save while the initial wheel animation is still in progress.
        val list = page.locator("#main-scroll-list")
        val navigation = page.locator("#main-bottom-navigation")
        val viewportBottom = requireNotNull(page.viewportSize()).height - 96.0
        fun range(): List<Double> {
            val pane = requireNotNull(list.boundingBox())
            val date = requireNotNull(day.boundingBox())
            val button = requireNotNull(save.boundingBox())
            return listOf(pane.y, minOf(pane.y + pane.height, viewportBottom, requireNotNull(navigation.boundingBox()).y), date.y, button.y + button.height)
        }
        var previous = range()
        var stationarySince = System.nanoTime()
        page.waitForCondition({
            val current = range()
            val (top, bottom, first, last) = current
            if (current.indices.any { kotlin.math.abs(current[it] - previous[it]) >= 0.5 }) {
                previous = current
                stationarySince = System.nanoTime()
            }
            if (System.nanoTime() - stationarySince < 350_000_000L) return@waitForCondition false
            assertTrue(last - first <= bottom - top, "Departure date and Save cannot fit together: $current")
            if (first >= top && last <= bottom) return@waitForCondition true
            val pane = requireNotNull(list.boundingBox())
            page.mouse().move(pane.x + 12.0, (top + bottom) / 2)
            page.mouse().wheel(0.0, ((first + last - top - bottom) / 2).coerceIn(-96.0, 96.0))
            stationarySince = System.nanoTime()
            false
        }, Page.WaitForConditionOptions().setTimeout(15_000.0))
        fun assertDayAndSaveVisible() {
            val (top, bottom, first, last) = range()
            assertTrue(first >= top && last <= bottom,
                "Departure date and Save [$first, $last] must fit above navigation [$top, $bottom]")
        }
        assertDayAndSaveVisible()
        captureEvidence("manual-flight-day-phone", stable = true)
        assertDayAndSaveVisible()
        day.tapComposeInMainList(browserBottomInset = 96.0)
        tap("step-month")
        tap("month-5")
        page.locator("#manual-departure-date-month-6").waitFor()
        assertThat(page.locator("#manual-departure-time, #manual-arrival-date")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `manual entry preserves its draft after storage failure and retries once`() = withFailureArtifact {
        resetDemoTravelData()
        page.addInitScript("""
            window.__manualRetry={reject:true,attempts:[]};
            const original=Storage.prototype.setItem;
            Storage.prototype.setItem=function(key,value){
                const s=window.__manualRetry;
                let row=null;
                if(String(key).startsWith('tripventory.offline.outbox.v1.')){
                    try {row=JSON.parse(String(value)).find(m=>m.mutationType==='FLIGHT_MANUAL_CREATE'
                        && JSON.parse(m.payloadJson).manualFlight.flightNumber==='LO9999');} catch(e){}
                }
                if(row){
                    if(s.attempts.length<8)s.attempts.push({id:row.clientMutationId,payload:row.payloadJson});
                    if(s.reject)throw new DOMException('Synthetic quota failure','QuotaExceededError');
                }
                return original.apply(this,arguments);
            };
        """.trimIndent())
        openManualEntry()
        for ((tag, code) in listOf("manual-origin" to "KRK", "manual-destination" to "FRA")) {
            page.fillCompose(tag, code, testTagOverride = tag, inMainList = true)
            page.locator("#$tag-result-$code").tapComposeInMainList(browserBottomInset = 96.0)
            page.locator("#$tag-selected").waitFor()
        }
        page.locator("#manual-departure-date-year-2025").tapComposeInMainList(browserBottomInset = 96.0)
        page.fillCompose("manual-flight-number", "LO9999", testTagOverride = "manual-flight-number", inMainList = true)
        val save = page.locator("#manual-flight-save")
        var writes = 0
        page.onRequest { request ->
            if(request.method() == "POST" && request.url().endsWith("/api/v1/sync/mutations")
                && request.postData()?.contains("LO9999") == true) writes++
        }
        fun tapPaintedSave(revealAfterInput: Boolean = false) {
            // Focused text input can leave the accessibility rectangle of Save ahead of the actual canvas.
            // Scroll the real list gutter towards the end of the form before trusting that rectangle.
            if (revealAfterInput) {
                val pane = requireNotNull(page.locator("#main-scroll-list").boundingBox())
                page.mouse().move(pane.x + 8.0, pane.y + pane.height / 2.0)
                page.mouse().wheel(0.0, pane.height * 0.30)
            }
            save.scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
            val target = save.requireStablePaintedBounds(browserBottomInset = 96.0, verticalInset = 0.0,
                minimumTargetHeight = 48.0, paintReady = { image ->
                    // The enabled Material button uses the sole dark theme's primary #879CF3.
                    // Its central fill must dominate the exact clipped rectangle, not a stale explanatory card.
                    var matching = 0
                    var samples = 0
                    for (y in image.height / 4 until image.height * 3 / 4 step 2) {
                        for (x in image.width / 5 until image.width * 4 / 5 step 2) {
                            val rgb = image.getRGB(x, y)
                            if (kotlin.math.abs((rgb shr 16 and 255) - 135) <= 5 &&
                                kotlin.math.abs((rgb shr 8 and 255) - 156) <= 5 &&
                                kotlin.math.abs((rgb and 255) - 243) <= 5) matching++
                            samples++
                        }
                    }
                    samples > 0 && matching * 2 > samples
                })
            check(save.isEnabled()) { "The painted Save action must be enabled" }
            page.touchscreen().tap(target.x + target.width / 2.0, target.y + target.height / 2.0)
        }
        // Keep the focused flight number, and use exactly one real touch after proving painted Save.
        // Observe the injected durable-write refusal separately from its rendered feedback.
        tapPaintedSave(revealAfterInput = true)
        page.waitForCondition({ (page.evaluate("() => window.__manualRetry.attempts.length") as Number).toInt() > 0 },
            Page.WaitForConditionOptions().setTimeout(5_000.0))
        val failed = page.locator("#manual-flight-save-failed")
        failed.scrollComposeInMainList(browserBottomInset = 96.0)
        assertThat(failed).containsText("Could not confirm")
        assertEquals(0, writes)
        val attempt = page.evaluate("() => window.__manualRetry.attempts[0]") as Map<*, *>
        val id = attempt["id"] as String
        save.scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        val viewport = requireNotNull(page.viewportSize())
        val main = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        for (box in listOf(requireNotNull(failed.boundingBox()), requireNotNull(save.boundingBox()))) {
            assertTrue(box.y >= maxOf(0.0, main.y) &&
                box.y + box.height <= minOf(main.y + main.height, viewport.height - 96.0),
                "Failure explanation and retry action must both fit above navigation")
        }
        captureEvidence("manual-flight-save-failed-phone")
        assertThat(page.locator("#manual-origin-selected")).containsText("KRK")
        assertThat(page.locator("#manual-destination-selected")).containsText("FRA")
        assertThat(page.locator("#manual-departure-date-step-year")).containsText("2025")
        page.evaluate("window.__manualRetry.reject=false")
        val response = page.waitForResponse({ r ->
            r.request().method() == "POST" && r.url().endsWith("/api/v1/sync/mutations")
                && r.request().postData()?.contains(id) == true
        }) { tapPaintedSave() }
        assertTrue(response.ok())
        assertEquals(id, JsonParser.parseString(response.request().postData()).asJsonObject.get("clientMutationId").asString)
        assertThat(page.locator("#offline-capture-notice")).containsText("Saved on this device")
        assertThat(page.locator("#manual-origin-selected,#manual-destination-selected")).hasCount(0)
        assertEquals(1, writes)
        val attempts = page.evaluate("() => window.__manualRetry.attempts") as List<*>
        assertTrue(attempts.size >= 2 && attempts.all { it == attempt })
        val actual = httpClient.send(backendRequest("/api/v1/flights/date-only").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, actual.statusCode())
        val matching = JsonParser.parseString(actual.body()).asJsonArray.filter {
            it.asJsonObject.get("flightNumber")?.takeUnless { value -> value.isJsonNull }?.asString == "LO9999"
        }
        assertEquals(1, matching.size)
        val saved = matching.single().asJsonObject
        assertEquals("KRK", saved.get("originIata").asString)
        assertEquals("FRA", saved.get("destinationIata").asString)
        assertEquals("YEAR", saved.get("timePrecision").asString)
        assertEquals("2025-01-01", saved.get("departureSpanStart").asString)
        assertEquals("2025-12-31", saved.get("departureSpanEnd").asString)
    }

    @Test
    fun `airport directory search opens canonical airport profile cleanly`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        page.locator("#flight-history-header").waitFor()
        page.fillCompose("Search airports", "EPKK")

        val krkResult = page.locator("#airport-result-KRK")
        krkResult.waitFor()
        krkResult.clickCompose()

        page.getByText("Kraków John Paul II International Airport").first().waitFor()
        val passport = page.locator("#airport-passport")
        passport.waitFor()
        val detailsToggle = page.locator("#airport-passport-details-toggle")
        detailsToggle.clickCompose()
        page.getByText("Europe/Warsaw").first().waitFor()
        val strip = page.locator("#airport-passport-strip")
        strip.scrollComposeInMainList()
        strip.waitFor()
    }

    @Test
    @Tag("smoke")
    fun `desktop shows the labelled enplanement estimate without a verified passenger total`() = withFailureArtifact {
        openEnplanementEstimate()
        val explanation = page.locator("#airport-rarity-explanation-FMN")
        verifyEnplanementEstimate(explanation)
        if (evidenceRequested("airport-estimate-wide")) {
            explanation.scrollComposeIntoView()
            captureEvidence("airport-estimate-wide")
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone shows the labelled enplanement estimate without a verified passenger total`() = withFailureArtifact {
        openEnplanementEstimate()
        val explanation = page.locator("#airport-rarity-explanation-FMN")
        val badge = page.locator("#airport-rarity-estimated-FMN")
        verifyEnplanementEstimate(explanation)
        if (evidenceRequested("airport-estimate-phone")) {
            explanation.scrollComposeInMainList(verticalInset = 88.0)
            page.waitForCondition {
                val text = explanation.boundingBox() ?: return@waitForCondition false
                val label = badge.boundingBox() ?: return@waitForCondition false
                val nav = page.locator("#navigation-flights").boundingBox() ?: return@waitForCondition false
                text.y >= 0 && label.y >= 0 && text.y + text.height <= nav.y - 16 &&
                    label.y + label.height <= nav.y - 16
            }
            captureEvidence("airport-estimate-phone", stable = true)
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone shows the Crown Jewels reason for Saba in the Airport Passport`() = withFailureArtifact {
        val jewel = openSabaPassport()
        jewel.scrollComposeInMainList(verticalInset = 88.0)
        page.waitForCondition {
            val card = jewel.boundingBox() ?: return@waitForCondition false
            val nav = page.locator("#main-bottom-navigation").boundingBox() ?: return@waitForCondition false
            card.y >= 0 && card.y + card.height <= nav.y - 8
        }
        captureEvidence("airport-card-jewel-phone", stable = true)
    }

    @Test
    @Tag("smoke")
    fun `wide Airport Passport shows the Saba Crown Jewel beside its identity`() = withFailureArtifact {
        val jewel = openSabaPassport()
        val left = page.locator("#airport-passport-left")
        val right = page.locator("#airport-passport-right")
        assertThat(left.locator("#airport-passport-header")).containsText("Juancho")
        assertThat(right.locator("#airport-passport-crown-jewel")).containsText("Saba's 400 m runway")
        jewel.scrollComposeInMainList(minimumStableMillis = 350L)
        val header = checkNotNull(page.locator("#airport-passport-header").boundingBox())
        val reason = checkNotNull(jewel.boundingBox())
        assertTrue(header.x + header.width <= reason.x, "The reason belongs in the right column")
        captureEvidence("airport-card-jewel-wide", stable = true)
    }

    private fun openSabaPassport(): Locator {
        // Simulate first-use failure of the optional catalogue resource, without
        // masking the real directory/profile response or altering browser evidence.
        var reasonRequests = 0
        page.route("**/files/catalogue/airport-crown-jewels-1-i18n/**") { route ->
            reasonRequests++
            route.abort()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        page.openAirportTools()
        revealBelow(page.locator("#airport-search"), frame = false)
        page.locator("#airport-search").scrollComposeInMainList(minimumStableMillis = 350L)
        val directory = page.waitForResponse(
            { it.request().method() == "GET" && it.url().contains("/api/v1/airports/directory?") &&
                it.url().substringAfter('?').split('&').contains("query=SAB") },
            { page.fillCompose("Search airports", "SAB") },
        )
        assertTrue(directory.ok(), "Airport search must return a successful response for SAB")
        val result = page.locator("#airport-result-SAB")
        revealBelow(result, frame = false)
        val profile = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/SAB") },
            { result.clickComposeInMainList(horizontalFraction = 0.25, minimumStableMillis = 350L) },
        )
        assertTrue(profile.ok(), "Saba passport must load successfully")
        assertThat(page.locator("#airport-passport-header")).containsText("Juancho")
        val jewel = page.locator("#airport-passport-crown-jewel")
        assertThat(jewel).containsText("Airport Crown Jewels")
        assertThat(jewel).containsText("Saba's 400 m runway")
        assertEquals(0, reasonRequests, "Crown Jewels copy must be embedded and require no resource request")
        return jewel
    }

    // FMN has FAA boardings and no verified total. Use the same real directory/profile flow on both layouts.
    private fun openEnplanementEstimate() {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        val search = page.locator("#airport-search")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(search).isVisible()
        // On the phone this field sits below the long Flights list. Frame the
        // actual scroll container before the canvas input helper types the query.
        search.scrollComposeInMainList()
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().contains("/api/v1/airports/directory?") &&
                it.url().substringAfter('?').split('&').contains("query=KFMN") },
            { page.fillCompose("Search airports", "KFMN") },
        )
        assertTrue(response.ok(), "Airport search must return a successful response for KFMN")
        val fmnResult = page.locator("#airport-result-FMN")
        revealBelow(fmnResult, frame = false)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(fmnResult)
            .containsText("Four Corners Regional Airport")
        // The profile is loaded independently of directory search. In the failed
        // capture the click selected FMN, but the Passport was still loading.
        val profile = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/FMN") },
            { fmnResult.clickComposeInMainList(horizontalFraction = 0.25) },
        )
        assertTrue(profile.ok(), "Airport profile must load successfully for FMN")

        val passportHeader = page.locator("#airport-passport-header")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(passportHeader).containsText("Four Corners Regional Airport")
        page.locator("#airport-passport-details-toggle").clickComposeInMainList()
    }

    private fun verifyEnplanementEstimate(explanation: Locator) {
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(explanation)
            .containsText("estimated passenger total")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(explanation)
            .containsText("not a verified count")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#airport-rarity-estimated-FMN"))
            .containsText("Estimated")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#airport-estimate-figures-FMN"))
            .containsText("2025 · 7643 × 2 ≈ 15286")
        assertEquals(0, page.getByText("Annual passengers:").count(), "A boarding count must not be shown as an annual passenger total")
        assertEquals(0, page.getByText("Passenger data source").count(), "No verified passenger source exists for an enplanement-only airport")
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `phone airport passport copies only on hold and returns to search`() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium",
        )
        withFailureArtifact {
            context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
            page.setViewportSize(390, 844)
            page.navigate("$webBaseUrl/#/flights")
            page.openAirportTools()
            val unvisited = page.locator("#unvisited-airports")
            assertThat(unvisited).hasCount(0)
            page.fillCompose("Search airports", "EPKK")
            val profile = page.waitForResponse(
                { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
                { page.locator("#airport-result-KRK").clickComposeInMainList(minimumStableMillis = 350L) },
            )
            assertTrue(profile.ok(), "Airport profile must load successfully for the IATA result")
            // The lazy Compose wrapper can be absent from Web semantics while the
            // actual header is already rendered. Assert the real selected profile.
            val header = page.locator("#airport-passport-header")
            assertThat(header).isVisible()
            assertThat(header).containsText("Kraków")
            assertThat(unvisited).hasCount(0)

            val code = page.locator("#airport-copy-iata, #airport-copy-iata-focused")
            page.evaluate("() => navigator.clipboard.writeText('unchanged on tap')")
            code.tapComposeInMainList()
            assertEquals("unchanged on tap", page.evaluate("() => navigator.clipboard.readText()"))
            holdCopyCode(code, touch = true, bottomInset = 104.0)
            page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "KRK" }

            page.locator("#airport-passport-details-toggle").clickComposeInMainList()
            val passengers = page.locator("#airport-passenger-statistics")
            passengers.scrollComposeInMainList(verticalInset = 104.0)
            assertThat(passengers).containsText("Annual passengers")
            page.locator("#airport-passport-details").scrollComposeInMainList(verticalInset = 16.0)
            val privacy = page.locator("#airport-passport-weather-privacy")
            val bottomNav = page.locator("#navigation-flights")
            page.waitForCondition {
                val foot = privacy.boundingBox() ?: return@waitForCondition false
                val nav = bottomNav.boundingBox() ?: return@waitForCondition false
                foot.y >= 0 && foot.y + foot.height <= nav.y - 8
            }
            captureEvidence("airport-details-phone")
            for (width in listOf(360, 412)) {
                page.setViewportSize(width, 844)
                passengers.scrollComposeInMainList(verticalInset = 104.0)
                page.waitForCondition {
                    listOf(passengers, privacy, page.locator("#airport-passport-details-toggle")).all { node ->
                        val bounds = node.boundingBox() ?: return@all false
                        bounds.x >= 0 && bounds.width > 0 && bounds.x + bounds.width <= width
                    }
                }
            }
            page.setViewportSize(390, 844)
            page.locator("#airport-search-clear").clickComposeInMainList()
            assertThat(page.locator("#airport-search")).isVisible()
            assertThat(header).hasCount(0)
            assertThat(unvisited).hasCount(0)
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop airport knowledge shows verified SIN facts and their sources`() = withFailureArtifact {
        verifyAirportKnowledge(
            touch = false,
            captureLounges = { captureEvidence("airport-knowledge-lounges-wide") },
            captureRail = { captureEvidence("airport-knowledge-rail-wide") },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone airport knowledge shows verified SIN facts and their sources`() = withFailureArtifact {
        verifyAirportKnowledge(
            touch = true,
            captureLounges = { captureEvidence("airport-knowledge-lounges-phone") },
            captureRail = { captureEvidence("airport-knowledge-rail-phone") },
        )
    }

    private fun verifyAirportKnowledge(touch: Boolean, captureLounges: () -> Unit, captureRail: () -> Unit) {
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        assertThat(page.locator("#flight-history-total")).isVisible()
        page.openAirportTools()
        page.locator("#airport-search").scrollComposeInMainList()
        val directory = page.waitForResponse(
            { it.request().method() == "GET" && it.url().contains("/api/v1/airports/directory?") &&
                it.url().substringAfter('?').split('&').contains("query=SIN") },
            { page.fillCompose("Search airports", "SIN") },
        )
        assertTrue(directory.ok(), "Real SIN directory search must succeed")
        assertTrue(directory.text().contains("Singapore Changi Airport"), "SIN must exist in the actual E2E catalogue")
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/SIN/knowledge") },
            { page.locator("#airport-result-SIN").clickComposeInMainList() },
        )
        assertEquals(200, response.status(), "The real SIN knowledge catalogue must load")
        val payload = JsonParser.parseString(response.text()).asJsonObject
        assertEquals("891e74ca-bc9d-344f-8898-033b1e356c7d", payload.get("airportId").asString)
        // The unvisited airport has no personal counters: practical facts fill the main column
        // on desktop and remain immediately below the identity on the phone.
        val primary = page.locator("#airport-passport-left #airport-passport-knowledge")
        assertThat(primary).isVisible()
        assertThat(page.locator("#airport-passport-knowledge")).hasCount(1)
        val facts = payload.getAsJsonArray("facts")
            .associate { it.asJsonObject.get("code").asString to it.asJsonObject }
        val anchors = listOf(
            Triple("PAY_PER_USE_LOUNGE", "Pay-per-use lounge", "lounges"),
            Triple("CITY_RAIL_LINK", "Rail link to city centre", "getting_there"),
        )
        for ((code, label, group) in anchors) {
            val fact = requireNotNull(facts[code]) { "Missing real SIN catalogue fact: $code" }
            assertEquals("YES", fact.get("value").asString)
            assertEquals(false, fact.get("stale").asBoolean)
            assertEquals("2026-12-20", fact.get("verifiedOn").asString)
            val expectedSource = if (group == "lounges") {
                "https://www.changiairport.com/en/at-changi/facilities-and-services-directory/shower-and-spa-services.html"
            } else {
                "https://www.changiairport.com/en/at-changi/transport-and-directions/leaving-the-airport.html"
            }
            assertTrue(fact.getAsJsonArray("sourceUrls").any { it.asString == expectedSource })
            val row = page.locator("#airport-knowledge-fact-${code.lowercase()}")
            revealBelow(row, frame = false)
            assertThat(row).containsText(label)
            assertThat(row).containsText("Yes")
            val toggle = page.locator("#airport-knowledge-sources-toggle-$group")
            val sources = page.locator("#airport-knowledge-sources-$group")
            assertThat(sources).hasCount(0)
            if (touch) toggle.tapComposeInMainList() else toggle.clickComposeInMainList()
            assertThat(sources).containsText("Checked December 2026")
            assertThat(sources.getByText("changiairport.com", Locator.GetByTextOptions().setExact(true))).isVisible()
            val section = page.locator("#airport-knowledge-group-$group")
            section.scrollComposeIntoView(bottomInset = if (touch) 104.0 else 10.0)
            page.waitForCondition {
                val bounds = section.boundingBox() ?: return@waitForCondition false
                val viewport = requireNotNull(page.viewportSize())
                val bottom = if (touch) page.locator("#navigation-flights").boundingBox()?.y
                    ?: return@waitForCondition false else viewport.height.toDouble()
                bounds.x >= 0 && bounds.x + bounds.width <= viewport.width &&
                    bounds.y >= 0 && bounds.y + bounds.height <= bottom - 8
            }
            if (group == "lounges") captureLounges() else captureRail()
            if (touch) toggle.tapComposeInMainList() else toggle.clickComposeInMainList()
            assertThat(sources).hasCount(0)
        }
    }

    @Test
    @Tag("smoke")
    fun `airport flight board opens switches to distinct arrivals and closes`() = withFailureArtifact {
        exerciseAirportBoard(false,
            { captureEvidence("airport-board-wide", stable = true) },
            { captureEvidence("airport-board-radar-wide", stable = true) })
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone airport board and radar require explicit touch actions`() = withFailureArtifact {
        exerciseAirportBoard(true,
            { captureEvidence("airport-board-phone", stable = true) },
            { captureEvidence("airport-board-radar-phone", stable = true) })
    }

    private fun exerciseAirportBoard(touch: Boolean, boardEvidence: () -> Unit, radarEvidence: () -> Unit) {
        var airportId: String? = null
        var boardRequests = 0
        var radarRequests = 0
        var historyWrites = 0
        page.onRequest { request ->
            val path = java.net.URI.create(request.url()).path
            if (request.method() != "GET" && (path.startsWith("/api/v1/flights") ||
                    path.startsWith("/api/v1/imports/flights"))) historyWrites++
        }
        page.route("**/api/v1/airports/KRK") { route ->
            // The real profile contains capability only; no provider call or board payload until explicit entry.
            val response = route.fetch()
            assertTrue(response.ok(), "The seeded KRK profile must load")
            val profile = JsonParser.parseString(response.text()).asJsonObject
            airportId = profile.getAsJsonObject("airport").get("geoEntityId").asString
            assertTrue(!profile.has("flightBoard") || profile.get("flightBoard").isJsonNull)
            profile.addProperty("flightBoardAvailable", true)
            route.fulfill(Route.FulfillOptions()
                .setStatus(response.status())
                .setHeaders(response.headers().filterKeys {
                    it.lowercase() !in setOf("content-length", "content-encoding", "transfer-encoding")
                })
                .setContentType("application/json").setBody(profile.toString()))
        }
        val day = java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()
        page.route("**/api/v1/airports/KRK/board?**") { route ->
            if (route.request().method() != "GET") return@route route.resume()
            assertTrue(route.request().url().contains("airportId=${requireNotNull(airportId)}"))
            boardRequests++
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to webBaseUrl, "Access-Control-Allow-Credentials" to "true")).setBody(
                """{
                    "sourceCode":"Sample board","refreshedAt":"${java.time.Instant.now()}",
                    "delayIndex":{"level":"HIGH","disruptedPercentage":50,"disruptedFlights":1,"totalFlights":2,"averageDelayMinutes":25,"methodology":"Synthetic provider fixture"},
                    "departures":[{"flightNumber":"LO9001","status":"Delayed","delayMinutes":25,"estimatedTimeLocal":"${day}T09:25:00","direction":"DEPARTURE","otherAirportCode":"FRA","otherAirportName":"Frankfurt Airport","scheduledTimeLocal":"${day}T09:00:00"}],
                    "arrivals":[{"flightNumber":"LO9002","status":"Expected","direction":"ARRIVAL","otherAirportCode":"CDG","scheduledTimeLocal":"${day}T10:00:00"}]
                }""".trimIndent(),
            ))
        }
        page.route("**/api/v1/airports/board/radar?**") { route ->
            if (route.request().method() != "GET") return@route route.resume()
            radarRequests++
            // No departure identity is provided by these synthetic rows: the real backend resolves
            // the catalogue pair only and cannot call the paid provider. Add simulated telemetry
            // solely to the outbound response to exercise the actual visual and refresh behavior.
            assertTrue(!route.request().url().contains("departure="))
            assertTrue(!route.request().url().contains("automatic=true"))
            val response = route.fetch()
            assertTrue(response.ok())
            val radar = JsonParser.parseString(response.text()).asJsonObject
            if (route.request().url().contains("number=LO9001")) {
                radar.addProperty("status", "EnRoute")
                radar.addProperty("sourceCode", "Synthetic radar fixture")
                radar.addProperty("refreshedAt", java.time.Instant.now().toString())
                radar.addProperty("observedAt", java.time.Instant.now().minusSeconds(30).toString())
                radar.addProperty("latitude", 50.0)
                radar.addProperty("longitude", 12.0)
                radar.addProperty("automaticRefresh", false)
            }
            route.fulfill(Route.FulfillOptions().setStatus(response.status())
                .setHeaders(response.headers().filterKeys { it.lowercase() !in setOf("content-length", "content-encoding", "transfer-encoding") })
                .setContentType("application/json").setBody(radar.toString()))
        }
        fun activate(locator: Locator) {
            if (touch) locator.tapComposeInMainList(minimumStableMillis = 350L)
            else locator.clickComposeInMainList(minimumStableMillis = 350L)
        }
        fun activateDialog(locator: Locator) {
            if (touch) locator.tapCompose(bottomInset = 8.0, minimumStableMillis = 350L)
            else locator.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        assertThat(page.locator("#flight-history-total")).isVisible()
        assertEquals(0, boardRequests)
        assertEquals(0, radarRequests)
        page.openAirportTools()
        val search = page.locator("#airport-search")
        assertThat(search).isVisible()
        search.scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        activate(page.locator("#airport-result-KRK"))

        val board = page.locator("#airport-board-toggle")
        val row = page.locator("#airport-board-flight-0")
        val departure = row.filter(Locator.FilterOptions().setHasText("LO9001"))
        val arrival = row.filter(Locator.FilterOptions().setHasText("LO9002"))
        val arrivals = page.getByRole(com.microsoft.playwright.options.AriaRole.TAB, Page.GetByRoleOptions().setName("Arrivals"))
        revealBelow(board, frame = false)
        assertThat(board).isVisible()
        assertThat(arrivals).hasCount(0)
        assertEquals(0, boardRequests, "Collapsed airport profile must never request the board")
        assertEquals(0, radarRequests)

        activate(board)
        assertThat(departure).isVisible()
        assertThat(departure).containsText("Frankfurt Airport")
        assertThat(departure).containsText("FRA")
        assertThat(departure).containsText("+25 min")
        assertThat(arrival).hasCount(0)
        assertEquals(1, boardRequests)
        assertEquals(0, radarRequests)
        val info = page.locator("#airport-board-info")
        assertThat(page.locator("#airport-board-method")).hasCount(0)
        activate(info)
        assertThat(page.locator("#airport-board-method")).containsText("15 minutes")
        activate(info)
        fun inspectFlight(origin: String, destination: String, number: String, simulatedPosition: Boolean) {
            val result = page.waitForResponse({
                it.request().method() == "GET" && it.url().contains("/api/v1/airports/board/radar?") &&
                    it.url().contains("origin=$origin") && it.url().contains("destination=$destination") &&
                    it.url().contains("number=$number")
            }, { activate(page.locator("#airport-board-flight-0")) })
            assertTrue(result.ok(), "Flight radar should resolve both airports")
            val radar = page.locator("#airport-board-radar")
            assertThat(radar).isVisible()
            assertThat(page.locator("#flight-journey-map")).isVisible()
            if (simulatedPosition) {
                val before = radarRequests
                assertThat(radar).containsText("UTC")
                assertThat(radar).containsText("Synthetic radar fixture")
                radarEvidence()
                val refresh = radar.locator("#airport-radar-refresh")
                val content = radar.locator("#airport-radar-content")
                val close = radar.locator("#airport-radar-close")
                assertThat(refresh).isEnabled()
                val dialogBox = checkNotNull(radar.boundingBox())
                val bodyBox = checkNotNull(content.boundingBox())
                val refreshBox = checkNotNull(refresh.boundingBox())
                val closeBox = checkNotNull(close.boundingBox())
                assertTrue(refreshBox.width >= 48 && refreshBox.height >= 48 && closeBox.width >= 48 && closeBox.height >= 48)
                assertTrue(refreshBox.x >= dialogBox.x && refreshBox.x + refreshBox.width <= dialogBox.x + dialogBox.width + 1 &&
                    closeBox.y + closeBox.height <= bodyBox.y + 1 && bodyBox.y + bodyBox.height <= refreshBox.y + 1 &&
                    refreshBox.y + refreshBox.height <= dialogBox.y + dialogBox.height + 1,
                    "The real refresh and close actions must fit outside the scrolling radar content")
                val refreshed = try {
                    page.waitForResponse({
                        it.request().method() == "GET" && it.url().contains("/api/v1/airports/board/radar?") &&
                            it.url().contains("origin=$origin") && it.url().contains("destination=$destination") &&
                            it.url().contains("number=$number")
                    }, {
                        activateDialog(refresh)
                        assertTrue(pageErrors.isEmpty(), "A real radar refresh click must not crash the dialog layout")
                    })
                } catch (failure: Throwable) {
                    println("AIRPORT-RADAR refresh did not complete: requestsBefore=$before requestsAfter=$radarRequests")
                    throw failure
                }
                assertTrue(refreshed.ok(), "The explicit refresh must resolve the same flight")
                assertTrue(pageErrors.isEmpty(), "Radar refresh must complete without browser errors")
                assertThat(radar).containsText("Synthetic radar fixture")
                assertEquals(before + 1, radarRequests, "Only the explicit refresh requests another observation")
            }
            activateDialog(page.locator("#airport-radar-close"))
            assertThat(radar).hasCount(0)
        }
        inspectFlight("KRK", "FRA", "LO9001", simulatedPosition = true)
        activate(arrivals)
        assertThat(arrivals).hasAttribute("aria-selected", "true")
        assertThat(arrival).isVisible()
        assertThat(arrival).containsText("CDG")
        assertThat(departure).hasCount(0)
        assertEquals(1, boardRequests, "Switching tabs shares the single loaded board")
        inspectFlight("CDG", "KRK", "LO9002", simulatedPosition = false)
        arrival.scrollComposeInMainList(verticalInset = if (touch) 104.0 else 8.0)
        page.waitForCondition {
            val area = page.locator("#main-scroll-list").boundingBox() ?: return@waitForCondition false
            val bounds = arrival.boundingBox() ?: return@waitForCondition false
            val bottom = if (touch) page.locator("#navigation-flights").boundingBox()?.y
                ?: return@waitForCondition false else requireNotNull(page.viewportSize()).height.toDouble()
            bounds.height >= 48 && bounds.y >= area.y && bounds.y + bounds.height <= bottom - 8
        }
        boardEvidence()

        activate(board)
        assertThat(board).isVisible()
        assertThat(arrivals).hasCount(0)
        assertThat(arrival).hasCount(0)
        assertEquals(1, boardRequests)
        assertEquals(3, radarRequests)
        assertEquals(0, historyWrites, "Read-only radar must never create or change flight history")
    }

    @Test
    @Tag("smoke")
    fun `selected airport lists its most frequent direct connections with separate directions`() = withFailureArtifact {
        // The weather line calls the live Open-Meteo API from the browser; CI shares one address and gets rate-limited, so stub it.
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(
                Route.FulfillOptions().setStatus(200).setContentType("application/json")
                    .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                    .setBody("""{"current":{"temperature_2m":4.0,"wind_speed_10m":12.0,"weather_code":2,"is_day":1,"apparent_temperature":1.0,"wind_gusts_10m":22.0,"relative_humidity_2m":84}}""")
            )
        }
        seedManualFlight("LO3001", "KRK", "FRA", "2025-03-01T08:00", "2025-03-01T09:45")
        seedManualFlight("LO3002", "FRA", "KRK", "2025-03-05T10:00", "2025-03-05T11:45")
        seedManualFlight("LO3003", "KRK", "FRA", "2025-03-09T08:00", "2025-03-09T09:45")
        seedManualFlight("LO3004", "KRK", "CDG", "2025-03-12T08:00", "2025-03-12T10:30")
        page.navigate("$webBaseUrl/#/flights")
        // The history list can already contain seeded rows while its authoritative
        // availability is still LOADING. The header deliberately displays a dash
        // until the complete-history receipt arrives. Wait for the same readiness
        // contract as the other header interactions, then assert the exact total.
        page.waitForReadyFlightHistory(java.util.regex.Pattern.compile("^4 flights$"))
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.locator("#flight-history-total")
        ).hasText("4 flights")
        page.locator("[id^='flight-item-']").first().waitFor()
        page.openAirportTools()
        assertEquals(0, page.locator("#origin-airport-field").count(), "Airport tools must not open the flight editor")
        val searchField = page.locator("#airport-search")
        revealBelow(searchField, frame = false)
        // The finder is inside the main list. Frame and activate its actual
        // controls there; generic canvas framing can land on a recent flight row.
        searchField.clickComposeInMainList()
        assertTrue(page.url().endsWith("#/flights"), "Focusing airport search must not open a flight")
        // Wait for the browser text target after the real pointer click; a single frame
        // does not guarantee that Compose has installed its canvas keyboard bridge.
        page.waitForCondition {
            page.evaluate(
                """() => {
                    let target = document.activeElement;
                    while (target?.shadowRoot?.activeElement) target = target.shadowRoot.activeElement;
                    return Boolean(target?.isContentEditable ||
                        target?.matches('input:not([readonly]):not([disabled]), textarea:not([readonly]):not([disabled])'));
                }""".trimIndent(),
            ) == true
        }
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().contains("/api/v1/airports/directory?") &&
                it.url().substringAfter('?').split('&').contains("query=EPKK") },
            {
                // The focused visuals can arrive before the browser text bridge accepts input.
                // Keep the response listener armed, but retry only the real pointer/key gesture
                // while this exact field has not acknowledged the query.
                for (attempt in 1..3) {
                    if (searchField.textContent()?.trim() == "EPKK") break
                    if (attempt > 1) searchField.clickComposeInMainList()
                    page.evaluate("() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))")
                    if (searchField.textContent().orEmpty().trim().isNotEmpty()) {
                        page.keyboard().press("Control+A")
                        page.keyboard().press("Backspace")
                    }
                    page.keyboard().type("EPKK")
                    val accepted = runCatching {
                        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(searchField).hasText(
                            "EPKK", com.microsoft.playwright.assertions.LocatorAssertions.HasTextOptions().setTimeout(2000.0),
                        )
                    }.isSuccess
                    if (accepted) break
                }
                com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(searchField).hasText("EPKK")
            },
        )
        assertTrue(response.ok(), "Airport search must return a successful response for EPKK")
        val result = page.locator("#airport-result-KRK")
        // The finder is already framed. The directory response precedes Compose
        // mounting its first result, so a speculative reveal wheel can still
        // displace KRK by 400 px after the old click coordinates are measured.
        result.waitFor()
        result.clickComposeInMainList(minimumStableMillis = 350L)

        val passport = page.locator("#airport-passport")
        passport.waitFor()
        val header = page.locator("#airport-passport-header")
        val visits = page.locator("#airport-passport-visits")
        val strip = page.locator("#airport-passport-strip")
        val left = page.locator("#airport-passport-left")
        val content = page.locator("#airport-passport-content")
        val right = page.locator("#airport-passport-right")
        val details = page.locator("#airport-passport-details")
        revealBelow(strip)
        page.locator("#airport-passport-weather").waitFor()
        page.locator("#airport-local-time").waitFor()
        page.getByText("4°C", Page.GetByTextOptions().setExact(false)).waitFor()
        assertEquals(0, strip.getByText("12 km/h", Locator.GetByTextOptions().setExact(false)).count())
        visits.waitFor(Locator.WaitForOptions().setTimeout(100_000.0))
        assertEquals(0, details.getByText("Europe/Warsaw").count())
        assertEquals(0, details.getByText("Active", Locator.GetByTextOptions().setExact(true)).count())
        assertEquals(0, page.locator("#airport-passenger-statistics").count())
        assertEquals(0, page.locator("#airport-search").count())
        val weatherPrivacy = details.locator("#airport-passport-weather-privacy")
        assertEquals(0, weatherPrivacy.count())
        page.waitForCondition {
            val headerBounds = header.boundingBox()
            val visitBounds = visits.boundingBox()
            val stripBounds = strip.boundingBox()
            val leftBounds = left.boundingBox()
            val contentBounds = content.boundingBox()
            val rightBounds = right.boundingBox()
            val detailsBounds = details.boundingBox()
            headerBounds != null && visitBounds != null && stripBounds != null && leftBounds != null &&
                contentBounds != null && detailsBounds != null && rightBounds != null &&
                leftBounds.width > rightBounds.width &&
                rightBounds.x >= leftBounds.x + leftBounds.width &&
                rightBounds.x + rightBounds.width <= contentBounds.x + contentBounds.width + 2 &&
                kotlin.math.abs(headerBounds.x - visitBounds.x) <= 2 &&
                kotlin.math.abs(rightBounds.x - stripBounds.x) <= 2 &&
                kotlin.math.abs(headerBounds.y - stripBounds.y) <= 2 &&
                detailsBounds.y >= maxOf(leftBounds.y + leftBounds.height, rightBounds.y + rightBounds.height) - 1
        }
        assertThat(page.locator("#airport-passport-unrated")).containsText("Not rated yet")
        captureEvidence("airport-card-wide")
        if (evidenceRequested("airport-weather-wide")) {
            revealBelow(strip)
            captureEvidence("airport-weather-wide")
        }

        if (evidenceRequested("airport-details-wide")) {
            val wideDetailsToggle = page.locator("#airport-passport-details-toggle")
            revealBelow(wideDetailsToggle)
            wideDetailsToggle.clickCompose()
            val widePassengers = page.locator("#airport-passenger-statistics")
            revealBelow(widePassengers)
            assertThat(widePassengers).containsText("Annual passengers")
            assertThat(weatherPrivacy).isVisible()
            captureEvidence("airport-details-wide")
            revealBelow(wideDetailsToggle)
            wideDetailsToggle.clickCompose()
            assertThat(widePassengers).hasCount(0)
        }

        val viewport = requireNotNull(page.viewportSize())
        page.setViewportSize(390, 844)
        // Browser viewport changes before Compose replaces its desktop semantics.
        // Observe the actual phone list, dock and passport in one display frame;
        // never admit a stable-looking rectangle from the retired desktop layout.
        val phoneNodes = page.locator(
            "#airport-passport, #main-scroll-list, #main-bottom-navigation, #airport-passport-header, " +
                "#airport-passport-visits, #airport-passport-strip, #airport-passport-right",
        )
        fun phoneLayout(): List<Double>? {
            val raw = phoneNodes.evaluateAll("""nodes => new Promise(resolve => requestAnimationFrame(() => {
                const ids = ['airport-passport', 'main-scroll-list', 'main-bottom-navigation',
                    'airport-passport-header', 'airport-passport-visits', 'airport-passport-strip'];
                const boxes = ids.map(id => {
                    const one = nodes.filter(n => n.id === id && n.isConnected && n.getClientRects().length &&
                        getComputedStyle(n).visibility === 'visible');
                    return one.length === 1 ? one[0].getBoundingClientRect() : null;
                });
                if (innerWidth !== 390 || innerHeight !== 844 ||
                    nodes.some(n => n.id === 'airport-passport-right' && n.isConnected) ||
                    boxes.some(b => !b || b.width <= 0 || b.height <= 0 ||
                        b.x < -1 || b.right > innerWidth + 1)) {
                    resolve([]);
                    return;
                }
                const pane = boxes[1], nav = boxes[2];
                if (pane.y < -1 || pane.bottom > innerHeight + 1 ||
                    nav.y < 0 || nav.bottom > innerHeight + 1 || nav.width < innerWidth - 2) {
                    resolve([]);
                    return;
                }
                resolve(boxes.flatMap(b => [b.x, b.y, b.width, b.height]));
            }))""") as? List<*> ?: return null
            return raw.map { (it as? Number)?.toDouble()?.takeIf(Double::isFinite) ?: return null }
                .takeIf { it.size == 24 }
        }
        var phoneDockTop = 0.0
        page.waitForCondition {
            val layout = phoneLayout() ?: return@waitForCondition false
            phoneDockTop = layout[9]
            true
        }
        // Leave room for rounding on both edges and use the ACTUAL fixed dock, not
        // the old desktop list height. Real gutter wheel only if scrolling is needed.
        passport.scrollComposeInMainList(
            verticalInset = 4.0,
            browserBottomInset = 844.0 - phoneDockTop,
            minimumStableMillis = 350L,
            gutterOnly = true,
        )
        var priorPhoneLayout: List<Double>? = null
        var stablePhoneSince = 0L
        page.waitForCondition {
            val frame = phoneLayout() ?: run {
                priorPhoneLayout = null
                return@waitForCondition false
            }
            data class Bounds(val x: Double, val y: Double, val width: Double, val height: Double) {
                val bottom get() = y + height
            }
            fun bounds(i: Int) = Bounds(frame[i], frame[i + 1], frame[i + 2], frame[i + 3])
            val phonePassport = bounds(0)
            val phoneList = bounds(4)
            val phoneNav = bounds(8)
            val headerBounds = bounds(12)
            val visitBounds = bounds(16)
            val stripBounds = bounds(20)
            // Preserve the full passport above the actual dock and the original
            // compact single-column header/visits/weather geometry requirements.
            val complete = phonePassport.y >= phoneList.y &&
                phonePassport.bottom <= minOf(phoneList.bottom, phoneNav.y) &&
                headerBounds.y >= 0 && stripBounds.bottom <= 844.0 - 88 &&
                headerBounds.height / 844.0 <= 0.30 &&
                visitBounds.y >= headerBounds.bottom - 1 &&
                stripBounds.y >= visitBounds.bottom - 1 &&
                kotlin.math.abs(headerBounds.x - stripBounds.x) <= 2
            if (!complete) {
                priorPhoneLayout = null
                return@waitForCondition false
            }
            val previous = priorPhoneLayout
            if (previous == null || frame.indices.any { kotlin.math.abs(frame[it] - previous[it]) >= 1.0 }) {
                stablePhoneSince = System.nanoTime()
            }
            priorPhoneLayout = frame
            System.nanoTime() - stablePhoneSince >= 350_000_000L
        }
        captureEvidence("airport-card-phone")

        val detailsToggle = page.locator("#airport-passport-details-toggle")
        revealBelow(detailsToggle, frame = false)
        detailsToggle.clickComposeInMainList()
        assertThat(details.locator("#airport-weather-humidity")).containsText("84%")
        assertThat(details.locator("#airport-weather-gusts")).containsText("22 km/h")
        details.getByText("12 km/h", Locator.GetByTextOptions().setExact(false)).waitFor()
        details.getByText("Europe/Warsaw").waitFor()
        details.getByText("Active", Locator.GetByTextOptions().setExact(true)).waitFor()
        details.getByText("Location: 50.078, 19.785", Locator.GetByTextOptions().setExact(true)).waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#airport-passenger-statistics")).hasCount(1)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(weatherPrivacy)
            .hasText("Only this airport's public coordinates are sent to Open-Meteo.")
        if (evidenceRequested("airport-verified-phone")) {
            val passengers = page.locator("#airport-passenger-statistics")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(passengers).containsText("Annual passengers")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#airport-rarity-estimated-KRK")).hasCount(0)
            passengers.scrollComposeInMainList(verticalInset = 104.0)
            captureEvidence("airport-verified-phone")
            revealBelow(detailsToggle)
        }
        if (evidenceRequested("airport-weather-phone")) {
            // Frame the live weather and clock after opening details; do not capture
            // the collapsed passport a second time with weather under the navigation bar.
            strip.scrollComposeInMainList(verticalInset = 104.0)
            assertThat(strip.getByText("4°C", Locator.GetByTextOptions().setExact(false))).isVisible()
            assertThat(strip.locator("#airport-local-time")).isVisible()
            page.waitForCondition {
                val weatherBounds = strip.boundingBox() ?: return@waitForCondition false
                val navBounds = page.locator("#navigation-flights").boundingBox()
                    ?: return@waitForCondition false
                weatherBounds.y >= 0 && weatherBounds.y + weatherBounds.height <= navBounds.y - 8
            }
            captureEvidence("airport-weather-phone", stable = true)
        }
        revealBelow(detailsToggle, frame = false)
        // The mobile canvas can still be settling after detail rows mount.
        // Frame the actual collapse chevron, not the selectable middle label.
        detailsToggle.clickComposeInMainList(horizontalFraction = 0.92, browserBottomInset = 88.0, minimumStableMillis = 350L)
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(weatherPrivacy).hasCount(0)
        assertEquals(0, page.locator("#airport-passenger-statistics").count())

        page.setViewportSize(viewport.width, viewport.height)

        val connections = page.locator("#airport-connections")
        page.mouse().move(720.0, 500.0)
        repeat(24) {
            if (connections.count() == 0) {
                page.mouse().wheel(0.0, 400.0)
                bestEffortCapture {
                    page.waitForCondition({ connections.count() > 0 }, Page.WaitForConditionOptions().setTimeout(400.0))
                }
            }
        }
        connections.waitFor()
        val fra = page.locator("#airport-connection-FRA")
        val cdg = page.locator("#airport-connection-CDG")
        fra.waitFor()
        cdg.waitFor()
        if (evidenceRequested("airport-connections-wide")) {
            connections.scrollComposeIntoView()
            captureEvidence("airport-connections-wide")
        }
        if (evidenceRequested("airport-connections-phone")) {
            page.setViewportSize(390, 844)
            connections.waitFor()
            connections.scrollComposeIntoView(bottomInset = 112.0)
            val mainList = page.locator("#main-scroll-list")
            val navigation = page.locator("#navigation-flights")
            page.waitForCondition {
                val frame = mainList.boundingBox() ?: return@waitForCondition false
                val nav = navigation.boundingBox() ?: return@waitForCondition false
                val first = fra.boundingBox() ?: return@waitForCondition false
                val second = cdg.boundingBox() ?: return@waitForCondition false
                val bottom = minOf(frame.y + frame.height, nav.y)
                listOf(first, second).all { row ->
                    row.height > 0 && row.y >= frame.y - 1 && row.y + row.height <= bottom + 1
                }
            }
            captureEvidence("airport-connections-phone")
        }

        // Opening departures leaves the Passport, so check the connections above first.
        page.setViewportSize(390, 844)
        val takeoffChip = page.locator("#airport-passport-visit-takeoff")
        revealBelow(takeoffChip)
        takeoffChip.clickComposeInMainList()
        val filteredFlights = page.locator("[id^='flight-item-']")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            page.getByText("Flights shown: 3 / 4", Page.GetByTextOptions().setExact(true))
        ).isVisible()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(filteredFlights).hasCount(3)
        for (flightNumber in listOf("LO3001", "LO3003", "LO3004")) {
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
                filteredFlights.filter(Locator.FilterOptions().setHasText(flightNumber))
            ).isVisible()
        }
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(
            filteredFlights.filter(Locator.FilterOptions().setHasText("LO3002"))
        ).hasCount(0)
    }
}

/** A filled primary Save button has a broad solid interior; card chrome and labels do not. */
internal fun isManualSaveButtonPaint(image: java.awt.image.BufferedImage): Boolean {
    if (image.width < 40 || image.height < 30) return false
    var matched = 0
    var total = 0
    for (y in image.height / 4 until image.height * 3 / 4 step 2) {
        for (x in image.width / 5 until image.width * 4 / 5 step 2) {
            val rgb = image.getRGB(x, y)
            val red = (rgb ushr 16) and 255
            val green = (rgb ushr 8) and 255
            val blue = rgb and 255
            if (kotlin.math.abs(red - 135) <= 8 && kotlin.math.abs(green - 156) <= 8 &&
                kotlin.math.abs(blue - 243) <= 8) matched++
            total++
        }
    }
    return total > 0 && matched * 100 >= total * 60
}
