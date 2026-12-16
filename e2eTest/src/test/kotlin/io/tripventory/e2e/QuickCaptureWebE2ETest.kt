package io.tripventory.e2e

import com.microsoft.playwright.Locator
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat

class QuickCaptureWebE2ETest : WebE2ESupport() {
    private fun capture(action: String) {
        page.locator("#global-quick-capture").clickCompose()
        page.locator("#quick-capture-$action").clickCompose()
    }

    @Test
    @Tag("smoke")
    fun `quick menu explains AI travel stories and returns to manual actions`() = withFailureArtifact {
        page.route("**/api/v1/proposals/travel-text/status") { route ->
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setStatus(200)
                .setContentType("application/json").setHeaders(mapOf("Access-Control-Allow-Origin" to "*"))
                .setBody("""{"available":true,"flightLookupAvailable":false}"""))
        }
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#global-quick-capture").clickCompose()
        val story = page.locator("#quick-capture-paste-text")
        assertThat(story).containsText("Tell your travel story")
        assertThat(page.locator("#quick-capture-import")).containsText("Import flights")
        captureResponsiveEvidence("quick-capture-wide", "quick-capture-phone", story)
        story.clickCompose()
        val input = page.locator("#paste-travel-text-input")
        assertThat(input).isVisible()
        captureResponsiveEvidence("quick-story-wide", "quick-story-phone", input)
        page.locator("#quick-capture-back").clickCompose()
        assertThat(page.locator("#quick-capture-add-flight")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `quick import opens the actual import hub from another destination`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        capture("import")
        page.waitForCondition { page.url().endsWith("#/flights/import") }
        assertThat(page.locator("#flight-import-pick-file")).isVisible()
        assertThat(page.locator("#flight-import-tab-csv")).isVisible()
    }

    @Test
    @Tag("smoke")
    fun `quick flight opens the origin input ready for typing`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/explore")
        capture("add-flight")
        page.waitForCondition { page.url().endsWith("#/flights") }
        val origin = page.locator("#origin-airport-field")
        assertThat(origin).isVisible()
        page.locator("#quick-capture-sheet").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        page.keyboard().insertText("KRK")
        assertThat(origin).containsText("KRK")
    }

    @Test
    @Tag("smoke")
    fun `quick trip requires transport selection before typing a city`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        capture("add-trip")
        page.waitForCondition { page.url().endsWith("#/trips") }
        val mode = page.locator("#trip-mode")
        assertThat(mode).isVisible()
        page.locator("#quick-capture-sheet").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        val city = page.locator("#road-trip-city-search")
        assertThat(city).isDisabled()
        mode.clickCompose()
        page.locator("#trip-mode-TRAIN").clickComposeAndDismiss()
        assertThat(city).isVisible()
        assertThat(city).isEditable()
        // The asynchronous bring-into-view and focus request must finish before typing.
        // Do not click the city field: automatic focus is part of the quick-capture contract.
        page.locator("#trip-mode-TRAIN").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        // Compose's backing input is not the accessibility mirror. Wait for the
        // actual focus handoff to settle, then type exactly once without a click.
        page.locator("#road-trip-city-focus-ready").waitFor()
        page.keyboard().insertText("Paris")
        assertThat(city).hasText("Paris")
    }

    @Test
    @Tag("smoke")
    fun `quick check in selects a place and opens the confirmation without an extra tap`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        capture("check-in")
        page.waitForCondition { page.url().endsWith("#/explore") }
        val search = page.locator("#explore-omni-search")
        assertThat(search).isVisible()
        page.locator("#quick-capture-sheet").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.evaluate("() => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)))")
        page.keyboard().insertText("Colosseum")
        assertThat(search).containsText("Colosseum")
        page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Colosseum")).first().clickCompose()
        page.waitForCondition { Regex("#/explore/[0-9a-f-]{36}$").containsMatchIn(page.url()) }
        assertThat(page.locator("#checkin-sheet")).isVisible()
        assertThat(page.locator("#checkin-confirm")).isVisible()
        page.locator("#checkin-cancel").clickCompose()
        assertThat(page.locator("#checkin-sheet")).isHidden()
        assertThat(page.locator("#entity-no-visits")).isVisible()
    }
}
