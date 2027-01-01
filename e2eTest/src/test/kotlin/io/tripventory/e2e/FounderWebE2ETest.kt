package io.tripventory.e2e

import com.google.gson.JsonParser
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** TV-1300. The score comes from the real server. Founder texts are synthetic and served by the browser route. */
class FounderWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `one score names its author and the profile returns to the same place`() = withFailureArtifact {
        serveFounder("", PROFILE)
        val id = openRatedSight()
        val byline = page.locator("#founder-byline")
        byline.scrollComposeInMainList(minimumStableMillis = 350L)
        assertThat(byline).hasCount(1)
        assertThat(page.locator("#entity-hero-score")).hasCount(1)
        captureEvidence("founder-score-wide", stable = true)

        byline.clickComposeInMainList(minimumStableMillis = 350L)
        assertThat(page.locator("#founder-author-sheet")).isVisible()
        page.locator("#founder-author-profile").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        assertThat(page.getByText("Synthetic opening line.")).isVisible()
        assertTrue(page.url().endsWith("#/michal"))
        captureEvidence("founder-profile-wide", stable = true)

        page.locator("#founder-back").clickCompose(bottomInset = 0.0, minimumStableMillis = 350L)
        page.locator("#entity-name").waitFor()
        assertTrue(page.url().endsWith("#/explore/$id"), "Closing the profile returns to the same place")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone shows the founder note once and opens the rest in place`() = withFailureArtifact {
        page.route("**/api/v1/public/web/founder/places/**") { route ->
            val id = route.request().url().substringBefore('?').substringAfterLast('/')
            route.json(TAKE.replace("PLACE_ID", id))
        }
        openRatedSight()
        val note = page.locator("#founder-take")
        note.scrollComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        assertThat(note).hasCount(1)
        assertThat(page.getByText("Synthetic verdict.")).isVisible()
        assertThat(page.getByText("Synthetic best for.")).hasCount(0)
        captureEvidence("founder-note-phone", stable = true)
        val url = page.url()
        page.locator("#founder-take-more").clickComposeInMainList(browserBottomInset = 88.0, minimumStableMillis = 350L)
        assertThat(page.getByText("Synthetic best for.")).hasCount(1)
        assertEquals(url, page.url(), "More text opens without leaving the place")
    }

    @Test
    @Tag("mobile")
    @Tag("smoke")
    fun `phone journey link opens the stops`() = withFailureArtifact {
        serveFounder("/journeys/synthetic", JOURNEY)
        page.navigate("$webBaseUrl/#/michal/journey/synthetic")
        assertThat(page.getByText("Synthetic journey")).isVisible()
        assertThat(page.getByText("Synthetic first stop").first()).isVisible()
        captureEvidence("founder-journey-phone", stable = true)
    }

    private fun openRatedSight(): String {
        val response = page.waitForResponse(
            { it.request().method() == "GET" && it.url().substringBefore('?').endsWith("/api/v1/sights/top-1000") },
        ) { page.navigate(webBaseUrl) }
        val id = JsonParser.parseString(response.text()).asJsonArray.map { it.asJsonObject }
            .first { it.get("name").asString == "Petra" }.get("geoEntityId").asString
        page.navigate("$webBaseUrl/#/explore/$id")
        page.locator("#entity-name").waitFor()
        return id
    }

    private fun serveFounder(path: String, body: String) =
        page.route({ it.substringBefore('?').endsWith("/api/v1/public/web/founder$path") }) { it.json(body) }

    private fun Route.json(body: String) = fulfill(Route.FulfillOptions().setStatus(200).setContentType("application/json")
        .setHeaders(mapOf("Access-Control-Allow-Origin" to webBaseUrl, "Access-Control-Allow-Credentials" to "true")).setBody(body))

    private companion object {
        const val PROFILE = """{"locale":"en","texts":[{"field":"HEADLINE","body":"Synthetic opening line."},
            {"field":"INTRO","body":"Synthetic introduction."}],"stats":{"countries":3,"continents":3},"countries":[
            {"mapKey":"POL","name":"Poland"},{"mapKey":"BRA","name":"Brazil"},{"mapKey":"AUS","name":"Australia"}]}"""
        const val TAKE = """{"geoEntityId":"PLACE_ID","locale":"en","texts":[{"field":"VERDICT","body":"Synthetic verdict."},
            {"field":"INSIDER_TIP","body":"Synthetic tip."},{"field":"DETOUR","body":"Synthetic detour."},
            {"field":"BEST_FOR","body":"Synthetic best for."}],"marks":[{"kind":"FOUNDERS_PICK"}]}"""
        const val JOURNEY = """{"slug":"synthetic","locale":"en","title":"Synthetic journey","texts":[],"stops":[
            {"position":0,"geoEntityId":"11111111-1111-4111-8111-111111111111","entityType":"ATTRACTION","name":"Synthetic first stop","day":1,
             "point":{"latitude":46.0,"longitude":8.0},"categoryCode":"PEAK"},
            {"position":1,"geoEntityId":"22222222-2222-4222-8222-222222222223","entityType":"ATTRACTION","name":"Synthetic second stop","day":2,
             "point":{"latitude":44.5,"longitude":11.3},"categoryCode":"OLD_TOWN"}]}"""
    }
}
