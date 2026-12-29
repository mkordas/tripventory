package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AirportRunwayWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `airport runways highlight a chosen direction on desktop`() = withFailureArtifact {
        chooseAndResetDirection()
        frameRunways()
        captureEvidence("airport-runway-wide", stable = true)
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `airport runways highlight a chosen direction on phone`() = withFailureArtifact {
        chooseAndResetDirection()
        frameRunways()
        captureEvidence("airport-runway-phone", stable = true)
    }

    private fun chooseAndResetDirection() {
        openKrakowWithSyntheticRunways()
        val map = page.locator("#airport-runway-map")
        map.scrollComposeInMainList(verticalInset = 88.0)
        assertThat(map).isVisible()
        assertThat(page.locator("#airport-runway-missing")).containsText("Hidden runways (position unknown): 1")

        // Tap the eastern label on the synthetic 07/25 strip, then reverse via the list.
        val diagram = checkNotNull(map.boundingBox())
        page.mouse().click(diagram.x + diagram.width - 28.0, diagram.y + diagram.height * 0.32)
        assertThat(page.locator("#airport-runway-direction")).containsText("From 25 towards 07")
        val end = page.locator("#airport-runway-end-07")
        end.scrollComposeInMainList(verticalInset = 88.0)
        end.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).containsText("From 07 towards 25")
        assertThat(page.locator("#airport-runway-simulated-note")).containsText("Simulated")

        val reset = page.locator("#airport-runway-reset")
        reset.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).hasCount(0)

        end.clickComposeInMainList()
        assertThat(page.locator("#airport-runway-direction")).containsText("From 07 towards 25")
    }

    /** Frames the diagram with the chosen direction above the phone navigation. */
    private fun frameRunways() {
        page.locator("#airport-runways").scrollComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        val note = checkNotNull(page.locator("#airport-runway-missing").boundingBox())
        check(note.y + note.height <= checkNotNull(page.viewportSize()).height - 96.0)
    }

    // The E2E catalogue has no runway rows, so add synthetic intersecting strips to the real profile.
    private fun openKrakowWithSyntheticRunways() {
        page.route("**/api/v1/airports/KRK") { route ->
            val response = route.fetch()
            check(response.ok()) { "The real airport fixture must load before adding runways" }
            val profile = JsonParser.parseString(response.text()).asJsonObject
            profile.add("runways", JsonParser.parseString(SYNTHETIC_RUNWAYS))
            route.fulfill(Route.FulfillOptions().setResponse(response).setBody(profile.toString()))
        }
        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        page.locator("#flight-history-header").waitFor()
        page.fillCompose("Search airports", "EPKK", inMainList = true)
        val result = page.locator("#airport-result-KRK")
        assertThat(result).isVisible()
        val profile = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/airports/KRK") },
            { result.clickComposeInMainList(minimumStableMillis = 350L) },
        )
        check(profile.ok()) { "Kraków passport must load successfully" }
        assertThat(page.locator("#airport-passport-header")).containsText("Kraków")
    }

    private companion object {
        val SYNTHETIC_RUNWAYS = """[
            {"runwayId":"TEST-1","sourceEdition":"TEST","lengthMeters":2550,"widthMeters":60,
             "le":{"designator":"07","latitude":50.0745,"longitude":19.7700},
             "he":{"designator":"25","latitude":50.0810,"longitude":19.8040}},
            {"runwayId":"TEST-2","sourceEdition":"TEST","lengthMeters":1200,"widthMeters":30,
             "le":{"designator":"15","latitude":50.0825,"longitude":19.7830},
             "he":{"designator":"33","latitude":50.0725,"longitude":19.7910}},
            {"runwayId":"TEST-3","sourceEdition":"TEST",
             "le":{"designator":"11"},"he":{"designator":"29"}}
        ]"""
    }
}
