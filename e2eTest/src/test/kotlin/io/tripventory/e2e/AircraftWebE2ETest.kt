package io.tripventory.e2e

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.microsoft.playwright.Page
import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("smoke")
class AircraftWebE2ETest : WebE2ESupport() {
    /** Real account rows; only the aircraft types, which no provider reports here, are a synthetic fixture. */
    private fun withTypes(types: Map<String, String>) {
        page.route("**/api/v1/flights*") { route ->
            if (route.request().method() != "GET") return@route route.resume()
            val actual = route.fetch()
            val rows = JsonParser.parseString(actual.text())
            if (rows.isJsonArray) rows.asJsonArray.forEach { row ->
                val flight: JsonObject = row.asJsonObject.getAsJsonObject("flight")
                types[flight["flightNumber"].asString]?.let { flight.addProperty("aircraftTypeCode", it) }
            }
            route.fulfill(Route.FulfillOptions().setStatus(actual.status()).setContentType("application/json").setBody(rows.toString()))
        }
    }

    private fun openFlight() {
        val id = JsonParser.parseString(seedManualFlight("LO281", "KRK", "FRA", "2024-05-01T08:00", "2024-05-01T09:40")).asJsonObject["id"].asString
        withTypes(mapOf("LO281" to "B788"))
        page.navigate("$webBaseUrl/#/flights/$id")
        val stage = page.locator("#flight-aircraft-stage")
        stage.scrollComposeInMainList()
        assertThat(stage).isVisible()
        val name = stage.getAttribute("aria-label").orEmpty()
        assertTrue("787-8" in name && "LOT" in name, name)
        assertThat(page.locator("#flight-aircraft-note")).containsText("Simplified airline livery")
    }

    @Test
    fun `wide flight shows its aircraft in the airline livery`() = withFailureArtifact {
        openFlight()
        captureEvidence("aircraft-flight-wide", stable = true)
    }

    @Test
    @Tag("mobile")
    fun `phone flight turns its aircraft and stays usable`() = withFailureArtifact {
        openFlight()
        captureEvidence("aircraft-flight-phone", stable = true)
        val box = checkNotNull(page.locator("#flight-aircraft-stage").boundingBox())
        val x = box.x + box.width * 0.7; val y = box.y + box.height / 2
        page.mouse().move(x, y)
        page.mouse().down()
        for (i in 1..20) page.mouse().move(x - i * 8.0, y)
        page.mouse().up()
        assertThat(page.locator("#flight-aircraft-stage")).isVisible()
        page.goBack()
        assertThat(page.locator("#flight-aircraft-stage")).hasCount(0)
    }

    @Test
    @Tag("mobile")
    fun `phone lists own airlines with their aircraft`() = withFailureArtifact {
        seedManualFlight("FR1902", "KRK", "FRA", "2023-05-01T08:00", "2023-05-01T09:40")
        seedManualFlight("FR1903", "FRA", "KRK", "2023-05-08T08:00", "2023-05-08T09:40")
        seedManualFlight("EK180", "KRK", "FRA", "2024-05-01T08:00", "2024-05-01T09:40")
        withTypes(mapOf("FR1902" to "B738", "FR1903" to "B738", "EK180" to "B77W"))
        page.navigate("$webBaseUrl/#/flights")
        page.waitForReadyFlightHistory()
        page.openAirportTools()
        val first = page.locator("#airline-card-ryanair")
        val main = page.locator("#main-scroll-list")
        for (step in 1..30) {
            if (first.count() == 1) break
            val bounds = checkNotNull(main.boundingBox())
            page.mouse().move(bounds.x + 8.0, bounds.y + bounds.height / 2.0)
            page.mouse().wheel(0.0, bounds.height * 0.65)
            runCatching { page.waitForCondition({ first.count() == 1 }, Page.WaitForConditionOptions().setTimeout(500.0)) }
        }
        first.scrollComposeInMainList()
        assertThat(first).containsText("Ryanair")
        assertThat(first).containsText("Boeing 737-800")
        assertEquals(1, first.locator("#aircraft-picture").count())
        assertThat(page.locator("#airline-card-emirates")).containsText("Emirates")
        captureEvidence("aircraft-airlines-phone", stable = true)
    }
}
