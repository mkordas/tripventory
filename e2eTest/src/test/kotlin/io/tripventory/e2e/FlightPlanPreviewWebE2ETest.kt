package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class FlightPlanPreviewWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `preview two planned flights together and edit without changing history`() = withFailureArtifact {
        choosePlans(phone = false)
        captureEvidence("flight-plans-choice-wide")
        preview(phone = false)
        captureEvidence("flight-plans-result-wide")
        page.locator("#flight-plans-edit").clickComposeInMainList()
        assertThat(page.locator("#flight-plans-result")).hasCount(0)
        assertThat(page.locator("#flight-plans-count")).hasText("Selected: 2 · max 8")
        val selected = page.locator("[id^='flight-plan-']")
        assertThat(selected.first()).isChecked()
        assertThat(selected.last()).isChecked()
        selected.first().clickComposeInMainList()
        assertThat(page.locator("#flight-plans-count")).hasText("Selected: 1 · max 8")
        assertThat(selected.first()).not().isChecked()
        assertThat(selected.last()).isChecked()
        page.locator("#flight-plans-close").clickComposeInMainList()
        page.locator("#flight-history-header").waitFor()
        page.locator("#flight-plans-open").clickComposeInMainList()
        assertThat(page.locator("#flight-plans-count")).hasText("Selected: 0 · max 8")
        assertThat(page.locator("[id^='flight-plan-']")).hasCount(2)
        assertThat(page.locator("#flight-plans-submit")).isDisabled()
    }

    @Test
    @Tag("mobile")
    @Tag("touch")
    @Tag("smoke")
    fun `phone flight selections and combined progress stay above navigation`() = withFailureArtifact {
        choosePlans(phone = true)
        captureEvidence("flight-plans-choice-phone")
        preview(phone = true)
        captureEvidence("flight-plans-result-phone")
        page.locator("#flight-plans-edit").tapComposeInMainList()
        page.setViewportSize(360, 800)
        page.waitForCondition { (page.locator("#main-scroll-list").boundingBox()?.width ?: 999.0) <= 361.0 }
        page.locator("#flight-plans-submit").scrollComposeInMainList(browserBottomInset = 140.0)
        assertTrue((page.evaluate("document.documentElement.scrollWidth") as Number).toInt() <= 360)
    }

    private fun choosePlans(phone: Boolean) {
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        seedManualFlight("AF101", "FRA", "CDG", "2020-05-01T11:00", "2020-05-01T12:15", status = "PLANNED")
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-plans-open").activate(phone)
        val options = page.locator("[id^='flight-plan-']")
        assertThat(options).hasCount(2)
        assertThat(page.locator("#flight-plans-count")).hasText("Selected: 0 · max 8")
        assertThat(page.locator("#flight-plans-submit")).isDisabled()
        options.first().activate(phone)
        assertThat(page.locator("#flight-plans-count")).hasText("Selected: 1 · max 8")
        assertThat(options.first()).isChecked()
        assertThat(page.locator("#flight-plans-submit")).isEnabled()
        options.last().activate(phone)
        assertThat(page.locator("#flight-plans-count")).hasText("Selected: 2 · max 8")
        assertThat(options.last()).isChecked()
        if (phone) {
            options.last().scrollComposeInMainList(browserBottomInset = 140.0)
            aboveDock(page.locator("#flight-plans-submit"), options.first(), options.last())
        }
    }

    private fun preview(phone: Boolean) {
        page.locator("#flight-plans-submit").activate(phone)
        val country = page.locator("#flight-potential-row-country")
        assertThat(country).containsText("New countries: 1")
        val airports = page.locator("#flight-potential-row-airport")
        assertThat(airports).containsText("FRA")
        assertThat(airports).containsText("CDG")
        assertThat(airports).containsText("KRK")
        if (phone) {
            country.scrollComposeInMainList(browserBottomInset = 140.0)
            aboveDock(page.locator("#flight-plans-edit"), country)
        }
    }

    private fun Locator.activate(phone: Boolean) {
        if (phone) tapComposeInMainList(browserBottomInset = 140.0) else clickComposeInMainList()
    }

    private fun aboveDock(vararg targets: Locator) {
        val list = requireNotNull(page.locator("#main-scroll-list").boundingBox())
        val bottom = minOf(list.y + list.height, requireNotNull(page.viewportSize()).height - 140.0)
        for (target in targets) {
            val box = requireNotNull(target.boundingBox())
            assertTrue(box.y >= list.y && box.y + box.height <= bottom && box.x >= 0 && box.x + box.width <= 391,
                "The full control or result must clear the navigation and action bar")
        }
    }
}
