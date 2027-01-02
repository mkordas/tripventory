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
import java.nio.file.Files
import java.time.Duration

class WrappedExploreWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `Atlas cards keep the selected year and redact exported stamps`() = withFailureArtifact {
        exerciseWrappedAtlas(phone = false,
            summary = { captureEvidence("wrapped-studio-atlas-wide", stable = true) },
            sheet = { captureEvidence("wrapped-studio-stamps-wide", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `Atlas cards and stamps clear the phone navigation bar`() = withFailureArtifact {
        exerciseWrappedAtlas(phone = true,
            summary = { captureEvidence("wrapped-studio-atlas-phone", stable = true) },
            sheet = { captureEvidence("wrapped-studio-stamps-phone", stable = true) },
            figures = { captureEvidence("wrapped-studio-figures-phone", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("polish")
    fun `country rankings use Polish names from actual airport history`() = withFailureArtifact {
        exerciseCountryRankings(
            phone = false,
            landings = { captureEvidence("wrapped-studio-landings-pl-wide", stable = true) },
            airportsByCountry = { captureEvidence("wrapped-studio-airports-country-pl-wide", stable = true) },
        )
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    @Tag("polish")
    fun `Polish country rankings fit on a phone card`() = withFailureArtifact {
        exerciseCountryRankings(
            phone = true,
            landings = { captureEvidence("wrapped-studio-landings-pl-phone", stable = true) },
            airportsByCountry = { captureEvidence("wrapped-studio-airports-country-pl-phone", stable = true) },
        )
    }

    private fun exerciseCountryRankings(phone: Boolean, landings: () -> Unit, airportsByCountry: () -> Unit) {
        val response = httpClient.send(
            backendRequest("/api/v1/airports/snapshot").timeout(Duration.ofSeconds(15)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, response.statusCode())
        val codes = setOf("WAW", "FRA", "AMS", "AUA", "BON")
        val airports = JsonParser.parseString(response.body()).asJsonObject.getAsJsonArray("airports")
            .map { it.asJsonObject }.filter { it.get("iataCode").asString in codes }
            .associateBy { it.get("iataCode").asString }
        assertEquals(codes, airports.keys)
        val rawBonaire = requireNotNull(airports["BON"]).get("countryName").asString
        assertTrue(rawBonaire.contains("Bonaire") || rawBonaire == "Caribbean Netherlands",
            "The actual airport snapshot must exercise a non-Polish country name: $rawBonaire")
        seedManualFlight("ZZ101", "WAW", "FRA", "2020-05-01T08:00", "2020-05-01T09:40")
        seedManualFlight("ZZ102", "FRA", "AMS", "2020-05-03T08:00", "2020-05-03T09:15")
        seedManualFlight("ZZ103", "AMS", "AUA", "2020-05-05T08:00", "2020-05-05T14:00")
        seedManualFlight("ZZ104", "AUA", "BON", "2020-05-07T08:00", "2020-05-07T09:00")
        // Ensure actual persisted flight history has loaded before opening the studio.
        page.navigate("$webBaseUrl/#/flights")
        page.locator("#flight-history-header").waitFor()
        assertThat(page.locator("[id^='flight-item-']").filter(Locator.FilterOptions().setHasText("ZZ104"))).hasCount(1)
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickCompose()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        val preview = page.locator("#wrapped-preview")
        val counter = page.locator("#wrapped-counter")
        val inset = if (phone) 112.0 else 0.0
        fun tap(tag: String) = page.locator("#$tag").clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
        preview.waitFor()
        tap("wrapped-period-2020")
        page.locator("#wrapped-period-2020[aria-selected=true]").waitFor()
        if (!phone) tap("wrapped-format-portrait")
        val targets = mapOf(
            "LĄDOWANIA WEDŁUG KRAJU" to landings,
            "LOTNISKA WEDŁUG KRAJU" to airportsByCountry,
        )
        val found = mutableSetOf<String>()
        val counterPattern = Regex("""(\d+) z (\d+)""")
        val next = page.locator("#wrapped-next")
        // Annual analytics can finish after the period chip has been selected and
        // insert another real card. Do not freeze the initial deck length.
        for (index in 1..64) {
            val position = requireNotNull(counterPattern.matchEntire(counter.textContent().orEmpty().trim()))
            assertEquals(index, position.groupValues[1].toInt(), "Expected each consecutive card")
            assertTrue(index <= position.groupValues[2].toInt(), "Current card must belong to the live deck")
            for ((title, checkpoint) in targets) {
                if (!preview.getByText(title, Locator.GetByTextOptions().setExact(true)).isVisible()) continue
                assertThat(preview).containsText("Niderlandy Karaibskie")
                assertThat(preview).containsText("Niemcy")
                assertThat(preview).containsText("Holandia")
                assertThat(preview).containsText("Aruba")
                if (title.startsWith("LOTNISKA")) assertThat(preview).containsText("Polska")
                assertThat(preview).not().containsText(rawBonaire)
                assertThat(preview).not().containsText("Germany")
                assertThat(preview).not().containsText("Netherlands")
                preview.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
                assertCardFrame(preview, phone)
                checkpoint()
                found += title
            }
            if (found == targets.keys || index == 64) break
            // Missing a ranking at the current end is not a pass. An asynchronously
            // extended deck may enable Next; otherwise fail instead of skipping it.
            assertThat(next).isEnabled()
            tap("wrapped-next")
            assertThat(counter).hasText(java.util.regex.Pattern.compile("""^${index + 1} z \d+$"""))
        }
        assertEquals(targets.keys, found, "Both real country ranking cards must be rendered and captured")
    }

    private fun assertCardFrame(preview: Locator, phone: Boolean) {
        if (!phone) return
        val card = requireNotNull(preview.boundingBox())
        val navigation = requireNotNull(page.locator("#navigation-achievements").boundingBox())
        assertTrue(card.y >= 0 && card.y + card.height <= navigation.y, "Full card must clear navigation")
    }

    private fun exerciseWrappedAtlas(
        phone: Boolean, summary: () -> Unit, sheet: () -> Unit, figures: (() -> Unit)? = null,
    ) {
        fun visit(id: String, date: String) {
            val request = backendRequest("/api/v1/visits").timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                    """{"geoEntityId":"$id","precision":"EXACT_DAY","startsOn":"$date","endsOn":"$date"}""",
                )).build()
            assertEquals(201, httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode())
        }
        visit("d6347f0c-a9dc-8e1b-dc49-837ce4a3035e", "2024-01-01")
        visit("e2a21283-f9b7-26e7-864c-b426d39a2a7e", "2024-12-31")
        visit("405c2e5e-5f5b-6fda-8945-b7ce9916b96f", "2023-12-31")
        // A genuine active, published sight without an art key still counts in the atlas,
        // but must never become an empty stamp. Resolve it from the real catalogue.
        val catalogue = httpClient.send(
            backendRequest("/api/v1/places/snapshot").timeout(Duration.ofSeconds(15)).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, catalogue.statusCode())
        val artless = JsonParser.parseString(catalogue.body()).asJsonObject.getAsJsonArray("places")
            .map { it.asJsonObject }.filter { entry ->
                val explore = entry.get("explore")?.takeIf { it.isJsonObject }?.asJsonObject
                entry.get("entityType")?.asString == "ATTRACTION" &&
                    entry.get("lifecycleStatus")?.asString == "ACTIVE" && explore != null &&
                    explore.get("cataloguePublished")?.asBoolean != false &&
                    explore.get("aliasConflict")?.asBoolean != true &&
                    (explore.get("artKey") == null || explore.get("artKey").isJsonNull)
            }.sortedBy { it.get("geoEntityId").asString }.firstOrNull()
        requireNotNull(artless) { "A real artless catalogue entry is required" }
        val artlessName = artless.getAsJsonObject("explore").getAsJsonObject("localizedNames")
            ?.get("en")?.asString?.takeIf { it.isNotBlank() } ?: artless.get("name").asString
        visit(artless.get("geoEntityId").asString, "2024-05-15")
        // Hydrate the ordinary landmark cards as well. With a cold timeline the atlas
        // can already be selected, which would never exercise the shortcut.
        page.navigate("$webBaseUrl/#/explore/visits")
        val rows = page.locator("[id^='visit-timeline-entry-']")
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Matterhorn"))).hasCount(1)
        assertThat(rows.filter(Locator.FilterOptions().setHasText("Eiffel Tower"))).hasCount(1)
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickCompose()
        page.locator("#wrapped-tab-cards[aria-selected=true]").waitFor()
        val inset = if (phone) 112.0 else 0.0
        val preview = page.locator("#wrapped-preview")
        fun tap(tag: String) = page.locator("#$tag").clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
        fun frame() {
            preview.scrollComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
            assertCardFrame(preview, phone)
        }
        page.locator("#wrapped-atlas").waitFor()
        tap("wrapped-period-2024")
        page.locator("#wrapped-period-2024[aria-selected=true]").waitFor()
        if (!phone) tap("wrapped-format-portrait")
        assertThat(page.locator("#wrapped-atlas")).isEnabled()
        tap("wrapped-atlas")
        assertThat(preview).containsText("MY ATLAS")
        assertThat(preview).containsText("2024")
        assertThat(preview).containsText("New places visited")
        assertThat(preview).containsText("Dreams fulfilled")
        assertThat(preview.getByText("3", Locator.GetByTextOptions().setExact(true))).hasCount(2)
        frame()
        summary()
        tap("wrapped-next")
        assertThat(preview).containsText("STAMP SHEET")
        assertThat(preview).containsText("Matterhorn")
        assertThat(preview).containsText("Eiffel Tower")
        assertThat(preview).not().containsText("Acropolis")
        assertThat(preview).not().containsText(artlessName)
        assertThat(page.locator("#wrapped-share")).isEnabled()
        frame()
        sheet()
        tap("wrapped-hide-dates")
        assertThat(preview).not().containsText("2024")
        assertThat(preview).containsText("Eiffel Tower")
        assertThat(preview).not().containsText(artlessName)
        if (!phone) {
            val png = page.waitForDownload {
                tap("wrapped-share-options")
                assertThat(page.locator("#wrapped-save")).isEnabled()
                tap("wrapped-save")
            }
            assertTrue(png.suggestedFilename().contains("stamp-sheet-private-"))
            assertTrue(Files.size(png.path()) > 5_000)
        }
        tap("wrapped-figures-only")
        assertThat(preview).containsText("MY ATLAS")
        assertThat(preview).containsText("New places visited")
        assertThat(preview).not().containsText("Rarest place visited")
        assertThat(preview).not().containsText("Matterhorn")
        assertThat(preview).not().containsText("Eiffel Tower")
        assertThat(page.locator("#wrapped-next")).isDisabled()
        if (figures != null) {
            frame()
            figures()
        }
    }
}
