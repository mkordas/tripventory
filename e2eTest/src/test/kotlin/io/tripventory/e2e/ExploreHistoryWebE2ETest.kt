package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.WaitForSelectorState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.UUID

class ExploreHistoryWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `failure diagnostics find focus and bound and redact controls inside open shadow roots`() {
        page.setContent(
            """
            <div id="semantic-shell"></div>
            <script>
                const root = document.querySelector('#semantic-shell').attachShadow({ mode: 'open' });
                const nested = root.appendChild(document.createElement('section')).attachShadow({ mode: 'open' });
                nested.innerHTML = '<input id="explore-facet-search" role="searchbox" value="sensitive-value" aria-label="sensitive-label">'
                    + '<input id="private-account-alpha-123" role="private-role" aria-checked="true">'
                    + '<button id="wrapped-tab-cards" aria-selected="true">sensitive-text</button>';
                for (let i = 0; i < 16; i++) {
                    const entry = nested.appendChild(document.createElement('button'));
                    entry.id = 'explore-filter-country-private-option-' + i;
                    entry.setAttribute(i === 0 ? 'aria-checked' : 'aria-pressed', 'true');
                    entry.textContent = 'sensitive-text';
                }
                const fixture = document.createElement('template');
                fixture.innerHTML = '<div id="personal-records-data-settled"></div>' +
                    '<button id="record-observed-lowest-focused">sensitive-record</button>' +
                    '<button id="record-private-account-focused">sensitive-record</button>';
                nested.appendChild(fixture.content);
                const compose = nested.appendChild(document.createElement('compose-component')).attachShadow({mode: 'open'});
                compose.innerHTML = '<canvas width="780" height="1688" style="width:390px;height:844px"></canvas>'
                    + '<div id="cmp_a11y_root" style="opacity:0">'
                    + '<button id="first-atlas-import" role="button" style="width:120px;height:48px">sensitive-import</button>'
                    + '<div inert aria-hidden="true"><button id="first-atlas-skip" role="button">sensitive-skip</button></div>'
                    + '<button id="navigation-overview" role="private-role">sensitive-navigation</button>'
                    + '<div id="private-ignored">sensitive-noncontrol</div>'
                    + '<button id="private-worldmark" role="button" aria-label="Your Worldmark. sensitive-summary"></button></div>';
                nested.querySelector('#explore-facet-search').focus();
            </script>
            """.trimIndent(),
        )
        val result = page.collectFailureSemantics()
        assertTrue(result.contains("""{"tag":"input","id":"explore-facet-search","role":"searchbox"}"""))
        assertTrue(result.contains(""""id":"wrapped-tab-cards""""))
        assertEquals(11, Regex(""""id":"explore-filter-country"""").findAll(result).count())
        assertTrue(result.contains(""""recordFocus":[{"tag":"button","id":"record-observed-lowest-focused","role":null}]"""))
        assertTrue(result.contains(""""recordState":["personal-records-data-settled"]"""))
        val startup = com.google.gson.JsonParser.parseString(result).asJsonObject.getAsJsonObject("startup")
        assertEquals(1, startup.get("composeHosts").asInt)
        assertEquals(1, startup.get("composeRootCount").asInt)
        val mirror = startup.getAsJsonArray("composeRoots")[0].asJsonObject
        assertEquals(5, mirror.get("children").asInt)
        assertEquals(6, mirror.get("descendantsVisited").asInt)
        assertEquals(3, mirror.getAsJsonObject("roles").get("button").asInt)
        assertEquals(1, mirror.getAsJsonObject("roles").get("other").asInt)
        val controls = startup.getAsJsonObject("controls")
        val importControl = controls.getAsJsonObject("first-atlas-import").getAsJsonArray("matches")[0].asJsonObject
        assertTrue(importControl.get("inComposeRoot").asBoolean)
        assertTrue(!importControl.get("layoutHidden").asBoolean, "Intentional opacity zero is not layout hiding")
        assertEquals(120.0, importControl.getAsJsonArray("bounds")[2].asDouble)
        val skip = controls.getAsJsonObject("first-atlas-skip").getAsJsonArray("matches")[0].asJsonObject
        assertTrue(skip.get("inert").asBoolean && skip.get("ariaHidden").asBoolean)
        assertEquals(0, controls.getAsJsonObject("navigation-flights").get("count").asInt)
        assertEquals(0, controls.getAsJsonObject("overview-worldmark").get("count").asInt)
        assertEquals(1, startup.get("worldmarkNameCount").asInt)
        val worldmark = startup.getAsJsonArray("worldmarkNameMatches")[0].asJsonObject
        assertTrue(!worldmark.get("expectedId").asBoolean)
        assertEquals("button", worldmark.get("role").asString)
        assertTrue(worldmark.get("inComposeRoot").asBoolean)
        assertEquals(1, startup.get("canvasCount").asInt)
        val canvas = startup.getAsJsonArray("canvasFrames")[0].asJsonObject
        assertEquals(780, canvas.get("width").asInt)
        assertEquals(390, canvas.get("clientWidth").asInt)
        assertTrue("sensitive-" !in result && "private-" !in result, "Diagnostics must not include private DOM content")

        page.evaluate(
            """() => document.querySelector('#semantic-shell').shadowRoot.querySelector('section')
                .shadowRoot.querySelector('#private-account-alpha-123').focus()"""
        )
        val unknownFocus = page.collectFailureSemantics()
        assertTrue(unknownFocus.contains("""{"tag":"input","id":null,"role":null}"""))
        assertTrue("private-" !in unknownFocus, "An arbitrary focused identifier or role must not be logged")

        page.evaluate(
            """() => document.querySelector('#semantic-shell').shadowRoot.querySelector('section')
                .shadowRoot.querySelector('compose-component').shadowRoot.querySelector('#cmp_a11y_root').replaceChildren()"""
        )
        val empty = com.google.gson.JsonParser.parseString(page.collectFailureSemantics())
            .asJsonObject.getAsJsonObject("startup")
        assertEquals(1, empty.get("composeRootCount").asInt)
        assertEquals(0, empty.getAsJsonArray("composeRoots")[0].asJsonObject.get("descendantsVisited").asInt)
        assertEquals(0, empty.getAsJsonObject("controls").getAsJsonObject("first-atlas-import").get("count").asInt)
        assertEquals(0, empty.get("worldmarkNameCount").asInt)
    }

    @Test
    @Tag("smoke")
    fun `cached history waits for live validation and Retry cannot start a second request`() = withFailureArtifact {
        page.navigate("$webBaseUrl/#/explore")
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        val row = page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Matterhorn")).first()
        val open = row.locator("[id^='explore-place-open-']")
        val id = UUID.fromString(checkNotNull(open.getAttribute("id")).removePrefix("explore-place-open-"))
        val statePattern = "**/api/v1/explore/state"
        val historyPattern = "**/api/v1/explore/state/history?**"
        val historyPath = "/api/v1/explore/state/history?"
        fun isThisHistory(url: String): Boolean = historyPath in url && "geoEntityId=$id" in url

        // Prime the real browser cache with a live state revision and a real place-history read.
        // A separate read-only collections POST is started by the entity card. Finish that
        // real read before intentionally reloading instead of hiding an aborted API request.
        val collections = page.waitForResponse({
            it.request().method() == "POST" && it.url().endsWith("/api/v1/collections/progress")
        }) {
            // An offline receipt can move the open control by a whole row onto Want.
            val primed = page.waitForResponse({ it.ok() && isThisHistory(it.url()) }) {
                open.clickPaintedControl("main-scroll-list")
            }
            assertTrue(primed.ok())
        }
        assertTrue(collections.ok(), "The real collections progress read must finish before reloading")
        assertTrue(collections.text().trimStart().startsWith("["), "Expected live collection progress")
        assertThat(page.locator("#entity-name")).hasText("Matterhorn")

        var stateCount = 0
        var historyCount = 0
        var prematureHistory = 0
        var stateReleased = false
        var initialState: Route? = null
        var retryState: Route? = null
        var retryHistory: Route? = null
        var injectedError: String? = null
        page.route(statePattern) { route ->
            when (++stateCount) {
                1 -> initialState = route
                2 -> retryState = route
                else -> route.resume()
            }
        }
        page.route(historyPattern) { route ->
            val url = route.request().url()
            if (!isThisHistory(url)) {
                route.resume()
            } else {
                if (!stateReleased) prematureHistory++
                when (++historyCount) {
                    1 -> {
                        injectedError = "503 GET $url"
                        route.fulfill(Route.FulfillOptions().setStatus(503).setBody("Unavailable"))
                    }
                    2 -> retryHistory = route
                    else -> route.resume()
                }
            }
        }
        try {
            page.reload()
            page.waitForCondition { initialState != null }
            val validating = checkNotNull(initialState)
            assertTrue(validating.request().headers().any { (name, value) ->
                name.equals("if-none-match", ignoreCase = true) && value.isNotBlank()
            }, "The slow validation must be conditional on persisted state, not a cold cache")
            val actions = page.locator("#explore-actions-$id")
            actions.waitFor()
            // Bring the action panel into view while live validation is still held.
            // A lazy/off-screen container must not determine whether Retry is observable.
            actions.scrollComposeInMainList()
            assertEquals(0, historyCount, "Loaded cached controls must not issue a request with the cached revision")
            assertEquals(0, page.locator("#entity-history-retry").count(), "Waiting for live validation is not a failure")
            // Observe the actual conditional response before looking for a failure in the history UI.
            val validated = page.waitForResponse(
                { it.url() == validating.request().url() && it.request().method() == "GET" },
                {
                    stateReleased = true
                    validating.resume()
                },
            )
            assertTrue(validated.ok() || validated.status() == 304,
                "Live Explore state validation returned HTTP ${validated.status()}")
            page.waitForCondition { injectedError?.let { it in serverErrorResponses } == true }
            assertEquals(1, historyCount, "Exactly one history request follows live validation")
            assertEquals(0, prematureHistory, "No history request may start before live validation")
            val retry = page.locator("#entity-history-retry")
            try {
                retry.waitFor()
            } catch (timeout: com.microsoft.playwright.TimeoutError) {
                val actionsVisible = actions.isVisible
                throw AssertionError(
                    "Explore Retry missing after HTTP 503; actionsVisible=$actionsVisible, " +
                        "retryNodes=${retry.count()}, stateRequests=$stateCount, historyRequests=$historyCount",
                    timeout,
                )
            }
            val error = checkNotNull(injectedError)
            assertTrue(serverErrorResponses.remove(error))
            consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")
            assertThat(retry).isEnabled()
            if (evidenceRequested("explore-history-retry-ready-wide")) {
                retry.scrollComposeInMainList()
                captureEvidence("explore-history-retry-ready-wide")
            }

            retry.clickComposeInMainList()
            page.waitForCondition { retryState != null }
            assertThat(retry).isDisabled()
            fun pressDisabledRetry() {
                val box = checkNotNull(retry.boundingBox())
                page.mouse().click(box.x + box.width / 2, box.y + box.height / 2)
            }
            pressDisabledRetry()
            assertEquals(2, stateCount, "A second press while revalidating must not start another refresh")
            checkNotNull(retryState).resume()

            page.waitForCondition { retryHistory != null }
            assertThat(retry).isDisabled()
            if (evidenceRequested("explore-history-retry-loading-wide")) {
                retry.scrollComposeInMainList()
                captureEvidence("explore-history-retry-loading-wide")
            }
            pressDisabledRetry()
            assertEquals(2, historyCount, "A second press during the held history GET must not start another request")
            val recovered = page.waitForResponse({ it.ok() && isThisHistory(it.url()) }) { checkNotNull(retryHistory).resume() }
            assertTrue(recovered.ok())
            retry.waitFor(Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN))
            assertEquals(2, stateCount)
            assertEquals(2, historyCount)
        } finally {
            page.unroute(historyPattern)
            page.unroute(statePattern)
        }
    }
}
