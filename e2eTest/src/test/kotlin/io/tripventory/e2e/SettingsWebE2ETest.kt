package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** Full-screen Settings destination (`#/settings` and `#/settings/<group>`, TV-1021), captured for the screenshot registry. */
class SettingsWebE2ETest : WebE2ESupport() {

    private fun openSettingsFromOverview() {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" && response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
        }) { page.navigate("$webBaseUrl/#/overview") }
        assertTrue(summary.ok(), "Overview must load before opening Settings")
        assertEquals(1, com.google.gson.JsonParser.parseString(summary.text()).asJsonObject.get("totalFlights").asInt)
        page.locator("#overview-stats").waitFor()
        assertThat(page.locator("#first-atlas-skip")).hasCount(0)
        if (java.net.URI(webBaseUrl).host in setOf("127.0.0.1", "localhost")) {
            page.locator("#dev-build-badge").waitFor()
        }
        // The desktop gear is in the fixed rail, four pixels above the viewport edge.
        // No bottom dock overlaps that rail. Require the complete control on both layouts.
        val inset = if (requireNotNull(page.viewportSize()).width >= 840) 0.0 else bottomNavigationInset()
        page.locator("#navigation-options").clickCompose(
            bottomInset = inset, requireWholeBounds = true, minimumStableMillis = 350L,
        )
        page.waitForCondition { page.url().endsWith("#/settings") }
    }

    private fun openWithUnverifiableLocalStorage() {
        // Simulate failure of one genuine browser storage read, not account deletion.
        // A test-only session flag permits the actual app to recover on reload.
        page.addInitScript("""
            (() => {
              const get = Storage.prototype.getItem;
              Storage.prototype.getItem = function(key) {
                if (String(key).endsWith('tripventory.account.local-cleanup-required') &&
                    get.call(sessionStorage, 'tv-test-cleanup-recovered') !== 'yes') {
                  throw new DOMException('Test storage read unavailable', 'SecurityError');
                }
                return get.call(this, key);
              };
            })();
        """.trimIndent())
        page.navigate(webBaseUrl)
        val warning = page.locator("#account-local-cleanup-warning")
        assertThat(warning).containsText("Tripventory could not verify your saved data on this device.")
        assertThat(warning).not().containsText("Your account was deleted")
        assertThat(page.locator("#navigation-overview")).hasCount(0)
    }

    private fun verifyLocalStorageRecovery() {
        page.evaluate("sessionStorage.setItem('tv-test-cleanup-recovered', 'yes')")
        page.reload()
        page.locator("#navigation-overview").waitFor()
        assertThat(page.locator("#account-local-cleanup-warning")).hasCount(0)
    }

    @Test
    @Tag("smoke")
    fun `unverifiable local storage blocks access without claiming account deletion on wide`() = withFailureArtifact {
        page.setViewportSize(1440, 1000)
        openWithUnverifiableLocalStorage()
        val warning = checkNotNull(page.locator("#account-local-cleanup-warning").boundingBox())
        assertTrue(warning.width <= 480 && kotlin.math.abs(warning.x + warning.width / 2 - 720) <= 24)
        captureEvidence("account-cleanup-unverified-wide")
        verifyLocalStorageRecovery()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `unverifiable local storage blocks access without claiming account deletion on phone`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        openWithUnverifiableLocalStorage()
        val warning = page.locator("#account-local-cleanup-warning")
        val box = checkNotNull(warning.boundingBox())
        assertTrue(box.y >= 0.0 && box.y + box.height <= 844 && box.x >= 0.0 && box.x + box.width <= 390)
        captureEvidence("account-cleanup-unverified-phone")
        verifyLocalStorageRecovery()
    }
    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `settings opens from the gear as full screen, navigates to privacy, and returns to origin`() = withFailureArtifact {
        val summary = page.waitForResponse({ response ->
            response.request().method() == "GET" &&
                response.url().substringBefore('?').endsWith("/api/v1/dashboard/summary")
        }) {
            page.navigate("$webBaseUrl/#/overview")
        }
        assertTrue(summary.ok(), "The real dashboard must establish the empty-account fixture")
        val dashboard = com.google.gson.JsonParser.parseString(summary.text()).asJsonObject
        for (field in listOf("totalFlights", "visitedPlaces", "visitedCountries", "totalRoadTrips", "activeRecordings")) {
            val value = dashboard.get(field)
            assertTrue(value != null && value.isJsonPrimitive && value.asJsonPrimitive.isNumber && value.asInt == 0,
                "Expected a genuine first-atlas account: $field")
        }
        // The empty account replaces the loading header with the inset first-atlas
        // header. The unrelated Skip control can be outside the exported semantic
        // list even when the real chooser is visible. Observe its actual controls
        // through Compose's shadow mirror without clicking or dismissing it.
        page.waitForFunction("""
            () => {
                const app = document.getElementById('tripventory-app');
                const hosts = Array.from(app?.querySelectorAll('compose-component') ?? []);
                const roots = [...new Set([app, ...hosts.map(h =>
                    h.shadowRoot ?? h.firstElementChild?.shadowRoot)].filter(Boolean))];
                const find = id => roots.flatMap(root => Array.from(root.querySelectorAll('#' + id)));
                const visible = id => {
                    const nodes = find(id);
                    if (nodes.length !== 1 || !nodes[0].isConnected || !nodes[0].getClientRects().length) return false;
                    for (let p = nodes[0]; p; p = p.parentElement ?? p.getRootNode().host ?? null) {
                        const style = getComputedStyle(p);
                        if (p.matches('[inert],[hidden],[aria-hidden=true]') || style.display === 'none' ||
                            style.visibility !== 'visible') return false;
                    }
                    const r = nodes[0].getBoundingClientRect();
                    return [r.x,r.y,r.width,r.height].every(Number.isFinite) &&
                        r.width > 0 && r.height > 0 && r.right > 0 && r.bottom > 0 &&
                        r.x < innerWidth && r.y < innerHeight;
                };
                const chooser = ['first-atlas-story-voice','first-atlas-story-text',
                    'first-atlas-import','first-atlas-add-manual','first-atlas-skip'];
                return location.hash === '#/overview' && !document.getElementById('tripventory-startup') &&
                    find('overview-stats').length === 0 && chooser.filter(visible).length >= 2 &&
                    visible('navigation-options');
            }
        """.trimIndent())
        // Admission remains the author's existing real painted target + one physical click.
        page.locator("#navigation-options").clickPaintedRouteTarget("main-scroll-list")
        page.waitForCondition { page.url().endsWith("#/settings") }

        assertThat(page.locator("#settings-screen")).isVisible()
        assertThat(page.locator("#settings-group-account")).isVisible()
        assertThat(page.locator("#settings-group-travel-counting")).isVisible()
        assertThat(page.locator("#settings-group-privacy")).isVisible()
        assertThat(page.locator("#settings-group-language")).isVisible()
        assertThat(page.locator("#settings-group-data")).isVisible()
        assertThat(page.locator("#settings-group-about")).isVisible()
        assertThat(page.locator("#settings-group-danger-zone")).isVisible()
        captureEvidence("settings-phone")

        page.locator("#settings-group-privacy").clickPaintedRouteTarget("settings-group-list")
        page.waitForCondition { page.url().endsWith("#/settings/privacy") }
        val privacy = page.locator("#privacy-settings-section")
        assertThat(privacy).isVisible()
        assertThat(privacy).containsText("Only me")
        val wrappedAction = page.locator("#privacy-create-wrapped-link")
        val trophyAction = page.locator("#privacy-create-trophy-link")
        assertThat(wrappedAction).isVisible()
        assertThat(trophyAction).isVisible()
        page.waitForCondition {
            val first = wrappedAction.boundingBox()
            val second = trophyAction.boundingBox()
            first != null && second != null && second.y + 1.0 >= first.y + first.height
        }
        val trophyBounds = requireNotNull(trophyAction.boundingBox())
        assertTrue(trophyBounds.width >= 120.0, "The trophy label is squeezed to ${trophyBounds.width}px")

        // Live sharing (TV-1054): add a circle, turn Places on, then revoke everything.
        page.fillCompose("Circle name", "Family", testTagOverride = "live-sharing-new-name")
        page.locator("#live-sharing-add").clickCompose()
        val circle = page.locator("[id^='live-sharing-circle-']").first()
        circle.waitFor()
        val circleId = requireNotNull(circle.getAttribute("id")).removePrefix("live-sharing-circle-")
        page.locator("#live-sharing-switch-$circleId-places").clickCompose()
        assertThat(page.locator("#live-sharing-$circleId-places")).containsText("14 d left")
        assertThat(page.locator("#live-sharing-$circleId-flights")).not().containsText("left")
        captureEvidence("settings-privacy-phone")
        page.locator("#live-sharing-$circleId-days-7").clickCompose()
        assertThat(page.locator("#live-sharing-$circleId-places")).containsText("7 d left")
        assertThat(page.locator("#live-sharing-$circleId-flights")).not().containsText("left")
        page.locator("#live-sharing-$circleId-days-7").scrollComposeIntoView(bottomInset = 12.0)
        captureEvidence("settings-live-sharing-actions-phone", stable = true)
        page.locator("#live-sharing-revoke-all").clickCompose()
        page.locator("#live-sharing-revoke-all-confirm").scrollComposeIntoView(bottomInset = 12.0)
        captureEvidence("settings-live-sharing-revoke-phone", stable = true)
        page.locator("#live-sharing-revoke-all-confirm").clickCompose()
        page.waitForCondition { page.locator("#live-sharing-$circleId-places").textContent().orEmpty().contains("left").not() }

        // Back from group detail returns to #/settings, and Back from #/settings returns to #/overview.
        page.locator("#settings-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/settings") }
        page.locator("#settings-back").clickCompose()
        page.waitForCondition { page.url().endsWith("#/overview") }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `phone privacy metrics disclosure is fully visible and consent remains off after withdrawal`() = withFailureArtifact {
        var attemptedSends = 0
        page.route("**/api/v1/telemetry/funnels") { route ->
            attemptedSends++
            route.abort()
        }
        page.navigate("$webBaseUrl/#/settings/privacy")
        val card = page.locator("#privacy-telemetry-card")
        // Capture after actual canvas clicks, not solely after the semantics overlay scrolls.
        // The Travel Context section above the sharing controls can make a clipped overlay appear ready.
        val toggle = page.locator("#privacy-telemetry-switch")
        assertMetricsDisclosureInViewport()
        toggle.clickCompose(bottomInset = 12.0, requireWholeBounds = true, minimumStableMillis = 400L)
        assertThat(page.locator("#privacy-telemetry-status")).containsText("On for this session")
        toggle.clickCompose(bottomInset = 12.0, requireWholeBounds = true, minimumStableMillis = 400L)
        assertThat(page.locator("#privacy-telemetry-status")).containsText("Off (default)")
        assertMetricsDisclosureInViewport()
        captureEvidence("settings-privacy-metrics-phone", stable = true)
        page.reload()
        card.scrollComposeIntoView(bottomInset = 12.0)
        assertThat(page.locator("#privacy-telemetry-status")).containsText("Off (default)")
        assertEquals(0, attemptedSends, "Disabled preview must never attempt a telemetry request")
    }

    @Test
    @Tag("smoke")
    fun `wide settings shows two panes with group list on left and selected group on right`() = withFailureArtifact {
        openSettingsFromOverview()

        assertThat(page.locator("#settings-two-pane")).isVisible()
        assertThat(page.locator("#settings-group-list")).isVisible()
        assertThat(page.locator("#settings-detail-account")).isVisible()
        captureEvidence("settings-wide")

        page.locator("#settings-group-privacy").clickPaintedRouteTarget("settings-group-list")
        page.waitForCondition { page.url().endsWith("#/settings/privacy") }
        assertThat(page.locator("#privacy-settings-section")).isVisible()
        val wrappedAction = page.locator("#privacy-create-wrapped-link")
        val trophyAction = page.locator("#privacy-create-trophy-link")
        assertThat(wrappedAction).isVisible()
        assertThat(trophyAction).isVisible()
        page.waitForCondition {
            val first = wrappedAction.boundingBox()
            val second = trophyAction.boundingBox()
            first != null && second != null &&
                kotlin.math.abs(first.y - second.y) < 2.0 &&
                second.x + 1.0 >= first.x + first.width
        }
        captureEvidence("settings-privacy-wide")
        if (evidenceRequested("settings-live-sharing-wide")) {
            page.fillCompose("Circle name", "Family", testTagOverride = "live-sharing-new-name")
            page.locator("#live-sharing-add").clickCompose()
            val circle = page.locator("[id^='live-sharing-circle-']").first()
            circle.waitFor()
            val circleId = requireNotNull(circle.getAttribute("id")).removePrefix("live-sharing-circle-")
            page.locator("#live-sharing-switch-$circleId-places").clickCompose()
            assertThat(page.locator("#live-sharing-$circleId-places")).containsText("14 d left")
            page.locator("#live-sharing-$circleId-days-7").clickCompose()
            assertThat(page.locator("#live-sharing-$circleId-places")).containsText("7 d left")
            circle.scrollComposeIntoView(bottomInset = 12.0)
            captureEvidence("settings-live-sharing-wide", stable = true)
            page.locator("#live-sharing-revoke-all").clickCompose()
            page.locator("#live-sharing-revoke-all-confirm").clickCompose()
        }
        if (evidenceRequested("settings-privacy-metrics-wide")) {
            var attemptedSends = 0
            page.route("**/api/v1/telemetry/funnels") { route ->
                attemptedSends++
                route.abort()
            }
            val toggle = page.locator("#privacy-telemetry-switch")
            assertMetricsDisclosureInViewport()
            toggle.clickCompose(bottomInset = 12.0, requireWholeBounds = true, minimumStableMillis = 400L)
            assertThat(page.locator("#privacy-telemetry-status")).containsText("On for this session")
            toggle.clickCompose(bottomInset = 12.0, requireWholeBounds = true, minimumStableMillis = 400L)
            assertThat(page.locator("#privacy-telemetry-status")).containsText("Off (default)")
            assertMetricsDisclosureInViewport()
            captureEvidence("settings-privacy-metrics-wide", stable = true)
            assertEquals(0, attemptedSends, "Disabled preview must never attempt a telemetry request")
        }
    }

    private fun assertMetricsDisclosureInViewport() {
        val card = page.locator("#privacy-telemetry-card")
        val status = page.locator("#privacy-telemetry-status")
        val note = page.locator("#privacy-telemetry-inactive-note")
        val toggle = page.locator("#privacy-telemetry-switch")
        val retention = page.locator("#privacy-telemetry-retention")
        val controls = page.locator("#privacy-telemetry-transport-control")
        card.scrollComposeIntoView(bottomInset = 12.0, minimumStableMillis = 400L)
        assertThat(note).containsText("no events are sent")
        assertThat(status).containsText("Off (default)")
        assertThat(retention).containsText("35 days")
        assertThat(retention).containsText("13 months")
        assertThat(retention).containsText("Low counts are withheld")
        assertThat(controls).containsText("connection metadata")
        assertThat(controls).containsText("accepted counts cannot be recalled")
        assertThat(controls).containsText("Sharing turns off when the app restarts")
        val pane = page.locator("#settings-detail-pane")
        page.waitForCondition {
            val viewport = requireNotNull(page.viewportSize())
            val bounds = pane.boundingBox() ?: return@waitForCondition false
            val top = maxOf(0.0, bounds.y)
            val bottom = minOf(viewport.height - 12.0, bounds.y + bounds.height)
            val toggleBox = toggle.boundingBox() ?: return@waitForCondition false
            val noteBox = note.boundingBox() ?: return@waitForCondition false
            val retentionBox = retention.boundingBox() ?: return@waitForCondition false
            val controlsBox = controls.boundingBox() ?: return@waitForCondition false
            if (noteBox.y < toggleBox.y + toggleBox.height ||
                noteBox.y + noteBox.height > retentionBox.y ||
                retentionBox.y + retentionBox.height > controlsBox.y
            ) return@waitForCondition false
            listOf(card, toggle, status, note, retention, controls).all { locator ->
                val box = locator.boundingBox() ?: return@all false
                box.width > 0 && box.height > 0 && box.y >= top && box.y + box.height <= bottom
            }
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `direct deep links open every settings group`() = withFailureArtifact {
        val groups = listOf("account", "travel-counting", "privacy", "language", "data", "about", "danger-zone")
        for (group in groups) {
            page.navigate("$webBaseUrl/#/settings/$group")
            assertThat(page.locator("#settings-detail-$group")).isVisible()
        }
        assertThat(page.locator("#account-delete-open")).isVisible()
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `cold settings does not invent a counting universe when data is unavailable`() = withFailureArtifact {
        var outages = 0
        allowedConsoleErrorFragments += "net::ERR_INTERNET_DISCONNECTED"
        page.route("**/api/v1/countries") { route ->
            outages++
            route.abort("internetdisconnected")
        }
        page.navigate("$webBaseUrl/#/settings")
        val group = page.locator("#settings-group-travel-counting")
        assertThat(group).isVisible()
        val countriesUrl = backendRequest("/api/v1/countries").build().uri().toString()
        val expectedFailure = "GET $countriesUrl: net::ERR_INTERNET_DISCONNECTED"
        page.waitForCondition { outages > 0 && failedApiRequests.contains(expectedFailure) }
        assertThat(page.locator("#settings-group-travel-counting-value")).hasCount(0)
        assertThat(group).not().containsText("193 countries")
        failedApiRequests.removeAll { it == expectedFailure }
    }

    /** Actual Material outlined button: centered secondary label and long perpendicular or opposing outline edges. */
    private fun hasPaintedPrivacyLinkAction(image: java.awt.image.BufferedImage): Boolean {
        fun near(rgb: Int, expected: Int) = (0..16 step 8).all { shift ->
            kotlin.math.abs(((rgb shr shift) and 255) - ((expected shr shift) and 255)) <= 10
        }
        val w = image.width
        val h = image.height
        if (w < 120 || h < 46) return false
        var inkX = 0L
        val rows = (h / 4 until h * 3 / 4).map { y ->
            (w / 10 until w * 9 / 10).count { x ->
                near(image.getRGB(x, y), 0xC2C9DA).also { if (it) inkX += x }
            }
        }
        val total = rows.sum()
        if (rows.count { it >= 2 } < 7 || total < 36 || rows.any { it > w / 3 } ||
            kotlin.math.abs(inkX.toDouble() / total - w / 2.0) > w / 10.0) return false
        fun outline(x: Int, y: Int): Boolean {
            val rgb = image.getRGB(x, y)
            return near(rgb, 0x77839A) || near(rgb, 0x343D52)
        }
        fun edge(y: Int) = (w / 5 until w * 4 / 5).count { x -> outline(x, y) }
        val top = (0 until h / 3).any { edge(it) >= w / 3 }
        val bottom = (h * 2 / 3 until h).any { edge(it) >= w / 3 }
        // A one-pixel CSS crop can lose one outline edge. Then require an
        // actual long perpendicular edge as well as centered label ink.
        fun rail(x: Int) = (h / 4 until h * 3 / 4).count { y -> outline(x, y) }
        return top && bottom || (top || bottom) &&
            ((0 until w / 10).any { rail(it) >= h / 3 } ||
                (w * 9 / 10 until w).any { rail(it) >= h / 3 })
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `stacked privacy actions request their own share scope`() = withFailureArtifact {
        val scopes = mutableListOf<String>()
        val pattern = Regex("\"scope\"\\s*:\\s*\"([A-Z_]+)\"")
        page.route("**/api/v1/privacy/snapshots") { route ->
            val scope = pattern.find(route.request().postData().orEmpty())?.groupValues?.get(1) ?: "UNKNOWN"
            scopes += scope
            // Intercept the write: this verifies the Settings controls without creating public links.
            val token = "test_settings_share_" + scopes.size
            val response = """{"snapshot":{"id":"fixture-${scopes.size}","scope":"$scope","tokenPrefix":"test","title":"Fixture","createdAt":"2026-01-01T00:00:00Z"},"shareToken":"$token","sharePath":"/api/v1/public/snapshots/$token"}"""
            route.fulfill(Route.FulfillOptions().setStatus(201).setContentType("application/json").setBody(response))
        }
        page.navigate("$webBaseUrl/#/settings/privacy")
        val path = page.locator("#privacy-created-link-path")
        val pane = page.locator("#settings-detail-pane")
        val wrapped = page.locator("#privacy-create-wrapped-link")
        val trophy = page.locator("#privacy-create-trophy-link")
        assertThat(wrapped).containsText("Create Wrapped link")
        assertThat(trophy).containsText("Create Trophy link")
        assertTrue(scopes.isEmpty(), "Opening private settings must not create a share link")

        // The cold mobile semantic mirror reported Wrapped at (195,804) while
        // the actual canvas still painted the locked GPS row there. Advance the
        // real Settings scroll pane, not the DOM overlay, before admitting input.
        val bounds = checkNotNull(pane.boundingBox())
        val before = page.screenshot()
        page.mouse().move(bounds.x + 12.0, bounds.y + bounds.height / 2.0)
        page.mouse().wheel(0.0, bounds.height * 0.45)
        page.waitForCondition { !page.screenshot().contentEquals(before) }

        val expected = listOf("WRAPPED_SUMMARY", "TROPHY_CABINET")
        for ((index, control) in listOf(wrapped, trophy).withIndex()) {
            fun painted() = control.requireStablePaintedBounds(
                containerId = "settings-detail-pane", verticalInset = 8.0,
                minimumTargetHeight = 46.0, reframeOnShift = true,
                paintReady = ::hasPaintedPrivacyLinkAction,
            )
            assertThat(control).isEnabled()
            val target = painted()
            page.mouse().move(target.x + target.width / 2.0, target.y + target.height / 2.0)
            val seated = painted()
            assertTrue(kotlin.math.abs(target.x - seated.x) < 1.0 &&
                kotlin.math.abs(target.y - seated.y) < 1.0 &&
                kotlin.math.abs(target.width - seated.width) < 1.0 &&
                kotlin.math.abs(target.height - seated.height) < 1.0,
                "Privacy action shifted after pointer entry; refusing to send a share request")
            assertThat(control).isEnabled()
            page.mouse().click(seated.x + seated.width / 2.0, seated.y + seated.height / 2.0,
                com.microsoft.playwright.Mouse.ClickOptions().setDelay(100.0))
            assertThat(path).containsText("test_settings_share_${index + 1}")
            assertEquals(expected.take(index + 1), scopes, "Each physical action must send only its own scope")
        }
        assertEquals(expected, scopes)
    }
}
