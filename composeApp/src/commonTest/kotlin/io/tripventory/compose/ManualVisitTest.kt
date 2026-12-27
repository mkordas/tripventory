package io.tripventory.compose

import com.russhwolf.settings.Settings
import io.tripventory.compose.autovisit.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.assertSame

class ManualVisitTest {
    private val request = CreateVisitRequestDto("city", "YEAR", "2025-01-01", "2025-12-31", "group")

    @Test
    fun visitsHaveTheirOwnDestinationAndExcludeAirports() {
        assertEquals(AppRoute.Explore("visits"), QuickCaptureTarget.CHECK_IN.route)
        assertTrue(allowsManualVisit("CITY"))
        assertTrue(allowsManualVisit("ATTRACTION"))
        assertTrue(allowsManualVisit("TERRITORIAL_UNIT"))
        assertFalse(allowsManualVisit("AIRPORT"))
        assertFalse(allowsManualVisit("TRANSPORT_HUB"))
    }

    @Test
    fun offlineTransboundaryVisitDoesNotInventOrDiscardCountryChoices() {
        val place = io.tripventory.shared.api.PlaceSnapshotEntryDto(
            "border", "ATTRACTION", "Border site", parentCountryIds = listOf("fr", "it"),
            explore = io.tripventory.shared.api.ExploreMetadata(1, countryIso3s = listOf("FRA", "ITA")),
        )
        val countries = listOf(
            io.tripventory.shared.api.CountryItemDto("it", "Italy", isoAlpha3 = "ITA", mapKey = "IT"),
            io.tripventory.shared.api.CountryItemDto("fr", "France", isoAlpha3 = "FRA", mapKey = "FR"),
            io.tripventory.shared.api.CountryItemDto("other", "Other", isoAlpha3 = "GBR", mapKey = "ZZ"),
        )
        assertEquals(listOf("fr", "it"), offlineManualCountrySides(place, countries)?.map { it.id })
        assertEquals(null, offlineManualCountrySides(place, countries.take(1)))
        assertEquals(null, offlineManualCountrySides(place.copy(parentCountryIds = listOf("fr")), countries))
        assertEquals(emptyList(), offlineManualCountrySides(place.copy(
            parentCountryIds = listOf("fr"), explore = place.explore?.copy(countryIso3s = listOf("FRA")),
        ), countries))
        assertEquals(null, offlineManualCountrySides(null, countries))
        assertEquals(null, offlineManualCountrySides(place.copy(parentCountryIds = emptyList(), explore = place.explore?.copy(countryIso3s = emptyList())), countries))
        assertEquals(null, offlineManualCountrySides(place, countries.map { if (it.geoEntityId == "fr") it.copy(isoAlpha3 = "GBR") else it }))
        assertEquals(null, offlineManualCountrySides(place.copy(parentCountryIds = listOf("fr"), explore = null), countries))
    }

    @Test
    fun offlineVisitSurvivesReopeningAndRetriesTheSameMutationUntilOnline() = runTest {
        val settings = MapSettings()
        val outbox = OfflineOutbox(settings, "traveller")
        var sentMutationId: String? = null
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, outbox) { _, id ->
            sentMutationId = id
            assertEquals(id, outbox.pending().single().clientMutationId)
            throw ApiCallException(503, "response lost after server commit")
        })
        val reopened = OfflineOutbox(settings, "traveller")
        val pending = MutableStateFlow(reopened.pending())
        val queued = pending.value.single()
        assertEquals(sentMutationId, queued.clientMutationId)
        assertTrue(queued.isPendingManualVisit())
        assertEquals(request, Json.decodeFromString<VisitCreateOfflinePayload>(queued.payloadJson).visit)
        assertTrue(OfflineOutbox(settings, "other").pending().isEmpty())
        val attempts = mutableListOf<String>()
        val engine = OfflineSyncEngine(reopened) {
            attempts += it.clientMutationId
            if (attempts.size == 1) MutationSendResult.RetryableFailure("offline") else MutationSendResult.Applied
        }
        val disconnected = MutableStateFlow(true)
        backgroundScope.launch {
            retryPendingOfflineWork(pending, disconnected) {
                engine.syncOnce()
                pending.value = reopened.pending()
            }
        }
        delay(20_000)
        assertTrue(attempts.isEmpty(), "Known offline must not start a transport")
        disconnected.value = false
        delay(46_000)
        assertEquals(listOf(queued.clientMutationId, queued.clientMutationId), attempts)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun directVisitCarriesTheMutationIdUsedByTheOfflineReceipt() = runTest {
        val mutationId = "11111111-2222-4333-8444-555555555555"
        val engine = MockEngine { outgoing ->
            assertEquals("POST", outgoing.method.value)
            assertEquals("/api/v1/visits", outgoing.url.encodedPath)
            assertEquals(mutationId, outgoing.url.parameters["clientMutationId"])
            assertEquals("Bearer synthetic", outgoing.headers[HttpHeaders.Authorization])
            respond(
                """{"id":"visit","activityId":"activity","geoEntityId":"city","placeName":"Test",
                "precision":"YEAR","source":"MANUAL_USER","rowVersion":0}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val http = HttpClient(engine) { install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", AccessTokenProvider { "synthetic" }, "en")
            assertEquals("visit", api.createVisitIdempotent(request, mutationId).id)
        } finally {
            http.close()
        }
    }

    private class SwitchingVisitAccount : GoogleAuthProvider {
        var account = GoogleAccount("traveller-a", null, null)
        override suspend fun restoreSession() = account
        override suspend fun signIn(languageTag: String) = account
        override suspend fun signOut() = Unit
        override fun currentAccountOrNull() = account
        override suspend fun accessTokenOrNull() = "synthetic"
    }

    @Test
    fun accountChangeAfterDirectVisitResponseDoesNotReturnObsoleteReceipt() = runTest {
        val provider = SwitchingVisitAccount()
        val engine = MockEngine {
            provider.account = GoogleAccount("traveller-b", null, null)
            respond("""{"id":"visit","activityId":"activity","geoEntityId":"city","placeName":"Test","precision":"YEAR","source":"MANUAL_USER","rowVersion":0}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val http = HttpClient(engine) { install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider, "en")
            assertFailsWith<CancellationException> {
                api.createVisitIdempotent(request, "11111111-2222-4333-8444-555555555555", "traveller-a")
            }
        } finally { http.close() }
    }

    @Test
    fun accountChangeDuringDirectRejectionDoesNotQuarantineObsoleteIntent() = runTest {
        val provider = SwitchingVisitAccount()
        val engine = MockEngine {
            provider.account = GoogleAccount("traveller-b", null, null)
            respond("{}", status = HttpStatusCode.UnprocessableEntity,
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider, "en")
            assertFailsWith<CancellationException> {
                api.createVisitIdempotent(request, "11111111-2222-4333-8444-555555555555", "traveller-a")
            }
        } finally { http.close() }
    }

    @Test
    fun accountChangeAfterOfflineResponseDoesNotApplyObsoleteReceipt() = runTest {
        val provider = SwitchingVisitAccount()
        val engine = MockEngine {
            provider.account = GoogleAccount("traveller-b", null, null)
            respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val http = HttpClient(engine) { install(ContentNegotiation) { json() } }
        var applied = false
        try {
            val transport = KtorOfflineMutationTransport(http, "https://api.example.test", provider,
                onMutationApplied = { _, _ -> applied = true }, expectedAccount = "traveller-a")
            val mutation = PendingMutation("11111111-2222-4333-8444-555555555555", "VISIT_CREATE",
                Json.encodeToString(VisitCreateOfflinePayload(request)), createdAtEpochMillis = 1L)
            assertFailsWith<CancellationException> { transport.send(mutation) }
            assertFalse(applied)
        } finally { http.close() }
    }

    @Test
    fun unexpectedTransientSyncExceptionDoesNotStopBackgroundRetry() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "traveller")
        saveManualVisit(request, outbox, queueOnly = true) { _, _ -> error("offline") }
        val pending = MutableStateFlow(outbox.pending())
        var calls = 0
        backgroundScope.launch {
            retryPendingOfflineWork(pending, MutableStateFlow(false)) {
                if (++calls == 1) error("temporary storage failure")
                pending.value = emptyList()
            }
        }
        delay(46_000)
        assertEquals(2, calls)
        assertTrue(pending.value.isEmpty())
    }

    @Test
    fun rejectionIsQuarantinedAndCancellationKeepsSameDurableIntent() = runTest {
        val settings = MapSettings()
        val outbox = OfflineOutbox(settings, "traveller")
        val invalid = request.copy(geoEntityId = "invalid")
        assertIs<ManualVisitResult.Rejected>(saveManualVisit(invalid, outbox) { _, _ -> throw ApiCallException(422, "invalid") })
        assertEquals(io.tripventory.shared.offline.MutationState.CONFLICT, outbox.pending().single().state)
        var attempted = false
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, outbox) { _, _ -> attempted = true; error("blocked") })
        assertFalse(attempted)
        assertEquals(2, outbox.pending().size)
        val fresh = OfflineOutbox(settings, "fresh")
        val firstId = fresh.newClientMutationId()
        assertFailsWith<CancellationException> {
            saveManualVisit(request, fresh, operationId = firstId) { _, id -> assertEquals(firstId, id); throw CancellationException() }
        }
        val reopened = OfflineOutbox(settings, "fresh")
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, reopened, operationId = firstId) { exact, id ->
            assertEquals(firstId, id)
            assertEquals(request, exact)
            throw ApiCallException(503, "response lost")
        })
        assertEquals(1, reopened.pending().size)
        // The form accepts a queued operation and resets: another deliberate same-day visit is a new intent.
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request.copy(stayGroupId = "new-group"), reopened,
            operationId = reopened.newClientMutationId()) { _, _ -> error("must wait behind first visit") })
        assertEquals(2, reopened.pending().size)
        assertEquals(listOf("group", "new-group"), reopened.pending().map { Json.decodeFromString<VisitCreateOfflinePayload>(it.payloadJson).visit.stayGroupId })
        assertTrue(OfflineOutbox(settings, "other").pending().isEmpty())
    }

    @Test
    fun replayCannotRaceDirectSendOrLeapfrogHeldTimelineHead() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "traveller")
        val sent = mutableListOf<String>()
        val engine = OfflineSyncEngine(outbox) { sent += it.clientMutationId; MutationSendResult.Applied }
        val id = outbox.newClientMutationId()
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, outbox, operationId = id) { _, _ ->
            saveManualVisit(request.copy(stayGroupId = "second"), outbox, queueOnly = true) { _, _ -> error("offline") }
            engine.syncOnce()
            assertTrue(sent.isEmpty())
            throw ApiCallException(503, "response lost")
        })
        val ordered = outbox.pending().map { it.clientMutationId }
        engine.syncOnce()
        assertEquals(ordered, sent)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun manualReadNormalizesOnlyExactPlainFetchErrorAndPreservesCause() = runTest {
        val underlying = IllegalStateException("synthetic transport cause")
        val exact = Error("Fail to fetch", underlying)
        val failure = checkNotNull(readManualVisitCatching<Unit> { throw exact }.exceptionOrNull())
        assertTrue(isOfflineFallbackError(failure))
        assertSame(exact, failure.cause)
        assertSame(underlying, failure.cause?.cause)
        assertFalse(isOfflineFallbackError(exact), "Unnormalized errors are never accepted outside the read boundary")
        assertEquals(io.tripventory.compose.explore.ManualCityEquivalent.None,
            io.tripventory.compose.explore.cityLookupFailure(failure as Exception, allowOfflineCity = true))

        for (error in listOf(
            Error("Fail to fetch"),
            Error("different failure", underlying),
            object : Error("Fail to fetch", underlying) {},
            AssertionError("Fail to fetch"),
        )) {
            assertSame(error, assertFailsWith<Error> { readManualVisitCatching<Unit> { throw error } })
        }
        val cancellation = CancellationException("account changed")
        assertSame(cancellation, assertFailsWith<CancellationException> {
            readManualVisitCatching<Unit> { throw cancellation }
        })
        val wrongType = IllegalStateException("Fail to fetch", underlying)
        val wrongResult = readManualVisitCatching<Unit> { throw wrongType }
        assertSame(wrongType, wrongResult.exceptionOrNull())
        assertFalse(isOfflineFallbackError(wrongType))
    }

    @Test
    fun offlineFallbackOnlyAdmitsTypedTransientReadFailures() {
        assertTrue(isOfflineFallbackError(kotlinx.io.IOException("offline")))
        for (status in listOf(408, 429, 500, 503)) {
            assertTrue(isOfflineFallbackError(ApiCallException(status, "transient")))
        }
        for (status in listOf(400, 401, 403, 404, 409, 422)) {
            assertFalse(isOfflineFallbackError(ApiCallException(status, "definitive")))
        }
        for (error in listOf(Exception("unclassified"), IllegalArgumentException("invalid"),
            IllegalStateException("wrong state"), kotlinx.serialization.SerializationException("bad payload"),
            UnsupportedOperationException("unsupported"))) {
            assertFalse(isOfflineFallbackError(error))
        }
    }

    @Test
    fun manualAuthAndThrottleFailuresDoNotBecomeContentConflicts() = runTest {
        for (status in listOf(401, 403, 408, 429)) {
            val outbox = OfflineOutbox(MapSettings(), "traveller")
            val result = saveManualVisit(request, outbox) { _, _ -> throw ApiCallException(status, "fixture") }
            if (status == 403) {
                assertIs<ManualVisitResult.Rejected>(result)
                assertEquals(io.tripventory.shared.offline.MutationState.CONFLICT, outbox.pending().single().state)
            } else {
                assertEquals(ManualVisitResult.Queued, result)
                assertTrue(outbox.pending().single().isPendingManualVisit())
            }
        }
    }

    @Test
    fun failedSendClaimKeepsDurableIntentForReplay() = runTest {
        val backing = MapSettings()
        var failRead = false
        val settings = object : Settings by backing {
            override fun putString(key: String, value: String) {
                backing.putString(key, value)
                failRead = true
            }
            override fun getStringOrNull(key: String): String? {
                if (failRead) error("transient storage read")
                return backing.getStringOrNull(key)
            }
        }
        val outbox = OfflineOutbox(settings, "traveller")
        val id = outbox.newClientMutationId()
        var attempted = false
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, outbox, operationId = id) { _, _ ->
            attempted = true
            error("must not send")
        })
        assertFalse(attempted)
        val reopened = OfflineOutbox(backing, "traveller")
        assertEquals(id, reopened.pending().single().clientMutationId)
        assertEquals(request, Json.decodeFromString<VisitCreateOfflinePayload>(reopened.pending().single().payloadJson).visit)
        val engine = OfflineSyncEngine(reopened) { assertEquals(id, it.clientMutationId); MutationSendResult.Applied }
        assertEquals(1, engine.syncOnce().applied)
    }

    @Test
    fun failedRejectionPersistenceKeepsIntentQueuedNotFalselyQuarantined() = runTest {
        val backing = MapSettings()
        var writes = 0
        val settings = object : Settings by backing {
            override fun putString(key: String, value: String) {
                if (++writes == 2) error("conflict write failed")
                backing.putString(key, value)
            }
        }
        val outbox = OfflineOutbox(settings, "traveller")
        val id = outbox.newClientMutationId()
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, outbox, operationId = id) { _, sentId ->
            assertEquals(id, sentId)
            throw ApiCallException(422, "fixture")
        })
        val reopened = OfflineOutbox(backing, "traveller")
        assertTrue(reopened.pending().single().isPendingManualVisit())
        assertEquals(id, reopened.pending().single().clientMutationId)
        assertEquals(request, Json.decodeFromString<VisitCreateOfflinePayload>(reopened.pending().single().payloadJson).visit)
        val engine = OfflineSyncEngine(reopened) { assertEquals(id, it.clientMutationId); MutationSendResult.Conflict("fixture") }
        engine.syncOnce()
        assertEquals(io.tripventory.shared.offline.MutationState.CONFLICT, reopened.pending().single().state)
    }

    @Test
    fun localSearchSavesDirectlyWithoutWaitingForNetwork() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "traveller")
        var attempted = false
        val result = saveManualVisit(request, outbox, queueOnly = true) { _, _ ->
            attempted = true
            error("unexpected network call")
        }
        assertFalse(attempted)
        assertEquals(ManualVisitResult.Queued, result)
        assertEquals(1, outbox.pending().size)
    }

    @Test
    fun storageFailureCannotBeMistakenForAQueuedVisit() = runTest {
        val full = object : com.russhwolf.settings.Settings by MapSettings() {
            override fun putString(key: String, value: String) = error("storage full")
        }
        val outbox = OfflineOutbox(full, "traveller")
        var attempted = false
        val result = saveManualVisit(request, outbox) { _, _ -> attempted = true; error("must not send") }
        assertFalse(attempted)
        assertEquals(ManualVisitResult.StorageFailed, result)
        assertTrue(outbox.pending().isEmpty())
    }
}
