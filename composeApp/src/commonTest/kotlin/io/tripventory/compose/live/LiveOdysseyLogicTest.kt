package io.tripventory.compose.live

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.PublicLiveMomentDto
import io.tripventory.shared.livemoments.LiveMomentKind
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Instant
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
            }) { configureLiveOdysseyHttp() },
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
        assertNull(request.headers[HttpHeaders.Cookie])
        assertNull(request.headers[HttpHeaders.Referrer])
        assertTrue(token !in request.url.toString())
    }

    @Test
    fun redirectNeverForwardsTheLiveLinkHeader() = runTest {
        val requests = mutableListOf<io.ktor.client.request.HttpRequestData>()
        val client = HttpClient(MockEngine { request ->
            requests += request
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://third-party.invalid/api/v1/public/live"))
        }) { configureLiveOdysseyHttp() }
        val api = KtorLiveOdysseySource("https://api.example.test", client)
        try {
            assertEquals(LiveOdysseyResult.Failed, api.load(token))
            assertEquals(1, requests.size)
            assertEquals("api.example.test", requests.single().url.host)
            assertEquals(token, requests.single().headers[LIVE_LINK_HEADER])
        } finally { api.close() }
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
    fun knownExpiryClearsThePageEvenWhileRefreshIsHeld() = runTest {
        val initial = (source(HttpStatusCode.OK).load(token) as LiveOdysseyResult.Page).page
        val start = Instant.parse("2026-12-26T14:00:00Z")
        val page = initial.copy(expiresAt = "2026-12-26T14:01:05Z")
        val now = { Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + testScheduler.currentTime) }
        val states = mutableListOf<LiveOdysseyState>()
        var calls = 0
        val reader = LiveOdysseySource {
            calls++
            if (calls == 1) LiveOdysseyResult.Page(page) else awaitCancellation()
        }
        val job = launch { pollLiveOdyssey(token, reader, now) { states += it } }
        runCurrent()
        assertIs<LiveOdysseyState.Ready>(states.single())
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(2, calls)
        advanceTimeBy(4_999L)
        runCurrent()
        assertIs<LiveOdysseyState.Ready>(states.last())
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(LiveOdysseyState.Expired, states.last())
        assertTrue(job.isCompleted)
    }

    @Test
    fun failedRevalidationRemovesPreviouslyVisiblePrivateMoments() = runTest {
        val initial = (source(HttpStatusCode.OK).load(token) as LiveOdysseyResult.Page).page
        val start = Instant.parse("2026-12-26T14:00:00Z")
        val now = { Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + testScheduler.currentTime) }
        val states = mutableListOf<LiveOdysseyState>()
        var calls = 0
        val reader = LiveOdysseySource {
            calls++
            if (calls == 1) LiveOdysseyResult.Page(initial) else LiveOdysseyResult.Failed
        }
        val job = launch { pollLiveOdyssey(token, reader, now) { states += it } }
        runCurrent()
        assertIs<LiveOdysseyState.Ready>(states.single())
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(LiveOdysseyState.Error, states.last())
        assertTrue(job.isCompleted)
        assertEquals(2, calls)
    }

    @Test
    fun freshAuthorizationReplacesThePageAndRevocationClearsIt() = runTest {
        val initial = (source(HttpStatusCode.OK).load(token) as LiveOdysseyResult.Page).page
        val updated = initial.copy(moments = initial.moments.take(1))
        val start = Instant.parse("2026-12-26T14:00:00Z")
        val now = { Instant.fromEpochMilliseconds(start.toEpochMilliseconds() + testScheduler.currentTime) }
        val states = mutableListOf<LiveOdysseyState>()
        var calls = 0
        val reader = LiveOdysseySource {
            when (++calls) {
                1 -> LiveOdysseyResult.Page(initial)
                2 -> LiveOdysseyResult.Page(updated)
                else -> LiveOdysseyResult.Gone
            }
        }
        val job = launch { pollLiveOdyssey(token, reader, now) { states += it } }
        runCurrent()
        assertEquals(initial, assertIs<LiveOdysseyState.Ready>(states.single()).page)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(updated, assertIs<LiveOdysseyState.Ready>(states.last()).page)
        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(LiveOdysseyState.Expired, states.last())
        assertTrue(job.isCompleted)
        assertEquals(3, calls)
    }

    @Test
    fun initialReadWithInvalidOrElapsedExpiryNeverPublishesMoments() = runTest {
        val initial = (source(HttpStatusCode.OK).load(token) as LiveOdysseyResult.Page).page
        val now = { Instant.parse("2026-12-26T14:00:00Z") }
        val states = mutableListOf<LiveOdysseyState>()
        for ((expiry, expected) in listOf(
            "malformed" to LiveOdysseyState.Error,
            "2026-12-26T14:00:00Z" to LiveOdysseyState.Expired,
        )) {
            states.clear()
            pollLiveOdyssey(token, LiveOdysseySource { LiveOdysseyResult.Page(initial.copy(expiresAt = expiry)) }, now) {
                states += it
            }
            assertEquals(1, states.size)
            assertEquals<LiveOdysseyState>(expected, states.single())
        }
    }

    @Test
    fun heldInitialReadHasABoundedFailureState() = runTest {
        val states = mutableListOf<LiveOdysseyState>()
        val reader = LiveOdysseySource { awaitCancellation() }
        val job = launch { pollLiveOdyssey(token, reader) { states += it } }
        runCurrent()
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(LiveOdysseyState.Error, states.single())
        assertTrue(job.isCompleted)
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
