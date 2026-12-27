package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class NextTripWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `planned destinations keep their dates and selection on desktop`() = withFailureArtifact {
        exercise(false,
            { captureEvidence("next-trip-chip-wide") },
            { captureEvidence("next-trip-results-wide") },
            { captureEvidence("next-trip-flight-wide") },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `planned destinations open from phone filters and flight detail`() = withFailureArtifact {
        exercise(true,
            { captureEvidence("next-trip-chip-phone") },
            { captureEvidence("next-trip-results-phone") },
            { captureEvidence("next-trip-flight-phone") },
        )
    }

    private fun exercise(phone: Boolean, chipReady: () -> Unit, resultsReady: () -> Unit, flightReady: () -> Unit) {
        val later = JsonParser.parseString(
            seedManualFlight("LO3004", "KRK", "CDG", "2020-05-04T08:00", "2020-05-04T10:00", status = "PLANNED")
        ).asJsonObject.get("id").asString
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        page.navigate("$webBaseUrl/#/explore")
        if (phone) page.locator("#explore-filter-toggle").clickComposeInMainList()
        val chip = page.locator("#next-trip-chip")
        val nativeSearch = page.locator("input#explore-omni-search")
        // Exercise the real native input that must disappear underneath the dialog.
        // Keep a nonempty query on desktop to prove closing does not discard it.
        if (!phone) page.fillCompose("Search sights and UNESCO places", "Matterhorn", inMainList = true)
        val originalSearch = nativeSearch.inputValue()
        val inset = if (phone) 112.0 else 0.0
        fun frame(target: Locator) {
            val rect = checkNotNull(target.boundingBox())
            check(rect.y >= 0 && rect.y + rect.height <= checkNotNull(page.viewportSize()).height - inset)
        }
        chip.scrollComposeInMainList(browserBottomInset = inset)
        frame(chip)
        chipReady()
        chip.clickComposeInMainList(browserBottomInset = inset)
        val title = page.locator("#next-trip-title")
        val dialog = page.locator("#next-trip-dialog")
        val close = dialog.locator("#next-trip-close")
        assertThat(title).containsText("FRA")
        assertThat(nativeSearch).hasCount(0)
        val area = page.locator("#next-trip-area")
        assertThat(area).containsText("arrival airport")
        page.locator("#next-trip-change").clickCompose(requireWholeBounds = true)
        page.locator("#next-trip-option-$later").clickCompose()
        assertThat(title).containsText("CDG")
        val selected = requireNotNull(title.textContent())
        assertThat(area).containsText("arrival airport")
        assertThat(page.locator("#next-trip-source")).containsText("CDG")
        assertThat(page.locator("#next-trip-map")).isVisible()
        assertThat(page.locator("#next-trip-scale")).isVisible()
        val row = page.locator("[id^='next-trip-place-']").first()
        row.waitFor()
        assertThat(dialog.getByText("Sets this visit would complete: 0", com.microsoft.playwright.Locator.GetByTextOptions().setExact(true))).hasCount(0)
        frame(area)
        resultsReady()
        close.clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        assertThat(title).hasCount(0)
        assertThat(nativeSearch).hasCount(1)
        assertThat(nativeSearch).hasValue(originalSearch)
        chip.clickComposeInMainList(browserBottomInset = inset)
        assertThat(title).hasText(selected)
        assertThat(nativeSearch).hasCount(0)
        close.clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        assertThat(nativeSearch).hasCount(1)
        assertThat(nativeSearch).hasValue(originalSearch)
        page.navigate("$webBaseUrl/#/flights/$later")
        val link = page.locator("#next-trip-flight")
        link.scrollComposeInMainList(browserBottomInset = inset)
        frame(link)
        flightReady()
        link.clickComposeInMainList(browserBottomInset = inset)
        assertThat(title).hasText(selected)
        close.clickCompose(requireWholeBounds = true)
        assertThat(dialog).hasCount(0)
        assertThat(link).isVisible()
    }
}
