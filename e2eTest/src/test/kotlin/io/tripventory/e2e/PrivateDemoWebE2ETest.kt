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
        exercise(
            entryEvidence = { captureEvidence("demo-entry-phone") },
            errorEvidence = { captureEvidence("demo-error-phone") },
            historyEvidence = { captureEvidence("demo-history-phone") },
            logoutEvidence = { captureEvidence("demo-logout-phone") },
        )
    }

    @Test @Tag("smoke")
    fun desktop() = withFailureArtifact {
        exercise(
            entryEvidence = { captureEvidence("demo-entry-wide") },
            errorEvidence = { captureEvidence("demo-error-wide") },
            historyEvidence = { captureEvidence("demo-history-wide") },
            logoutEvidence = { captureEvidence("demo-logout-wide") },
        )
    }

    private fun exercise(
        entryEvidence: () -> Unit, errorEvidence: () -> Unit,
        historyEvidence: () -> Unit, logoutEvidence: () -> Unit,
    ) {
        seedManualFlight("ZZ123", "KRK", "FRA", "2020-04-04T10:00:00", "2020-04-04T13:00:00")
        page.emulateMedia(Page.EmulateMediaOptions().setReducedMotion(ReducedMotion.REDUCE))
        page.addInitScript("""(() => {
            const apply = () => {
                if (document.documentElement) document.documentElement.style.fontSize = '200%';
                const meta = document.querySelector('meta[name="google-signin-client_id"]');
                if (meta) { meta.content = 'SYNTH-client'; observer.disconnect(); }
            };
            const observer = new MutationObserver(apply);
            observer.observe(document, {subtree:true, childList:true}); apply();
        })()""")
        var signedIn = false
        // The local fixture remains the owner of the actual flight. Production cookie authorization,
        // tenant boundaries and CSRF are exercised separately against the real Spring chain.
        page.route("**/api/v1/**") { route ->
            val headers = route.request().headers()
            if (headers["authorization"] == "Bearer tripventory-demo-browser") {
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
                req.url().endsWith("/logout") -> { signedIn = false; response.setStatus(204) }
                req.method() == "GET" -> response.setBody(if (signedIn)
                    """{"enabled":true,"accountId":"11111111-1111-4111-8111-111111111111"}""" else """{"enabled":true}""")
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
        errorEvidence()
        field.fill("SYNTH-DEMO-OK")
        field.press("Enter")
        assertThat(page.locator("#demo-mode")).containsText("Demo account")
        assertThat(page.locator("#flight-history-total")).hasText("1 flight")
        aboveBottom("#demo-sign-out")
        historyEvidence()
        page.locator("#demo-sign-out").clickCompose()
        assertThat(page.locator("#google-sign-in-button")).isVisible()
        assertThat(entry).isVisible()
        assertTrue(!signedIn)
        aboveBottom("#google-sign-in-button")
        logoutEvidence()
        assertEquals(32, (page.evaluate("parseFloat(getComputedStyle(document.documentElement).fontSize)") as Number).toInt())
    }

    private fun aboveBottom(selector: String) {
        val box = requireNotNull(page.locator(selector).boundingBox())
        val bottom = (page.evaluate("""() => {
            const bars = [...document.querySelectorAll('nav,[role=navigation]')].map(e=>e.getBoundingClientRect())
                .filter(r => r.width > innerWidth * .6 && r.bottom >= innerHeight - 2 && r.top > 0);
            return Math.min(innerHeight,...bars.map(r=>r.top));
        }""") as Number).toDouble()
        val width = (page.evaluate("innerWidth") as Number).toDouble()
        assertTrue(box.x >= -1 && box.x + box.width <= width + 1, "Required action overflows horizontally")
        assertTrue(box.y >= -1 && box.y + box.height <= bottom + 1, "Required action is clipped")
    }
}
