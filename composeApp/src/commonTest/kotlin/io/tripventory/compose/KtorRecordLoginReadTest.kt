package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.timeline.KtorLogbookApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class KtorRecordLoginReadTest {
    private class Provider : GoogleAuthProvider {
        override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("same-subject"))
        var token = "old-token"
        var onAccess: suspend () -> String? = { token }
        var refreshes = 0

        override fun currentAccountOrNull() = loginGeneration.value?.let { GoogleAccount(it.subject, null, null) }
        override suspend fun restoreSession() = currentAccountOrNull()
        override suspend fun signIn(languageTag: String): GoogleAccount {
            loginGeneration.value = GoogleLoginGeneration("same-subject")
            return requireNotNull(currentAccountOrNull())
        }
        override suspend fun signOut() { loginGeneration.value = null }
        override suspend fun accessTokenOrNull() = onAccess()
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
            refreshes++
            return token
        }
        suspend fun relogin() {
            signOut()
            signIn()
            token = "new-token"
        }
    }

    private enum class Source { ROAD, ERA }
    private fun Source.path() = if (this == Source.ROAD) "/api/v1/road-trips" else "/api/v1/logbook"
    private fun Source.body(fresh: Boolean): String = when (this) {
        Source.ROAD -> """[{
            "id":"${if (fresh) "new-trip" else "old-trip"}","activityId":"activity-1","title":"Synthetic",
            "captureMode":"HISTORICAL_CITIES","status":"COMPLETED","startsOn":"2026-07-01","endsOn":"2026-07-04",
            "rowVersion":0,"createdAt":"2026-12-03T00:00:00Z","cityStops":[],"trackPointCount":0,
            "lastSequenceNo":null,"trackPoints":[],"countriesVisited":[]
        }]"""
        Source.ERA -> """{"entries":[],"eras":[{"year":${if (fresh) 2026 else 2000},"items":1,"cumulativeItems":1}]}"""
    }
    private fun Source.expected() = listOf(if (this == Source.ROAD) "new-trip" else "2026")
    private suspend fun Source.read(http: HttpClient, provider: GoogleAuthProvider, login: GoogleLoginGeneration): List<String>? =
        when (this) {
            Source.ROAD -> KtorRoadTripApi(http, "https://api.example.test", provider, "pl-PL")
                .listForRecordLogin(login)?.map { it.id }
            Source.ERA -> KtorLogbookApi(http, "https://api.example.test", provider, "pl-PL")
                .erasForRecordLogin(login)?.map { it.year.toString() }
        }

    @Test fun roadRecordHeldTokenCannotCrossSameSubjectLogin() = heldToken(Source.ROAD)
    @Test fun eraRecordHeldTokenCannotCrossSameSubjectLogin() = heldToken(Source.ERA)
    @Test fun roadRecordHeldResponseCannotPublishAfterSameSubjectLogin() = heldResponse(Source.ROAD)
    @Test fun eraRecordHeldResponseCannotPublishAfterSameSubjectLogin() = heldResponse(Source.ERA)
    @Test fun roadRecordHeldRefusalCannotPoisonLaterLogin() = heldResponse(Source.ROAD, HttpStatusCode.Forbidden)
    @Test fun eraRecordHeldRefusalCannotPoisonLaterLogin() = heldResponse(Source.ERA, HttpStatusCode.Forbidden)

    private fun heldToken(source: Source) = runTest {
        val provider = Provider()
        val old = requireNotNull(provider.loginGeneration.value)
        val tokenEntered = CompletableDeferred<Unit>()
        val tokenReleased = CompletableDeferred<Unit>()
        provider.onAccess = {
            tokenEntered.complete(Unit)
            tokenReleased.await()
            provider.token
        }
        var requests = 0
        val http = HttpClient(MockEngine { req ->
            requests++
            assertEquals(source.path(), req.url.encodedPath)
            assertEquals("GET", req.method.value)
            assertEquals("Bearer new-token", req.headers[HttpHeaders.Authorization])
            assertEquals("pl-PL", req.headers[HttpHeaders.AcceptLanguage])
            if (source == Source.ERA) assertEquals("1", req.url.parameters["limit"])
            respond(source.body(true), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        try {
            val stale = async { runCatching { source.read(http, provider, old) } }
            tokenEntered.await()
            provider.relogin()
            provider.onAccess = { provider.token }
            tokenReleased.complete(Unit)
            assertIs<CancellationException>(stale.await().exceptionOrNull())
            assertEquals(0, requests)
            val fresh = requireNotNull(provider.loginGeneration.value)
            assertEquals(source.expected(), source.read(http, provider, fresh))
            assertEquals(1, requests)
            assertEquals(0, provider.refreshes)
        } finally { http.close() }
    }

    private fun heldResponse(source: Source, status: HttpStatusCode = HttpStatusCode.OK) = runTest {
        val provider = Provider()
        val old = requireNotNull(provider.loginGeneration.value)
        val responseEntered = CompletableDeferred<Unit>()
        val responseReleased = CompletableDeferred<Unit>()
        var requests = 0
        val http = HttpClient(MockEngine { req ->
            assertEquals(source.path(), req.url.encodedPath)
            assertEquals("GET", req.method.value)
            assertEquals("pl-PL", req.headers[HttpHeaders.AcceptLanguage])
            if (source == Source.ERA) assertEquals("1", req.url.parameters["limit"])
            if (++requests == 1) {
                assertEquals("Bearer old-token", req.headers[HttpHeaders.Authorization])
                responseEntered.complete(Unit)
                responseReleased.await()
                respond(if (status == HttpStatusCode.OK) source.body(false) else """{"message":"Forbidden"}""",
                    status, headersOf(HttpHeaders.ContentType, "application/json"))
            } else {
                assertEquals("Bearer new-token", req.headers[HttpHeaders.Authorization])
                respond(source.body(true), headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        try {
            val stale = async { runCatching { source.read(http, provider, old) } }
            responseEntered.await()
            provider.relogin()
            responseReleased.complete(Unit)
            assertIs<CancellationException>(stale.await().exceptionOrNull())
            assertEquals(1, requests)
            val fresh = requireNotNull(provider.loginGeneration.value)
            assertEquals(source.expected(), source.read(http, provider, fresh))
            assertEquals(2, requests)
            assertEquals(0, provider.refreshes)
        } finally { http.close() }
    }
}
