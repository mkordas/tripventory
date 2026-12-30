package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * Actual backend archive -> journey download -> local saved-track recap.
 * The observations are a synthetic E2E fixture, never a real traveller's flight.
 * There is no intercepted journey response or external tracking call.
 */
class FlownPastWebE2ETest : WebE2ESupport() {
    private val providerActions = mutableListOf<String>()

    private fun seedRecordedArchive(missingAltitude: Boolean): String {
        val day = if (missingAltitude) "2025-06-16" else "2025-06-15"
        val id = JsonParser.parseString(seedManualFlight("TV1128", "KRK", "CDG",
            "${day}T08:00", "${day}T10:30")).asJsonObject.get("id").asString
        val response = httpClient.send(
            backendRequest("/__test/recorded-flight-track/$id?missingAltitude=$missingAltitude")
                .timeout(Duration.ofSeconds(10)).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(204, response.statusCode(), response.body())
        return id
    }

    private fun preparePublicCatalogue() {
        // Load the real validated offline place snapshot through Explore first.
        page.navigate("$webBaseUrl/#/explore/map")
        page.locator("[id^='explore-result-']").first().waitFor()
        page.fillCompose("Search countries, cities, sights or airports", "Matterhorn")
        page.locator("[id^='explore-result-']").filter(Locator.FilterOptions().setHasText("Matterhorn"))
            .first().waitFor()
    }

    private fun openSavedRecap(id: String, missingAltitude: Boolean, mobile: Boolean) {
        val journeySuffix = "/api/v1/flights/$id/journey"
        val result = page.waitForResponse({
            it.status() == 200 && it.request().method() == "GET" && it.url().endsWith(journeySuffix)
        }) { page.evaluate("location.hash='#/flights/$id/journey'") }
        val journey = JsonParser.parseString(result.text()).asJsonObject
        assertEquals(id, journey.get("flightId").asString)
        assertEquals("SAVED", journey.get("archiveState").asString)
        assertEquals("RECORDED_TRAJECTORY", journey.get("positionSource").asString)
        assertEquals("WINGBITS", journey.get("providerCode").asString,
            "The local fixture exercises the actual saved-archive reader schema, not a provider request")
        val track = journey.getAsJsonArray("flownTrack").map { it.asJsonObject }
        assertEquals(7, track.size)
        assertEquals(if (missingAltitude) 0 else 2, track.count { row ->
            row.get("altitudeMeters")?.let { !it.isJsonNull && it.asInt > 0 } == true
        })
        page.locator("#flight-journey-map").waitFor()
        val download = page.locator("#journey-download")
        if (mobile) download.tapCompose(bottomInset = 10.0) else download.clickCompose()
        page.locator("#journey-message-archive_saved").waitFor()
        val dismiss = page.locator("#journey-message-close")
        if (mobile) dismiss.tapCompose(bottomInset = 10.0) else dismiss.clickCompose()
        page.locator("#journey-manage-pack").waitFor()
        val back = page.locator("#flight-journey-back")
        if (mobile) back.tapCompose(bottomInset = 10.0) else back.clickCompose()
        page.waitForCondition { page.url().contains("#/flights/$id") && !page.url().contains("/journey") }
        val recap = page.locator("#flight-flown-past")
        recap.waitFor()
        recap.scrollComposeInMainList()
        assertThat(recap).containsText("You flew past")
        assertThat(page.locator("#flight-flown-past-gaps")).containsText("Parts of the track are missing")
        assertTrue(providerActions.isEmpty(), "A previously saved archive needs no download/identify provider action")
    }

    private fun assertKnownSights() {
        val recap = page.locator("#flight-flown-past")
        val rows = recap.locator("[id^='flight-flown-past-sight-']")
        rows.first().waitFor()
        assertTrue(rows.count() in 1..5, "Known measured segment must produce up to five actual catalogue sights")
        val matterhorn = page.locator("[id='flight-flown-past-sight-d6347f0c-a9dc-8e1b-dc49-837ce4a3035e']")
        assertThat(matterhorn).isVisible()
        assertTrue(matterhorn.getAttribute("aria-label").orEmpty().contains("Matterhorn"))
        // The Mont Blanc-adjacent segment has only one measured height; never credit it.
        assertThat(page.locator("[id='flight-flown-past-sight-da752542-2e25-a707-64be-da7b04e69b2f']")).hasCount(0)
        assertThat(page.locator("#flight-flown-past-note")).containsText("Clouds or darkness may hide the view")
        recap.scrollComposeInMainList()
    }

    private fun auditProviderActions() {
        page.onRequest { request ->
            val path = request.url().substringBefore('?')
            if (request.method() != "GET" && ("/journey/" in path || "/api/v1/visits" in path)) {
                providerActions += path
            }
        }
    }

    @Test
    @Tag("smoke")
    fun `desktop shows known sights from the saved measured segment without bridging the gap`() = withFailureArtifact {
        val id = seedRecordedArchive(missingAltitude = false)
        auditProviderActions()
        preparePublicCatalogue()
        openSavedRecap(id, missingAltitude = false, mobile = false)
        assertKnownSights()
        captureEvidence("flight-flown-past-recorded-fixture-wide")
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone shows the measured recap then explains missing altitude without guessed sights`() = withFailureArtifact {
        val measured = seedRecordedArchive(missingAltitude = false)
        val missing = seedRecordedArchive(missingAltitude = true)
        auditProviderActions()
        preparePublicCatalogue()
        openSavedRecap(measured, missingAltitude = false, mobile = true)
        assertKnownSights()
        captureEvidence("flight-flown-past-recorded-fixture-phone")
        page.locator("[id='flight-flown-past-sight-d6347f0c-a9dc-8e1b-dc49-837ce4a3035e']").tapCompose(bottomInset = 10.0)
        page.locator("#entity-page").waitFor()
        openSavedRecap(missing, missingAltitude = true, mobile = true)
        val empty = page.locator("#flight-flown-past-empty")
        assertThat(empty).containsText("Observed height is missing")
        assertThat(page.locator("[id^='flight-flown-past-sight-']")).hasCount(0)
        assertThat(page.locator("#flight-flown-past-note")).hasCount(0)
        page.locator("#flight-flown-past").scrollComposeInMainList()
        captureEvidence("flight-flown-past-missing-altitude-fixture-phone")
        assertTrue(providerActions.isEmpty())
    }
}
