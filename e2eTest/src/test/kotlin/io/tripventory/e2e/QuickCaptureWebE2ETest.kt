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
        page.waitForCondition { origin.containsActiveElement() }
        page.keyboard().insertText("KRK")
        assertThat(origin).containsText("KRK")
    }

    @Test
    @Tag("smoke")
    fun `quick trip focuses the historical city editor not the GPS card`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        capture("add-trip")
        page.waitForCondition { page.url().endsWith("#/trips") }
        val city = page.locator("#road-trip-city-search")
        assertThat(city).isVisible()
        page.waitForCondition { city.containsActiveElement() }
        page.keyboard().insertText("Paris")
        assertThat(city).containsText("Paris")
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
        page.waitForCondition { search.containsActiveElement() }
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
