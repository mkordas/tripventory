package io.tripventory.compose.timeline

import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.lastSelectableDay
import io.tripventory.compose.latestSelectable
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleLoginGeneration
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.assertIs
import io.tripventory.shared.api.PrivateMemoryContentDto
import io.tripventory.shared.api.PrivateMemoryDto
import io.tripventory.shared.api.SavePrivateMemoryDto
import kotlinx.datetime.LocalDate
import kotlin.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class LogbookMemoriesTest {
    private val today = LocalDate(2024, 2, 29)

    @Test
    fun capsuleFutureDayUsesSelectedCivilZoneNotUtcAtMidnight() {
        val west = Instant.parse("2026-12-28T02:00:00Z").toEpochMilliseconds()
        assertEquals(LocalDate(2026, 12, 27), memoryDateAt(west, "America/New_York"))
        assertTrue(validMemoryUnlockDate("2026-12-28", null, "America/New_York", west))
        assertFalse(validMemoryUnlockDate("2026-12-28", null, "UTC", west))
        val east = Instant.parse("2026-12-27T23:30:00Z").toEpochMilliseconds()
        assertEquals(LocalDate(2026, 12, 28), memoryDateAt(east, "Europe/Warsaw"))
        assertFalse(validMemoryUnlockDate("2026-12-28", null, "Europe/Warsaw", east))
        assertTrue(validMemoryUnlockDate("2026-12-29", null, "Europe/Warsaw", east))
        assertTrue(validMemoryUnlockDate("2026-12-28", "2026-12-28", "Europe/Warsaw", east))
        assertFalse(validMemoryUnlockDate("2026-12-29", null, "invalid-zone", east))
        assertFalse(validMemoryUnlockDate("2026-12-29", null, null, east))
        assertTrue(validMemoryUnlockDate("", null, null, east))
    }

    @Test
    fun explicitMemoryDateAndRangeUseCivilDayBoundsEvenAroundUtcMidnight() {
        val west = memoryDateAt(Instant.parse("2026-12-28T02:00:00Z").toEpochMilliseconds(), "America/New_York")!!
        val east = memoryDateAt(Instant.parse("2026-12-27T23:30:00Z").toEpochMilliseconds(), "Europe/Warsaw")!!
        val unknown = WhenPick()
        val on28 = WhenPick(year = 2026, month = 12, day = 28)
        val range = WhenPick(year = 2026, month = 12, day = 27, endDay = LocalDate(2026, 12, 28))
        assertEquals(27, lastSelectableDay(2026, 12, latestSelectable(west, false)))
        assertEquals(28, lastSelectableDay(2026, 12, latestSelectable(east, false)))
        assertEquals(LocalDate(2029, 12, 31), latestSelectable(east, true))
        assertFalse(validMemoryDate(on28, unknown, west))
        assertTrue(validMemoryDate(on28, unknown, east))
        assertFalse(validMemoryDate(range, unknown, west))
        assertTrue(validMemoryDate(range, unknown, east))
        assertFalse(validMemoryDate(WhenPick(year = 2027), unknown, east))
        assertTrue(validMemoryDate(WhenPick(year = 2026, month = 12), unknown, west))
        assertFalse(validMemoryDate(WhenPick(today = true), unknown, null))
        assertFalse(validMemoryDate(on28, unknown, null))
        assertTrue(validMemoryDate(on28, on28, null)) // unchanged historical entry
        assertTrue(validMemoryDate(unknown, unknown, null)) // undated note remains possible
    }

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
        val login = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration(subject))
        var refreshes = 0
        var hold = true
        val provider = object : GoogleAuthProvider {
            override val loginGeneration = login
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
            val root = KtorLogbookApi(http, "https://api.example.test", provider)
            val api = root.forMemoryAccount("account-a")
            val request = SavePrivateMemoryDto(0, PrivateMemoryContentDto("private"))
            val switched = async { runCatching { api.saveMemory("id", request) } }
            tokenStarted.await()
            subject = "account-b"
            login.value = GoogleLoginGeneration(subject)
            resumeToken.complete(Unit)
            assertEquals(403, assertIs<ApiCallException>(switched.await().exceptionOrNull()).statusCode)
            assertTrue(requests.isEmpty())
            subject = "account-a"
            login.value = GoogleLoginGeneration(subject)
            hold = false
            assertEquals(403, assertIs<ApiCallException>(runCatching { api.saveMemory("id", request) }.exceptionOrNull()).statusCode)
            val fresh = root.forMemoryAccount("account-a")
            assertEquals(401, assertIs<ApiCallException>(runCatching { fresh.saveMemory("id", request) }.exceptionOrNull()).statusCode)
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
        val login = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration(subject))
        var tokenLookups = 0
        var requests = 0
        val provider = object : GoogleAuthProvider {
            override val loginGeneration = login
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
            val root = KtorLogbookApi(http, "https://api.example.test", provider)
            val api = root.forMemoryAccount("account-a")
            val request = SavePrivateMemoryDto(0, PrivateMemoryContentDto("private"))
            OfflineMode.disconnected.value = true
            assertIs<IOException>(runCatching { api.saveMemory("id", request) }.exceptionOrNull())
            assertIs<IOException>(runCatching { api.deleteMemory("id", 1) }.exceptionOrNull())
            assertIs<IOException>(runCatching { api.memories() }.exceptionOrNull())
            assertEquals(0, tokenLookups)
            assertEquals(0, requests)
            subject = "account-b"
            login.value = GoogleLoginGeneration(subject)
            assertEquals(403, assertIs<ApiCallException>(runCatching { api.saveMemory("id", request) }.exceptionOrNull()).statusCode)
            subject = "account-a"
            login.value = GoogleLoginGeneration(subject)
            OfflineMode.disconnected.value = false
            val fresh = root.forMemoryAccount("account-a")
            val held = async { runCatching { fresh.saveMemory("id", request) } }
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
    fun sameSubjectNewLoginCannotSendOldDraftOrPublishHeldResponse() = runTest {
        val login = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("same-subject"))
        val tokenStarted = CompletableDeferred<Unit>()
        val resumeToken = CompletableDeferred<Unit>()
        val responseStarted = CompletableDeferred<Unit>()
        val resumeResponse = CompletableDeferred<Unit>()
        var holdToken = true
        var holdResponse = false
        var token = "old-token"
        var refreshes = 0
        val provider = object : GoogleAuthProvider {
            override val loginGeneration = login
            override fun currentAccountOrNull() = login.value?.let { GoogleAccount(it.subject, null, null) }
            override suspend fun restoreSession() = currentAccountOrNull()
            override suspend fun signIn(languageTag: String): GoogleAccount {
                login.value = GoogleLoginGeneration("same-subject")
                return requireNotNull(currentAccountOrNull())
            }
            override suspend fun signOut() { login.value = null }
            override suspend fun accessTokenOrNull(): String {
                if (holdToken) { tokenStarted.complete(Unit); resumeToken.await() }
                return token
            }
            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String? {
                refreshes++
                return token
            }
        }
        val requests = mutableListOf<String?>()
        val http = HttpClient(MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            assertEquals("GET", request.method.value, "The old private write must never reach the network")
            if (holdResponse) { responseStarted.complete(Unit); resumeResponse.await() }
            respond("""{"userId":"owner","entries":[]}""", HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"))
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorLogbookApi(http, "https://api.example.test", provider)
            val old = root.forMemoryAccount("same-subject")
            val request = SavePrivateMemoryDto(0, PrivateMemoryContentDto("private"))
            val held = async { runCatching { old.saveMemory("id", request) } }
            tokenStarted.await()
            provider.signOut()
            provider.signIn()
            token = "new-token"
            holdToken = false
            resumeToken.complete(Unit)
            assertEquals(403, assertIs<ApiCallException>(held.await().exceptionOrNull()).statusCode)
            assertTrue(requests.isEmpty())
            assertEquals(403, assertIs<ApiCallException>(runCatching {
                old.forMemoryAccount("same-subject").memories()
            }.exceptionOrNull()).statusCode)
            val fresh = root.forMemoryAccount("same-subject")
            assertEquals("owner", fresh.memories().userId)
            token = "rotated-token" // normal rotation keeps the same login generation
            assertEquals("owner", fresh.memories().userId)
            holdResponse = true
            val reread = async { runCatching { fresh.memories() } }
            responseStarted.await()
            provider.signOut()
            provider.signIn()
            holdResponse = false
            resumeResponse.complete(Unit)
            assertEquals(403, assertIs<ApiCallException>(reread.await().exceptionOrNull()).statusCode)
            assertEquals(listOf<String?>("Bearer new-token", "Bearer rotated-token", "Bearer rotated-token"), requests)
            assertEquals(0, refreshes)
        } finally { http.close() }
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
