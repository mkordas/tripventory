package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path

/**
 * Real end-to-end coverage for Past Trips → Travel files (`TripExchangeCard`) without mocking
 * `/api/v1/stories/exchange/preview`. Never commits the previewed fixture, so account history stays clean.
 */
class TripExchangeWebE2ETest : WebE2ESupport() {

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `travel files show GPX privacy warning and Italy partial order review on phone`() = withFailureArtifact {
        val exportHint = openExportGpxAndVerifyWarning(mobile = true)
        captureEvidence("trip-exchange-export-gpx-phone", stable = true)
        assertAbovePhoneDock(exportHint, "GPX private location warning")

        val orderEdges = uploadItalyAndVerifyReview(mobile = true)
        captureEvidence("trip-exchange-review-phone", stable = true)
        assertAbovePhoneDock(orderEdges, "Italy partial order edges")
    }

    @Test
    @Tag("smoke")
    fun `travel files show GPX privacy warning and Italy partial order review on desktop`() = withFailureArtifact {
        openExportGpxAndVerifyWarning(mobile = false)
        captureEvidence("trip-exchange-export-gpx-wide", stable = true)

        uploadItalyAndVerifyReview(mobile = false)
        captureEvidence("trip-exchange-review-wide", stable = true)
    }

    private fun openExportGpxAndVerifyWarning(mobile: Boolean): Locator {
        page.navigate("$webBaseUrl/#/trips")
        val toggle = page.locator("#exchange-toggle")
        toggle.waitFor()
        if (mobile) toggle.scrollComposeInMainList(browserBottomInset = 156.0)
        toggle.clickComposeInMainList()

        val exportChip = page.locator("#exchange-export")
        exportChip.waitFor()
        if (mobile) exportChip.scrollComposeInMainList(browserBottomInset = 156.0)
        exportChip.clickComposeInMainList()

        val gpxChip = page.locator("#exchange-format-gpx")
        gpxChip.waitFor()
        if (mobile) gpxChip.scrollComposeInMainList(browserBottomInset = 156.0)
        gpxChip.clickComposeInMainList()

        val hint = page.locator("#exchange-export-hint")
        assertThat(hint).hasText("Includes recorded GPS tracks and places with coordinates. This file may reveal private locations.")
        if (mobile) {
            hint.scrollComposeInMainList(browserBottomInset = 156.0)
            assertAbovePhoneDock(hint, "GPX private location warning")
        } else {
            hint.scrollComposeIntoView()
        }
        return hint
    }

    private fun uploadItalyAndVerifyReview(mobile: Boolean): Locator {
        val importChip = page.locator("#exchange-import")
        importChip.waitFor()
        if (mobile) importChip.scrollComposeInMainList(browserBottomInset = 156.0)
        importChip.clickComposeInMainList()

        assertThat(page.getByText("Location files may reveal private places.")).isVisible()

        val italyFixture = resolveItalyFixture()
        val pick = page.locator("#exchange-pick")
        if (mobile) pick.scrollComposeInMainList(browserBottomInset = 156.0)
        val picker = page.waitForFileChooser { pick.clickComposeInMainList() }
        val response = page.waitForResponse({ resp ->
            resp.request().method() == "POST" && URI.create(resp.url()).path == "/api/v1/stories/exchange/preview"
        }) {
            picker.setFiles(italyFixture)
        }
        assertTrue(response.ok(), "Exchange preview failed: ${response.status()} ${response.text()}")
        val preview = JsonParser.parseString(response.text()).asJsonObject
        val journey = preview.getAsJsonArray("journeys").single().asJsonObject
        assertEquals(6, journey.getAsJsonArray("orderEdges").size(), "Italy fixture must preserve all 6 precedence links")

        val orderEdges = page.locator("#exchange-order-edges")
        orderEdges.waitFor()
        assertThat(orderEdges).containsText("Bus")
        assertThat(orderEdges).containsText("Car")
        assertThat(orderEdges).containsText("Siena")
        assertThat(orderEdges).containsText("Florence")
        assertThat(orderEdges).containsText("Rome")
        assertThat(orderEdges).containsText("→")
        assertThat(page.locator("#exchange-confirm")).isVisible()
        if (mobile) {
            orderEdges.scrollComposeInMainList(browserBottomInset = 156.0)
            assertAbovePhoneDock(orderEdges, "Italy partial order edges")
        } else {
            orderEdges.scrollComposeIntoView()
        }
        return orderEdges
    }

    private fun assertAbovePhoneDock(target: Locator, label: String) {
        val dock = page.locator("#global-quick-capture")
        page.waitForCondition {
            val bounds = target.boundingBox() ?: return@waitForCondition false
            val dockBounds = dock.boundingBox() ?: return@waitForCondition false
            bounds.y >= 0.0 && bounds.y + bounds.height <= dockBounds.y - 8.0
        }
        val bounds = requireNotNull(target.boundingBox()) { "$label bounds missing" }
        val dockBounds = requireNotNull(dock.boundingBox()) { "Phone dock bounds missing" }
        assertTrue(
            bounds.y >= 0.0 && bounds.y + bounds.height <= dockBounds.y - 8.0,
            "$label must sit fully above the fixed phone dock: target=$bounds dock=$dockBounds"
        )
    }

    private fun resolveItalyFixture(): Path =
        listOf(
            Path.of("backend/src/test/resources/exchange/italy.tvx.json"),
            Path.of("../backend/src/test/resources/exchange/italy.tvx.json")
        ).firstOrNull(Files::isRegularFile)
            ?: error("Could not locate backend/src/test/resources/exchange/italy.tvx.json from ${Path.of("").toAbsolutePath()}")
}
