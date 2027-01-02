package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.AriaRole
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.regex.Pattern

/** Screenshots and interaction checks for recovery states, not just loaded lists. */
class FlightRecoveryWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `Overview replaces catalogue loading with settled empty airport sets`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        // Holding the catalogue can also delay the empty-account chooser. A real
        // country visit keeps Overview open without contributing any airport.
        enableManualCountryMarking()
        val countries = httpClient.send(backendRequest("/api/v1/countries").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, countries.statusCode())
        val italy = JsonParser.parseString(countries.body()).asJsonObject.getAsJsonArray("countries")
            .first { it.asJsonObject.get("isoAlpha2")?.takeIf { code -> code.isJsonPrimitive }?.asString == "IT" }.asJsonObject.get("geoEntityId").asString
        val visit = httpClient.send(
            backendRequest("/api/v1/visits").header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"geoEntityId":"$italy","precision":"UNKNOWN"}""")).build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(201, visit.statusCode(), visit.body())
        val snapshotPath = "**/api/v1/airports/snapshot"
        var pending: Route? = null
        page.route(snapshotPath) { route -> pending = route }
        try {
            page.navigate("$webBaseUrl/#/overview")
            val loading = page.getByText("Airport sets appear once the offline catalogue loads.", com.microsoft.playwright.Page.GetByTextOptions().setExact(true))
            val empty = page.getByText("Standout airports from your travels will appear here.", com.microsoft.playwright.Page.GetByTextOptions().setExact(true))
            page.waitForCondition { pending != null }
            // Overview's lazy sections only compose near the canvas viewport. Scroll
            // the outer list gutter, not the interactive atlas or the DOM overlay.
            revealAirportSetCopy(loading)
            assertThat(loading).isVisible()
            assertThat(empty).hasCount(0)

            val route = checkNotNull(pending)
            val response = route.fetch()
            assertEquals(200, response.status(), "The real airport fixture must load before testing its empty sets")
            val snapshot = com.google.gson.JsonParser.parseString(response.text()).asJsonObject
            // The E2E backend intentionally serves a small airport fixture, not the
            // worldwide catalogue. Keep KRK and model a *synthetic* complete edition
            // locally so this scenario can verify the settled-empty state without
            // confusing a partial catalogue with zero visits. No production rows change.
            val krakow = snapshot.getAsJsonArray("airports").map { it.asJsonObject }
                .single { it.get("iataCode").asString == "KRK" && it.get("lifecycleStatus").asString == "ACTIVE" }
            krakow.remove("annualPassengers")
            krakow.remove("passengersYear")
            krakow.add("aviationTraits", com.google.gson.JsonArray())
            krakow.addProperty("isVaulted", false)
            val edition = setOf("BRR", "CVU", "DCY", "GIB", "HGL", "IXL", "LDH", "LUA", "LZY", "MAU", "SAB", "SBH", "SVJ", "TEX")
            val verified = com.google.gson.JsonArray().apply { add(krakow) }
            for (code in edition) {
                val entry = com.google.gson.JsonObject().apply {
                    addProperty("geoEntityId", java.util.UUID.nameUUIDFromBytes("EMPTY-CROWN-FIXTURE:$code".toByteArray()).toString())
                    addProperty("iataCode", code)
                    addProperty("name", "Synthetic Crown fixture $code")
                    addProperty("lifecycleStatus", "ACTIVE")
                    add("aviationTraits", com.google.gson.JsonArray())
                }
                verified.add(entry)
            }
            snapshot.add("airports", verified)
            snapshot.addProperty("publishedScoresAvailable", false)
            snapshot.addProperty("version", "overview-no-sets")
            val headers = response.headers().filterKeys {
                it.lowercase() !in setOf("etag", "content-length", "content-encoding")
            }
            route.fulfill(Route.FulfillOptions().setResponse(response).setHeaders(headers).setBody(snapshot.toString()))
            pending = null

            empty.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
            assertThat(loading).hasCount(0)
            revealAirportSetCopy(empty)
            captureEvidence("airport-sets-empty-wide", stable = true)

            page.setViewportSize(390, 844)
            // Reserve room for both the fixed Add to history action and the bottom navigation.
            val phoneObstructionInset = 180.0
            revealAirportSetCopy(empty, phoneObstructionInset)
            assertThat(empty).isVisible()
            val phoneCopy = checkNotNull(empty.boundingBox())
            val phoneViewport = checkNotNull(page.viewportSize())
            assertTrue(phoneCopy.y >= 0.0 && phoneCopy.y + phoneCopy.height <= phoneViewport.height - phoneObstructionInset,
                "The settled copy must be fully above the phone action bar")
            captureEvidence("airport-sets-empty-phone", stable = true)
        } finally {
            pending?.resume()
            page.unroute(snapshotPath)
        }
    }

    /** Reveal the actual lazy overview band without waiting on a detached semantics child. */
    private fun revealAirportSetCopy(copy: Locator, bottomInset: Double = 0.0) {
        data class Box(val x: Double, val y: Double, val width: Double, val height: Double) {
            val right get() = x + width
            val bottom get() = y + height
            fun same(other: Box) = listOf(x-other.x, y-other.y, width-other.width, height-other.height)
                .all { kotlin.math.abs(it) < 1.0 }
        }
        val paneId = "main-scroll-list"
        val bandId = "overview-band-world-sets"
        // Both anchors follow the airport band in the real Overview list.
        val laterIds = listOf("overview-monthly-chart", "overview-progress-visits")
        val anchorIds = listOf(paneId, bandId) + laterIds
        val nodes = page.locator(anchorIds.joinToString(",") { "#$it" }).or(copy)
        var previous: Map<String, Box>? = null
        var stableSince = 0L
        var lastWheel = 0L
        var steps = 0
        var diagnostic = "unavailable"
        fun frame(): Map<String, Box> {
            val raw = nodes.evaluateAll("""(nodes, anchors) => {
                const result = {};
                for (const n of nodes) {
                    if (!n.isConnected || !n.getClientRects().length) continue;
                    let hidden = false;
                    for (let p=n; p; p=p.parentElement ?? p.getRootNode()?.host ?? null) {
                        const css=getComputedStyle(p);
                        if (p.matches('[inert],[hidden],[aria-hidden=true]') || css.display==='none' || css.visibility!=='visible') { hidden=true; break; }
                    }
                    if (hidden) continue;
                    const key=anchors.includes(n.id) ? n.id : 'copy';
                    if (Object.hasOwn(result,key)) return {};
                    const r=n.getBoundingClientRect();
                    if (r.width>0 && r.height>0 && [r.x,r.y,r.width,r.height].every(Number.isFinite)) result[key]=[r.x,r.y,r.width,r.height];
                }
                return result;
            }""", anchorIds) as Map<*, *>
            return raw.mapNotNull { (key, value) ->
                val b = (value as? List<*>)?.mapNotNull { (it as? Number)?.toDouble() } ?: return@mapNotNull null
                if (key !is String || b.size != 4) null else key to Box(b[0], b[1], b[2], b[3])
            }.toMap()
        }
        page.waitForCondition({
            val geometry = frame()
            val pane = geometry[paneId] ?: run { previous = null; return@waitForCondition false }
            val now = System.nanoTime()
            val old = previous
            if (old == null || old.keys != geometry.keys || geometry.any { (id, box) -> !box.same(old.getValue(id)) }) {
                previous = geometry
                stableSince = now
                return@waitForCondition false
            }
            val top = pane.y + 8.0
            val bottom = minOf(pane.bottom - 8.0, requireNotNull(page.viewportSize()).height - bottomInset)
            val target = geometry["copy"]
            val band = geometry[bandId]
            val middle = (top + bottom) / 2.0
            fun intersects(b: Box) = b.y < bottom && b.bottom > top
            fun inside(b: Box) = b.x >= pane.x && b.right <= pane.right && b.y >= top && b.bottom <= bottom
            val laterVisible = laterIds.any { id -> geometry[id]?.let(::intersects) == true }
            diagnostic = "target=$target band=$band laterVisible=$laterVisible pane=$pane usable=$top..$bottom"
            if (now - stableSince < 350_000_000L) return@waitForCondition false
            if (target != null && inside(target)) return@waitForCondition true
            // A fully framed band may have replaced its loading text but not yet
            // exported the new semantics child. Wait rather than scrolling past it.
            if (band != null && inside(band) && target == null) return@waitForCondition false
            if (now - lastWheel < 650_000_000L) return@waitForCondition false
            check(steps++ < 35) { "Airport set copy did not settle: $diagnostic" }
            val step = pane.height * 0.30
            val delta = when {
                laterVisible && (band == null || band.bottom <= top || target == null || target.y >= bottom) -> -step
                target != null -> (target.y + target.height / 2 - middle).coerceIn(-step, step)
                band != null -> (band.y + band.height / 2 - middle).coerceIn(-step, step)
                else -> step
            }
            page.mouse().move(pane.x + 8.0, middle)
            page.mouse().wheel(0.0, delta)
            lastWheel = now
            previous = null
            false
        }, Page.WaitForConditionOptions().setTimeout(15_000.0))
        assertThat(copy).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `Discovery Inbox shows the loaded ghost miniature for a nearby wonder`() = withFailureArtifact {
        // Use the canonical bundled Matterhorn asset; verify a loaded drawing, not the fallback category emblem.
        page.route(Pattern.compile("""/api/v1/flights/discovery-prompts(?:\?.*)?$""")) { route ->
            route.fulfill(Route.FulfillOptions()
                .setContentType("application/json")
                .setBody("""
                    {"prompts":[{
                        "key":"NEARBY_WONDER|fixture-matterhorn",
                        "kind":"NEARBY_WONDER",
                        "flightId":"00000000-0000-0000-0000-000000000001",
                        "sightId":"00000000-0000-0000-0000-000000000002",
                        "sightCategory":"MOUNTAIN",
                        "args":["Matterhorn","GVA","72","4080"],
                        "artKey":"sight-matterhorn"
                    }]}
                """.trimIndent()))
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-csv-open-quality-inbox").getByRole(AriaRole.BUTTON).clickComposeInMainList()

        val dialog = page.locator("#flight-quality-inbox-dialog")
        val prompt = dialog.locator("#discovery-prompt-nearby_wonder")
        val miniature = prompt.locator("#discovery-prompt-art-ready-ghost")
        miniature.waitFor()
        assertTrue(prompt.innerText().contains("Matterhorn"))
        assertTrue(miniature.evaluate("""
            element => {
                const b = element.getBoundingClientRect();
                return b.width > 0 && b.height > 0 && b.top >= 0 && b.bottom <= window.innerHeight;
            }
        """.trimIndent()) as Boolean, "The loaded miniature must be inside the actual captured viewport")
        captureEvidence("discovery-inbox-miniature-wide-dark", stable = true)
        dialog.locator("#quality-inbox-close").clickCompose()
        dialog.waitFor(hidden())
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `partial phone history keeps saved flights readable and recovers after retry`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        allowExpectedConflictConsoleError = true
        var unavailable = true
        page.route("**/api/v1/flights/date-only") { route ->
            if (unavailable) route.problem("The date-only history could not be loaded.") else route.resume()
        }
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("History may be incomplete").waitFor()
        page.locator("[id^='flight-item-']").first().waitFor()
        assertEquals("—", page.locator("#flight-history-total").textContent()?.trim())
        captureEvidence("flight-history-partial-phone")

        val timed = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/flights") },
            {
                val recovered = page.waitForResponse(
                    { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/flights/date-only") },
                    {
                        unavailable = false
                        page.locator("#flight-history-retry").clickCompose()
                    },
                )
                assertTrue(recovered.ok(), "Retry must reload the missing date-only source successfully")
                assertTrue(JsonParser.parseString(recovered.text()).asJsonArray.isEmpty,
                    "The known empty historical response must not be confused with missing history")
            },
        )
        assertTrue(timed.ok(), "Retry must retain the successful timed source as well")
        page.locator("#flight-history-availability").waitFor(hidden())
        assertEquals("1 flight", page.locator("#flight-history-total").textContent()?.trim())
        page.locator("[id^='flight-item-']").first().waitFor()
    }

    @Test
    @Tag("smoke")
    fun `mounted wide history settles when the empty date-only source returns unchanged rows`() = withFailureArtifact {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("LH1364", "FRA", "KRK", "2020-05-01T17:40", "2020-05-01T19:20")
        val datePath = "**/api/v1/flights/date-only"
        var pending: Route? = null
        page.route(datePath) { route -> pending = route }
        try {
            page.navigate("$webBaseUrl/#/flights")
            page.waitForCondition { pending != null }
            val availability = page.locator("#flight-history-availability")
            val total = page.locator("#flight-history-total")
            val rows = page.locator("[id^='flight-item-']")
            assertThat(rows).hasCount(2)
            assertThat(availability).isVisible()
            assertThat(total).hasText("—")
            val request = checkNotNull(pending)
            val response = page.waitForResponse(
                { it.url().substringBefore('?').endsWith("/api/v1/flights/date-only") && it.request().method() == "GET" },
                { request.resume(); pending = null },
            )
            assertTrue(response.ok(), "The real date-only source must succeed")
            assertTrue(JsonParser.parseString(response.text()).asJsonArray.isEmpty)
            // No reload, navigation, input or new row count may be needed to remove the spinner.
            page.waitForReadyFlightHistory(Pattern.compile("2 flights"))
            assertThat(rows).hasCount(2)
        } finally {
            pending?.resume()
            page.unroute(datePath)
        }
    }

    @Test
    @Tag("smoke")
    fun `unavailable wide history is not shown as an empty history`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        var unavailable = true
        for (endpoint in listOf("flights", "flights/date-only")) {
            page.route("**/api/v1/$endpoint") { route ->
                if (unavailable && route.request().method() == "GET") {
                    route.problem("The flight history could not be loaded.")
                } else route.resume()
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.getByText("Flight history unavailable").waitFor()
        assertEquals("—", page.locator("#flight-history-total").textContent()?.trim())
        assertEquals(0, page.locator("#flight-history-empty").count())
        assertRecoveryTone(quiet = true)
        captureEvidence("flight-history-unavailable-wide")

        val timed = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/flights") },
            {
                val dateOnly = page.waitForResponse(
                    { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/flights/date-only") },
                    {
                        unavailable = false
                        page.locator("#flight-history-retry").clickCompose()
                    },
                )
                assertTrue(dateOnly.ok(), "Retry must reload the date-only source")
            },
        )
        assertTrue(timed.ok(), "Retry must reload the timed source before showing empty history")
        page.locator("#flight-history-empty").waitFor()
        assertEquals("0 flights", page.locator("#flight-history-total").textContent()?.trim())
    }

    @Test
    @Tag("smoke")
    fun `CSV preview waits for the cached batch restore to finish`() = withFailureArtifact {
        val firstCsv = "flight,origin,destination"
        val nextCsv = "flight,origin,destination,date"
        var restore: Route? = null
        var previews = 0
        page.route("**/api/v1/imports/flights/csv/preview") { route ->
            previews++
            if (previews == 2) {
                val body = JsonParser.parseString(requireNotNull(route.request().postData())).asJsonObject
                assertEquals(nextCsv, body.get("csvText").asString)
            }
            route.preview("review-batch-$previews")
        }
        page.route("**/api/v1/imports/flights/csv/review-batch-1") { route -> restore = route }

        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.fillCompose("CSV content", firstCsv)
        val preview = page.locator("#flight-csv-preview")
        preview.clickComposeInMainList()
        page.locator("#flight-csv-new").waitFor()
        page.locator("#flight-import-back").clickComposeInMainList()
        page.openFlightImport()
        page.waitForCondition { restore != null }

        page.fillCompose("CSV content", nextCsv)
        page.locator("#flight-csv-loading").waitFor()
        assertTrue(preview.isDisabled, "A new upload cannot run concurrently with batch restoration")
        assertEquals(1, previews)
        // Editing and clearing must still count as a new draft, even though its text is empty.
        page.fillCompose("CSV content", "", inMainList = true)
        requireNotNull(restore).fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
            .setBody("""{"batchId":"review-batch-1","status":"PREVIEWED",
                "rows":[{"rowNumber":2,"originalRow":"SYNTH","state":"READY"}]}"""))

        page.locator("#flight-csv-loading").waitFor(hidden())
        assertThat(page.locator("#flight-csv-new")).hasCount(0)
        page.fillCompose("CSV content", nextCsv, inMainList = true)
        preview.clickComposeInMainList()
        page.waitForCondition { previews == 2 }
        page.locator("#flight-csv-loading").waitFor(hidden())
        page.locator("#flight-csv-new").waitFor()
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `flight import exposes CSV help and opens manual entry on a phone`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-import-pick-file").waitFor()
        val viewport = requireNotNull(page.viewportSize())
        for (tag in listOf("flight-import-back", "flight-import-pick-file")) {
            val box = requireNotNull(page.locator("#$tag").boundingBox())
            assertTrue(box.y >= 0.0 && box.y + box.height <= viewport.height.toDouble(),
                "$tag must be fully visible without scrolling on a phone")
        }
        captureEvidence("flight-import-hub-phone")
        val guide = page.locator("#flight-csv-format")
        val columns = page.getByText("Template columns:")
        assertThat(columns).hasCount(0)
        guide.clickComposeInMainList()
        assertThat(columns).isVisible()
        guide.clickComposeInMainList()
        assertThat(columns).hasCount(0)
        page.locator("#flight-route-manual").clickComposeInMainList()
        page.waitForCondition { page.url().endsWith("#/flights") }
        page.locator("#flight-origin-focus-ready").waitFor()
        page.keyboard().insertText("KRK")
        assertThat(page.locator("#origin-airport-field")).containsText("KRK")
    }

    @Test
    @Tag("smoke")
    fun `wide flight import shows equal method cards and builds a multi-leg route`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-import-pick-file").waitFor()
        val csvInput = requireNotNull(page.locator("#flight-csv-input").boundingBox())
        val routeInput = requireNotNull(page.locator("#flight-route-input").boundingBox())
        assertTrue(csvInput.x + csvInput.width < routeInput.x, "CSV and route panels must sit side by side on wide screens")
        captureEvidence("flight-import-hub-wide")
        page.fillCompose("Flight import", "KRK-WAW-TPE", testTagOverride = "flight-route-input")
        page.locator("#flight-route-build").clickComposeInMainList()
        page.locator("#flight-route-leg-0-date").waitFor()
        page.locator("#flight-route-leg-1-date").waitFor()
        page.locator("#flight-route-review").scrollComposeInMainList(minimumStableMillis = 350L)
        assertTrue(page.locator("#flight-route-review").isDisabled)
        captureEvidence("flight-import-route-wide")
        // Both independently edited panes must survive a responsive breakpoint change.
        page.fillCompose("CSV content", "resize-draft", inMainList = true)
        page.setViewportSize(390, 844)
        assertThat(page.locator("#flight-csv-input")).hasText("resize-draft")
        assertThat(page.locator("#flight-route-input")).hasText("KRK-WAW-TPE")
        assertThat(page.locator("#flight-route-leg-0-date")).hasCount(1)
        assertThat(page.locator("#flight-route-leg-1-date")).hasCount(1)
        assertTrue(page.locator("#flight-route-review").isDisabled)
    }

    @Test
    @Tag("smoke")
    fun `wide CSV preview retry keeps the original input and support code`() = withFailureArtifact {
        val requests = openFailedImport("csv", "date,flight_number,origin,destination")
        val preview = requireNotNull(page.locator("#flight-csv-preview").boundingBox())
        val recovery = requireNotNull(page.locator("#screen-state-retry").boundingBox())
        val routeInput = requireNotNull(page.locator("#flight-route-input").boundingBox())
        assertTrue(preview.y + preview.height <= recovery.y && recovery.x + recovery.width <= routeInput.x &&
            preview.x >= recovery.x && preview.x + preview.width <= recovery.x + recovery.width,
            "CSV recovery must stay below Preview CSV in the left column, clear of the route form")
        assertRecoveryTone(quiet = true)
        captureEvidence("flight-csv-retry-wide")
        retryImport("csv", requests)
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone ICS preview retry shows the support code and keeps the original input`() = withFailureArtifact {
        val requests = openFailedImport("ics", "BEGIN:VCALENDAR")
        assertCompactSupportActions("flight-ics-retry")
        assertRecoveryTone(quiet = true)
        captureEvidence("flight-ics-retry-phone")
        retryImport("ics", requests)
    }

    @Test
    @Tag("smoke")
    @Tag("touch")
    fun `support copy reports denied browser clipboard access and lets the user retry`() = withFailureArtifact {
        openFailedImport("csv", "date,flight_number,origin,destination")
        context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
        page.evaluate("() => navigator.clipboard.writeText('unchanged')")
        try {
            page.evaluate("""
                () => {
                    window.testSupportCopy = { attempts: 0 };
                    navigator.clipboard.writeText = () => {
                        window.testSupportCopy.attempts++;
                        return new Promise((resolve, reject) => {
                            window.testSupportCopy.deny = () => reject(new DOMException('Denied', 'NotAllowedError'));
                        });
                    };
                }
            """.trimIndent())
            val copy = page.locator("#error-banner-support-code")
            val status = page.locator("#error-banner-copy-status")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).hasAttribute("role", "button")
            holdCopyCode(copy)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).isDisabled()
            holdCopyCode(copy)
            assertEquals(1, (page.evaluate("() => window.testSupportCopy.attempts") as Number).toInt())
            page.evaluate("() => { window.testSupportCopy.deny(); }")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(status).hasText("Couldn’t copy code")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(status).hasAttribute("aria-live", "polite")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).hasText("Support code: TEST-RECOVERY")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).isEnabled()
            assertEquals("unchanged", page.evaluate("() => navigator.clipboard.readText()"))
            captureEvidence("flight-support-copy-denied-wide")

            page.setViewportSize(390, 844)
            page.locator("#error-banner").scrollComposeIntoView(bottomInset = 100.0)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).isVisible()
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(status).isVisible()
            captureEvidence("flight-support-copy-denied-phone")

            holdCopyCode(copy, touch = true, bottomInset = 104.0)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).isDisabled()
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).hasText("Support code: TEST-RECOVERY")
            assertEquals(2, (page.evaluate("() => window.testSupportCopy.attempts") as Number).toInt())
            page.evaluate("() => { window.testSupportCopy.deny(); }")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(status).hasText("Couldn’t copy code")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(status).hasAttribute("aria-live", "polite")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).hasText("Support code: TEST-RECOVERY")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).isEnabled()

            page.evaluate("() => { delete navigator.clipboard.writeText; }")
            holdCopyCode(copy, touch = true, bottomInset = 104.0)
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(copy).hasText("Support code: TEST-RECOVERY")
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(status).hasText("Support code copied")
            assertEquals("TEST-RECOVERY", page.evaluate("() => navigator.clipboard.readText()"))
        } finally {
            page.evaluate("() => { delete navigator.clipboard.writeText; delete window.testSupportCopy; }")
            page.evaluate("() => navigator.clipboard.writeText('')")
            context.clearPermissions()
        }
    }

    @Test
    @Tag("smoke")
    fun `failed ICS revocation stays blocked after a row review returns old consent`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        var confirmations = 0
        var reviewState = "REQUIRES_REVIEW"
        page.route("**/api/v1/imports/flights/ics/passenger-batch/rows?*") { route ->
            route.passengerPreview(false, reviewState)
        }
        page.route("**/api/v1/imports/flights/ics/preview") { route -> route.passengerPreview(false, "REQUIRES_REVIEW") }
        page.route("**/api/v1/imports/flights/ics/passenger-batch/confirm-passenger") { route ->
            if (++confirmations == 2) route.problem("Passenger confirmation could not be revoked.")
            else route.passengerPreview(true, if (confirmations == 1) "REQUIRES_REVIEW" else "SKIPPED")
        }
        page.route("**/api/v1/imports/flights/ics/passenger-batch/review") { route ->
            // The failed revocation left the previous passenger flag in the server's preview.
            reviewState = "SKIPPED"
            route.passengerPreview(true, reviewState)
        }

        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-import-tab-ics").clickComposeInMainList()
        page.fillCompose("Flight import", "BEGIN:VCALENDAR", testTagOverride = "flight-ics-input")
        page.locator("#flight-ics-preview").clickComposeInMainList()

        val confirm = page.locator("#flight-ics-passenger-confirm")
        val commit = page.locator("#flight-ics-commit")
        confirm.clickComposeInMainList()
        page.waitForCondition { commit.isEnabled }
        confirm.clickComposeInMainList()
        page.locator("#flight-ics-retry").waitFor()
        assertTrue(commit.isDisabled)
        page.locator("#screen-state-retry").scrollComposeInMainList(minimumStableMillis = 350L)
        assertRecoveryTone(quiet = false)

        val skip = page.locator("#flight-ics-row-2").getByText("Skip row", Locator.GetByTextOptions().setExact(true))
        skip.clickComposeInMainList()
        page.locator("#flight-ics-retry").waitFor(hidden())
        page.locator("#flight-ics-loading").waitFor(hidden())
        // The retry disappears at request start. The action only disappears once the row is skipped.
        skip.waitFor(hidden())
        assertTrue(commit.isDisabled, "A row-review response cannot grant passenger consent")
        confirm.clickComposeInMainList()
        page.waitForCondition { commit.isEnabled }
        assertEquals(3, confirmations)
    }

    @Test
    @Tag("smoke")
    fun `ambiguous ICS commit requires an authoritative reload and fresh passenger approval`() = withFailureArtifact {
        allowedConsoleErrorFragments += "408 (Request Timeout)"
        var writes = 0
        var confirmations = 0
        var reads = 0
        page.route("**/api/v1/imports/flights/ics/passenger-batch/rows?*") { route ->
            route.passengerPreview(true, "SKIPPED")
        }
        page.route("**/api/v1/imports/flights/ics/preview") { route -> route.passengerPreview(false, "SKIPPED") }
        page.route("**/api/v1/imports/flights/ics/passenger-batch/confirm-passenger") { route ->
            confirmations++
            route.passengerPreview(true, "SKIPPED")
        }
        page.route("**/api/v1/imports/flights/ics/passenger-batch/commit") { route ->
            writes++
            route.fulfill(Route.FulfillOptions().setStatus(408).setContentType("application/json")
                .setBody("""{"status":408,"title":"Request Timeout"}"""))
        }
        page.route("**/api/v1/imports/flights/ics/passenger-batch") { route ->
            reads++
            // The server still reports the previously acknowledged passenger, not fresh local consent.
            route.passengerPreview(true, "SKIPPED")
        }

        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-import-tab-ics").clickComposeInMainList()
        page.fillCompose("Flight import", "BEGIN:VCALENDAR", testTagOverride = "flight-ics-input")
        page.locator("#flight-ics-preview").clickComposeInMainList()
        val confirm = page.locator("#flight-ics-passenger-confirm")
        val commit = page.locator("#flight-ics-commit")
        confirm.clickComposeInMainList()
        page.waitForCondition { commit.isEnabled }
        assertEquals(1, confirmations)
        commit.clickComposeInMainList()
        page.locator("#flight-ics-retry").waitFor()
        assertEquals(1, writes)
        assertThat(confirm).isDisabled()
        assertThat(confirm).not().isChecked()
        assertThat(commit).isDisabled()
        assertThat(page.locator("#flight-ics-passenger-name")).isDisabled()
        page.locator("#flight-ics-reload").clickComposeInMainList()
        page.waitForCondition { reads == 1 && confirm.isEnabled }
        assertThat(confirm).not().isChecked()
        assertThat(commit).isDisabled()
        assertEquals(1, writes)
        confirm.clickComposeInMainList()
        page.waitForCondition { commit.isEnabled }
        assertEquals(2, confirmations)
        assertEquals(1, writes)
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    @Tag("touch")
    fun `phone flight country stay exposes a support code and recovers after retry`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true
        var unavailable = true
        page.route("**/api/v1/flights/*/country-stay") { route ->
            if (unavailable) route.problem("The country visit could not be loaded.") else route.resume()
        }
        page.route("https://api.open-meteo.com/**") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"current":{"temperature_2m":12.0,"wind_speed_10m":8.0,"weather_code":1}}"""))
        }
        // The manual-create fixture returns the response JSON, not the ID itself.
        val created = seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val flightId = JsonParser.parseString(created).asJsonObject.get("id").asString
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        val flightCard = page.locator("#flight-item-$flightId")
        assertThat(flightCard).containsText("LH1363")
        flightCard.scrollComposeInMainList(browserBottomInset = 90.0, minimumStableMillis = 350L)
        // The previous trace clicked just below the real card after history hydration
        // shifted the canvas. Require both painted card borders and its actual fill.
        val target = flightCard.requireStablePaintedBounds(
            browserBottomInset = 90.0, verticalInset = 0.0, minimumTargetHeight = 80.0,
            reframeOnShift = true,
            paintReady = { image ->
                val w = image.width
                val h = image.height
                fun near(rgb: Int, expected: Int) = listOf(0, 8, 16).all { shift ->
                    kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 8
                }
                fun borderAt(y: Int) = (w / 10 until w * 9 / 10).count { x ->
                    // FlightListItem paints outlineVariant (0x343D52) at 55% over surfaceContainerLow (0x171E2D).
                    near(image.getRGB(x, y), 0x272F41)
                } >= w / 3
                val fill = (h / 4 until h * 3 / 4).sumOf { y ->
                    (w / 10 until w * 9 / 10).count { x -> near(image.getRGB(x, y), 0x171E2D) }
                }
                val area = (h / 4 until h * 3 / 4).count() * (w / 10 until w * 9 / 10).count()
                (0 until h / 8).any(::borderAt) &&
                    (h * 7 / 8 until h).any(::borderAt) && fill * 100 >= area * 65
            },
        )
        check(flightCard.isEnabled())
        page.touchscreen().tap(target.x + target.width / 2.0, target.y + target.height / 2.0)
        page.waitForCondition { page.url().substringBefore('?').endsWith("#/flights/$flightId") }
        page.locator("#flight-detail-number").waitFor()
        val support = page.locator("#error-banner-support-code")
        val viewport = requireNotNull(page.viewportSize())
        // Detail panels are lazy; reveal the support code before anchoring the capture.
        page.mouse().move(viewport.width - 10.0, viewport.height / 2.0)
        for (step in 1..12) {
            if (support.count() > 0) break
            page.mouse().wheel(0.0, viewport.height * 0.35)
            try {
                support.waitFor(Locator.WaitForOptions().setTimeout(600.0))
                break
            } catch (_: TimeoutError) {
                // Scroll until the lazy country panel participates in the viewport.
            }
        }
        // The wheel scroll animates past initially visible semantics bounds. Keep
        // the panel settled before measuring it, then use one verified real touch.
        page.locator("#screen-state-retry").scrollComposeIntoView(bottomInset = 90.0, minimumStableMillis = 400)
        assertTrue(support.textContent().orEmpty().contains("TEST-RECOVERY"))
        assertCompactSupportActions("screen-state-retry-action")
        assertRecoveryTone(quiet = true)
        captureEvidence("flight-stay-retry-phone")

        unavailable = false
        val retry = page.locator("#screen-state-retry-action")
        val response = page.waitForResponse({ candidate ->
            candidate.request().method() == "GET" &&
                candidate.url().substringBefore('?').endsWith("/api/v1/flights/$flightId/country-stay")
        }, { retry.tapComposeInMainList(browserBottomInset = 90.0, minimumStableMillis = 400L) })
        assertEquals(200, response.status(), "A single real retry must reload the seeded flight country stay")
        page.locator("#flight-detail-stay-counted").waitFor()
    }

    private fun assertRecoveryTone(quiet: Boolean) {
        // Check the actual canvas pixels, not a surrogate CSS class or semantics tag.
        val banner = page.locator("#error-banner")
        assertThat(banner).hasCount(1)
        val box = requireNotNull(banner.boundingBox())
        val viewport = requireNotNull(page.viewportSize())
        val left = box.x.coerceIn(0.0, viewport.width.toDouble())
        val top = box.y.coerceIn(0.0, viewport.height.toDouble())
        val right = (box.x + box.width).coerceIn(0.0, viewport.width.toDouble())
        val bottom = (box.y + box.height).coerceIn(0.0, viewport.height.toDouble())
        assertTrue(right - left >= 80.0 && bottom - top >= 48.0, "Recovery card must be visibly rendered")
        val image = javax.imageio.ImageIO.read(page.screenshot(
            Page.ScreenshotOptions().setClip(left, top, right - left, bottom - top)
        ).inputStream())
        var red = 0L
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val rgb = image.getRGB(x, y)
            val r = (rgb ushr 16) and 255
            val g = (rgb ushr 8) and 255
            val b = rgb and 255
            if (r - g >= 30 && r - b >= 20) red++
        }
        val ratio = red.toDouble() / (image.width.toLong() * image.height)
        assertTrue(if (quiet) ratio < 0.15 else ratio > 0.40,
            "Recoverable reads use a quiet surface while uncertain mutations retain error emphasis (red ratio=$ratio)")
    }

    private fun assertCompactSupportActions(retryId: String) {
        // A Compose semantics node can move with the lazy panel while scrolling settles. Sample
        // all bounds in one browser frame and allow that same geometry contract to settle.
        // Locators pierce the Compose accessibility shadow root; document queries do not.
        val actions = page.locator("#error-banner-actions")
        val handles = listOf(
            page.locator("#error-banner-support-code").elementHandle(),
            actions.locator("#$retryId").elementHandle(),
        )
        val sampleLayout = """
            ([codeNode, retryNode]) => {
                const rect = node => {
                    if (!node.isConnected) return null;
                    const { x, y, width, height } = node.getBoundingClientRect();
                    return width > 0 && height > 0 ? { x, y, width, height } : null;
                };
                const code = rect(codeNode);
                const retry = rect(retryNode);
                const violation = !code || !retry ? 'Missing or ambiguous recovery bounds'
                    : code.height < 44 || code.height > 52 ? 'A standard support code needs a compact, tappable row'
                    : code.y + code.height > retry.y ? 'Retry must not overlap the copyable code' : null;
                return { code, retry, violation };
            }
        """.trimIndent()
        try {
            page.waitForFunction("nodes => !($sampleLayout)(nodes).violation", handles).dispose()
        } catch (e: TimeoutError) {
            val layout = page.evaluate(sampleLayout, handles)
            throw AssertionError("Compact support actions did not settle: $layout", e)
        } finally {
            handles.forEach { it.dispose() }
        }
    }

    private fun openFailedImport(kind: String, input: String): List<String> {
        allowExpectedConflictConsoleError = true
        val requests = mutableListOf<String>()
        page.route("**/api/v1/imports/flights/$kind/preview") { route ->
            requests += requireNotNull(route.request().postData())
            if (requests.size == 1) {
                route.problem("The flight import preview could not be loaded.")
            } else {
                route.preview("preview-recovery-test")
            }
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-import-tab-$kind").clickComposeInMainList()
        page.fillCompose("Flight import", input, testTagOverride = "flight-$kind-input")
        page.locator("#flight-$kind-preview").clickComposeInMainList()
        val support = page.locator("#error-banner-support-code")
        support.waitFor()
        page.locator("#screen-state-retry").scrollComposeInMainList()
        assertTrue(support.textContent().orEmpty().contains("TEST-RECOVERY"))
        return requests
    }

    @Test
    @Tag("smoke")
    fun `editing CSV preview input invalidates its old retry`() = withFailureArtifact {
        assertEditedInputInvalidatesRetry("csv", "old-csv-input", "new-csv-input")
    }

    @Test
    @Tag("smoke")
    fun `editing ICS preview input invalidates its old retry`() = withFailureArtifact {
        assertEditedInputInvalidatesRetry("ics", "old-ics-input", "new-ics-input")
    }

    @Test
    @Tag("smoke")
    fun `a delayed CSV success never hides a newer draft`() = withFailureArtifact {
        assertEditedInputRejectsLateSuccess("csv")
    }

    @Test
    @Tag("smoke")
    fun `a delayed ICS success never opens passenger review for an edited draft`() = withFailureArtifact {
        assertEditedInputRejectsLateSuccess("ics")
    }

    private fun assertEditedInputRejectsLateSuccess(kind: String) {
        var delayed: Route? = null
        val requests = mutableListOf<String>()
        val original = "old-$kind-draft"
        val edited = "new-$kind-draft"
        page.route("**/api/v1/imports/flights/$kind/preview") { route ->
            requests += requireNotNull(route.request().postData())
            if (requests.size == 1) delayed = route else route.preview("new-current-batch")
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.locator("#flight-import-tab-$kind").clickComposeInMainList()
        page.fillCompose("Flight import", original, testTagOverride = "flight-$kind-input")
        val submit = page.locator("#flight-$kind-preview")
        submit.clickComposeInMainList()
        page.waitForCondition { delayed != null }
        page.fillCompose("Flight import", edited, testTagOverride = "flight-$kind-input")
        page.fillCompose("Flight import", original, testTagOverride = "flight-$kind-input")
        requireNotNull(delayed).preview("old-obsolete-batch")
        page.locator("#flight-$kind-loading").waitFor(hidden())
        assertThat(page.locator("#flight-$kind-new")).hasCount(0)
        assertThat(page.locator("#flight-$kind-input")).hasText(original)
        page.fillCompose("Flight import", edited, testTagOverride = "flight-$kind-input")
        assertThat(submit).isEnabled()
        submit.clickComposeInMainList()
        page.locator("#flight-$kind-new").waitFor()
        assertEquals(2, requests.size)
        assertTrue(requests[0].contains(original))
        assertTrue(requests[1].contains(edited))
    }

    @Test
    @Tag("smoke")
    fun `editing a built route requires rebuilding before review`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightImport()
        page.fillCompose("Flight import", "KRK-WAW", testTagOverride = "flight-route-input")
        page.locator("#flight-route-build").clickComposeInMainList()
        page.locator("#flight-route-leg-0-date").clickComposeInMainList()
        page.locator("#flight-route-leg-0-date-today").clickComposeInMainList()
        val review = page.locator("#flight-route-review")
        assertThat(review).isEnabled()
        // Replace the selected text atomically using the real keyboard input path.
        // Backspace can destroy Compose's editable DOM bridge while it has focus.
        val routeInput = page.locator("#flight-route-input")
        routeInput.clickComposeInMainList()
        page.keyboard().press("ControlOrMeta+A")
        page.keyboard().insertText("KRK-FRA")
        assertThat(routeInput).hasText("KRK-FRA")
        assertThat(review).hasCount(0)
        assertThat(page.locator("#flight-route-leg-0-date")).hasCount(0)
        page.locator("#flight-route-build").clickComposeInMainList()
        assertThat(page.locator("#flight-route-leg-0-date")).isVisible()
        assertTrue(review.isDisabled, "A different leg must not inherit the obsolete date")
        page.locator("#flight-route-leg-0-date").clickComposeInMainList()
        page.locator("#flight-route-leg-0-date-today").clickComposeInMainList()
        var pending: Route? = null
        page.route("**/api/v1/imports/flights/csv/preview") { route -> pending = route }
        review.clickComposeInMainList()
        page.waitForCondition { pending != null }
        routeInput.clickComposeInMainList()
        page.keyboard().press("ControlOrMeta+A")
        page.keyboard().insertText("KRK-HEL")
        assertThat(routeInput).hasText("KRK-HEL")
        requireNotNull(pending).preview("outdated-built-route")
        page.locator("#flight-csv-loading").waitFor(hidden())
        assertThat(page.locator("#flight-csv-new")).hasCount(0)
        assertThat(page.locator("#flight-route-input")).hasText("KRK-HEL")
        assertThat(review).hasCount(0)
    }

    private fun assertEditedInputInvalidatesRetry(kind: String, original: String, edited: String) {
        val requests = openFailedImport(kind, original)

        page.fillCompose("Flight import", edited, testTagOverride = "flight-$kind-input")
        page.locator("#flight-$kind-retry").waitFor(hidden())
        assertEquals(1, requests.size)

        page.locator("#flight-$kind-preview").clickComposeInMainList()
        page.locator("#flight-$kind-new").waitFor()
        assertEquals(2, requests.size)
        assertTrue(requests[0].contains(original))
        assertTrue(requests[1].contains(edited))
    }

    private fun retryImport(kind: String, requests: List<String>) {
        page.locator("#flight-$kind-retry").clickComposeInMainList()
        page.locator("#flight-$kind-new").waitFor()
        assertEquals(2, requests.size)
        assertEquals(requests[0], requests[1], "Retry must reuse the exact preview request")
        page.locator("#flight-$kind-retry").waitFor(hidden())
    }

    private fun Route.preview(batchId: String) {
        fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
            .setBody("""{"batchId":"$batchId","status":"PREVIEWED","rows":[]}"""))
    }

    private fun Route.passengerPreview(confirmed: Boolean, reviewState: String) {
        val name = if (confirmed) "\"Test Passenger\"" else "null"
        fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
            .setBody("""{
                "batchId":"passenger-batch", "status":"PREVIEWED", "sourceSchema":"ICS",
                "requiresPassengerConfirmation":true, "passengerConfirmed":$confirmed, "passengerConfirmedName":$name,
                "rows":[
                    {"rowNumber":1,"originalRow":"flight fixture A","state":"READY","passengerHint":"Test Passenger"},
                    {"rowNumber":2,"originalRow":"flight fixture B","state":"$reviewState","reviewed":${reviewState == "SKIPPED"}}
                ]
            }"""))
    }

    private fun Route.problem(detail: String) {
        fulfill(Route.FulfillOptions().setStatus(409).setContentType("application/problem+json")
            .setBody("""{"title":"Data conflict","status":409,"detail":"$detail","requestId":"TEST-RECOVERY"}"""))
    }

    private fun hidden() = Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN)
}
