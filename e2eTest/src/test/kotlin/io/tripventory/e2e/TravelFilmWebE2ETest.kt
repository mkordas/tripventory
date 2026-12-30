package io.tripventory.e2e

import com.microsoft.playwright.Locator
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.regex.Pattern

class TravelFilmWebE2ETest : WebE2ESupport() {
    @Test
    @Tag("smoke")
    fun `travel film of a year plays from Wrapped Studio on a desktop`() = withFailureArtifact {
        watchFilm(phone = false) { story ->
            when (story) {
                "year" -> captureEvidence("travel-film-wide", stable = true)
                "highlight" -> captureEvidence("travel-film-highlight-wide", stable = true)
                "day" -> captureEvidence("travel-film-day-wide", stable = true)
            }
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `travel film fits a phone above the navigation bar`() = withFailureArtifact {
        watchFilm(phone = true) { story ->
            when (story) {
                "year" -> captureEvidence("travel-film-phone", stable = true)
                "highlight" -> captureEvidence("travel-film-highlight-phone", stable = true)
            }
        }
    }

    @Test
    @Tag("smoke")
    @Tag("mobile")
    fun `the page of a planned flight shows its own film`() = withFailureArtifact {
        val id = com.google.gson.JsonParser.parseString(seedManualFlight("LO3920", "KRK", "FRA", "2030-06-15T08:00", "2030-06-15T09:40", status = "PLANNED")).asJsonObject.get("id").asString
        val pictures = serveCraft()
        page.navigate("$webBaseUrl/#/flights/$id")
        // A cold flight header can gain the LOT logo and wrapped airport names after
        // the film button mounts. Wait for the blocks above it before one real click.
        assertThat(page.locator("#flight-detail-airline-logo")).isVisible()
        assertThat(page.locator("#airport-card-KRK")).hasAccessibleName(Pattern.compile(".*Kraków John Paul II International Airport.*"))
        assertThat(page.locator("#airport-card-FRA")).hasAccessibleName(Pattern.compile(".*Frankfurt Airport.*"))
        page.locator("#next-trip-flight").waitFor()
        page.locator("#flight-detail-map").waitFor()
        page.locator("#flight-detail-open-film").waitFor()
        assertThat(page.locator("#flight-detail-actions-panel")).hasCount(1)
        assertThat(page.locator("#flight-share-video")).hasCount(0)
        page.locator("#flight-detail-open-film").clickComposeInMainList(browserBottomInset = 112.0, minimumStableMillis = 180)
        page.locator("#travel-film-preview").waitFor()
        assertEquals(0, page.locator("#travel-film-highlights").count(), "One flight has no other stories")
        assertThat(page.locator("#travel-film-summary")).containsText("Flights: 1 · Length: 0:")
        page.waitForCondition { pictures.size == 2 }
        page.locator("#travel-film-scrub").clickComposeInMainList(horizontalFraction = 0.9, minimumStableMillis = 180)
        page.locator("#travel-film-play").waitFor()
        page.locator("#travel-film-preview").scrollComposeIntoView()
        captureEvidence("flight-film-phone", stable = true)
        page.locator("#flight-film-close").clickCompose()
        page.locator("#flight-film").waitFor(Locator.WaitForOptions().setState(com.microsoft.playwright.options.WaitForSelectorState.HIDDEN))
        page.locator("#flight-detail-page").waitFor()
    }

    /** The pictures of the vehicles as the web server delivers them. Returns the names that the page asked for. */
    private fun serveCraft(): List<String> {
        val asked = mutableListOf<String>()
        page.route("**/craft/**") { route ->
            val name = route.request().url().substringAfterLast('/')
            asked += name
            route.fulfill(com.microsoft.playwright.Route.FulfillOptions().setPath(craft.resolve(name))
                .setContentType(if (name.endsWith(".json")) "application/json" else "image/webp").setHeaders(mapOf("Access-Control-Allow-Origin" to "*")))
        }
        return asked
    }

    private val craft = listOf("server-assets/craft", "../server-assets/craft").map { java.nio.file.Path.of(it) }.first(java.nio.file.Files::isDirectory)

    private fun watchFilm(phone: Boolean, capture: (story: String) -> Unit) {
        seedManualFlight("LH1363", "KRK", "FRA", "2025-05-01T08:00", "2025-05-01T09:40")
        seedManualFlight("LH1034", "FRA", "CDG", "2025-05-02T10:00", "2025-05-02T11:15")
        seedManualFlight("LH1035", "CDG", "FRA", "2025-05-20T12:00", "2025-05-20T13:15")
        val uploads = mutableListOf<String>()
        page.onRequest { if (it.method() != "GET" && it.url().startsWith(backendBaseUrl)) uploads += it.url() }
        val pictures = serveCraft()
        page.navigate("$webBaseUrl/#/achievements")
        page.locator("#wrapped-open").clickComposeInMainList()
        page.locator("#wrapped-preview").waitFor()
        val inset = bottomNavigationInset()
        fun tap(tag: String) = page.locator("#$tag").clickComposeInMainList(browserBottomInset = inset, minimumStableMillis = 180)
        tap("wrapped-tab-video")
        page.locator("#wrapped-tab-video[aria-selected=true]").waitFor()
        uploads.clear()
        assertEquals(emptyList<String>(), pictures, "Nothing is fetched before a film opens")
        tap("wrapped-video-travel-film")
        // Without a chosen year the film opens the latest one that has journeys.
        val summary = page.locator("#travel-film-summary")
        assertThat(summary).containsText("Flights: 3 · Length: 0:08", com.microsoft.playwright.assertions.LocatorAssertions.ContainsTextOptions().setTimeout(60_000.0))
        assertThat(page.locator("#wrapped-period-2025[aria-selected=true]")).isVisible()
        // The Studio opens before the first airport catalogue of a new browser; the routes must follow by themselves.
        assertThat(page.locator("#travel-film-note-incomplete")).hasCount(0, com.microsoft.playwright.assertions.LocatorAssertions.HasCountOptions().setTimeout(60_000.0))
        // No special access: an ordinary account may save the film file.
        assertThat(page.locator("#travel-film-save-file")).isVisible()
        tap("travel-film-about")
        assertThat(page.locator("#travel-film-note-routes")).containsText("avoid closed airspace")
        assertEquals(0, page.locator("#travel-film-pause").count(), "The film must not start by itself")
        if (phone) {
            val preview = requireNotNull(page.locator("#travel-film-preview").boundingBox())
            assertTrue(preview.height <= requireNotNull(page.viewportSize()).height, "The whole frame must fit the screen")
        }
        tap("travel-film-play")
        page.locator("#travel-film-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[1-8] / 0:08"))).waitFor()
        // The film lasts eight seconds, so a slow machine may end it before a click on Pause. A click on the timeline
        // stops it at the same picture whether it still runs or not.
        page.locator("#travel-film-scrub").clickComposeInMainList(horizontalFraction = 0.9, browserBottomInset = inset, minimumStableMillis = 180)
        page.locator("#travel-film-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:0[67] / 0:08"))).waitFor()
        page.locator("#travel-film-play").waitFor()
        page.locator("#travel-film-preview").scrollComposeIntoView(bottomInset = inset)
        if (phone) {
            val frame = requireNotNull(page.locator("#travel-film-preview").boundingBox())
            val screen = requireNotNull(page.viewportSize())
            assertTrue(frame.y >= 0 && frame.y + frame.height <= screen.height - inset,
                "The film must be fully visible above phone navigation")
        }
        capture("year")
        // The first recorded year with three short flights: only the longest of them has a story of its own.
        assertEquals(0, page.locator("#travel-film-highlight-new_places").count(), "A first year has nothing to compare with")
        assertEquals(0, page.locator("#travel-film-highlight-peak_month").count(), "One month is not a record")
        tap("travel-film-highlight-longest_flight")
        page.locator("#travel-film-highlight-longest_flight[aria-selected=true]").waitFor()
        assertThat(summary).containsText("Flights: 1 · Length: 0:")
        page.locator("#travel-film-scrub").clickComposeInMainList(horizontalFraction = 0.9, browserBottomInset = inset, minimumStableMillis = 180)
        page.locator("#travel-film-counter").filter(Locator.FilterOptions().setHasText(Pattern.compile("0:(09|1[0-2]) / 0:1[0-3]"))).waitFor()
        page.locator("#travel-film-play").waitFor()
        page.locator("#travel-film-preview").scrollComposeIntoView(bottomInset = inset)
        capture("highlight")
        // The look is a choice of the person: another story keeps it.
        tap("travel-film-theme-day")
        page.locator("#travel-film-theme-day[aria-selected=true]").waitFor()
        tap("travel-film-flags")
        page.locator("#travel-film-flags[aria-selected=true]").waitFor()
        page.locator("#travel-film-preview").scrollComposeIntoView(bottomInset = inset)
        capture("day")
        tap("travel-film-highlight-year")
        page.locator("#travel-film-theme-day[aria-selected=true]").waitFor()
        assertThat(summary).containsText("Flights: 3 · Length: 0:08")
        assertTrue(uploads.isEmpty(), "The film stays on the device: $uploads")
        tap("wrapped-video-recap")
        page.locator("#motion-preview").waitFor()
    }
}
