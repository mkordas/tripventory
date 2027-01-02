package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import com.russhwolf.settings.Settings
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightCorrectionRequestDto
import io.tripventory.shared.api.FlightMomentInputDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.FlightEndpoints
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class AirportFlightFactsTest {
    private val departure = FlightTimeDto("2020-05-01T08:00", "Europe/Warsaw", "+02:00", "2020-05-01T06:00:00Z")
    private val arrival = FlightTimeDto("2020-05-01T09:40", "Europe/Berlin", "+02:00", "2020-05-01T07:40:00Z")
    private val flight = FlightActivityDto("flight", "PLANNED", FlightCandidateDto(
        "manual", "flight", "LH1363", "LH", "LH", "KRK", "FRA", departure, arrival, null, "MANUAL"
    ), "2020-05-01T00:00:00Z", rowVersion = 3)
    private fun correction(version: Long = 3, state: MutationState = MutationState.PENDING): PendingMutation =
        PendingMutation("123e4567-e89b-42d3-a456-426614174000", "FLIGHT_MANUAL_CORRECTION",
            Json.encodeToString(FlightCorrectionSyncPayload.serializer(), FlightCorrectionSyncPayload("flight",
                FlightCorrectionRequestDto(version, "DIVERTED",
                    actualDeparture = FlightMomentInputDto("2020-05-01T08:00", "Europe/Warsaw", "+02:00"),
                    actualArrival = FlightMomentInputDto("2020-05-01T10:10", "Europe/Paris", "+02:00"), actualDestinationIata = "CDG"))),
            version, 0, state)

    @Test
    fun videoCountsCombineCompletedSourcesAndFailClosedOnMissingOrConflictingRecords() {
        val historical = DateOnlyFlightDto(id = "old", originIata = "CDG", destinationIata = "LHR",
            departureDate = "2019-01-01", arrivalDate = "2019-01-01")
        val completed = flight.copy(status = "COMPLETED")
        val duplicate = historical.copy(id = completed.id, departureDate = "2020-05-01", arrivalDate = "2020-05-01")
        val planned = flight.copy(id = "planned")
        val cancelled = historical.copy(id = "cancelled", status = "CANCELLED")
        val counts = io.tripventory.compose.wrapped.completedVideoFlightCounts(
            listOf(completed, planned), listOf(historical, duplicate, cancelled))
        assertEquals(mapOf(2019 to 1L, 2020 to 1L), counts)
        assertEquals(emptyMap<Int, Long>(), io.tripventory.compose.wrapped.completedVideoFlightCounts(emptyList(), emptyList()))
        assertEquals(null, io.tripventory.compose.wrapped.completedVideoFlightCounts(listOf(completed), null))
        assertEquals(null, io.tripventory.compose.wrapped.completedVideoFlightCounts(listOf(completed), listOf(historical.copy(id = completed.id))))
        assertEquals(null, io.tripventory.compose.wrapped.completedVideoFlightCounts(emptyList(), listOf(historical.copy(departureDate = "unknown"))))
    }

    @Test
    fun combinedVideoDistanceUsesSameUniqueSegmentsAndRejectsAmbiguousEndpoints() {
        val completed = flight.copy(status = "DIVERTED", actualDestinationIata = "CDG")
        val historical = DateOnlyFlightDto(id = "old", originIata = "CDG", destinationIata = "LHR",
            departureDate = "2019-01-01", arrivalDate = "2019-01-01")
        val duplicate = historical.copy(id = completed.id, originIata = "KRK", destinationIata = "CDG",
            departureDate = "2020-05-01", arrivalDate = "2020-05-01")
        fun distance(from: String, to: String): Double? = when (from to to) {
            "KRK" to "CDG" -> 1100.0
            "CDG" to "LHR" -> 350.0
            else -> null
        }
        val history = io.tripventory.compose.wrapped.completedVideoFlightHistory(listOf(completed),
            listOf(historical, duplicate), ::distance)!!
        assertEquals(mapOf(2019 to 1L, 2020 to 1L), history.counts)
        assertEquals(mapOf(2019 to 350.0, 2020 to 1100.0), history.distances)
        val conflicting = io.tripventory.compose.wrapped.completedVideoFlightHistory(listOf(completed),
            listOf(historical, duplicate.copy(destinationIata = "FRA")), ::distance)!!
        assertEquals(history.counts, conflicting.counts)
        assertEquals(null, conflicting.distances[2020])
        assertEquals(350.0, conflicting.distances[2019])
    }

    @Test
    fun dateOnlyRecordsAddEndpointsWithoutInventingInstants() {
        val historical = DateOnlyFlightDto(id = "old", originIata = "CDG", destinationIata = "LHR", departureDate = "2019-01-01", arrivalDate = "2019-01-01")
        assertEquals(listOf(FlightEndpoints("COMPLETED", "CDG", "LHR")), airportFlightFacts(emptyList(), listOf(historical), emptyList()))
    }

    @Test
    fun historicalDiversionAndNewestCacheVersionPreserveOnlyTheActualEndpoint() {
        val diverted = DateOnlyFlightDto(id = flight.id, status = "DIVERTED", originIata = "KRK",
            destinationIata = "FRA", actualDestinationIata = "CDG", departureDate = "2020-05-01", rowVersion = 4)
        assertEquals(listOf(FlightEndpoints("DIVERTED", "KRK", "FRA", "CDG")),
            airportFlightFacts(listOf(flight), listOf(diverted), emptyList()))
        assertEquals("CANCELLED", airportFlightFacts(listOf(flight.copy(status = "CANCELLED", rowVersion = 5)),
            listOf(diverted), emptyList()).single().status)
        val facts = AirportFactSnapshot(emptyList(), emptyList(), true, true, true)
        assertEquals(true, facts.complete)
        assertEquals(false, facts.copy(timedKnown = false).complete)
        assertEquals(false, facts.copy(historicalKnown = false).complete)
        assertEquals(false, facts.copy(visitsKnown = false).complete)
        assertEquals(false, facts.copy(pendingRestoresKnown = false).complete)
    }

    @Test
    fun rankingRequiresSafeAliasesAndActualDiversionEndpoints() {
        fun airport(id: String, code: String, icao: String? = null) =
            AirportSnapshotEntryDto(id, code, name = code, icaoCode = icao, lifecycleStatus = "ACTIVE")
        val airports = listOf(airport("origin", "KRK"), airport("planned", "FRA"),
            airport("basel", "BSL", "LFSB"), airport("actual", "CDG"))
        fun complete(f: FlightEndpoints, catalogue: List<AirportSnapshotEntryDto> = airports) =
            hasCompleteRankingEndpoints(catalogue, listOf(f))
        assertTrue(complete(FlightEndpoints("COMPLETED", " krk ", "FRA")))
        assertTrue(complete(FlightEndpoints("DIVERTED", "KRK", "FRA", "EAP")))
        assertTrue(complete(FlightEndpoints("DIVERTED", "KRK", "unknown", "CDG")))
        assertFalse(complete(FlightEndpoints("DIVERTED", "KRK", "FRA", null)))
        assertFalse(complete(FlightEndpoints("DIVERTED", "KRK", "FRA", " ")))
        val reused = airports + airport("reused", "FRA")
        val flight = FlightEndpoints("COMPLETED", "KRK", "FRA")
        assertTrue(complete(flight, reused))
        assertEquals(setOf("origin", "planned", "reused"),
            io.tripventory.shared.offline.airports.VisitedAirports.ids(reused, listOf(flight), emptyList()))
        assertTrue(complete(FlightEndpoints("COMPLETED", "KRK", " xyz ")))
        assertFalse(complete(FlightEndpoints("COMPLETED", "KRK", "X1Z")))
        assertFalse(complete(FlightEndpoints("COMPLETED", "", "FRA")))
        assertFalse(complete(FlightEndpoints("DIVERTED", "KRK", "FRA", "MLH"), airports + airport("conflict", "MLH")))
        assertFalse(complete(FlightEndpoints("DIVERTED", "KRK", "FRA", "EAP"), airports + airport("reused", "BSL")))
        assertTrue(complete(FlightEndpoints("PLANNED", "unknown", "unknown")))
    }

    @Test
    fun rankingTimelineRefusalSurvivesRecompositionAndOnlyExplicitRetryReadsAgain() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "ranking-timeline")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val scopes = listOf(key)
        val reader = UnvisitedTimelineReader(cache, backgroundScope)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        suspend fun refusal(): List<VisitTimelineEntryDto> {
            calls++
            started.complete(Unit)
            release.await()
            throw ApiCallException(403, "Forbidden")
        }
        val stamp = cache.privateReadRevocations.value
        val first = async { reader.read(stamp, scopes, null, { true }, { true }, ::refusal) }
        started.await()
        // The lazy effect is replaced while the HTTP request is still in flight.
        first.cancelAndJoin()
        val replacement = async { reader.read(stamp, scopes, null, { true }, { true }, ::refusal) }
        testScheduler.runCurrent()
        assertEquals(1, calls, "The route-owned request must survive replacement of a ranking waiter")
        release.complete(Unit)
        assertNull(replacement.await())
        assertTrue(cache.privateReadDenied(key))
        assertTrue(OfflineReadCache(settings, "ranking-timeline").privateReadDenied(key))

        val rejected = cache.privateReadRevocations.value
        suspend fun fresh(): List<VisitTimelineEntryDto> { calls++; return emptyList() }
        assertNull(reader.read(rejected, scopes, null, { true }, { true }, ::fresh))
        assertEquals(1, calls, "A definitive refusal must not automatically retry")
        val retry = Any()
        val restored = reader.read(rejected, scopes, retry, { true }, { true }, ::fresh)
        assertEquals(emptyList(), restored?.visible(cache, scopes))
        assertFalse(cache.privateReadDenied(key))
        assertFalse(OfflineReadCache(settings, "ranking-timeline").privateReadDenied(key))
        assertEquals(2, calls)
        assertNull(reader.read(rejected, scopes, retry, { true }, { true }, ::fresh))
        assertEquals(2, calls, "The same explicit action cannot issue another request")
    }

    @Test
    fun overviewRecordAndWorldmarkTimelineShareRefusalAcrossFirstAtlasRemount() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "overview-shared-timeline")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val scopes = listOf(key)
        val reader = UnvisitedTimelineReader(cache, backgroundScope)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        suspend fun refusal(): List<VisitTimelineEntryDto> {
            calls++
            started.complete(Unit)
            release.await()
            throw ApiCallException(403, "Forbidden")
        }
        val stamp = cache.privateReadRevocations.value
        // Records can begin during Overview loading, then disappear when the first atlas is shown.
        val records = async { reader.readAutomatic(stamp, refreshExisting = true, connected = { true }, fetch = ::refusal) }
        started.await()
        records.cancelAndJoin()
        val worldmark = async { reader.readAutomatic(stamp, connected = { true }, fetch = ::refusal) }
        val ranking = async { reader.read(stamp, scopes, null, { true }, { true }, ::refusal) }
        testScheduler.runCurrent()
        assertEquals(1, calls, "The other Overview consumers must join the original request")
        release.complete(Unit)
        assertNull(worldmark.await())
        assertNull(ranking.await())
        assertTrue(cache.privateReadDenied(key))
        assertTrue(OfflineReadCache(settings, "overview-shared-timeline").privateReadDenied(key))
        val denied = cache.privateReadRevocations.value
        suspend fun fresh(): List<VisitTimelineEntryDto> { calls++; return emptyList() }
        assertNull(reader.readAutomatic(denied, refreshExisting = true, connected = { true }, fetch = ::fresh))
        assertNull(reader.readAutomatic(denied, connected = { true }, fetch = ::fresh))
        assertEquals(1, calls, "Neither remounted automatic consumer may retry the definitive refusal")
        val explicit = reader.read(denied, scopes, Any(), { true }, { true }, ::fresh)
        assertEquals(emptyList(), explicit?.visible(cache, scopes))
        assertEquals(2, calls)
        assertFalse(cache.privateReadDenied(key))
    }

    @Test
    fun rankingSessionRetiresSameSubjectWhileHeldAndAllowsNewReader() = runTest {
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
        for (refused in listOf(false, true)) {
            val cache = OfflineReadCache(MapSettings(), "ranking-login-$refused")
            val retired = GoogleLoginGeneration("same-owner")
            var current = retired
            val reader = UnvisitedTimelineReader(cache, backgroundScope, sessionCurrent = { current === retired })
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val stamp = cache.privateReadRevocations.value
            val pending = async {
                reader.read(stamp, listOf(key), null, { true }, { true }) {
                    entered.complete(Unit)
                    release.await()
                    if (refused) throw ApiCallException(403, "Forbidden")
                    emptyList()
                }
            }
            entered.await()
            current = GoogleLoginGeneration(retired.subject)
            release.complete(Unit)
            assertNull(pending.await())
            assertFalse(cache.privateReadDenied(key))
            assertNull(cache.load(key, serializer))
            val fresh = current
            val currentReader = UnvisitedTimelineReader(cache, backgroundScope, sessionCurrent = { current === fresh })
            assertEquals(emptyList(), currentReader.readAutomatic(stamp, refreshExisting = true, connected = { true }) {
                emptyList()
            }?.visible(cache, listOf(key)))
            assertEquals(emptyList(), cache.load(key, serializer))
        }
    }

    @Test
    fun automaticTimelineResponseFromRetiredOwnerCannotGrantOrDeny() = runTest {
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
        for (refused in listOf(false, true)) {
            val cache = OfflineReadCache(MapSettings(), "retired-overview-$refused")
            var ownerCurrent = true
            val reader = UnvisitedTimelineReader(cache, backgroundScope) { { ownerCurrent } }
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val stamp = cache.privateReadRevocations.value
            val pending = async {
                reader.readAutomatic(stamp, refreshExisting = true, connected = { true }) {
                    started.complete(Unit)
                    release.await()
                    if (refused) throw ApiCallException(403, "Forbidden")
                    emptyList()
                }
            }
            started.await()
            ownerCurrent = false
            release.complete(Unit)
            assertNull(pending.await())
            assertNull(cache.load(key, serializer), "Retired owner cannot grant cached history")
            assertFalse(cache.privateReadDenied(key), "Retired owner cannot deny the current scope")
        }
    }

    @Test
    fun joiningAutomaticTimelineWaiterRechecksItsOwnOwnerAfterAwait() = runTest {
        val cache = OfflineReadCache(MapSettings(), "retired-overview-waiter")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val scopes = listOf(key)
        var waiterCurrent = true
        val reader = UnvisitedTimelineReader(cache, backgroundScope) { { waiterCurrent } }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val stamp = cache.privateReadRevocations.value
        var calls = 0
        suspend fun fetch(): List<VisitTimelineEntryDto> {
            calls++
            started.complete(Unit)
            release.await()
            return emptyList()
        }
        val active = async { reader.read(stamp, scopes, null, { true }, { true }, ::fetch) }
        started.await()
        val retired = async { reader.readAutomatic(stamp, refreshExisting = true, connected = { true }, fetch = ::fetch) }
        testScheduler.runCurrent()
        assertEquals(1, calls)
        waiterCurrent = false
        release.complete(Unit)
        assertEquals(emptyList(), active.await()?.visible(cache, scopes))
        assertNull(retired.await(), "A joined waiter must not receive another owner's authorized result")
        assertEquals(1, calls)
    }

    @Test
    fun worldmarkAutomaticReadStillFetchesModernTimelineWhenOnlyLegacyCacheExists() = runTest {
        val cache = OfflineReadCache(MapSettings(), "worldmark-legacy-timeline")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val modern = ListSerializer(VisitTimelineEntryDto.serializer())
        val legacy = ListSerializer(io.tripventory.shared.api.VisitEpisodeDto.serializer())
        cache.save(OfflineReadCache.KEY_VISITS, legacy, emptyList())
        assertEquals(emptyList(), cache.load(OfflineReadCache.KEY_VISITS, legacy))
        assertNull(cache.load(key, modern))
        val reader = UnvisitedTimelineReader(cache, backgroundScope)
        var calls = 0
        suspend fun fetch(): List<VisitTimelineEntryDto> { calls++; return emptyList() }
        val stamp = cache.privateReadRevocations.value
        assertNull(reader.readAutomatic(stamp, connected = { true }, fetch = ::fetch))
        assertEquals(0, calls, "Ranking's cached legacy shortcut remains unchanged")
        val fresh = reader.readAutomatic(stamp, refreshExisting = true, connected = { true }, fetch = ::fetch)
        assertEquals(emptyList(), fresh?.visible(cache, listOf(key)))
        assertEquals(emptyList(), cache.load(key, modern))
        assertEquals(1, calls, "Worldmark still requests actual timeline when only legacy visits exist")
    }

    @Test
    fun deniedVisitReadNeverRestoresPrivateCachedHistoryEvenIfItRemainsOnDisk() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "ranking-denial")
        val outbox = OfflineOutbox(settings, "ranking-denial")
        val serializer = ListSerializer(VisitTimelineEntryDto.serializer())
        val privateVisit = VisitTimelineEntryDto(id = "visit", eventType = "VISIT", activityId = "visit-activity",
            geoEntityId = "private-airport", placeName = "Airport", precision = "DAY", source = "USER_CONFIRMED", confidence = "CONFIRMED")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        for (status in listOf(401, 403)) {
            cache.save(key, serializer, listOf(privateVisit))
            assertTrue(loadAirportFactSnapshot(cache, outbox, currentSavedFlights = emptyList()).complete)
            val projected = PrivateHistoryProjection(cache, cache.privateReadRevocations.value,
                AirportRankingSnapshot(emptyList(), true))
            assertFalse(isAuthoritativeDenial(ApiCallException(503, "unavailable")))
            assertTrue(isAuthoritativeDenial(ApiCallException(status, "denied")))
            assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key, OfflineReadCache.KEY_VISITS)))
            assertTrue(cache.privateReadDenied(key))
            assertNull(projected.visible(cache, privateAirportHistoryKeys))
            assertTrue(cache.save(key, serializer, listOf(privateVisit)) is io.tripventory.shared.offline.store.LocalWriteResult.Failed)
            val denied = loadAirportFactSnapshot(cache, outbox, currentSavedFlights = emptyList())
            assertFalse(denied.complete)
            assertTrue(denied.visits.isEmpty())
            val granted = cache.beginPrivateRead(key)
            assertFalse(cache.resolvePrivateRead(key, granted, true, listOf(key)))
            assertFalse(loadAirportFactSnapshot(cache, outbox, onlineTimeline = emptyList(),
                currentSavedFlights = emptyList()).complete, "ungranted direct result is not authorized")
            assertTrue(cache.grantVisitTimeline(granted, emptyList()))
            assertNull(projected.visible(cache, privateAirportHistoryKeys))
            val fresh = loadAirportFactSnapshot(cache, outbox, onlineTimeline = emptyList(), currentSavedFlights = emptyList())
            assertTrue(fresh.complete)
            assertTrue(fresh.visits.isEmpty())
        }
    }

    @Test
    fun newerHistoricalVersionWinsBeforeTimedOptimisticCorrections() {
        val historical = DateOnlyFlightDto(id = flight.id, status = "DIVERTED", originIata = "KRK",
            destinationIata = "FRA", actualDestinationIata = "LHR", departureDate = "2020-05-01",
            arrivalDate = "2020-05-01", rowVersion = 4)
        val expected = FlightEndpoints("DIVERTED", "KRK", "FRA", "LHR")
        // A stale timed correction must not override a newer historical row; even a matching
        // version must not manufacture precise times on a DATE_ONLY flight.
        assertEquals(expected, airportFlightFacts(listOf(flight), listOf(historical), listOf(correction(version = 3))).single())
        assertEquals(expected, airportFlightFacts(listOf(flight), listOf(historical), listOf(correction(version = 4))).single())
    }

    @Test
    fun currentAccountRowsWinEvenWhenNewFlightCacheGenerationCannotBeWritten() = runTest {
        for (allowOldRestore in listOf(true, false)) {
            val settings = MapSettings()
            val namespace = "ranking-account-$allowOldRestore"
            val cache = OfflineReadCache(settings, namespace)
            val timedSerializer = ListSerializer(FlightActivityDto.serializer())
            val historicSerializer = ListSerializer(DateOnlyFlightDto.serializer())
            val visitSerializer = ListSerializer(VisitTimelineEntryDto.serializer())
            assertEquals(LocalWriteResult.Stored, cache.save(OfflineReadCache.KEY_FLIGHTS, timedSerializer, listOf(flight)))
            assertEquals(LocalWriteResult.Stored, cache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, historicSerializer, emptyList()))
            assertEquals(LocalWriteResult.Stored, cache.save(OfflineReadCache.KEY_VISIT_TIMELINE, visitSerializer, emptyList()))
            val rejectWrites = object : Settings by settings {
                override fun putString(key: String, value: String) {
                    // Refuse the new generation in both cases; only one permits restoring the old copy.
                    if (!allowOldRestore || value.contains("\"status\":\"COMPLETED\"") || value.contains("new-history")) {
                        error("synthetic quota failure")
                    }
                    settings.putString(key, value)
                }
            }
            val failedCache = OfflineReadCache(rejectWrites, namespace)
            val refreshed = flight.copy(status = "COMPLETED", rowVersion = 4)
            val historical = DateOnlyFlightDto(id = "new-history", originIata = "CDG", destinationIata = "LHR",
                departureDate = "2019-01-01", arrivalDate = "2019-01-01")
            assertTrue(failedCache.save(OfflineReadCache.KEY_FLIGHTS, timedSerializer, listOf(refreshed)) != LocalWriteResult.Stored)
            assertTrue(failedCache.save(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, historicSerializer, listOf(historical)) != LocalWriteResult.Stored)
            val outbox = OfflineOutbox(settings, namespace)
            val cached = loadAirportFactSnapshot(failedCache, outbox)
            if (allowOldRestore) {
                assertTrue(cached.complete)
                assertEquals("PLANNED", cached.flights.single().status)
            } else {
                // Restoring an old generation is best-effort if the device refuses every write.
                assertFalse(cached.complete)
                assertFalse(cached.timedKnown)
                assertFalse(cached.historicalKnown)
                assertTrue(cached.flights.isEmpty())
            }
            val current = loadAirportFactSnapshot(failedCache, outbox,
                currentSavedFlights = listOf(refreshed.toSavedOption(), historical.toSavedOption()))
            assertTrue(current.complete)
            assertEquals(listOf("COMPLETED", "COMPLETED"), current.flights.map { it.status })
            assertEquals(listOf("FRA", "LHR"), current.flights.map { it.destinationIata })
            val knownEmpty = loadAirportFactSnapshot(failedCache, outbox, currentSavedFlights = emptyList())
            assertTrue(knownEmpty.complete)
            assertTrue(knownEmpty.flights.isEmpty())
            outbox.enqueue("ACTIVITY_RESTORE", """{"activityRestore":{"activityId":"missing"}}""", createdAtEpochMillis = 1L)
            val unresolvedRestore = loadAirportFactSnapshot(failedCache, outbox, currentSavedFlights = emptyList())
            assertFalse(unresolvedRestore.complete)
            assertFalse(unresolvedRestore.pendingRestoresKnown)
        }
    }

    @Test
    fun pendingDeleteRestoreUsesActivityIdentityForFlightsAndExplicitVisits() {
        val completed = flight.copy(status = "COMPLETED").toSavedOption()
        val visit = VisitTimelineEntryDto(id = "visit", eventType = "VISIT", activityId = "visit-activity",
            geoEntityId = "airport-entity", placeName = "Airport", precision = "DAY", source = "USER_CONFIRMED", confidence = "CONFIRMED")
        fun mutation(kind: String, id: String, sequence: Int, state: MutationState = MutationState.PENDING): PendingMutation {
            val key = if (kind == "ACTIVITY_SOFT_DELETE") "activitySoftDelete" else "activityRestore"
            return PendingMutation("123e4567-e89b-42d3-a456-${sequence.toString().padStart(12, '0')}", kind, """{"$key":{"activityId":"$id"}}""", 0, sequence.toLong(), state)
        }
        val deleteFlight = mutation("ACTIVITY_SOFT_DELETE", flight.id, 1)
        val deleteVisit = mutation("ACTIVITY_SOFT_DELETE", visit.activityId, 2)
        assertTrue(airportFlightFactsFromSaved(listOf(completed), listOf(deleteFlight)).isEmpty())
        assertTrue(airportVisitFacts(listOf(visit), null, listOf(deleteVisit)).isEmpty())
        val restoreFlight = mutation("ACTIVITY_RESTORE", flight.id, 3)
        val restoreVisit = mutation("ACTIVITY_RESTORE", visit.activityId, 4)
        assertEquals(airportFlightFactsFromSaved(listOf(completed), emptyList()), airportFlightFactsFromSaved(listOf(completed), listOf(deleteFlight, restoreFlight)))
        assertEquals(listOf(visit.geoEntityId), airportVisitFacts(listOf(visit), null, listOf(deleteVisit, restoreVisit)))
        val blocked = mutation("ACTIVITY_SOFT_DELETE", visit.activityId, 5, MutationState.CONFLICT)
        assertEquals(listOf(visit.geoEntityId), airportVisitFacts(listOf(visit), null, listOf(deleteVisit, blocked)))
    }

    @Test
    fun lazyHistoryOwnerFenceRejectsAccountSwitchAndSameSubjectNewSession() {
        val first = GoogleAccount("A", null, null)
        var account: GoogleAccount? = first
        val fence = captureAirportHistoryOwnerFence("A") { account }
        assertEquals(true, fence())
        account = GoogleAccount("B", null, null)
        assertEquals(false, fence())
        account = first.copy() // Same subject after switching back is a new session.
        assertEquals(false, fence())
        val next = captureAirportHistoryOwnerFence("A") { account }
        assertEquals(true, next())
        account = null
        assertEquals(false, next())
        assertEquals(true, captureAirportHistoryOwnerFence(null) { null }())
    }

    @Test
    fun queuedCorrectionReplacesCachedRouteAndArrival() {
        val corrected = airportFlightFacts(listOf(flight), emptyList(), listOf(correction())).single()
        assertEquals("DIVERTED", corrected.status)
        assertEquals("CDG", corrected.actualDestinationIata)
        assertEquals(130L * 60_000, corrected.arrivalUtcMillis!! - corrected.departureUtcMillis!!)
    }

    @Test
    fun staleOrConflictedCorrectionDoesNotChangeCachedFacts() {
        val base = airportFlightFacts(listOf(flight), emptyList(), emptyList())
        assertEquals(base, airportFlightFacts(listOf(flight), emptyList(), listOf(correction(version = 2))))
        assertEquals(base, airportFlightFacts(listOf(flight), emptyList(), listOf(correction(state = MutationState.CONFLICT))))
        val completed = flight.copy(status = "COMPLETED")
        assertEquals(airportFlightFacts(listOf(completed), emptyList(), emptyList()), airportFlightFacts(listOf(completed), emptyList(), listOf(correction())))
    }

    @Test
    fun unvisitedHistoryGateDistinguishesLoadingIncompleteAndDeniedHistory() {
        assertEquals(UnvisitedHistoryGate.LOADING, unvisitedHistoryGate(FlightHistoryAvailability.LOADING, flightHistoryAllowed = false, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.LOADING, unvisitedHistoryGate(FlightHistoryAvailability.CACHED, flightHistoryAllowed = false, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.LOADING, unvisitedHistoryGate(FlightHistoryAvailability.READY, flightHistoryAllowed = false, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.ALLOWED, unvisitedHistoryGate(FlightHistoryAvailability.READY, flightHistoryAllowed = true, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.ALLOWED, unvisitedHistoryGate(FlightHistoryAvailability.CACHED, flightHistoryAllowed = true, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.INCOMPLETE, unvisitedHistoryGate(FlightHistoryAvailability.PARTIAL, flightHistoryAllowed = true, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.INCOMPLETE, unvisitedHistoryGate(FlightHistoryAvailability.UNAVAILABLE, flightHistoryAllowed = false, flightHistoryDenied = false))
        assertEquals(UnvisitedHistoryGate.DENIED, unvisitedHistoryGate(FlightHistoryAvailability.CACHED, flightHistoryAllowed = false, flightHistoryDenied = true))
        assertEquals(UnvisitedHistoryGate.DENIED, unvisitedHistoryGate(FlightHistoryAvailability.LOADING, flightHistoryAllowed = false, flightHistoryDenied = true))
        assertEquals(UnvisitedHistoryGate.DENIED, unvisitedHistoryGate(FlightHistoryAvailability.PARTIAL, flightHistoryAllowed = false, flightHistoryDenied = true))
    }
}
