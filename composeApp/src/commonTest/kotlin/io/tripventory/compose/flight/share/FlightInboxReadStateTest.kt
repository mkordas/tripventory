package io.tripventory.compose.flight.share

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.shared.api.FlightShareInboxResponseDto
import io.tripventory.shared.api.RecurringFlightShareDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightInboxReadStateTest {
    private val privateInbox = FlightShareInboxResponseDto(recurringShares = listOf(
        RecurringFlightShareDto("share", "peer", "Test peer", "TP", "INCOMING", "ACTIVE", createdAt = "2026-01-01T00:00:00Z"),
    ))

    @Test fun authenticKtorDenialClearsLastReadButServerErrorAndOlderFailureDoNot() = runTest {
        var status = HttpStatusCode.ServiceUnavailable
        val http = HttpClient(MockEngine { respond("{}", status, headersOf(HttpHeaders.ContentType, "application/json")) }) {
            expectSuccess = true
            install(ContentNegotiation) { json() }
        }
        try {
            val api = KtorFlightShareApi(http, "https://api.example.test")
            val state = FlightInboxReadState()
            assertTrue(state.accept(state.begin(), privateInbox))
            val network = state.begin()
            val failed = runShareCall { api.inbox() }.exceptionOrNull()!!
            assertEquals(FlightInboxFailure.RETAINED, state.fail(network, failed))
            assertEquals(privateInbox, state.data)
            for (denial in listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)) {
                status = denial
                val old = state.begin()
                val current = state.begin()
                val error = runShareCall { api.inbox() }.exceptionOrNull()!!
                assertTrue(isFlightShareDenial(error))
                assertEquals(FlightInboxFailure.SUPERSEDED, state.fail(old, error))
                assertEquals(privateInbox, state.data)
                assertEquals(FlightInboxFailure.DENIED, state.fail(current, error))
                assertNull(state.data)
                assertFalse(state.accept(old, privateInbox))
                assertFalse(state.accept(current, privateInbox))
                // Only a newly authorized read can repopulate the account-lifetime state.
                assertTrue(state.accept(state.begin(), privateInbox))
            }
        } finally { http.close() }
    }

    private class Owner : GoogleAuthProvider {
        var subject = "a"
        override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("a"))
        var readToken: suspend () -> String? = { "token-a" }
        override suspend fun accessTokenOrNull() = readToken()
        override suspend fun restoreSession() = currentAccountOrNull()
        override suspend fun signIn(languageTag: String) = currentAccountOrNull()
        override suspend fun signOut() = Unit
        override fun currentAccountOrNull() = GoogleAccount(subject, null, null)
    }

    @Test fun ownerSwitchDuringTokenLookupSendsNoInboxRequest() = runTest {
        val owner = Owner()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        owner.readToken = { entered.complete(Unit); proceed.await(); "token-b" }
        var requests = 0
        val http = HttpClient(MockEngine { requests++; respond("{}") }) { expectSuccess = true }
        try {
            val api = KtorFlightShareApi(http, "https://api.example.test", owner)
            val pending = async { runCatching { api.inbox() }.exceptionOrNull() }
            entered.await()
            owner.subject = "b"
            owner.loginGeneration.value = GoogleLoginGeneration("b")
            proceed.complete(Unit)
            assertIs<CancellationException>(pending.await())
            assertEquals(0, requests)
        } finally { http.close() }
    }

    @Test fun sameSubjectReloginDiscardsLateInboxResponse() = runTest {
        val owner = Owner()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val http = HttpClient(MockEngine {
            assertEquals("Bearer token-a", it.headers[HttpHeaders.Authorization])
            entered.complete(Unit); proceed.await()
            respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorFlightShareApi(http, "https://api.example.test", owner)
            val pending = async { runCatching { api.inbox() }.exceptionOrNull() }
            entered.await()
            owner.loginGeneration.value = GoogleLoginGeneration("a")
            proceed.complete(Unit)
            assertIs<CancellationException>(pending.await())
        } finally { http.close() }
    }
}
