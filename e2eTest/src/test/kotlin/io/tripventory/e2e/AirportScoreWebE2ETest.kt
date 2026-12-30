package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class AirportScoreWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `rated airport shows the published total and rank`() = withFailureArtifact {
        openRatedAirport()
        val score = checkNotNull(page.locator("#airport-passport-score").boundingBox())
        val passport = checkNotNull(page.locator("#airport-passport").boundingBox())
        val header = checkNotNull(page.locator("#airport-passport-left").boundingBox())
        val right = checkNotNull(page.locator("#airport-passport-right").boundingBox())
        assertTrue(kotlin.math.abs(score.width - passport.width) <= 2.0 &&
            score.y >= maxOf(header.y + header.height, right.y + right.height) - 1.0,
            "The rated score must span the passport below both compact summary columns")
        captureEvidence("airport-score-wide", stable = true)
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone airport score clears the navigation bar`() = withFailureArtifact {
        openRatedAirport()
        val score = checkNotNull(page.locator("#airport-passport-score").boundingBox())
        val nav = checkNotNull(page.locator("#navigation-flights").boundingBox())
        assertTrue(score.y >= 0 && score.y + score.height < nav.y)
        captureEvidence("airport-score-phone", stable = true)
    }

    private fun openRatedAirport() {
        // Keep the real snapshot and replace only one rating. The connections test covers unrated KRK.
        page.route("**/api/v1/airports/snapshot") { route ->
            val response = route.fetch()
            assertTrue(response.ok())
            val snapshot = JsonParser.parseString(response.text()).asJsonObject
            assertTrue(snapshot.get("publishedScoresAvailable").asBoolean, "Real server must declare rating coverage")
            val airport = snapshot.getAsJsonArray("airports").single { it.asJsonObject.get("iataCode").asString == "KRK" }
            airport.asJsonObject.add("score", JsonParser.parseString(
                """{"score":{"wow":900,"uniqueness":800,"significance":700,"atmosphere":600,"experience":500,
                   "rationale":"Synthetic fixture","source":"TEST","status":"REVIEWED"},
                   "rank":2,"ordinal":2,"rankedCount":10,"reviewedOn":"2025-03-01"}"""
            ))
            route.fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
                .setHeaders(response.headers().filterKeys {
                    it.lowercase() !in setOf("content-length", "content-encoding", "transfer-encoding", "etag")
                }).setBody(snapshot.toString()))
        }
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        assertThat(page.locator("#flight-history-total")).isVisible()
        page.openAirportTools()
        page.locator("#airport-search").scrollComposeInMainList()
        page.fillCompose("Search airports", "EPKK")
        page.locator("#airport-result-KRK").clickComposeInMainList()
        val score = page.locator("#airport-passport-score")
        score.scrollComposeInMainList(browserBottomInset = if (checkNotNull(page.viewportSize()).width < 600) 88.0 else 0.0,
            minimumStableMillis = 350L)
        assertThat(score.getByText("No. 2 of 10 rated airports")).isVisible()
        assertThat(score.locator("#sight-score-ranked-total")).containsText("7.50")
        assertThat(score.getByText("Discover")).isVisible()
        assertThat(score.getByText("Comfort")).isVisible()
        assertThat(page.locator("#airport-passport-unrated")).hasCount(0)
        assertThat(page.locator("#airport-passport-score-unknown")).hasCount(0)
    }
}
