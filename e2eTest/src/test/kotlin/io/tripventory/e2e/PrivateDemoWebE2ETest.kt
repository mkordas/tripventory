package io.tripventory.e2e

import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import com.microsoft.playwright.options.ReducedMotion
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class PrivateDemoWebE2ETest : WebE2ESupport() {
    @Test @Tag("smoke") @Tag("mobile")
    fun phone() = withFailureArtifact {
        exercise(fontPercent = 100,
            entryEvidence = { captureEvidence("demo-entry-phone") },
            errorEvidence = { captureEvidence("demo-error-phone") },
            historyEvidence = { captureEvidence("demo-history-phone") },
            logoutEvidence = { captureEvidence("demo-logout-phone") },
        )
    }

    @Test @Tag("smoke")
    fun desktop() = withFailureArtifact {
        exercise(fontPercent = 100,
            entryEvidence = { captureEvidence("demo-entry-wide") },
            errorEvidence = { captureEvidence("demo-error-wide") },
            historyEvidence = { captureEvidence("demo-history-wide") },
            logoutEvidence = { captureEvidence("demo-logout-wide") },
        )
    }

    @Test @Tag("smoke") @Tag("mobile")
    fun phoneLargeText() = withFailureArtifact {
        exercise(fontPercent = 200,
            entryEvidence = { captureEvidence("demo-entry-200-phone") },
            errorEvidence = { captureEvidence("demo-error-200-phone") },
            historyEvidence = { captureEvidence("demo-history-200-phone") },
            logoutEvidence = { captureEvidence("demo-logout-200-phone") },
        )
    }

    @Test @Tag("smoke")
    fun desktopLargeText() = withFailureArtifact {
        exercise(fontPercent = 200,
            entryEvidence = { captureEvidence("demo-entry-200-wide") },
            errorEvidence = { captureEvidence("demo-error-200-wide") },
            historyEvidence = { captureEvidence("demo-history-200-wide") },
            logoutEvidence = { captureEvidence("demo-logout-200-wide") },
        )
    }

    private fun exercise(
        fontPercent: Int,
        entryEvidence: () -> Unit, errorEvidence: () -> Unit,
        historyEvidence: () -> Unit, logoutEvidence: () -> Unit,
    ) {
        val seeded = seedManualFlight("ZZ123", "KRK", "FRA", "2020-04-04T10:00:00", "2020-04-04T13:00:00")
        val flightId = com.google.gson.JsonParser.parseString(seeded).asJsonObject.get("id").asString
        page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(ReducedMotion.REDUCE))
        page.addInitScript("""(() => {
            const apply = () => {
                if (document.documentElement) document.documentElement.style.fontSize = '${fontPercent}%';
                const meta = document.querySelector('meta[name="google-signin-client_id"]');
                if (meta) { meta.content = 'SYNTH-client'; observer.disconnect(); }
            };
            const observer = new MutationObserver(apply);
            observer.observe(document, {subtree:true, childList:true}); apply();
        })()""")
        var signedIn = false
        val binding = "22222222-2222-4222-8222-222222222222"
        // The local fixture remains the owner of the actual flight. Production cookie authorization,
        // tenant boundaries and CSRF are exercised separately against the real Spring chain.
        page.route("**/api/v1/**") { route ->
            val headers = route.request().headers()
            if (headers["authorization"] == "Bearer tripventory-demo-browser.$binding") {
                route.resume(Route.ResumeOptions().setHeaders(headers.filterKeys { it != "authorization" }))
            } else route.resume()
        }
        page.route("**/api/v1/auth/sessions/refresh") { route ->
            route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody("{}"))
        }
        page.route("**/api/v1/auth/sessions/demo**") { route ->
            val req = route.request()
            val response = Route.FulfillOptions().setContentType("application/json")
            when {
                req.url().endsWith("/logout") -> {
                    assertEquals(binding, req.headers()["x-tripventory-demo-binding"])
                    signedIn = false; response.setStatus(204)
                }
                req.method() == "GET" -> response.setBody(if (signedIn)
                    """{"enabled":true,"accountId":"11111111-1111-4111-8111-111111111111","sessionBinding":"$binding","importEnabled":false}""" else """{"enabled":true}""")
                req.postData() == "SYNTH-DEMO-OK" -> { signedIn = true; response.setStatus(204) }
                else -> response.setStatus(401)
            }
            route.fulfill(response)
        }
        page.navigate("$webBaseUrl/#/flights")
        val entry = page.locator("#demo-code-entry")
        entry.scrollComposeIntoView()
        assertThat(entry).isVisible()
        assertThat(page.locator("#google-sign-in-button")).isVisible()
        aboveBottom("#demo-code-entry")
        entryEvidence()
        entry.clickCompose()
        val field = page.locator("#private-demo-code")
        assertThat(field).hasAttribute("autocomplete", "current-password")
        assertThat(field).hasAttribute("type", "password")
        field.fill("SYNTH-DEMO-INVALID")
        allowedConsoleErrorFragments += "401 (Unauthorized)"
        field.press("Enter")
        assertThat(page.getByRole(com.microsoft.playwright.options.AriaRole.ALERT)).containsText("Try again")
        aboveBottom("#private-demo-dialog button[type=submit]")
        assertEquals("rgb(16, 21, 34)", page.locator("#private-demo-dialog").evaluate(
            "dialog => getComputedStyle(dialog, '::backdrop').backgroundColor"))
        errorEvidence()
        field.fill("SYNTH-DEMO-OK")
        field.press("Enter")
        assertThat(page.locator("#demo-mode")).containsText("Demo account")
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        aboveBottom("#demo-sign-out")
        val account = checkNotNull(page.locator("#demo-mode").boundingBox())
        val signOut = checkNotNull(page.locator("#demo-sign-out").boundingBox())
        assertTrue(account.x + account.width <= signOut.x + 1.0, "Demo label must leave room to sign out")
        val card = page.locator("#flight-item-$flightId")
        // At 200% the seeded route initially sits below the dock. Reveal its
        // complete real card by scrolling the actual main list, not a DOM jump.
        card.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(card).containsText("ZZ123")
        assertThat(card).containsText("KRK")
        assertThat(card).containsText("FRA")
        assertThat(card).isVisible()
        assertHistoryFraming(card, fontPercent)
        historyEvidence()
        if (fontPercent == 100) {
            val trips = page.waitForResponse({ response -> response.request().method() == "GET" &&
                response.url().substringBefore('?').endsWith("/api/v1/road-trips") }) {
                page.navigate("$webBaseUrl/#/trips")
            }
            assertTrue(trips.ok(), "Demo may browse saved trips")
            // The empty desktop workspace already opens the genuine editor; on
            // compact layouts it first offers the actual Add trip action.
            if (requireNotNull(page.viewportSize()).width <= 600) {
                val addTrip = page.getByText("Add trip", Page.GetByTextOptions().setExact(true))
                addTrip.waitFor()
                addTrip.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
            }
            assertThat(page.locator("#road-trip-city-search")).isVisible()
            assertThat(page.locator("#main-scroll-list")).isVisible()
            assertThat(page.locator("#trip-exchange")).hasCount(0)
        }
        page.navigate("$webBaseUrl/#/settings/account")
        assertThat(page.locator("#demo-settings-limited")).isVisible()
        assertThat(page.locator("#settings-language-list")).hasCount(1)
        page.navigate("$webBaseUrl/#/flights")
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        page.locator("#demo-sign-out").clickCompose()
        assertThat(page.locator("#google-sign-in-button")).isVisible()
        assertThat(entry).isVisible()
        assertTrue(!signedIn)
        aboveBottom("#google-sign-in-button")
        logoutEvidence()
        assertEquals(16 * fontPercent / 100, (page.evaluate("parseFloat(getComputedStyle(document.documentElement).fontSize)") as Number).toInt())
    }

    private fun assertHistoryFraming(card: com.microsoft.playwright.Locator, fontPercent: Int) {
        val actions = page.locator("#navigation-overview, #navigation-flights, #navigation-road_trips, #navigation-explore, #navigation-achievements")
        val mobile = requireNotNull(page.viewportSize()).width < 840
        val region = page.locator(if (mobile) "#main-bottom-navigation" else "#main-navigation-rail")
        val list = page.locator("#main-scroll-list")
        assertThat(actions).hasCount(5)
        assertThat(region).hasCount(1)
        val actual = actions.or(region).or(list).or(card).evaluateAll("""nodes => {
            const navIds = new Set(['navigation-overview', 'navigation-flights', 'navigation-road_trips',
                'navigation-explore', 'navigation-achievements']);
            const unique = id => {
                const found = nodes.filter(n => n.id === id && n.isConnected);
                return found.length === 1 ? found[0].getBoundingClientRect() : null;
            };
            const menu = unique('main-bottom-navigation') || unique('main-navigation-rail');
            const pane = unique('main-scroll-list');
            const cards = nodes.filter(n => n.id.startsWith('flight-item-') && n.isConnected);
            const flight = cards.length === 1 ? cards[0].getBoundingClientRect() : null;
            const buttons = [...navIds].map(unique);
            const inside = (b, area) => b && b.width > 0 && b.height > 0 &&
                b.left >= area.left - 1 && b.top >= area.top - 1 &&
                b.right <= area.right + 1 && b.bottom <= area.bottom + 1;
            const viewport = {left:0, top:0, right:innerWidth, bottom:innerHeight};
            if (!menu || !pane || !flight || buttons.some(b => !b)) return null;
            const rows = [];
            buttons.map(b => b.top).sort((a,b) => a-b).forEach(y => {
                if (!rows.some(r => Math.abs(r-y) <= 1)) rows.push(y);
            });
            const bottom = unique('main-bottom-navigation');
            const safeList = {left:Math.max(0,pane.left), top:Math.max(0,pane.top),
                right:Math.min(innerWidth,pane.right), bottom:Math.min(innerHeight,pane.bottom,bottom ? bottom.top : innerHeight)};
            return {rows:rows.length, railWidth:menu.width,
                framed:inside(menu,viewport) && buttons.every(b => inside(b,menu) && b.width >= 47 && b.height >= 47),
                cardFramed:inside(flight,safeList)};
        }""") as? Map<*, *> ?: error("Expected the real complete navigation and flight geometry")
        assertEquals(true, actual["framed"], "All five real navigation actions must remain fully on screen at $fontPercent%")
        assertEquals(true, actual["cardFramed"], "The seeded route must fit the real main list above the entire dock")
        if (mobile) {
            val rows = (actual["rows"] as Number).toInt()
            if (fontPercent == 200) assertTrue(rows in 2..3, "200% must exercise the actual adaptive dock, got $rows rows")
            else assertEquals(1, rows, "Normal-size dock must remain one row")
        } else {
            val railWidth = (actual["railWidth"] as Number).toDouble()
            if (fontPercent == 200) assertTrue(railWidth > 96.0, "200% must exercise the actual wider rail")
            else assertTrue(kotlin.math.abs(railWidth - 96.0) <= 1.0, "Normal rail must stay 96px wide")
        }
    }

    private fun aboveBottom(selector: String) {
        val framed = page.locator(selector).or(page.locator("#main-bottom-navigation")).evaluateAll("""nodes => {
            const docks = nodes.filter(n => n.id === 'main-bottom-navigation' && n.isConnected);
            const actions = nodes.filter(n => n.id !== 'main-bottom-navigation' && n.isConnected);
            if (docks.length > 1 || actions.length !== 1) return false;
            const action = actions[0].getBoundingClientRect();
            const dock = docks.length === 1 ? docks[0].getBoundingClientRect() : null;
            const bottom = dock && dock.height > 0 ? Math.min(innerHeight, dock.top) : innerHeight;
            return action.width > 0 && action.height > 0 &&
                action.left >= -1 && action.right <= innerWidth + 1 &&
                action.top >= -1 && action.bottom <= bottom + 1;
        }""") as Boolean
        assertTrue(framed, "Required action is clipped by the viewport or actual whole navigation dock")
    }

}
