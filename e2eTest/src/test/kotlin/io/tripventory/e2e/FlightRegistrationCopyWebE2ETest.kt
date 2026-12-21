package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.net.http.HttpRequest
import java.net.http.HttpResponse

class FlightRegistrationCopyWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `phone tap copies the persisted aircraft registration`() = withFailureArtifact {
        assumeTrue(context.browser()?.browserType()?.name() == "chromium")
        val created = JsonParser.parseString(
            seedManualFlight("LH1363", "KRK", "FRA", "2020-05-01T08:00", "2020-05-01T09:40", status = "PLANNED"),
        ).asJsonObject
        val id = created.get("id").asString
        val version = created.get("rowVersion").asLong
        val correction = httpClient.send(
            backendRequest("/api/v1/flights/$id")
                .header("Content-Type", "application/json")
                .method("PATCH", HttpRequest.BodyPublishers.ofString(
                    """{"expectedVersion":$version,"actualAircraftRegistration":"D-AIZX"}""",
                ))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, correction.statusCode(), "Persisting the fixture registration must succeed")

        context.grantPermissions(listOf("clipboard-read", "clipboard-write"))
        page.navigate("$webBaseUrl/#/flights/$id")
        assertThat(page.locator("#flight-header-compact")).isVisible()
        val registration = page.locator("#flight-detail-aircraft-registration")
        assertThat(registration).containsText("D-AIZX")
        page.evaluate("() => navigator.clipboard.writeText('keep until tap')")
        assertEquals("keep until tap", page.evaluate("() => navigator.clipboard.readText()"))
        val copy = registration.getByLabel("Copy aircraft registration", Locator.GetByLabelOptions().setExact(true))
        // Settle inside the actual main list before one real touch. The generic canvas
        // helper can briefly see the overlay target while wheel scrolling is still settling.
        copy.scrollComposeInMainList(verticalInset = 104.0)
        copy.tapComposeInMainList()
        assertThat(registration.getByLabel(
            "Copy aircraft registration. Copied", Locator.GetByLabelOptions().setExact(true),
        )).isVisible()
        page.waitForCondition { page.evaluate("() => navigator.clipboard.readText()") == "D-AIZX" }
    }
}
