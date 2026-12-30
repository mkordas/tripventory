package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue

class PlaceCoordinateCopyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `copy a catalogue pin from the desktop place card`() = withFailureArtifact {
        val exact = verifyCopy()
        val location = page.locator("#entity-location")
        val copy = page.locator("#entity-coordinate-copy")
        page.waitForCondition {
            val locationBounds = location.boundingBox()
            val copyBounds = copy.boundingBox()
            locationBounds != null && copyBounds != null &&
                locationBounds.x + locationBounds.width <= copyBounds.x + 1.0 &&
                kotlin.math.abs(locationBounds.y + locationBounds.height / 2 -
                    copyBounds.y - copyBounds.height / 2) <= 2.0
        }
        captureEvidence("place-coordinate-copy-wide")
        verifyDeniedCopyCanBeRetried(exact)

        val mapRequests = mutableListOf<String>()
        context.route("https://www.google.com/maps/search/**") { route ->
            mapRequests += route.request().url()
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setBody("Local map fixture"))
        }
        location.clickComposeInMainList()
        page.waitForCondition { mapRequests.isNotEmpty() }
        val url = java.net.URI.create(mapRequests.single())
        assertEquals("www.google.com", url.host)
        assertEquals("/maps/search/", url.path)
        assertEquals(setOf("api=1", "query=${exact.replace(", ", ",")}"), url.query.split('&').toSet())
        assertEquals(exact, page.evaluate("() => navigator.clipboard.readText()"),
            "Opening the separate map target must not change the copied coordinates")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `copy a catalogue pin from the phone place card`() = withFailureArtifact {
        verifyCopy()
        captureEvidence("place-coordinate-copy-phone")
    }

    private fun verifyCopy(): String {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium", "clipboard permission test uses Chromium")
        context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
        page.navigate(webBaseUrl)
        page.locator("#navigation-explore").clickCompose()
        page.fillCompose("Search countries, cities, sights or airports", "Colosseum")
        // The landmark preview and visit-capable UNESCO card have different identities.
        val row = page.locator("#explore-place-list [id^='explore-result-']:not([id='explore-result-sight:colosseum']):not([id^='explore-result-sight:colosseum-art-ready-'])")
            .filter(Locator.FilterOptions().setHasText("Colosseum"))
        assertThat(row).hasCount(1)
        assertThat(row.locator("[id^=explore-unesco-kind-]")).hasAccessibleName(java.util.regex.Pattern.compile("UNESCO · .+"))
        val detail = row.locator("[id^='explore-place-open-']")
        detail.waitFor()
        val id = UUID.fromString(checkNotNull(detail.getAttribute("id")).removePrefix("explore-place-open-"))
        val response = page.waitForResponse(
            { it.url().endsWith("/api/v1/entities/$id") && it.request().method() == "GET" },
            { detail.clickComposeInMainList() }
        )
        assertTrue(response.ok(), "The exact selected attraction card must load")
        page.waitForCondition { page.url().endsWith("#/explore/$id") }

        val coordinates = page.evaluate(
            "raw => { const p = JSON.parse(raw); return [p.latitude, p.longitude]; }", response.text()
        ) as List<*>
        val exact = coordinates.joinToString(", ") {
            val value = (it as Number).toDouble()
            BigDecimal.valueOf(kotlin.math.round(value * 1_000_000) / 1_000_000).stripTrailingZeros().toPlainString()
        }
        // The live-sharing control loads asynchronously above the map on phones.
        // Wait for this fixture's no-consent state before measuring the copy target.
        page.locator("#entity-setup-live-sharing").waitFor()
        page.locator("#sight-map-expand").waitFor()
        page.locator("#entity-coordinate-copy").clickComposeInMainList(
            browserBottomInset = if (checkNotNull(page.viewportSize()).width < 600) 96.0 else 0.0,
            minimumStableMillis = 350L,
        )
        assertThat(page.locator("#entity-coordinate-copy-result")).hasText("Coordinates copied")
        assertThat(page.locator("#entity-location")).isVisible()
        assertEquals(exact, page.evaluate("() => navigator.clipboard.readText()"), "Copy the exact loaded pin, not a nearby or rounded point")
        return exact
    }

    private fun verifyDeniedCopyCanBeRetried(exact: String) {
        val copy = page.locator("#entity-coordinate-copy")
        val result = page.locator("#entity-coordinate-copy-result")
        val sentinel = "previous clipboard contents"
        page.evaluate("value => navigator.clipboard.writeText(value)", sentinel)
        page.evaluate("""
            () => Object.defineProperty(navigator.clipboard, 'writeText', {
                configurable: true,
                value: () => Promise.reject(new DOMException('Denied', 'NotAllowedError'))
            })
        """.trimIndent())
        try {
            copy.clickComposeInMainList()
            assertThat(result).hasText("Couldn’t copy coordinates")
            assertEquals(sentinel, page.evaluate("() => navigator.clipboard.readText()"))
        } finally {
            page.evaluate("() => delete navigator.clipboard.writeText")
        }
        copy.clickComposeInMainList()
        assertThat(result).hasText("Coordinates copied")
        assertEquals(exact, page.evaluate("() => navigator.clipboard.readText()"))
    }

}
