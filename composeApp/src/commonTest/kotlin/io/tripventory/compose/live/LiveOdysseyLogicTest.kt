package io.tripventory.compose.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.livemoments.LiveMomentKind
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveOdysseyLogicTest {
    private val token = "AbC-123_def456GHI789jklMNO0pqrstuv"
    private val json = """{"linkId":"l1","expiresAt":"2026-12-30T10:00:00Z","moments":[
        {"id":"m2","kind":"ARRIVED_CITY","templateKey":"live.ARRIVED_CITY","placeName":"Lisbon","localTime":"14:05","artKey":"sight-belem"},
        {"id":"m1","kind":"AT_ATTRACTION","templateKey":"live.AT_ATTRACTION","placeName":"Colosseum","localTime":"09:30"}
    ],"cursor":"c","notification":"n","generic":"g"}"""

    private fun source(status: HttpStatusCode, requests: MutableList<io.ktor.client.request.HttpRequestData> = mutableListOf()) =
        KtorLiveOdysseySource(
            "https://api.example.test",
            HttpClient(MockEngine { request ->
                requests += request
                respond(if (status == HttpStatusCode.OK) json else "", status, headersOf(HttpHeaders.ContentType, "application/json"))
            }) {
                install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
                    json(kotlinx.serialization.json.Json { ignoreUnknownKeys = true; explicitNulls = false })
                }
            },
        )

    @Test
    fun tokenTravelsOnlyInTheHeader() = runTest {
        val requests = mutableListOf<io.ktor.client.request.HttpRequestData>()
        val result = source(HttpStatusCode.OK, requests).load(token)
        assertIs<LiveOdysseyResult.Page>(result)
        val request = requests.single()
        assertEquals(token, request.headers[LIVE_LINK_HEADER])
        assertEquals("https://api.example.test/api/v1/public/live", request.url.toString())
        assertNull(request.headers[HttpHeaders.Authorization])
        assertTrue(token !in request.url.toString())
    }

    @Test
    fun notFoundIsGoneAndOtherFailuresAreFailed() = runTest {
        assertEquals(LiveOdysseyResult.Gone, source(HttpStatusCode.NotFound).load(token))
        assertEquals(LiveOdysseyResult.Failed, source(HttpStatusCode.TooManyRequests).load(token))
        assertEquals(LiveOdysseyResult.Failed, source(HttpStatusCode.InternalServerError).load(token))
    }

    @Test
    fun latestMomentComesFirstAndTheRestFormTheTrail() = runTest {
        val page = (source(HttpStatusCode.OK).load(token) as LiveOdysseyResult.Page).page
        val (latest, trail) = page.latestAndTrail()
        assertEquals("m2", latest?.id)
        assertEquals(listOf("m1"), trail.map { it.id })
        assertEquals("sight-belem", latest?.artKey)
    }

    @Test
    fun momentLineUsesTheLocaleTemplateOrFallsBackToThePlace() {
        val en = UiStrings(UiLanguages.supported.first { it.code == "en" })
        val moment = PublicLiveMomentDto(
            "m", LiveMomentKind.ARRIVED_CITY, "live.ARRIVED_CITY", null, "Lisbon", "14:05", null, null, null, null, null,
        )
        assertEquals("Arrived in Lisbon at 14:05", liveMomentLine(moment, en))
        val pl = UiStrings(UiLanguages.supported.first { it.code == "pl" })
        assertTrue(liveMomentLine(moment, pl).contains("Lisbon"))
        // An impossible new-country ordinal has no safe sentence, so only the place name is shown.
        val broken = moment.copy(kind = LiveMomentKind.NEW_COUNTRY, ordinal = null)
        assertEquals("Lisbon", liveMomentLine(broken, en))
    }

    @Test
    fun clockAndExpiryUseTheViewersZone() {
        val epoch = kotlin.time.Instant.parse("2026-12-30T10:30:00Z").epochSeconds
        assertEquals("10:30", liveClockTime(epoch, TimeZone.of("UTC")))
        assertEquals("11:30", liveClockTime(epoch, TimeZone.of("Europe/Warsaw")))
        val en = UiStrings(UiLanguages.supported.first { it.code == "en" })
        assertEquals("30 Dec", liveExpiryDay("2026-12-30T10:00:00Z", en, TimeZone.of("UTC")))
        assertNull(liveExpiryDay("not a time", en, TimeZone.of("UTC")))
    }
}
