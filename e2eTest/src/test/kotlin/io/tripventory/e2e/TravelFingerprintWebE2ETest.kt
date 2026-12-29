package io.tripventory.e2e

import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.Locale

/** The Travel Fingerprint in the real app: counted countries of the account, one of them alone and the way back. */
class TravelFingerprintWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `the fingerprint shows the counted countries and opens one of them`() = withFailureArtifact {
        val trips = listOf("FRA" to "2016-03-04", "CDG" to "2017-05-06", "SIN" to "2018-02-03", "FMN" to "2019-06-07")
        trips.forEachIndexed { index, (airport, day) -> seedManualFlight("TV${100 + index}", "KRK", airport, "${day}T08:00", "${day}T20:00") }
        addInventedCountries()
        page.navigate("$webBaseUrl/#/overview")
        val summary = page.locator("#travel-fingerprint-summary")
        summary.scrollComposeInMainList(verticalInset = 24.0)
        assertThat(summary).hasText("${4 + INVENTED.size} countries · 6 continents")
        captureEvidence("travel-fingerprint-overview-wide")

        page.locator("#travel-fingerprint-open").clickComposeInMainList()
        page.locator("#travel-fingerprint-canvas").waitFor()
        assertTrue(page.url().endsWith("#/overview/fingerprint"), page.url())
        captureEvidence("travel-fingerprint-full-wide", stable = true)
        val picker = page.locator("#travel-fingerprint-year-picker")
        picker.clickCompose(requireWholeBounds = true)
        page.locator("#travel-fingerprint-year-2023").clickCompose(requireWholeBounds = true)
        assertThat(picker).hasText("2023")
        assertThat(page.locator("#travel-fingerprint-year-2023")).hasCount(0)
        page.locator("#travel-fingerprint-reset").clickCompose()
        assertThat(picker).hasText("2024")
        page.locator("#travel-fingerprint-row-3").clickCompose()
        assertThat(page.locator("#travel-fingerprint-number")).hasText("Country #3")
        page.setViewportSize(390, 844)
        page.waitForCondition { (page.locator("#travel-fingerprint-canvas").boundingBox()?.width ?: 999.0) <= 390.0 }
        captureEvidence("travel-fingerprint-focus-phone", stable = true)
        // A refresh returns to the same place.
        page.reload()
        page.locator("#travel-fingerprint-canvas").waitFor()
        page.locator("#travel-fingerprint-back").clickCompose()
        page.locator("#travel-fingerprint-summary").waitFor()
        assertEquals("#/overview", page.evaluate("() => location.hash"))

        // A visible fingerprint adds one lazy item before the legacy Overview widgets.
        // Observe the actual destination before any helper can scroll to it.
        page.navigate("$webBaseUrl/#/explore/ledger")
        val ledger = page.locator("#explore-ledger-screen")
        val list = page.locator("#main-scroll-list")
        page.waitForCondition {
            val viewport = list.boundingBox() ?: return@waitForCondition false
            val panel = ledger.boundingBox() ?: return@waitForCondition false
            panel.height > 0 && panel.y >= viewport.y - 1 &&
                panel.y < viewport.y + viewport.height / 2
        }
    }

    @Test
    @Tag("smoke")
    fun `a flight to a new country offers its reveal where it was added`() = withFailureArtifact {
        seedManualFlight("TV200", "KRK", "CDG", "2017-05-06T08:00", "2017-05-06T20:00")
        page.setViewportSize(390, 844)
        page.navigate("$webBaseUrl/#/overview")
        page.locator("#travel-fingerprint-summary").scrollComposeInMainList(verticalInset = 24.0)
        assertThat(page.locator("#travel-fingerprint-summary")).hasText("1 country · 1 continent")
        assertThat(page.locator("#travel-fingerprint-bar")).hasCount(0)

        page.navigate("$webBaseUrl/#/flights")
        page.openAirportTools()
        for ((tag, code) in listOf("manual-origin" to "KRK", "manual-destination" to "FRA")) {
            page.fillCompose(tag, code, testTagOverride = tag, inMainList = true)
            page.locator("#$tag-result-$code").clickComposeInMainList(browserBottomInset = 96.0)
            page.locator("#$tag-selected").waitFor()
        }
        for (step in listOf("departure-date-year-2025", "departure-date-month-5", "departure-date-day-12", "arrival-same-day")) {
            page.locator("#manual-$step").clickComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)
        }
        page.locator("#manual-flight-save").clickComposeInMainList(browserBottomInset = 96.0, minimumStableMillis = 350L)

        assertThat(page.locator("#travel-fingerprint-bar-text")).hasText("New country: Germany",
            com.microsoft.playwright.assertions.LocatorAssertions.HasTextOptions().setTimeout(20_000.0))
        assertTrue(page.url().endsWith("#/flights"), page.url())
        captureEvidence("travel-fingerprint-bar-phone")
        page.locator("#travel-fingerprint-bar-open").clickCompose()
        // The browser of these tests asks for less motion, so the news are a picture before and after.
        page.locator("#travel-fingerprint-before-after").waitFor()
        assertTrue(page.url().endsWith("#/overview/fingerprint"), page.url())
        assertThat(page.locator("#travel-fingerprint-bar")).hasCount(0)
    }

    /** The seeded account keeps its own four countries; a longer invented history follows them, so the picture is worth looking at. */
    private fun addInventedCountries() = page.route("**/api/v1/dashboard/travel-fingerprint") { route ->
        val response = route.fetch()
        val real = response.text()
        assertEquals(4, Regex("\"geoEntityId\"").findAll(real).count(), real)
        val alpha2 = Locale.getISOCountries().associateBy { Locale.forLanguageTag("und-$it").getISO3Country() }
        val more = INVENTED.entries.withIndex().joinToString(",") { (index, country) ->
            val code = alpha2.getValue(country.key)
            val flag = code.map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
            val day = java.time.LocalDate.of(2020, 1, 10).plusDays(index * 45L)
            """{"geoEntityId":"00000000-0000-4000-8000-${index.toString().padStart(12, '0')}","name":"${country.key}","mapKey":"${country.key}","isoAlpha3":"${country.key}","isoAlpha2":"$code","flagEmoji":"$flag","continent":"${country.value}","firstFrom":"$day","firstUntil":"$day","orderCertain":true,"visits":1}"""
        }
        val end = real.indexOf("],", real.indexOf("\"countries\""))
        assertTrue(end > 0, real)
        route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setResponse(response).setBody(real.substring(0, end) + ",$more" + real.substring(end)))
    }

    private companion object {
        val INVENTED = mapOf("CZE" to "EU", "ITA" to "EU", "HRV" to "EU", "GRC" to "EU", "ESP" to "EU", "GBR" to "EU", "EGY" to "AF", "TUR" to "AS", "THA" to "AS",
            "NOR" to "EU", "ISL" to "EU", "JPN" to "AS", "MEX" to "NA", "PER" to "SA", "CHL" to "SA", "MAR" to "AF", "IND" to "AS", "LKA" to "AS", "IDN" to "AS",
            "ZAF" to "AF", "NAM" to "AF", "VNM" to "AS", "AUS" to "OC", "NZL" to "OC", "CUB" to "NA", "BRA" to "SA", "ARG" to "SA", "GEO" to "AS", "JOR" to "AS",
            "KEN" to "AF", "MDG" to "AF", "CAN" to "NA", "KOR" to "AS", "FJI" to "OC", "IRL" to "EU", "PRT" to "EU")
    }
}
