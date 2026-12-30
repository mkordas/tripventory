package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpResponse
import java.util.regex.Pattern

/** The real catalogue and saved flights, never a fixture response for country seals. */
class CountrySealsWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `country seals show real completed and one away groups on desktop and phone`() = withFailureArtifact {
        // Independent stay landings, not connecting flights: the departure-only country is not credited.
        listOf("CPH", "OSL", "ARN", "HEL").forEachIndexed { index, airport ->
            val day = "2024-0${index + 2}-10"
            seedManualFlight("SK${1800 + index}", "KRK", airport, "${day}T08:00", "${day}T11:00")
        }
        val response = httpClient.send(backendRequest("/api/v1/collections").GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        val seals = JsonParser.parseString(response.body()).asJsonArray.map { it.asJsonObject }
            .filter { it.get("systemCode")?.takeUnless { code -> code.isJsonNull }?.asString?.startsWith("COUNTRY_SEAL_") == true }
        assertEquals(81, seals.size)
        fun collected(code: String): Int = seals.single { it.get("systemCode").asString == code }.get("visitedCount").asInt
        assertEquals(3, collected("COUNTRY_SEAL_SCANDINAVIA"))
        assertEquals(4, collected("COUNTRY_SEAL_NORDICS"))
        val nordicsId = seals.single { it.get("systemCode").asString == "COUNTRY_SEAL_NORDICS" }.get("id").asString

        page.navigate("$webBaseUrl/#/explore/collections")
        waitForCollectionsAnchor(page)
        val withinReach = page.locator("#country-seal-filter-within_reach")
        val completed = page.locator("#country-seal-filter-completed")
        val nordics = page.locator("#country-seal-tile-nordics")
        val scandi = page.locator("#country-seal-tile-scandinavia")
        val progress = page.locator("#country-seals-progress")
        withinReach.scrollComposeInMainList(minimumStableMillis = 350L)
        withinReach.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(nordics).hasAccessibleName(Pattern.compile("Nordic Five, 4 of 5, In progress"))
        assertThat(scandi).hasCount(0)
        nordics.scrollComposeInMainList(minimumStableMillis = 350L)
        captureEvidence("country-seals-one-away-wide", stable = true)

        completed.scrollComposeInMainList(minimumStableMillis = 350L)
        completed.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(scandi).hasAccessibleName(Pattern.compile("Scandi Trio, 3 of 3, Completed"))
        assertThat(nordics).hasCount(0)

        page.setViewportSize(390, 844)
        progress.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        assertThat(progress).containsText("/ 81")
        scandi.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        captureEvidence("country-seals-completed-phone", stable = true)

        withinReach.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        withinReach.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        page.setViewportSize(360, 800)
        nordics.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        val tile = requireNotNull(nordics.boundingBox())
        val dock = requireNotNull(page.locator("#navigation-overview").boundingBox())
        assertTrue(tile.x >= 0 && tile.x + tile.width <= 360 && tile.y + tile.height <= dock.y)
        captureEvidence("country-seals-one-away-360-phone", stable = true)

        // One deliberate failure must give an honest retry, not an empty seal.
        var memberRequests = 0
        val memberPath = "/api/v1/collections/$nordicsId/members"
        page.route("**$memberPath") { route ->
            if (++memberRequests == 1) route.fulfill(Route.FulfillOptions().setStatus(503)
                .setContentType("application/json").setBody("{}"))
            else route.resume()
        }
        nordics.clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        val detail = page.locator("#country-seal-detail")
        assertThat(detail).containsText("Nordic Five")
        assertThat(detail.locator("#country-seal-detail-error")).isVisible()
        assertThat(detail.locator("#country-seal-detail-retry")).isVisible()
        val actualMembers = page.waitForResponse({ it.url().endsWith(memberPath) }) {
            detail.locator("#country-seal-detail-retry").clickCompose(requireWholeBounds = true)
        }
        assertEquals(200, actualMembers.status())
        assertEquals(2, memberRequests)
        assertTrue(serverErrorResponses.remove("503 GET ${actualMembers.url()}"))
        consoleErrors.remove("Failed to load resource: the server responded with a status of 503 (Service Unavailable)")
        assertThat(detail).containsText("4 / 5 collected")
        assertThat(detail).containsText("Iceland")
        assertThat(detail).containsText("Missing")
        val close = detail.locator("#country-seal-detail-close")
        val closeBounds = requireNotNull(close.boundingBox())
        assertTrue(closeBounds.width >= 47 && closeBounds.height >= 47)
        captureEvidence("country-seal-detail-360-phone", stable = true)
        val why = detail.locator("#country-seal-why-counts")
        why.scrollComposeIntoView()
        val canonical = page.waitForResponse({ it.url().endsWith("/api/v1/collections/evidence") && it.request().method() == "POST" }) {
            why.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        }
        assertEquals(200, canonical.status())
        assertTrue(JsonParser.parseString(canonical.request().postData()).asJsonObject.get("seal").asBoolean)
        assertEquals(4, JsonParser.parseString(canonical.text()).asJsonObject.getAsJsonArray("items").size())
        assertThat(detail.locator("#country-seal-evidence-loading")).hasCount(0)
        close.clickCompose(requireWholeBounds = true, minimumStableMillis = 350L)
        assertThat(detail).hasCount(0)
        assertThat(nordics).hasAccessibleName(Pattern.compile("Nordic Five, 4 of 5, In progress"))
    }
}
