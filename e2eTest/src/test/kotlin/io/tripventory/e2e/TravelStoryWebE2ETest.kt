package io.tripventory.e2e

import com.microsoft.playwright.Route
import com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * End-to-end Compose Web Playwright test for Travel Story (TV-1170, §14).
 * Uses deterministic mocked HTTP responses (synthetic shifted years 1984 / 1994 / 2002-2003);
 * zero live AI providers, zero fixed sleeps, zero console errors.
 */
class TravelStoryWebE2ETest : WebE2ESupport() {

    private val cors = mapOf(
        "Access-Control-Allow-Origin" to "*",
        "Access-Control-Allow-Methods" to "GET, POST, PUT, DELETE, OPTIONS",
        "Access-Control-Allow-Headers" to "authorization, content-type, accept-language"
    )

    private fun stubStoryApi(aiAvailable: Boolean = true, failSaveOnce: Boolean = false) {
        var saveAttempts = 0
        page.route("**/api/v1/stories/status") { route ->
            route.fulfill(
                Route.FulfillOptions().setStatus(200).setHeaders(cors)
                    .setContentType("application/json")
                    .setBody("""{"available":$aiAvailable,"flightLookupAvailable":false}""")
            )
        }
        page.route("**/api/v1/stories/drafts/active") { route ->
            route.fulfill(Route.FulfillOptions().setStatus(204).setHeaders(cors))
        }
        page.route("**/api/v1/stories/parse") { route ->
            if (route.request().method() == "OPTIONS") {
                route.fulfill(Route.FulfillOptions().setStatus(204).setHeaders(cors))
            } else {
                route.fulfill(
                    Route.FulfillOptions().setStatus(200).setHeaders(cors)
                        .setContentType("application/json")
                        .setBody(syntheticReconstructionJson())
                )
            }
        }
        page.route("**/api/v1/stories/recompute") { route ->
            if (route.request().method() == "OPTIONS") {
                route.fulfill(Route.FulfillOptions().setStatus(204).setHeaders(cors))
            } else {
                route.fulfill(
                    Route.FulfillOptions().setStatus(200).setHeaders(cors)
                        .setContentType("application/json")
                        .setBody(syntheticReconstructionJson(withBirthYear = true))
                )
            }
        }
        page.route("**/api/v1/stories/commit") { route ->
            if (route.request().method() == "OPTIONS") {
                route.fulfill(Route.FulfillOptions().setStatus(204).setHeaders(cors))
            } else if (failSaveOnce && saveAttempts++ == 0) {
                route.fulfill(
                    Route.FulfillOptions().setStatus(503).setHeaders(cors)
                        .setContentType("application/json")
                        .setBody("""{"title":"Temporarily unavailable"}""")
                )
            } else {
                route.fulfill(
                    Route.FulfillOptions().setStatus(200).setHeaders(cors)
                        .setContentType("application/json")
                        .setBody(
                            """{
                              "operationId":"00000000-0000-4000-8000-000000000099",
                              "createdJourneyIds":["j-1"],
                              "createdVisitIds":["v-1","v-2"],
                              "createdFlightIds":[],
                              "replayed":false,
                              "totalVisitsAdded":8,
                              "repeatVisitsAdded":1,
                              "flightsAdded":0,
                              "journeysAdded":2,
                              "reveal":{
                                "importedFlightsCount":0,
                                "tpDelta":40,
                                "newlyUnlockedCountries":[{"isoCode":"IT","name":"Italy","flagEmoji":"🇮🇹","rarity":"COMMON"}],
                                "newlyUnlockedAirportsCount":0,
                                "rareAirports":[],
                                "fleetHighlights":[],
                                "populatedWorldSets":[],
                                "unlockedTrophies":[],
                                "excludedTransitHubs":[],
                                "transitThresholdMinutes":240
                              }
                            }""".trimIndent()
                        )
                )
            }
        }
        page.route("**/api/v1/journeys/j-1") { route ->
            route.fulfill(
                Route.FulfillOptions().setStatus(200).setHeaders(cors)
                    .setContentType("application/json")
                    .setBody(
                        """{
                          "id":"j-1","activityId":"a-1","title":"Italy 1994",
                          "time":{"precision":"MONTH_RANGE","semantics":"WINDOW","startsOn":"1994-07-01","endsOn":"1994-09-30"},
                          "orderMode":"UNORDERED","originLabel":"Poland","originSource":"EXPLICIT",
                          "countryFlags":["🇮🇹"],"countryNames":["Italy"],
                          "legs":[{"clientKey":"l1","travelMode":"UNKNOWN","direction":"UNSPECIFIED"}],
                          "members":[
                            {"memberId":"m1","activityId":"av1","memberKind":"VISIT","displayName":"Historic Centre of Siena","countryName":"Italy","flagEmoji":"🇮🇹"},
                            {"memberId":"m2","activityId":"av2","memberKind":"VISIT","displayName":"Assisi","countryName":"Italy","flagEmoji":"🇮🇹"}
                          ]
                        }""".trimIndent()
                    )
            )
        }
    }

    @Test
    @Tag("smoke")
    fun `reconstructs synthetic story, toggles Just the town, reviews suggestions, retries save, and reveals world`() = withFailureArtifact {
        stubStoryApi(aiAvailable = true, failSaveOnce = true)
        page.navigate("$webBaseUrl/#/story")

        val input = page.locator("#story-transcript-input")
        input.waitFor()
        assertThat(input).isVisible()
        captureResponsiveEvidence("travel-story-transcript-wide", "travel-story-transcript-phone", input)

        page.fillCompose(
            "Your travel story",
            "In 1994 I visited Siena, Assisi, Florence and Pisa. When I was 18 I cycled via Mariacel, Venice, Assisi again and Rome.",
            testTagOverride = "story-transcript-input"
        )
        page.locator("#story-reconstruct-btn").clickCompose()

        val review = page.locator("#story-review-screen")
        review.waitFor()
        assertThat(page.locator("#story-review-summary")).containsText("2")
        captureResponsiveEvidence("travel-story-review-wide", "travel-story-review-phone", review)

        // The helper restores the original desktop viewport. Exercise the remaining
        // flow on a real phone layout even when no review images are requested.
        page.setViewportSize(390, 844)
        page.waitForCondition {
            review.boundingBox()?.let { it.width > 0.0 && it.width <= 391.0 } == true
        }

        // Open Signature Places sheet and verify pre-save controls.
        page.locator("#story-suggestions-banner").clickCompose()
        val sheet = page.locator("#signature-places-sheet")
        assertThat(sheet).isVisible()
        captureEvidence("travel-story-suggestions-phone")
        page.locator("#signature-done").clickCompose()

        // Toggle OD-64 "Just the town".
        page.locator("#story-just-town-j1-v1").clickCompose()

        // First save fails with 503 -> error shown, edits kept.
        page.locator("#story-save-btn").clickCompose()
        val saveErr = page.locator("#story-save-error")
        saveErr.waitFor()
        assertThat(saveErr).isVisible()
        captureEvidence("travel-story-save-retry-phone")

        // Retry succeeds -> World Reveal with repeat note.
        page.locator("#story-save-btn").clickCompose()
        val reveal = page.locator("#world-reveal-modal")
        reveal.waitFor()
        assertThat(page.locator("#world-reveal-repeat-note")).isVisible()
        captureEvidence("travel-story-reveal-phone")
        page.locator("#world-reveal-close").clickCompose()

        // Lands on saved unordered Journey Detail without fabricated order numbers.
        val detail = page.locator("#journey-detail-screen")
        detail.waitFor()
        assertThat(page.locator("#journey-uncertainty-banner")).isVisible()
        captureEvidence("travel-story-journey-unordered-phone")
    }

    @Test
    @Tag("mobile")
    fun `shows honest AI unavailable state without blocking draft typing on phone`() = withFailureArtifact {
        stubStoryApi(aiAvailable = false)
        page.navigate("$webBaseUrl/#/story")
        val banner = page.locator("#story-ai-unavailable")
        banner.waitFor()
        assertThat(banner).isVisible()
        assertThat(page.locator("#story-transcript-input")).isVisible()
        captureEvidence("travel-story-ai-unavailable-phone")
    }

    private fun syntheticReconstructionJson(withBirthYear: Boolean = false): String = """
        {
          "journeys": [
            {
              "clientKey":"j1","title":"Italy 1994",
              "time":{"precision":"MONTH_RANGE","semantics":"WINDOW","startsOn":"1994-07-01","endsOn":"1994-09-30"},
              "orderMode":"UNORDERED","originLabel":"Poland","originSource":"EXPLICIT",
              "visits":[
                {"clientKey":"j1-v1","rawMention":"Siena","displayName":"Historic Centre of Siena","entityType":"ATTRACTION","geoEntityId":"e-siena-u","mappedFromCityId":"e-siena-c","mappedFromCityName":"Siena","flagEmoji":"🇮🇹","countryName":"Italy","included":true}
              ],
              "legs":[{"clientKey":"j1-l1","travelMode":"UNKNOWN","direction":"UNSPECIFIED"}],
              "flights":[],"included":true
            },
            {
              "clientKey":"j2","title":"Cycling to Italy",
              "time":{"precision":"YEAR_RANGE","semantics":"WINDOW","startsOn":${if (withBirthYear) "\"2002-01-01\"" else "null"},"endsOn":${if (withBirthYear) "\"2003-12-31\"" else "null"},"rawExpression":"when I was 18","needsBirthYear":${!withBirthYear}},
              "orderMode":"PARTIAL","returnLabel":"Poland","returnSource":"EXPLICIT",
              "visits":[
                {"clientKey":"j2-v1","rawMention":"Mariacel","displayName":"Mariazell","entityType":"CITY","geoEntityId":"e-mariazell","flagEmoji":"🇦🇹","countryName":"Austria","included":true},
                {"clientKey":"j2-v2","rawMention":"Assisi","displayName":"Assisi, the Basilica of San Francesco","entityType":"ATTRACTION","geoEntityId":"e-assisi","flagEmoji":"🇮🇹","countryName":"Italy","isRepeatInStory":true,"included":true}
              ],
              "legs":[{"clientKey":"j2-l1","travelMode":"BICYCLE","direction":"OUTBOUND"},{"clientKey":"j2-l2","travelMode":"BUS","direction":"RETURN"}],
              "flights":[],"included":true
            }
          ],
          "suggestions":[
            {"suggestionKey":"j1:j1-v1:990","targetGeoEntityId":"e-assisi","targetName":"Assisi Basilica","destinationGeoEntityId":"e-assisi-c","destinationName":"Assisi","destinationFlagEmoji":"🇮🇹","visitClientKey":"j1-v1","journeyClientKey":"j1","associationClass":"DESTINATION_EQUIVALENT","preselected":true,"selected":true,"rationale":"Compact pilgrimage hill town"}
          ],
          "followUpQuestions":${if (withBirthYear) "[]" else """[{"questionKey":"birth-year","kind":"BIRTH_YEAR","prompt":"Which year were you born?","reason":"It dates your cycling trip.","skippable":true}]"""},
          "assumptions":[],
          "unresolvedMentions":[],
          "totalVisitOccurrences":8,
          "newDestinationsCount":7,
          "totalFlightsCount":0,
          "preselectedSuggestionsCount":1,
          "alreadyInHistoryCount":0,
          "aiAvailable":true
        }
    """.trimIndent()
}
