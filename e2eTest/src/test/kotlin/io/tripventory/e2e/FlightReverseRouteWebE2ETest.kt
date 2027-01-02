package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Page
import com.microsoft.playwright.TimeoutError
import com.microsoft.playwright.options.WaitForSelectorState
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class FlightReverseRouteWebE2ETest : WebE2ESupport() {
    private fun openManualEntry() {
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        val manual = page.locator("#offline-capture")
        val viewport = requireNotNull(page.viewportSize())
        page.mouse().move(viewport.width / 2.0, viewport.height / 2.0)
        // The lazy main list mounts the actual entry only near the viewport.
        for (attempt in 0 until 24) {
            if (manual.isVisible) break
            page.mouse().wheel(0.0, viewport.height * 0.4)
            try {
                manual.waitFor(Locator.WaitForOptions().setTimeout(750.0))
            } catch (_: TimeoutError) { /* Continue composing the list. */ }
        }
        manual.waitFor()
        page.locator("#manual-departure-date-step-year").scrollComposeInMainList(browserBottomInset = 96.0)
        assertThat(page.locator("#manual-flight-save")).isDisabled()
    }

    @Test
    @Tag("smoke")
    fun `manual entry reverses the route and offers the flight back`() = withFailureArtifact {
        manualReverseRoute(phone = false,
            reversed = { captureEvidence("manual-reversed-route-wide", stable = true) },
            returnAction = { captureEvidence("manual-return-action-wide", stable = true) })
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `manual return action swaps endpoints with one touch`() = withFailureArtifact {
        manualReverseRoute(phone = true,
            reversed = { captureEvidence("manual-reversed-route-phone", stable = true) },
            returnAction = { captureEvidence("manual-return-action-phone", stable = true) })
    }

    private fun frameRouteControl(tag: String, phone: Boolean) {
        val action = page.locator("#$tag")
        action.scrollComposeInMainList(browserBottomInset = if (phone) 96.0 else 0.0, minimumStableMillis = 350L)
        val frame = requireNotNull(action.boundingBox())
        val viewport = requireNotNull(page.viewportSize())
        val bottom = if (phone) requireNotNull(page.locator("#main-bottom-navigation").boundingBox()).y else viewport.height.toDouble()
        assertTrue(frame.x >= 0 && frame.x + frame.width <= viewport.width && frame.y >= 0 &&
            frame.y + frame.height <= bottom && frame.height >= 48.0, "Entire action must fit above navigation: $tag $frame")
    }

    private fun manualReverseRoute(phone: Boolean, reversed: () -> Unit, returnAction: () -> Unit) {
        openManualEntry()
        fun press(tag: String) {
            val control = page.locator("#$tag")
            if (phone) control.tapComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
            else control.clickComposeInMainList(minimumStableMillis = 350L)
        }
        for ((tag, code) in listOf("manual-origin" to "KRK", "manual-destination" to "FRA")) {
            page.fillCompose(tag, code, testTagOverride = tag, inMainList = true)
            press("$tag-result-$code")
            page.locator("#$tag-selected").waitFor()
        }
        val from = page.locator("#manual-origin-selected")
        val to = page.locator("#manual-destination-selected")
        press("manual-reverse-route")
        assertThat(from).containsText("FRA")
        assertThat(to).containsText("KRK")
        frameRouteControl("manual-reverse-route", phone)
        reversed()
        press("manual-departure-date-year-2025")
        press("manual-flight-save")
        frameRouteControl("manual-return-flight", phone)
        returnAction()
        press("manual-return-flight")
        assertThat(from).containsText("KRK")
        assertThat(to).containsText("FRA")
        assertThat(page.locator("#manual-return-flight")).hasCount(0)
        assertThat(page.locator("#manual-flight-save")).isDisabled()
    }

    @Test
    @Tag("smoke")
    fun `search reversal replaces the old candidates and preserves the date`() = withFailureArtifact {
        searchReverseRoute(phone = false) { captureEvidence("flight-reverse-search-wide", stable = true) }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `search reversal sends the new route with one phone tap`() = withFailureArtifact {
        searchReverseRoute(phone = true) { captureEvidence("flight-reverse-search-phone", stable = true) }
    }

    private fun searchReverseRoute(phone: Boolean, capture: () -> Unit) {
        page.navigate("$webBaseUrl/#/flights")
        page.openFlightEditor()
        fun assertFlights() = assertTrue(page.url().endsWith("#/flights"),
            "Unexpected departure from Flights while setting up reverse search: ${page.url()}")
        assertFlights()
        for ((label, code, name) in listOf(
                Triple("Origin airport", "KRK", "KRK · Kraków John Paul II International Airport"),
                Triple("Destination airport", "FRA", "FRA · Frankfurt Airport"))) {
            val field = page.locator(if (label == "Origin airport") "#origin-airport-field" else "#destination-airport-field")
            val bottomInset = if (phone) 96.0 else 0.0
            field.scrollComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
            if (!phone) {
                // The destination is animated into the two-column row. The
                // failure had real text FRA, but never mounted its suggestion.
                // Admit the actual painted field, one press and genuine browser
                // editable focus before sending one continuous keyboard query.
                val focusField = field.prepareSeatedPaintedPress(paintReady = ::hasPaintedFlightLookupInput)
                assertFlights()
                focusField()
                page.waitForCondition {
                    !page.url().endsWith("#/flights") || page.evaluate(
                        """() => {
                            let target = document.activeElement;
                            while (target?.shadowRoot?.activeElement) target = target.shadowRoot.activeElement;
                            return Boolean(target?.isContentEditable ||
                                target?.matches('input:not([readonly]):not([disabled]), textarea:not([readonly]):not([disabled])'));
                        }""".trimIndent(),
                    ) == true
                }
                assertFlights()
            }
            val lookup = page.waitForResponse({ response ->
                val uri = java.net.URI.create(response.url())
                response.request().method() == "GET" && uri.path == "/api/v1/airports" &&
                    uri.rawQuery?.split('&')?.toSet() == setOf("query=$code", "limit=8")
            }) {
                if (phone) page.fillCompose(label, code, inMainList = true)
                else {
                    val native = field.evaluate("element => element instanceof HTMLInputElement") == true
                    if (native) assertThat(field).hasValue("") else assertThat(field).hasText("")
                    page.keyboard().type(code)
                    if (native) assertThat(field).hasValue(code) else assertThat(field).hasText(code)
                }
            }
            assertTrue(lookup.ok(), "Airport lookup must succeed for the requested $code")
            val option = JsonParser.parseString(lookup.text()).asJsonArray.singleOrNull {
                it.asJsonObject.get("iataCode")?.takeUnless { iata -> iata.isJsonNull }?.asString == code
            }
            assertEquals(name, "$code · ${requireNotNull(option) { "Lookup omitted exact airport $code" }.asJsonObject.get("name").asString}")
            if (field.evaluate("element => element instanceof HTMLInputElement") == true) {
                assertThat(field).hasValue(code)
            } else {
                assertThat(field).hasText(code)
            }
            assertFlights()
            // The real suggestion must appear after the matching response. The
            // date field is the stable preceding sibling, as in the existing
            // mobile airport-selection regression; no second text edit or tap.
            page.locator("#departure-date-field").scrollComposeInMainList(
                browserBottomInset = bottomInset, minimumStableMillis = 350L)
            val item = page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                Page.GetByRoleOptions().setName(name))
            item.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.ATTACHED))
            if (phone) item.tapComposeInMainList(browserBottomInset = bottomInset, minimumStableMillis = 350L)
            else item.clickComposeInMainList(minimumStableMillis = 350L)
            item.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            assertFlights()
            assertThat(page.getByLabel(label)).hasText(name)
        }
        if (phone) {
            // The picker is inline in the same scrolling Flights list. A browser
            // coordinate can be over persistent bottom navigation even when the
            // semantic node is visible; use the bounded real mobile tap helper.
            fun tapDate(tag: String) {
                val control = page.locator("#departure-date-field" + tag)
                control.tapComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
                assertFlights()
            }
            assertThat(page.getByLabel("Origin airport")).hasText("KRK · Kraków John Paul II International Airport")
            assertThat(page.getByLabel("Destination airport")).hasText("FRA · Frankfurt Airport")
            tapDate("")
            tapDate("-step-year")
            page.locator("#departure-date-field-year-2027").waitFor()
            tapDate("-year-2027")
            tapDate("-month-6")
            val initial = page.waitForResponse({ response ->
                if (response.request().method() != "POST" || !response.url().endsWith("/api/v1/flights/search")) false
                else JsonParser.parseString(response.request().postData()).asJsonObject.let {
                    it.get("originIata").asString == "KRK" && it.get("destinationIata").asString == "FRA" &&
                        it.get("departureDate").asString == "2027-06-15"
                }
            }) { tapDate("-day-15") }
            assertTrue(initial.ok(), "The initial directional search must reach the real demo-fixture endpoint")
            // StepDateField collapses on selecting a complete day. Do not tap a
            // transient Done semantic node after the picker is already closing.
            page.locator("#departure-date-field-day-15").waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            assertThat(page.locator("#departure-date-field")).containsText("2027")
        } else page.selectDate("departure-date-field", "2027-06-15")
        assertFlights()
        val old = page.getByText("TV1001", Page.GetByTextOptions().setExact(true))
        old.waitFor()
        val reverse = page.locator("#flight-reverse-route")
        val response = page.waitForResponse({ response ->
            if (response.request().method() != "POST" || !response.url().endsWith("/api/v1/flights/search")) false
            else JsonParser.parseString(response.request().postData()).asJsonObject.let {
                it.get("originIata").asString == "FRA" && it.get("destinationIata").asString == "KRK"
            }
        }) {
            if (phone) reverse.tapComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
            else reverse.clickComposeInMainList(minimumStableMillis = 350L)
        }
        assertTrue(response.ok(), "Reversed search must reach the real demo-fixture endpoint")
        val request = JsonParser.parseString(response.request().postData()).asJsonObject
        assertEquals("2027-06-15", request.get("departureDate").asString)
        assertThat(page.getByLabel("Origin airport")).hasText("FRA · Frankfurt Airport")
        assertThat(page.getByLabel("Destination airport")).hasText("KRK · Kraków John Paul II International Airport")
        old.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
        assertEquals(0, old.count(), "The old directional flight must not be selectable")
        page.getByText("No matching flights found. Try another date or route.").waitFor()
        frameRouteControl("flight-reverse-route", phone)
        capture()
    }

}
