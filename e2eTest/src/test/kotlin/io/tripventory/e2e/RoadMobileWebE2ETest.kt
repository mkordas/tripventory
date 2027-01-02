package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class RoadMobileWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("touch")
    fun `dated road stops populate the existing mobile editor`() = withFailureArtifact {
        page.setViewportSize(390, 844)
        page.clock().setFixedTime("2027-01-01T12:00:00Z")
        val trip = """[{"id":"SYNTH-ROAD","activityId":"SYNTH-ACTIVITY","title":"East Africa",
            "captureMode":"HISTORICAL","status":"PLANNED","startsOn":"2027-02-13","endsOn":"2027-02-16",
            "rowVersion":1,"createdAt":"2027-01-01T00:00:00Z","cityStops":[
            {"id":"SYNTH-ONE","ordinal":1,"geoEntityId":"TEST-ENTEBBE","cityName":"Entebbe",
            "countryNames":["Uganda"],"arrivalOn":"2027-02-13","departureOn":"2027-02-14"},
            {"id":"SYNTH-TWO","ordinal":2,"geoEntityId":"TEST-KIGALI","cityName":"Kigali",
            "countryNames":["Rwanda"],"arrivalOn":"2027-02-14","departureOn":"2027-02-16"}]}]"""
        page.route("**/api/v1/road-trips") { route ->
            if (route.request().method() == "GET") {
                route.fulfill(Route.FulfillOptions().setContentType("application/json").setBody(trip))
            } else route.resume()
        }
        page.navigate("$webBaseUrl/#/trips/SYNTH-ROAD")
        val card = page.locator("#cp-mobile")
        assertThat(card).containsText("Uganda", com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(30_000.0))
        card.tapCompose(bottomInset = 96.0, minimumStableMillis = 350L)
        page.locator("#cp-mobile-pl").tapCompose(bottomInset = 32.0, minimumStableMillis = 350L)
        page.locator("#cp-mobile-route").tapCompose(bottomInset = 64.0, minimumStableMillis = 350L)
        val details = page.locator("#cp-mobile-details")
        assertThat(details).containsText("2. Rwanda")
        val second = page.locator("#cp-mobile-stop-1")
        second.scrollComposeIntoView(bottomInset = 128.0, minimumStableMillis = 350L)
        assertThat(second).containsText("Rwanda")
        assertThat(page.locator("#cp-mobile-days-label-1")).containsText("Days")
        assertThat(page.locator("#cp-mobile-usage-label-1")).containsText("Planned data for this stop")
        assertThat(page.locator("#cp-mobile-remove-1")).containsText("Remove stop")
        captureEvidence("mobile-road-stops-phone", stable = true)
    }
}
