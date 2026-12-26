package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KtorSharingAccountTest {
    private class Provider : GoogleAuthProvider {
        var subject = "account-a"
        var token = "token-a"
        var onAccess: suspend () -> String? = { token }
        var onRefresh: suspend () -> String? = { token }
        override fun currentAccountOrNull() = GoogleAccount(subject, null, null)
        override suspend fun restoreSession() = currentAccountOrNull()
        override suspend fun signIn(languageTag: String) = currentAccountOrNull()
        override suspend fun signOut() = Unit
        override suspend fun accessTokenOrNull() = onAccess()
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?) = onRefresh()
    }

    @Test
    fun `sharing cannot retry an old account mutation using a different owner token`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onRefresh = {
            entered.complete(Unit)
            proceed.await()
            provider.token
        }
        val requests = mutableListOf<String?>()
        val engine = MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            assertEquals("/api/v1/sharing/circles", request.url.encodedPath)
            respond(
                """{"status":401,"detail":"Expired"}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/problem+json"),
            )
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider).forSharingAccount("account-a")
            val result = async { runCatching { api.createSharingCircle("Family") } }
            entered.await()
            provider.subject = "account-b"
            provider.token = "token-b"
            proceed.complete(Unit)
            assertIs<CancellationException>(result.await().exceptionOrNull())
            assertEquals(listOf<String?>("Bearer token-a"), requests)
            // Neither account-wide destructive actions nor private reads may use B from A's bound client.
            assertIs<CancellationException>(runCatching { api.revokeAllSharing() }.exceptionOrNull())
            assertIs<CancellationException>(runCatching { api.sharingCircles() }.exceptionOrNull())
            assertEquals(listOf<String?>("Bearer token-a"), requests)
        } finally { http.close() }
    }

    @Test
    fun `switch during initial token lookup cannot send any sharing request`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onAccess = {
            entered.complete(Unit)
            proceed.await()
            provider.token
        }
        var requests = 0
        val engine = MockEngine {
            requests++
            respond("""{"circles":[]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider).forSharingAccount("account-a")
            val result = async { runCatching { api.revokeAllSharing() } }
            entered.await()
            provider.subject = "account-b"
            provider.token = "token-b"
            proceed.complete(Unit)
            assertIs<CancellationException>(result.await().exceptionOrNull())
            assertEquals(0, requests)
        } finally { http.close() }
    }

    @Test
    fun `same account refresh still retries and a response from an old owner is discarded`() = runTest {
        val provider = Provider()
        val responseEntered = CompletableDeferred<Unit>()
        val responseRelease = CompletableDeferred<Unit>()
        provider.onRefresh = { "token-a-refreshed".also { provider.token = it } }
        val requests = mutableListOf<String?>()
        val engine = MockEngine { request ->
            val token = request.headers[HttpHeaders.Authorization]
            requests += token
            when (requests.size) {
                1 -> respond("""{"status":401}""", HttpStatusCode.Unauthorized,
                    headersOf(HttpHeaders.ContentType, "application/problem+json"))
                2 -> respond("""{"circles":[]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                else -> {
                    responseEntered.complete(Unit)
                    responseRelease.await()
                    respond("""{"circles":[]}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider).forSharingAccount("account-a")
            assertTrue(api.sharingCircles().circles.isEmpty())
            assertEquals(listOf<String?>("Bearer token-a", "Bearer token-a-refreshed"), requests)
            val old = async { runCatching { api.sharingCircles() } }
            responseEntered.await()
            provider.subject = "account-b"
            provider.token = "token-b"
            responseRelease.complete(Unit)
            assertIs<CancellationException>(old.await().exceptionOrNull())
            assertEquals(listOf<String?>("Bearer token-a", "Bearer token-a-refreshed", "Bearer token-a-refreshed"), requests)
        } finally { http.close() }
    }
}
