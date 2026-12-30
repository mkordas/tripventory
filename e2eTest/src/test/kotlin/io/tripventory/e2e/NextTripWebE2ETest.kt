package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import kotlin.math.abs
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

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `close stays under the same finger when a cold trip dialog loads on a short phone`() = withFailureArtifact {
        page.setViewportSize(360, 640)
        val flight = JsonParser.parseString(
            seedManualFlight("LO3004", "KRK", "CDG", "2020-05-04T08:00", "2020-05-04T10:00", status = "PLANNED")
        ).asJsonObject.get("id").asString
        // Fresh context: hold real catalogue GETs, including any startup refresh, not a fake result.
        val held = mutableListOf<Route>()
        var released = false
        fun isCatalogue(url: String) = url.substringBefore('?').endsWith("/api/v1/places/snapshot")
        page.route("**/api/v1/places/snapshot*") { route ->
            if (!released && route.request().method() == "GET" && isCatalogue(route.request().url())) held += route
            else route.resume()
        }
        fun releaseCatalogue() {
            released = true
            val pending = held.toList()
            held.clear()
            pending.forEach { it.resume() }
        }
        try {
            page.navigate("$webBaseUrl/#/flights/$flight")
            // The cold place catalogue remains held; wait for the real, independent
            // flight header to hydrate before sampling a physical link coordinate.
            // The shipped LOT artwork loads asynchronously after the name.
            assertThat(page.locator("#flight-detail-airline")).containsText("LOT Polish Airlines")
            assertThat(page.locator("#flight-detail-airline-logo")).isVisible()
            val originCard = page.locator("#airport-card-KRK")
            val destinationCard = page.locator("#airport-card-CDG")
            assertThat(originCard).hasAccessibleName(java.util.regex.Pattern.compile(".*Kraków John Paul II International Airport.*"))
            assertThat(destinationCard).hasAccessibleName(java.util.regex.Pattern.compile(".*Paris Charles de Gaulle Airport.*"))
            assertThat(originCard).isVisible()
            assertThat(destinationCard).isVisible()
            val link = page.locator("#next-trip-flight")
            link.clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 350L)
            val dialog = page.locator("#next-trip-dialog")
            val close = dialog.locator("#next-trip-close")
            assertThat(page.locator("#next-trip-title")).containsText("CDG")
            page.waitForCondition { held.isNotEmpty() }
            assertThat(page.locator("#next-trip-loading")).isVisible()
            assertThat(page.locator("#next-trip-map")).hasCount(0)
            close.scrollComposeIntoView(bottomInset = 0.0, minimumStableMillis = 350L)
            val before = requireNotNull(close.boundingBox())
            assertTrue(before.y >= 0 && before.y + before.height <= 640 && before.x >= 0 && before.x + before.width <= 360)
            val response = page.waitForResponse(
                { it.request().method() == "GET" && isCatalogue(it.url()) },
                { releaseCatalogue() },
            )
            assertEquals(200, response.status(), "The cold dialog must use the real place catalogue")
            assertThat(page.locator("#next-trip-loading")).hasCount(0)
            assertThat(page.locator("#next-trip-source")).containsText("CDG")
            assertThat(page.locator("#next-trip-map")).isVisible()
            page.locator("[id^='next-trip-place-']").first().waitFor()
            close.scrollComposeIntoView(bottomInset = 0.0, minimumStableMillis = 350L)
            val after = requireNotNull(close.boundingBox())
            assertTrue(abs(before.x - after.x) <= 2 && abs(before.y - after.y) <= 2 &&
                abs(before.width - after.width) <= 2 && abs(before.height - after.height) <= 2,
                "Loading moved the Close target: before=$before after=$after")
            // One real pointer click at the location sampled while loading, not a new locator click.
            page.mouse().click(before.x + before.width / 2.0, before.y + before.height / 2.0)
            assertThat(dialog).hasCount(0)
            assertThat(link).isVisible()
        } finally {
            if (!released) releaseCatalogue()
        }
    }

    private fun exercise(phone: Boolean, chipReady: () -> Unit, resultsReady: () -> Unit, flightReady: () -> Unit) {
        val later = JsonParser.parseString(
            seedManualFlight("LO3004", "KRK", "CDG", "2020-05-04T08:00", "2020-05-04T10:00", status = "PLANNED")
        ).asJsonObject.get("id").asString
        seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED")
        page.navigate("$webBaseUrl/#/explore")
        if (phone) page.clickVisibleExploreTool("explore-filter-toggle")
        val chip = page.locator("#next-trip-chip")
        val nativeSearch = page.locator("input#explore-omni-search")
        // Exercise the real native input that must disappear underneath the dialog.
        // Keep a nonempty query on desktop to prove closing does not discard it.
        if (!phone) {
            assertThat(nativeSearch).isInViewport()
            assertThat(nativeSearch).isEditable()
            page.fillCompose("Search sights and UNESCO places", "Matterhorn")
        }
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
        assertThat(area).containsText("arrival airport")
        assertThat(page.locator("#next-trip-map")).isVisible()
        close.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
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
        assertThat(area).containsText("arrival airport")
        assertThat(page.locator("#next-trip-source")).containsText("CDG")
        assertThat(page.locator("#next-trip-map")).isVisible()
        close.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(dialog).hasCount(0)
        assertThat(link).isVisible()
    }
}
