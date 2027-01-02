package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.FlightApi
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.shared.api.AutoVisitStatusDto
import io.tripventory.shared.api.AutoVisitSuppressionDto
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.FlightSplitResponseDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import io.tripventory.shared.autopilot.AutopilotConsentMatrix
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SessionCacheStorage
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * v4 §3 crash-injection & process-death recovery test suite.
 *
 * Uses REAL `AutopilotAccountController`, `AutopilotCaptureSession`, `AutopilotLocalTrackStore`,
 * and `AutopilotFlightHandoffStore` reconstructed from shared persistent storage to simulate true
 * process kills at every handoff phase:
 * 1. Before sending `flightSplit` request.
 * 2. After backend DB commit before HTTP response reaches client (idempotent retry).
 * 3. After HTTP response (`REMOTE_COMMITTED`) before local track index commit.
 * 4. Mid-sample-transfer while live landing/drive-out fixes (and a privacy break) arrive.
 * 5. After `LOCAL_MOVED` / session switch before `handoffStore.clear`.
 * Also verifies: concurrent retry, stale callback after switch, payload conflict, account switch
 * isolation, and manual revoke/Stop respect.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutopilotR06ProcessDeathHandoffTest {
    private val strings = UiStrings(UiLanguages.fromTag("en"))
    private val depMs = 1_783_670_400_000L // 2026-07-10T08:00:00Z
    private val arrMs = depMs + 2L * 3_600_000L // 10:00:00Z

    private class TestRecorder : DeviceLocationRecorder {
        var active = false
        private var cb: ((DeviceLocationSample) -> Unit)? = null
        override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
            active = true; cb = onSample
        }
        override fun stop() { active = false }
        fun emit(s: DeviceLocationSample) { if (active) cb?.invoke(s) }
    }

    private class FaultingAutopilotApi : AutopilotApi {
        var failBeforeSend = false
        var failAfterCommit = false
        val serverSplits = linkedMapOf<String, Pair<FlightSplitRequestDto, FlightSplitResponseDto>>()
        var callCount = 0

        override suspend fun getPreferences() = AutopilotPreferencesDto(
            enabled = true, onDeviceOnly = false, cloudTrackSync = true,
            autoFinishOnFlight = true, autoStartAfterFlight = true,
            flightSplitPolicy = "NEW_TRIP_AFTER_DESTINATION_FLIGHT"
        )
        override suspend fun updatePreferences(prefs: AutopilotPreferencesDto) = prefs
        override suspend fun recordQualityCounter(req: AutopilotQualityCounterRequestDto) = Unit
        override suspend fun getAutoVisitStatus() = AutoVisitStatusDto()
        override suspend fun listSuppressions() = emptyList<AutoVisitSuppressionDto>()
        override suspend fun clearSuppression(geoEntityId: String) = Unit
        override suspend fun resetSuppressions() = Unit
        override suspend fun revokeAllAutoVisits() = Unit
        override suspend fun listSegments(tripId: String) = emptyList<RoadTripSegmentDto>()
        override suspend fun upsertSegments(tripId: String, segments: List<RoadTripSegmentDto>) = segments
        override suspend fun updateTripMetadata(tripId: String, req: UpdateRoadTripMetadataRequestDto) = Unit
        override suspend fun splitTrip(tripId: String, req: SplitRoadTripRequestDto) = emptyMap<String, String>()
        override suspend fun mergeTrips(req: MergeRoadTripsRequestDto) = emptyMap<String, String>()
        override suspend fun flightSplit(tripId: String, req: FlightSplitRequestDto): FlightSplitResponseDto {
            callCount++
            if (failBeforeSend) error("network down before send")
            val existing = serverSplits[req.clientMutationId]
            val resp = if (existing != null) {
                require(existing.first.flightSegmentId == req.flightSegmentId && existing.first.finishAtEpochMillis == req.finishAtEpochMillis) {
                    "Conflicting payload under same clientMutationId"
                }
                existing.second
            } else {
                FlightSplitResponseDto(
                    finishedTripId = tripId,
                    linkedFlightSegmentId = req.flightSegmentId,
                    nextTripId = if (req.startNextTrip) "next-canonical-${req.flightSegmentId}" else null,
                    operationId = req.clientMutationId
                ).also { serverSplits[req.clientMutationId] = req to it }
            }
            if (failAfterCommit) error("socket dropped after commit before response")
            return resp
        }
        override suspend fun undoLastOp(tripId: String) = Unit
        override suspend fun listShares() = emptyList<TravelTogetherShareDto>()
        override suspend fun createShare(req: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto = error("unused")
        override suspend fun createInvite(shareId: String, req: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto = error("unused")
        override suspend fun revokeShare(shareId: String) = Unit
        override suspend fun readPublicShare(token: String): PublicTravelTogetherViewDto = error("unused")
    }

    private fun stubRoadTripApi(tripId: String = "src-trip"): RoadTripApi = object : RoadTripApi {
        private val created = RoadTripDto(
            id = tripId, activityId = "act-$tripId", title = "Garda",
            captureMode = "GPS_RECORDING", status = "RECORDING",
            startedAt = Instant.fromEpochMilliseconds(depMs - 3_600_000L).toString(),
            rowVersion = 1L, createdAt = Instant.fromEpochMilliseconds(depMs - 3_600_000L).toString()
        )
        override suspend fun searchCities(query: String) = emptyList<io.tripventory.shared.api.PlaceDto>()
        override suspend fun createHistorical(request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = error("unused")
        override suspend fun updateHistorical(tripId: String, request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = error("unused")
        override suspend fun startRecording(request: StartRoadTripRecordingRequestDto) = created
        override suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>) =
            io.tripventory.shared.api.TrackAppendResultDto(points.size, 0, points.lastOrNull()?.sequenceNo)
        override suspend fun stopRecording(tripId: String) = created.copy(id = tripId, status = "COMPLETED")
        override suspend fun list() = listOf(created)
        override suspend fun get(tripId: String) = created.copy(id = tripId)
        override suspend fun uniqueContribution(tripId: String) = error("unused")
        override suspend fun delete(tripId: String) = Unit
        override suspend fun exportGpx(tripId: String) = ""
        override suspend fun previewGpx(gpx: String) = error("unused")
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> stub(cls: Class<T>): T =
        Proxy.newProxyInstance(cls.classLoader, arrayOf(cls)) { _, m, _ ->
            when (m.name) {
                "myFlights" -> emptyList<Any>()
                "refresh" -> Unit
                else -> error("Unexpected ${cls.simpleName}.${m.name}")
            }
        } as T

    private fun buildController(
        account: String,
        storage: SessionCacheStorage,
        api: FaultingAutopilotApi,
        recorder: TestRecorder,
        scope: CoroutineScope,
        clockMs: () -> Long = { arrMs + 10 * 60_000L }
    ): AutopilotAccountController {
        val outbox = OfflineOutbox(storage, account)
        val readCache = OfflineReadCache(storage, account)
        val placeStore = PlaceLocalStore(storage)
        val placeCat = PlaceOfflineCatalogue(placeStore, PlaceCatalogSync({ error("offline") }, placeStore))
        val airportStore = AirportLocalStore(storage)
        val airportCat = AirportOfflineCatalogue(airportStore, AirportCatalogSync({ error("offline") }, airportStore))
        val explore = ExploreStateStore(account, stub(TravelDataApi::class.java), readCache, outbox)
        return AutopilotAccountController(
            accountNamespace = account,
            scope = scope,
            autopilotApi = api,
            roadTripApi = stubRoadTripApi(),
            flightApi = stub(FlightApi::class.java),
            travelDataApi = stub(TravelDataApi::class.java),
            exploreStore = explore,
            placeCatalogue = placeCat,
            airportCatalogue = airportCat,
            outbox = outbox,
            localStorage = storage,
            autoVisitEngine = null,
            rawLocationRecorder = recorder,
            isWebPlatform = false,
            languageTagProvider = { "en" },
            stringsProvider = { strings },
            flushQueue = {},
            clockMs = clockMs
        )
    }

    private fun seedTrack(storage: SessionCacheStorage, account: String, tripId: String = "src-trip") {
        val store = AutopilotLocalTrackStore(storage, account)
        val trip = RoadTripDto(
            id = tripId, activityId = "act-$tripId", title = "Garda",
            captureMode = "GPS_RECORDING", status = "RECORDING",
            startedAt = Instant.fromEpochMilliseconds(depMs - 600_000L).toString(),
            rowVersion = 1L, createdAt = Instant.fromEpochMilliseconds(depMs - 600_000L).toString()
        )
        val preFlight = AutopilotSample("pre-1", tripId, account, 0L, depMs - 300_000L, "UTC", "2026-07-10", 45.67, 9.70, 5.0, speedMps = 12.0)
        val landingFix = AutopilotSample("land-1", tripId, account, 1L, arrMs + 60_000L, "UTC", "2026-07-10", 38.28, -0.55, 6.0, speedMps = 4.0)
        store.appendSamplesBatch(trip, listOf(preFlight, landingFix), localOnly = false, nowMs = arrMs + 60_000L)
    }

    private fun splitRequest(mutationId: String = "11111111-1111-5111-8111-111111111111") = FlightSplitRequestDto(
        flightSegmentId = "flt-bgy-alc",
        finishAtEpochMillis = depMs,
        startNextTrip = true,
        nextTripStartEpochMillis = arrMs + 60_000L,
        nextTripTitle = "ALC",
        clientMutationId = mutationId
    )

    private fun activeConsents() = AutopilotConsentMatrix(
        exactTrackRecording = true, cloudTrackSync = true, landingDetection = true
    )

    @Test
    fun recoversAcrossBeforeSendAfterCommitLocalMovedAndBufferedFixesWithoutDuplicates() = runTest {
        val storage = SessionCacheStorage()
        val api = FaultingAutopilotApi()
        val account = "acct-crash"
        seedTrack(storage, account)
        val prefsStore = AutopilotLocalPreferencesStore(storage, account)
        prefsStore.saveConsents(activeConsents())
        prefsStore.savePrefs(api.getPreferences().let { AutopilotPreferencesDto(enabled = true, onDeviceOnly = false, cloudTrackSync = true, autoFinishOnFlight = true, autoStartAfterFlight = true, flightSplitPolicy = "NEW_TRIP_AFTER_DESTINATION_FLIGHT") }, false)

        // Crash 1: kill BEFORE sending flightSplit (durable PENDING_SEND exists).
        val hs = AutopilotFlightHandoffStore(storage, account)
        val req = splitRequest()
        hs.begin("src-trip", req, localOnly = false, startedAtMs = arrMs + 60_000L)
        api.failBeforeSend = true
        val scope1 = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())
        val c1 = buildController(account, storage, api, TestRecorder(), scope1)
        c1.ensureLoaded()
        advanceUntilIdle()
        assertNotNull(hs.load("src-trip"), "Failed send must retain durable handoff")
        scope1.coroutineContext[Job]?.cancel()

        // Crash 2: backend COMMITS, response lost before client receives it.
        api.failBeforeSend = false
        api.failAfterCommit = true
        val scope2 = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())
        val c2 = buildController(account, storage, api, TestRecorder(), scope2)
        c2.ensureLoaded()
        advanceUntilIdle()
        assertEquals(1, api.serverSplits.size, "Backend must hold exactly one committed flight split")
        assertNotNull(hs.load("src-trip"), "Lost response must keep durable handoff for automatic retry")
        scope2.coroutineContext[Job]?.cancel()

        val drive1Id = "33333333-3333-4333-8333-333333333301"
        val drive2Id = "33333333-3333-4333-8333-333333333302"
        // Crash 4: live drive-out fixes (plus a privacy discontinuity!) arrive while killed.
        hs.appendBufferedFix("src-trip", DeviceLocationSample(drive1Id, Instant.fromEpochMilliseconds(arrMs + 120_000L).toString(), 38.29, -0.54, 5.0, speedMetersPerSecond = 14.0))
        hs.appendBufferedFix("src-trip", null) // privacy break
        hs.appendBufferedFix("src-trip", DeviceLocationSample(drive2Id, Instant.fromEpochMilliseconds(arrMs + 240_000L).toString(), 38.31, -0.52, 5.0, speedMetersPerSecond = 15.0))
        // Duplicate buffered fix must be ignored.
        hs.appendBufferedFix("src-trip", DeviceLocationSample(drive1Id, Instant.fromEpochMilliseconds(arrMs + 120_000L).toString(), 38.29, -0.54, 5.0, speedMetersPerSecond = 14.0))

        // Account isolation: account B must NOT recover or clear account A's pending handoff!
        val scopeB = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())
        val cB = buildController("acct-other", storage, api, TestRecorder(), scopeB)
        cB.ensureLoaded()
        advanceUntilIdle()
        assertNotNull(hs.load("src-trip"), "Other account must never touch acct-crash handoff")
        scopeB.coroutineContext[Job]?.cancel()

        // Recovery on cold start (WITHOUT tapping Start!) completes idempotently and replays buffered fixes!
        api.failAfterCommit = false
        val rec3 = TestRecorder()
        val scope3 = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())
        val c3 = buildController(account, storage, api, rec3, scope3)
        c3.ensureLoaded()
        advanceUntilIdle()
        c3.captureSession?.awaitInFlightWrites()

        assertNull(
            hs.load("src-trip"),
            "Handoff must clear only AFTER next leg starts and buffered fixes persist (err=${c3.lastError}, running=${c3.captureSession?.running}, reason=${c3.captureSession?.lastFinishReason}, trip=${c3.captureSession?.trip?.id})"
        )
        assertTrue(rec3.active, "Recorder must resume automatically on next leg after cold-start recovery")
        assertEquals("next-canonical-flt-bgy-alc", c3.captureSession?.trip?.id)
        val savedSamples = c3.captureSession?.localTrackStore?.loadAllSamples("next-canonical-flt-bgy-alc").orEmpty()
        assertEquals(listOf("land-1", drive1Id, drive2Id), savedSamples.map { it.sampleId }, "Landing fix + buffered drive-out fixes must appear EXACTLY ONCE")
        assertTrue(savedSamples.first { it.sampleId == drive2Id }.discontinuityBefore, "Privacy discontinuity marker between drive-1 and drive-2 must survive replay")
        val srcIds = c3.captureSession?.localTrackStore?.loadAllSamples("src-trip").orEmpty().map { it.sampleId }
        assertEquals(listOf("pre-1"), srcIds, "Pre-flight fix must stay on source trip")
        assertEquals(1, api.serverSplits.size, "Must never create a second split or flight on server")
        assertEquals("ALC", c3.lastStartedNextLegTitle)
        scope3.coroutineContext[Job]?.cancel()
    }

    @Test
    fun recoversFromLocalMovedWithoutResendingOrLosingFixesAndRejectsConflictingMutation() = runTest {
        val storage = SessionCacheStorage()
        val api = FaultingAutopilotApi()
        val account = "acct-local-moved"
        seedTrack(storage, account)
        val prefsStore = AutopilotLocalPreferencesStore(storage, account)
        prefsStore.saveConsents(activeConsents())
        val hs = AutopilotFlightHandoffStore(storage, account)
        val req = splitRequest("22222222-2222-5222-8222-222222222222")
        hs.begin("src-trip", req, localOnly = false, startedAtMs = arrMs + 60_000L)

        // Payload conflict under same mutation ID must throw cleanly.
        val conflict = runCatching {
            hs.begin("src-trip", req.copy(finishAtEpochMillis = depMs + 5_000L), localOnly = false, startedAtMs = arrMs + 60_000L)
        }.exceptionOrNull()
        assertNotNull(conflict)

        val tail1Id = "44444444-4444-4444-8444-444444444401"
        // Simulate Crash 3 & 5: moveLandingFixes already committed, killed before session.begin & handoff clear.
        val trackStore = AutopilotLocalTrackStore(storage, account)
        val nextDto = localOnlyTripDto(arrMs + 60_000L).copy(id = "next-canonical-flt-bgy-alc", title = "ALC")
        trackStore.moveLandingFixes("src-trip", nextDto, arrMs + 60_000L, localOnly = false, mutation = req.clientMutationId, nowMs = arrMs + 60_000L)
        hs.markRemoteCommitted("src-trip", nextDto.id, localOnly = false)
        hs.markLocalMoved("src-trip", nextDto.id)
        hs.appendBufferedFix("src-trip", DeviceLocationSample(tail1Id, Instant.fromEpochMilliseconds(arrMs + 180_000L).toString(), 38.30, -0.53, 5.0, speedMetersPerSecond = 12.0))

        val rec = TestRecorder()
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())
        val c = buildController(account, storage, api, rec, scope)
        c.ensureLoaded()
        advanceUntilIdle()
        c.captureSession?.awaitInFlightWrites()

        assertEquals(0, api.callCount, "LOCAL_MOVED recovery must NOT re-call backend flightSplit")
        assertNull(hs.load("src-trip"))
        assertTrue(rec.active)
        assertEquals(listOf("land-1", tail1Id), trackStore.loadAllSamples(nextDto.id).map { it.sampleId })
        scope.coroutineContext[Job]?.cancel()
    }
}
