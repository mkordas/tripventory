package io.tripventory.e2e

import com.microsoft.playwright.Page
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

class CountriesWebE2ETest : WebE2ESupport() {
    @Test
    fun `CSV import visit history and dynamic collection progress form one travel data flow`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Places", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.selectPlacesTab("Import")

        val csv = """flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset
AB777,KRK,FRA,2027-06-18T08:00:00,Europe/Warsaw,+02:00,2027-06-18T09:30:00,Europe/Berlin,+02:00
"""
        page.fillCompose("CSV content", csv)
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Preview CSV")).clickCompose()
        page.getByText("#2 · Ready", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByText("AB777", Page.GetByTextOptions().setExact(true)).waitFor()
        page.selectPlacesTab("Visits")
        page.fillCompose("Search a city, attraction or place", "Paris")
        page.selectPlacesTab("Import")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#flight-csv-input")).hasText(csv.trim())
        page.getByText("#2 · Ready", Page.GetByTextOptions().setExact(true)).waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Import 1 reviewed row(s)")).clickCompose()
        page.getByText("Flight data check", Page.GetByTextOptions().setExact(true)).first().waitFor()
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Close")).clickCompose()
        page.getByText("Imported", Page.GetByTextOptions().setExact(false)).first().waitFor()

        page.selectPlacesTab("Collections")
        page.fillCompose("New collection", "Places I loved")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Create")).clickCompose()
        page.getByText("Places I loved · 0/0 visited").waitFor()
        page.fillCompose("Add a place", "Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("+ Paris · City")).clickComposeAndDismiss()
        page.getByText("Places I loved · 0/1 visited").waitFor()
        page.getByLabel("Not visited: Paris").waitFor()

        page.selectPlacesTab("Visits")
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#visit-place-search")).hasText("Paris")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Paris · City")).clickComposeAndDismiss()
        page.selectDate("Start date (YYYY-MM-DD)", "2025-11-10")
        page.selectDate("End date (same as start for exact day)", "2025-11-10")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save visit")).clickCompose()
        page.getByText("Visit saved").waitFor()
        page.getByText("Visit · Paris · November 10, 2025 · Exact day", Page.GetByTextOptions().setExact(true)).waitFor()

        page.selectPlacesTab("Collections")
        page.getByText("Places I loved · 1/1 visited").waitFor()
        page.getByLabel("Visited: Paris", Page.GetByLabelOptions().setExact(true)).waitFor()
    }

    @Test
    fun `visiting a curated top sight updates Home World Collections progress cleanly`() = withFailureArtifact {
        page.navigate(webBaseUrl)
        page.getByText("Places", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.selectPlacesTab("Visits")

        page.fillCompose("Search a city, attraction or place", "Colosseum")
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Colosseum · Attraction")
        ).clickComposeAndDismiss()
        page.selectDate("Start date (YYYY-MM-DD)", "2026-06-15")
        page.selectDate("End date (same as start for exact day)", "2026-06-15")
        page.getByRole(
            com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Save visit")
        ).clickCompose()
        page.getByText("Visit saved").waitFor()

        page.getByText("Overview", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.getByText("Top Sights Collection").waitFor()
        page.locator("#home-sights-progress").waitFor()
        com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#home-sights-progress"))
            .hasText("1 / 15 visited")
        page.getByText("Colosseum").first().waitFor()

        page.locator("#home-sights-browse-all").clickCompose()
        page.getByText("Curated Top Sights").waitFor()
        page.getByText("#6 · Iguazú Falls").waitFor()
        page.getByText("Argentina, Brazil · Natural").waitFor()
    }

    @Test
    fun `country visit dates retain partial precision and can be cleared`() = withFailureArtifact {
        enableManualCountryMarking()
        page.navigate(webBaseUrl)
        page.getByText("Places", Page.GetByTextOptions().setExact(true)).clickCompose()
        page.fillCompose("Search country or territory", "France")
        page.getByLabel("France, France flag, Not visited").clickCompose()
        page.getByText("+ date", Page.GetByTextOptions().setExact(true)).clickCompose()

        fun saveVisit(buttonLabel: String): String {
            val response = page.waitForResponse(
                { it.url().endsWith("/api/v1/visits") && it.request().method() == "POST" },
                {
                    page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
                        Page.GetByRoleOptions().setName(buttonLabel).setExact(true)).clickCompose()
                }
            )
            assertTrue(response.ok())
            com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat(page.locator("#country-visit-year"))
                .hasText("")
            return response.request().postData().orEmpty()
        }

        page.fillCompose("Year · optional", "2024")
        assertTrue(saveVisit("Add visit to history").contains("\"precision\":\"YEAR\""))
        page.fillCompose("Year · optional", "2025")
        page.fillCompose("Month · optional", "2")
        assertTrue(saveVisit("Add another visit").contains("\"precision\":\"MONTH\""))
        page.fillCompose("Year · optional", "2026")
        page.fillCompose("Month · optional", "6")
        page.fillCompose("Day · optional", "15")
        page.getByRole(com.microsoft.playwright.options.AriaRole.BUTTON,
            Page.GetByRoleOptions().setName("Date unknown").setExact(true)).clickCompose()
        assertTrue(saveVisit("Add another visit").contains("\"precision\":\"UNKNOWN\""))
    }
}
