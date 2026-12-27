package io.tripventory.compose.timeline

import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.OfflineMode
import kotlinx.io.IOException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.assertIs
import io.tripventory.shared.api.PrivateMemoryContentDto
import io.tripventory.shared.api.PrivateMemoryDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class LogbookMemoriesTest {
    private val today = LocalDate(2024, 2, 29)

    @Test
    fun preservesPartialDatesAndRangesWhenEditing() {
        listOf(
            PrivateMemoryContentDto("a"),
            PrivateMemoryContentDto("a", "list", "YEAR", "2024"),
            PrivateMemoryContentDto("a", null, "MONTH", "2024-02"),
            PrivateMemoryContentDto("a", null, "EXACT_DAY", "2024-02-29"),
            PrivateMemoryContentDto("a", null, "DATE_RANGE", "2024-02-29", "2024-03-02")
        ).forEach {
            assertEquals(it, it.memoryPick().memoryContent(it.text, it.listName.orEmpty(), today))
        }
    }

    @Test
    fun lostSaveNeverRevealsSealedOrChangedMemoryAndRetainsRetryIdentity() {
        val draft = PrivateMemoryContentDto("private draft", "list", "MONTH", "2024-02")
        val pending = PendingMemorySave("id", SavePrivateMemoryDto(2, draft, "2024-03-02", "Europe/Warsaw"))
        val previous = PrivateMemoryDto("id", 2, false, PrivateMemoryContentDto("old"))
        val recovered = pending.recover(listOf(previous))
        assertEquals(PrivateMemoryDto("id", 2, false, draft, "2024-03-02", "Europe/Warsaw"), recovered)
        assertNull(pending.recover(listOf(previous.copy(version = 3))))
        val committed = previous.copy(version = 3, content = draft, unlockOn = "2024-03-02", unlockZone = "Europe/Warsaw")
        assertTrue(pending.confirmed(listOf(committed)))
        assertFalse(pending.confirmed(listOf(committed.copy(locked = true, content = null))))
        assertFalse(pending.confirmed(listOf(committed.copy(content = PrivateMemoryContentDto("other")))))
        assertNull(pending.recover(listOf(previous.copy(locked = true, content = null))))
        assertNull(pending.recover(emptyList()))
        assertNull(pending.recover(listOf(previous, previous)))
        val create = pending.copy(request = pending.request.copy(expectedVersion = 0))
        assertEquals("id", create.recover(emptyList())?.id)
        assertEquals(0L, create.recover(emptyList())?.version)
        assertNull(create.recover(listOf(previous.copy(version = 1))))
    }

    @Test
    fun accountSwitchAndUnauthorizedMemoryWritesNeverReplay() = runTest {
        val tokenStarted = CompletableDeferred<Unit>()
        val resumeToken = CompletableDeferred<Unit>()
        var subject = "account-a"
        var refreshes = 0
        var hold = true
        val provider = object : GoogleAuthProvider {
            override fun currentAccountOrNull() = GoogleAccount(subject, null, null)
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String) = currentAccountOrNull()
            override suspend fun signOut() = Unit
            override suspend fun accessTokenOrNull(): String {
                if (hold) { tokenStarted.complete(Unit); resumeToken.await() }
                return "token-$subject"
            }
            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                refreshes++
                return "other-token"
            }
        }
        val requests = mutableListOf<String?>()
        val http = HttpClient(MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            respond("""{"status":401,"detail":"Expired"}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/problem+json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorLogbookApi(http, "https://api.example.test", provider).forMemoryAccount("account-a")
            val request = SavePrivateMemoryDto(0, PrivateMemoryContentDto("private"))
            val switched = async { runCatching { api.saveMemory("id", request) } }
            tokenStarted.await()
            subject = "account-b"
            resumeToken.complete(Unit)
            assertEquals(403, assertIs<ApiCallException>(switched.await().exceptionOrNull()).statusCode)
            assertTrue(requests.isEmpty())
            subject = "account-a"
            hold = false
            assertEquals(401, assertIs<ApiCallException>(runCatching { api.saveMemory("id", request) }.exceptionOrNull()).statusCode)
            assertEquals(listOf<String?>("Bearer token-account-a"), requests)
            assertEquals(0, refreshes)
        } finally { http.close() }
    }

    @Test
    fun knownMemoryDisconnectSkipsTokenAndTransportAndAccountMismatchStillWins() = runTest {
        val oldOffline = OfflineMode.disconnected.value
        val tokenStarted = CompletableDeferred<Unit>()
        val resumeToken = CompletableDeferred<Unit>()
        var subject = "account-a"
        var tokenLookups = 0
        var requests = 0
        val provider = object : GoogleAuthProvider {
            override fun currentAccountOrNull() = GoogleAccount(subject, null, null)
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String) = currentAccountOrNull()
            override suspend fun signOut() = Unit
            override suspend fun accessTokenOrNull(): String {
                tokenLookups++
                tokenStarted.complete(Unit)
                resumeToken.await()
                return "token-$subject"
            }
            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? =
                error("Private memory must not replay after unauthorized")
        }
        val http = HttpClient(MockEngine {
            requests++
            respond("{}", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorLogbookApi(http, "https://api.example.test", provider).forMemoryAccount("account-a")
            val request = SavePrivateMemoryDto(0, PrivateMemoryContentDto("private"))
            OfflineMode.disconnected.value = true
            assertIs<IOException>(runCatching { api.saveMemory("id", request) }.exceptionOrNull())
            assertIs<IOException>(runCatching { api.deleteMemory("id", 1) }.exceptionOrNull())
            assertIs<IOException>(runCatching { api.memories() }.exceptionOrNull())
            assertEquals(0, tokenLookups)
            assertEquals(0, requests)
            subject = "account-b"
            assertEquals(403, assertIs<ApiCallException>(runCatching { api.saveMemory("id", request) }.exceptionOrNull()).statusCode)
            subject = "account-a"
            OfflineMode.disconnected.value = false
            val held = async { runCatching { api.saveMemory("id", request) } }
            tokenStarted.await()
            OfflineMode.disconnected.value = true
            resumeToken.complete(Unit)
            assertIs<IOException>(held.await().exceptionOrNull())
            assertEquals(1, tokenLookups)
            assertEquals(0, requests)
        } finally {
            OfflineMode.disconnected.value = oldOffline
            http.close()
        }
    }

    @Test
    fun onlyPlainWasmFetchFailureBecomesRecoverable() {
        val fetch = Error("Fail to fetch")
        assertTrue(assertIs<IllegalStateException>(runCatching { normalizeMemoryFetchFailure(fetch) }.exceptionOrNull()).cause === fetch)
        listOf(Error("other"), AssertionError("Fail to fetch")).forEach { error ->
            assertTrue(runCatching { normalizeMemoryFetchFailure(error) }.exceptionOrNull() === error)
        }
    }

    @Test
    fun todayUsesAnExactDayAndBlankListIsANote() {
        assertEquals(PrivateMemoryContentDto("a", null, "EXACT_DAY", "2024-02-29"),
            WhenPick(today = true).memoryContent("a", " ", today))
    }
}
