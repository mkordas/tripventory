package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class CountryHistoryImportWebE2ETest : WebE2ESupport() {
    private fun Route.fulfillJson(status: Int, body: String) = fulfill(
        com.microsoft.playwright.Route.FulfillOptions().setStatus(status)
            .setContentType("application/json")
            .setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
            .setBody(body)
    )

    @Test
    @Tag("mobile")
    fun `country memories survive a network disconnected reload and sync the selected visit`() = withFailureArtifact {
        enableManualCountryMarking()
        page.navigate("$webBaseUrl/#/explore/country-memories")
        val stage = page.locator("#country-history-stage")
        page.fillCompose("Country memories", "Fiji", testTagOverride = "country-history-input", inMainList = true)
        assertThat(stage).isEnabled()
        assertThat(page.locator("#navigation-overview")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#overview-sets")).hasCount(0)
        assertThat(page.locator("#overview-countries")).hasCount(0)
        page.waitForFunction("() => !!navigator.serviceWorker.controller", null,
            com.microsoft.playwright.Page.WaitForFunctionOptions().setTimeout(90_000.0))
        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        page.context().setOffline(true)
        try {
            val shell = requireNotNull(page.reload())
            assertTrue(shell.fromServiceWorker(), "Reload must come from the installed offline shell")
            page.locator("#country-history-error").waitFor()
            assertThat(page.locator("#country-history-preview")).containsText("1 of 1")
            stage.clickComposeInMainList()
            assertThat(page.locator("#country-history-result-0")).containsText("Fiji")
            page.locator("[id^=country-history-select-local]").clickComposeInMainList()
            page.locator("#country-history-confirm").clickComposeInMainList()
            page.locator("#country-history-queued").waitFor()
            assertThat(page.locator("[id^=country-history-proposal-local]")).hasCount(0)
            // Only disconnected GETs are expected. Any failed write or other diagnostic stays red.
            val expected = failedApiRequests.filter { it.startsWith("GET ") && it.endsWith("net::ERR_INTERNET_DISCONNECTED") }
            assertTrue(expected.any { it.contains("/proposals/country-history") })
            failedApiRequests.removeAll(expected.toSet())
        } finally {
            page.context().setOffline(false)
        }
        val synced = page.waitForResponse(
            { it.url().endsWith("/api/v1/sync/mutations") && it.request().postData().orEmpty().contains("COUNTRY_MEMORY") },
            { page.reload() }
        )
        assertTrue(synced.ok(), "Server must accept the reviewed country after reconnect")
        assertTrue(!synced.request().postData().orEmpty().contains("deviceRows"))
        page.locator("#country-history-input").waitFor()
        assertThat(page.locator("#country-history-queued")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country history load failure is shown instead of an empty review list`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true // The fixture returns an intentional 409.
        page.route("**/api/v1/countries") { route ->
            route.fulfillJson(200, """{"visitedCount":0,"categoryProgress":[],"countries":[],"allowManualCountryMarking":true}""")
        }
        var failedReads = 0
        var admitRetry = false
        page.route("**/api/v1/proposals/country-history") { route ->
            if (route.request().method() == "OPTIONS") return@route route.fulfillJson(200, "")
            failedReads++
            if (admitRetry) return@route route.fulfillJson(
                200,
                """[{"id":"p1","country":{"id":"c1","name":"Japan"},"precision":"YEAR","startsOn":"2019-01-01","endsOn":"2019-12-31"}]"""
            )
            route.fulfillJson(
                409,
                """{"type":"about:blank","title":"Conflict","status":409,"detail":"Could not load suggestions."}"""
            )
        }

        page.navigate("$webBaseUrl/#/flights/import")
        page.locator("#flight-import-pick-file").waitFor()
        assertThat(page.locator("#flight-import-tab-countries")).hasCount(0)
        page.navigate("$webBaseUrl/#/explore/countries")
        val tab = page.locator("#country-memories-open")
        // Use the existing outline witness and the painted center label; settle
        // pointer entry before one physical press, outside the HTTP wait budget.
        fun seatCountryMemories(): PaintBounds {
            tab.waitFor()
            assertThat(tab).isEnabled()
            assertThat(tab).containsText("Country memories")
            // Country memories is independent of an offline-copy receipt from the
            // preceding import route. A settled, nonoverlapping notice may stay;
            // target, pane and notice still need three identical painted frames.
            return tab.seatPaintedControl(allowStableNotice = true) { image ->
                val w = image.width
                val h = image.height
                val rows = (h / 4 until h * 3 / 4).map { y ->
                    (w / 4 until w * 3 / 4).count { x ->
                        val rgb = image.getRGB(x, y)
                        minOf((rgb shr 16) and 255, (rgb shr 8) and 255, rgb and 255) >= 145
                    }
                }
                hasOverviewDisclosureOutline(image) &&
                    rows.count { it >= maxOf(5, w / 50) } >= maxOf(4, h / 12) &&
                    rows.sum() >= maxOf(80, w * h / 100)
            }
        }
        fun pressCountryMemories(target: PaintBounds) {
            // Real 100ms press, not a fixed wait or a second attempt.
            page.mouse().click(target.x + target.width / 2.0, target.y + target.height / 2.0,
                com.microsoft.playwright.Mouse.ClickOptions().setDelay(100.0))
        }
        tab.waitFor()
        assertThat(page.locator("#navigation-overview")).hasAttribute("aria-selected", "true")
        val initialTarget = seatCountryMemories()
        val initialLoad = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/proposals/country-history") },
            Page.WaitForResponseOptions().setTimeout(45_000.0),
            { pressCountryMemories(initialTarget) }
        )
        assertEquals(409, initialLoad.status(), "Selecting Countries must trigger the injected load failure")
        assertThat(page.locator("#navigation-overview")).hasAttribute("aria-selected", "true")
        assertThat(page.locator("#overview-countries")).hasCount(0)
        val failure = page.locator("#country-history-error")
        failure.waitFor()
        assertThat(failure).containsText("You can review and save countries")
        assertThat(page.getByText("You can review and save countries on this device. We’ll sync when you reconnect.",
            com.microsoft.playwright.Page.GetByTextOptions().setExact(true))).hasCount(1)
        assertThat(page.locator("#country-history-stage")).isDisabled()
        if (evidenceRequested("country-history-load-error-phone")) {
            failure.scrollComposeInMainList()
            assertThat(page.locator("#country-history-retry")).isVisible()
            captureEvidence("country-history-load-error-phone")
        }
        page.fillCompose("Country memories", "Pola", testTagOverride = "country-history-input", inMainList = true)
        page.locator("#country-history-hint-POL").clickComposeInMainList()
        assertThat(page.locator("#country-history-preview")).containsText("1 of 1")
        assertThat(page.locator("#country-history-stage")).isEnabled()
        page.locator("#country-history-stage").clickComposeInMainList()
        assertThat(page.locator("#country-history-result-0")).containsText("Matched: Poland")
        val readsBeforeRetry = failedReads
        admitRetry = true
        page.locator("#country-history-retry").clickComposeInMainList()
        page.waitForCondition { failedReads > readsBeforeRetry }
        assertThat(page.locator("#country-history-retry")).hasCount(0)
        assertThat(page.locator("#country-history-error")).hasCount(0)
        assertThat(page.locator("#country-history-stage")).isEnabled()
        assertThat(page.locator("#country-history-preview")).containsText("1 of 1")
        assertThat(page.locator("#country-history-proposal-p1")).containsText("Japan")
        page.locator("#country-memories-back").clickComposeInMainList()
        tab.waitFor()
        assertThat(page.locator("#navigation-overview")).hasAttribute("aria-selected", "true")
        page.waitForCondition { page.url().endsWith("#/explore/countries") }
        admitRetry = false
        val returnTarget = seatCountryMemories()
        val offlineRead = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/proposals/country-history") },
            Page.WaitForResponseOptions().setTimeout(45_000.0),
            { pressCountryMemories(returnTarget) }
        )
        assertEquals(409, offlineRead.status())
        assertThat(page.locator("#country-memories-back")).isVisible()
        failure.waitFor()
        assertThat(page.locator("#country-history-when-p1")).containsText("2019")
        assertThat(page.locator("[id^=country-history-proposal-local]")).containsText("Poland")
        assertThat(page.locator("#country-history-confirm")).isDisabled()
        assertThat(page.locator("#country-history-preview")).containsText("1 of 1")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `country memories require consent show mixed results and confirm only selected rows`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true // First staging request deliberately returns a 409.
        var manualMarking = false
        var pendingReads = 0
        var stageAttempts = 0
        var confirmedRequest: String? = null
        var selectedCandidateRequest: String? = null
        var dismissed = false
        var editRoute: Route? = null

        page.route("**/api/v1/countries") { route ->
            route.fulfillJson(
                200,
                """{"visitedCount":0,"categoryProgress":[],"countries":[],"allowManualCountryMarking":$manualMarking}"""
            )
        }
        page.route("**/api/v1/countries/preferences") { route ->
            if (route.request().method() == "OPTIONS") return@route route.fulfillJson(200, "")
            manualMarking = route.request().postData().orEmpty().filterNot(Char::isWhitespace)
                .contains(""""allowManualCountryMarking":true""")
            route.fulfillJson(
                200,
                """{"visitedCount":0,"categoryProgress":[],"countries":[],"allowManualCountryMarking":$manualMarking}"""
            )
        }
        page.route("**/api/v1/proposals/country-history") { route ->
            when (route.request().method()) {
                "GET" -> {
                    pendingReads += 1
                    if (pendingReads < 2) route.fulfillJson(200, "[]")
                    else route.fulfillJson(
                        200,
                        """[
                            ${if (confirmedRequest == null) """{"id":"p1","country":{"id":"c1","name":"Poland","isoAlpha2":"PL"},"precision":"YEAR","startsOn":"2019-01-01","endsOn":"2019-12-31"},""" else ""}
                            ${if (dismissed || selectedCandidateRequest == null) "" else """{"id":"p2","country":{"id":"c3","name":"Republic of the Congo","isoAlpha2":"CG"},"precision":"YEAR","startsOn":"2019-01-01","endsOn":"2019-12-31"},"""}
                            {"id":"p3","country":{"id":"c6","name":"Croatia","isoAlpha2":"HR"},"precision":"YEAR","startsOn":"2018-01-01","endsOn":"2018-12-31"}
                        ]"""
                    )
                }
                "POST" -> {
                    stageAttempts += 1
                    if (stageAttempts == 1) {
                        route.fulfillJson(
                            409,
                            """{"type":"about:blank","title":"Conflict","status":409,"detail":"Turn on marking countries by hand."}"""
                        )
                    } else if (route.request().postData().orEmpty().contains(""""countryId":"c3"""")) {
                        selectedCandidateRequest = route.request().postData()
                        route.fulfillJson(
                            201,
                            """{"results":[{"index":0,"status":"STAGED","proposalId":"p2","country":{"id":"c3","name":"Republic of the Congo","isoAlpha2":"CG"}}]}"""
                        )
                    } else {
                        route.fulfillJson(
                            201,
                            """{"results":[
                                {"index":0,"status":"STAGED","proposalId":"p1","country":{"id":"c1","name":"Poland","isoAlpha2":"PL"}},
                                {"index":1,"status":"AMBIGUOUS","candidates":[
                                    {"id":"c2","name":"Democratic Republic of the Congo","isoAlpha2":"CD"},
                                    {"id":"c3","name":"Republic of the Congo","isoAlpha2":"CG"}
                                ]},
                                {"index":2,"status":"UNMATCHED"},
                                {"index":3,"status":"DUPLICATE","country":{"id":"c4","name":"France","isoAlpha2":"FR"}},
                                {"index":4,"status":"OUTSIDE_LENS","candidates":[{"id":"c5","name":"Svalbard","isoAlpha2":"SJ"}]}
                            ]}"""
                        )
                    }
                }
            }
        }
        page.route("**/api/v1/sync/mutations") { route ->
            if (route.request().method() == "OPTIONS") return@route route.fulfillJson(200, "")
            val body = route.request().postData().orEmpty().filterNot(Char::isWhitespace)
            if (!body.contains("COUNTRY_MEMORY")) return@route route.resume()
            assertEquals("POST", route.request().method())
            assertTrue(!body.contains("deviceRows"), "Recovery copies stay on this device")
            when {
                body.contains(""""action":"DISMISS"""") -> {
                    assertTrue(body.contains(""""proposalId":"p2""""))
                    dismissed = true
                    route.fulfillJson(200, """{"processed":1}""")
                }
                body.contains(""""action":"EDIT"""") -> editRoute = route
                body.contains(""""action":"CONFIRM"""") -> {
                    confirmedRequest = body
                    route.fulfillJson(200, """{"processed":1}""")
                }
                else -> error("Unexpected country action")
            }
        }

        page.navigate("$webBaseUrl/#/explore/country-memories")
        page.locator("#country-history-input").waitFor()
        page.fillCompose("Country memories", "Poland\nCongo\nAtlantis\nFrance\nSvalbard", testTagOverride = "country-history-input", inMainList = true)

        fun pickHistoricalYear(tag: String, year: Int) {
            // The one-tap list contains only the latest eight years. At New Year
            // 2019 moves into Earlier; exercise the real picker, not the clock.
            val earlier = page.locator("#$tag-earlier")
            earlier.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
            val choice = page.locator("#$tag-year-$year")
            if (choice.count() == 0) {
                val expanded = earlier.getAttribute("aria-selected") == "true" || earlier.getAttribute("aria-checked") == "true"
                if (!expanded) earlier.clickComposeInMainList()
                page.locator("#$tag-decade-${year / 10 * 10}").clickComposeInMainList()
            }
            choice.clickComposeInMainList()
            assertThat(page.locator("#$tag")).containsText(year.toString())
        }
        page.locator("#country-history-when").clickComposeInMainList()
        pickHistoricalYear("country-history-when", 2019)
        assertThat(page.locator("#country-history-when")).containsText("2019")

        val stage = page.locator("#country-history-stage")
        assertThat(stage).isDisabled()
        page.locator("#country-history-manual-consent").clickComposeInMainList(horizontalFraction = 0.92)
        assertThat(stage).isEnabled()

        stage.clickComposeInMainList()
        page.locator("#country-history-error").waitFor()
        assertThat(page.locator("#country-history-error")).containsText("Could not read the list")

        stage.clickComposeInMainList()
        page.locator("#country-history-result-4").waitFor()
        assertThat(page.locator("#country-history-result-0")).containsText("Matched: Poland")
        assertThat(page.locator("#country-history-result-1")).containsText("Choose the country")
        assertThat(page.locator("#country-history-result-2")).containsText("No matching country")
        assertThat(page.locator("#country-history-result-3")).containsText("Already in your history or suggestions: France")
        assertThat(page.locator("#country-history-result-4")).containsText("Outside your country settings: Svalbard")

        // The results extend the country memories pane; frame the text field inside its real scroll viewport.
        page.fillCompose("Country memories", "Japan", testTagOverride = "country-history-input", inMainList = true)
        page.locator("#country-history-when-today").clickComposeInMainList()
        page.locator("#country-history-when-done").clickComposeInMainList()
        assertThat(page.locator("#country-history-when-done")).hasCount(0)
        assertThat(page.locator("#country-history-result-1")).containsText("2. Congo")
        // The ambiguous suggestion is not a staged proposal until its real action is used.
        assertThat(page.locator("#country-history-proposal-p2")).hasCount(0)
        // Wait for the refreshed proposal list, not just the candidate POST.
        val refreshed = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/proposals/country-history") },
            {
                // Wheel scrolling can keep animating after three apparently stable DOM frames.
                // Keep the candidate settled through the animation before the single real click.
                page.locator("#country-history-candidate-c3").clickComposeInMainList(minimumStableMillis = 350L)
            },
        )
        assertTrue(refreshed.ok(), "Choosing the ambiguous country must refresh the proposals")
        page.waitForCondition { selectedCandidateRequest != null }
        val selection = selectedCandidateRequest.orEmpty().filterNot(Char::isWhitespace)
        assertTrue(selection.contains(""""startsOn":"2019-01-01"""") && selection.contains(""""endsOn":"2019-12-31""""),
            "Ambiguity must keep the staged date, not the current form date")
        page.locator("#country-history-proposal-p2").waitFor()
        assertThat(page.getByRole(
            com.microsoft.playwright.options.AriaRole.CHECKBOX,
            com.microsoft.playwright.Page.GetByRoleOptions().setName("Poland").setExact(true)
        )).hasCount(1)
        assertThat(page.locator("#country-history-result-1")).containsText("Matched: Republic of the Congo")
        val firstChoice = page.locator("#country-history-select-p1")
        val secondChoice = page.locator("#country-history-select-p2")
        val confirmButton = page.locator("#country-history-confirm")
        assertThat(firstChoice).isEnabled()
        assertThat(firstChoice).hasAttribute("aria-checked", "false")
        firstChoice.clickComposeInMainList()
        assertThat(firstChoice).hasAttribute("aria-checked", "true")
        assertThat(confirmButton).hasText("Add selection (1)")
        assertThat(secondChoice).isEnabled()
        assertThat(secondChoice).hasAttribute("aria-checked", "false")
        secondChoice.clickComposeInMainList()
        assertThat(secondChoice).hasAttribute("aria-checked", "true")
        assertThat(confirmButton).hasText("Add selection (2)")
        page.locator("#country-history-dismiss-p2").clickComposeInMainList()
        assertThat(page.locator("#country-history-proposal-p2")).hasCount(0)
        assertThat(confirmButton).hasText("Add selection (1)")
        assertEquals(true, dismissed)

        // A selected row must never confirm an older date than the one shown.
        page.locator("#country-history-when-p1").clickComposeInMainList()
        pickHistoricalYear("country-history-when-p1", 2020)
        page.locator("#country-history-when-p1-done").clickComposeInMainList()
        assertThat(confirmButton).isDisabled()
        val save = page.locator("#country-history-save-p1")
        assertThat(save).isEnabled()
        val consent = page.locator("#country-history-manual-consent")
        fun changeConsent(allowed: Boolean) {
            assertThat(consent).isEnabled()
            val response = page.waitForResponse(
                { it.url().endsWith("/api/v1/countries/preferences") && it.request().method() == "PUT" },
                {
                    // Click the toggle side of the row, not its selectable label. Use distinct real
                    // points for off/on so a fast pair does not become a browser double click.
                    consent.clickComposeInMainList(horizontalFraction = if (allowed) 0.90 else 0.955)
                },
            )
            assertTrue(response.ok(), "Country marking preference must be accepted")
            assertEquals(allowed, manualMarking)
            // The route may have updated before Compose publishes the switch state.
            assertThat(consent).hasAttribute("aria-checked", allowed.toString())
            assertThat(consent).isEnabled()
        }
        changeConsent(false)
        assertThat(save).isDisabled()
        assertThat(page.locator("#country-history-when-p1")).isDisabled()
        assertThat(page.locator("#country-history-dismiss-p1")).isEnabled()
        changeConsent(true)
        assertThat(save).isEnabled()
        // Consent changes leave this row far below the switch; wait for its real wheel motion to settle.
        save.clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
        page.waitForCondition { editRoute != null }
        val update = requireNotNull(editRoute)
        val updateBody = update.request().postData().orEmpty().filterNot(Char::isWhitespace)
        assertTrue(updateBody.contains(""""startsOn":"2020-01-01""""))
        assertTrue(updateBody.contains(""""endsOn":"2020-12-31""""))
        assertThat(confirmButton).isDisabled()
        assertThat(page.locator("#country-history-when-p1")).isDisabled()
        update.fulfillJson(200, """{"processed":1}""")
        assertThat(confirmButton).isEnabled()
        assertThat(page.locator("#country-history-when-p1")).containsText("2020")
        val confirmed = page.locator("#country-history-message")
        page.locator("#country-history-confirm").clickComposeInMainList()
        confirmed.waitFor()
        assertThat(confirmed).containsText("Added the selected countries to your history.")
        val confirmedBody = requireNotNull(confirmedRequest)
        assertTrue(confirmedBody.contains(""""proposalId":"p1""""))
        assertEquals(1, confirmedBody.split("proposalId").size - 1)
        assertTrue(confirmedBody.contains(""""startsOn":"2020-01-01""""))
        assertThat(page.locator("#country-history-proposal-p1")).hasCount(0)
        assertThat(page.locator("#country-history-proposal-p3")).hasCount(1)
        // This scenario starts at the phone viewport. The responsive helper
        // assumes the first frame already has the desktop dimensions.
        if (evidenceRequested("country-history-wide")) {
            page.setViewportSize(1440, 1000)
            val mainList = page.locator("#main-scroll-list")
            page.waitForCondition { (mainList.boundingBox()?.width ?: 0.0) > 400.0 }
        }
        captureResponsiveEvidence("country-history-wide", "country-history-phone", confirmed)
    }
}
