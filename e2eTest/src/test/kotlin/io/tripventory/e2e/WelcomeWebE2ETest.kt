package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("smoke")
@Tag("polish")
class WelcomeWebE2ETest : WebE2ESupport() {
    private fun openSignedOutWelcome() {
        val origin = webBaseUrl.trimEnd('/')
        // Exercise the real Wasm sign-in gate with a local synthetic client and an absent session.
        page.route("$origin/") { route ->
            val response = route.fetch()
            val blank = """name="google-signin-client_id" content="""""
            check(blank in response.text())
            val document = response.text().replace(blank, """name="google-signin-client_id" content="SYNTH-WELCOME"""")
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(document))
        }
        // The web fixture serves static files on this origin. Mirror the disabled
        // demo status endpoint before Google restore, as on a non-demo deployment.
        var checkedDemo = false
        page.route("$origin/api/v1/auth/sessions/demo") { route ->
            check(route.request().method() == "GET")
            checkedDemo = true
            route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody(
                """{"enabled":false,"accountId":null,"sessionBinding":null,"importEnabled":false}"""
            ))
        }
        var rejected = false
        page.route("**/api/v1/auth/sessions/refresh") { route ->
            val preflight = route.request().method() == "OPTIONS"
            if (!preflight) {
                check(route.request().method() == "POST")
                expectedForbiddenResourceUrls += route.request().url()
                rejected = true
            }
            route.fulfill(Route.FulfillOptions().setStatus(if (preflight) 204 else 403).setHeaders(mapOf(
                "Access-Control-Allow-Origin" to origin, "Access-Control-Allow-Credentials" to "true",
                "Access-Control-Allow-Methods" to "POST, OPTIONS", "Access-Control-Allow-Headers" to "Content-Type, X-Tripventory-Session",
            )))
        }
        page.navigate("$origin/")
        val signIn = page.locator("#google-sign-in-button")
        assertThat(signIn).containsText("Kontynuuj przez Google")
        assertThat(signIn).isEnabled()
        assertThat(page.getByText("Odkrywaj świat.")).isVisible()
        check(checkedDemo && rejected)
        assertThat(page.locator("#demo-code-entry")).hasCount(0)
        val viewport = checkNotNull(page.viewportSize())
        for (control in listOf(signIn, page.locator("#welcome-language"))) {
            val box = checkNotNull(control.boundingBox())
            check(box.x >= 0 && box.y >= 0 && box.x + box.width <= viewport.width &&
                box.y + box.height <= viewport.height) { "Welcome action outside the viewport: $control" }
        }
    }

    private fun switchLanguage() {
        val language = page.locator("#welcome-language")
        language.clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        page.getByText("English").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.locator("#google-sign-in-button")).containsText("Continue with Google")
        assertThat(page.getByText("Collect the world.")).isVisible()
        language.clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        page.getByText("System default").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.locator("#google-sign-in-button")).containsText("Kontynuuj przez Google")
    }

    @Test
    fun `desktop shows signed out actions and restores the device language`() = withFailureArtifact {
        openSignedOutWelcome()
        captureEvidence("welcome-wide", stable = true)
        switchLanguage()
    }

    @Test
    @Tag("mobile")
    fun `phone shows signed out actions and restores the device language`() = withFailureArtifact {
        openSignedOutWelcome()
        captureEvidence("welcome-phone", stable = true)
        switchLanguage()
    }
}
