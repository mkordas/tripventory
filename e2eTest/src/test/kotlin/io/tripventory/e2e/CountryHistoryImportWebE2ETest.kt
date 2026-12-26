package io.tripventory.e2e

import com.microsoft.playwright.Route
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
    @Tag("smoke")
    @Tag("mobile")
    fun `country history load failure is shown instead of an empty review list`() = withFailureArtifact {
        allowExpectedConflictConsoleError = true // The fixture returns an intentional 409.
        page.route("**/api/v1/countries") { route ->
            route.fulfillJson(200, """{"visitedCount":0,"categoryProgress":[],"countries":[],"allowManualCountryMarking":false}""")
        }
        var failedReads = 0
        var admitRetry = false
        page.route("**/api/v1/proposals/country-history") { route ->
            if (route.request().method() == "OPTIONS") return@route route.fulfillJson(200, "")
            failedReads++
            if (admitRetry) return@route route.fulfillJson(200, "[]")
            route.fulfillJson(
                409,
                """{"type":"about:blank","title":"Conflict","status":409,"detail":"Could not load suggestions."}"""
            )
        }

        page.navigate("$webBaseUrl/#/flights/import")
        // Wait for the default import surface, not an early semantic tab whose canvas position can still move.
        page.locator("#tripventory-startup").waitFor(
            com.microsoft.playwright.Locator.WaitForOptions()
                .setState(com.microsoft.playwright.options.WaitForSelectorState.DETACHED)
        )
        page.locator("#flight-import-pick-file").waitFor()
        val tab = page.locator("#flight-import-tab-countries")
        val initialLoad = page.waitForResponse(
            { it.request().method() == "GET" && it.url().endsWith("/api/v1/proposals/country-history") },
            com.microsoft.playwright.Page.WaitForResponseOptions().setTimeout(5_000.0),
            { tab.clickComposeInMainList() }
        )
        assertEquals(409, initialLoad.status(), "Selecting Countries must trigger the injected load failure")
        val failure = page.locator("#country-history-error")
        failure.waitFor()
        assertThat(failure).containsText("Could not load waiting country suggestions")
        assertThat(page.getByText("Could not load waiting country suggestions. Check your connection and try again.",
            com.microsoft.playwright.Page.GetByTextOptions().setExact(true))).hasCount(1)
        assertThat(page.locator("#country-history-stage")).isDisabled()
        if (evidenceRequested("country-history-load-error-phone")) {
            failure.scrollComposeInMainList()
            assertThat(page.locator("#country-history-retry")).isVisible()
            captureEvidence("country-history-load-error-phone")
        }
        val readsBeforeRetry = failedReads
        admitRetry = true
        page.locator("#country-history-retry").clickCompose()
        page.waitForCondition { failedReads > readsBeforeRetry }
        assertThat(page.locator("#country-history-retry")).hasCount(0)
        assertThat(page.locator("#country-history-error")).hasCount(0)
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
        page.route("**/api/v1/proposals/p2") { route ->
            if (route.request().method() == "OPTIONS") return@route route.fulfillJson(200, "")
            assertEquals("DELETE", route.request().method())
            dismissed = true
            route.fulfillJson(200, "{}")
        }
        page.route("**/api/v1/proposals/country-history/p1") { route ->
            if (route.request().method() == "OPTIONS") return@route route.fulfillJson(200, "")
            assertEquals("PUT", route.request().method())
            editRoute = route
        }
        page.route("**/api/v1/proposals/country-history/confirm") { route ->
            confirmedRequest = route.request().postData()
            route.fulfillJson(200, """{"visitIds":["v1"]}""")
        }

        page.navigate("$webBaseUrl/#/flights/import")
        // Use the real target inside the main list; the phone import header can reposition while mounting.
        page.locator("#flight-import-tab-countries").clickComposeInMainList()
        page.fillCompose("Country memories", "Poland\nCongo\nAtlantis\nFrance\nSvalbard", testTagOverride = "country-history-input")

        page.locator("#country-history-when").clickCompose()
        page.locator("#country-history-when-year-2019").clickCompose()
        assertThat(page.locator("#country-history-when")).containsText("2019")

        val stage = page.locator("#country-history-stage")
        assertThat(stage).isDisabled()
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.CHECKBOX,
            com.microsoft.playwright.Page.GetByRoleOptions().setName("Mark countries manually").setExact(true)
        ).clickCompose()
        assertThat(stage).isEnabled()

        stage.clickCompose()
        page.locator("#country-history-error").waitFor()
        assertThat(page.locator("#country-history-error")).containsText("Could not read the list")

        stage.clickCompose()
        page.locator("#country-history-result-4").waitFor()
        assertThat(page.locator("#country-history-result-0")).containsText("Matched: Poland")
        assertThat(page.locator("#country-history-result-1")).containsText("Choose the country")
        assertThat(page.locator("#country-history-result-2")).containsText("No matching country")
        assertThat(page.locator("#country-history-result-3")).containsText("Already in your history or suggestions: France")
        assertThat(page.locator("#country-history-result-4")).containsText("Outside your country settings: Svalbard")

        // The results extend the import pane; frame the text field inside its real scroll viewport.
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
        page.locator("#country-history-when-p1-year-2020").clickComposeInMainList()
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
                    consent.clickComposeInMainList(horizontalFraction = if (allowed) 0.10 else 0.045)
                },
            )
            assertTrue(response.ok(), "Country marking preference must be accepted")
            assertEquals(allowed, manualMarking)
            // The route may have updated before Compose publishes the checkbox state.
            assertThat(consent).hasAttribute("aria-checked", allowed.toString())
            assertThat(consent).isEnabled()
        }
        changeConsent(false)
        assertThat(save).isDisabled()
        assertThat(page.locator("#country-history-when-p1")).isDisabled()
        assertThat(page.locator("#country-history-dismiss-p1")).isEnabled()
        changeConsent(true)
        assertThat(save).isEnabled()
        save.clickComposeInMainList()
        page.waitForCondition { editRoute != null }
        val update = requireNotNull(editRoute)
        val updateBody = update.request().postData().orEmpty().filterNot(Char::isWhitespace)
        assertTrue(updateBody.contains(""""startsOn":"2020-01-01""""))
        assertTrue(updateBody.contains(""""endsOn":"2020-12-31""""))
        assertThat(confirmButton).isDisabled()
        assertThat(page.locator("#country-history-when-p1")).isDisabled()
        update.fulfillJson(200, """{"id":"p1","country":{"id":"c1","name":"Poland","isoAlpha2":"PL"},"precision":"YEAR","startsOn":"2020-01-01","endsOn":"2020-12-31"}""")
        assertThat(confirmButton).isEnabled()
        assertThat(page.locator("#country-history-when-p1")).containsText("2020")
        val confirmed = page.locator("#country-history-message")
        page.locator("#country-history-confirm").clickComposeInMainList()
        confirmed.waitFor()
        assertThat(confirmed).containsText("Added the selected countries to your history.")
        assertEquals("""{"proposalIds":["p1"]}""", confirmedRequest?.filterNot(Char::isWhitespace))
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
