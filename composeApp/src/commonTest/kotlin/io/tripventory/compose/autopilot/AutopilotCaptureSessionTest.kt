package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.RoadTripTrackAppendOfflinePayload
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.AutoVisitLocalState
import io.tripventory.compose.autovisit.AutoVisitStore
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCommandKind
import io.tripventory.shared.autopilot.WatchCommandResult
import io.tripventory.shared.offline.AutoVisitPayloadCipher
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.SessionCacheStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutopilotCaptureSessionTest {
    private val strings = UiStrings(UiLanguages.fromTag("pl"))
    private val trip = RoadTripDto(
        id = "trip-g08", activityId = "act-g08", title = "Synthetic Garda",
        captureMode = "GPS_RECORDING", status = "RECORDING", rowVersion = 1L,
        createdAt = "2026-07-10T08:00:00Z", trackPointCount = 3L, lastSequenceNo = 2L
    )

    private class FakeRecorder : DeviceLocationRecorder {
        lateinit var emit: (DeviceLocationSample) -> Unit
        lateinit var fail: (DeviceLocationError) -> Unit
        var starts = 0
        override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
            starts++
            emit = onSample
            fail = onError
        }
        override fun stop() = Unit
    }

    private class StubRoadTripApi(private val dto: RoadTripDto) : RoadTripApi {
        var stoppedIds = mutableListOf<String>()
        override suspend fun searchCities(query: String) = emptyList<io.tripventory.shared.api.PlaceDto>()
        override suspend fun createHistorical(request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = dto
        override suspend fun updateHistorical(tripId: String, request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = dto
        override suspend fun startRecording(request: StartRoadTripRecordingRequestDto) = dto
        override suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>): io.tripventory.shared.api.TrackAppendResultDto = error("unused")
        override suspend fun stopRecording(tripId: String): RoadTripDto { stoppedIds += tripId; return dto.copy(status = "COMPLETED") }
        override suspend fun list() = listOf(dto)
        override suspend fun get(tripId: String) = dto
        override suspend fun uniqueContribution(tripId: String) = error("unused")
        override suspend fun delete(tripId: String) = Unit
        override suspend fun exportGpx(tripId: String) = ""
        override suspend fun previewGpx(gpx: String) = error("unused")
    }

    private fun sample(id: Int, lat: Double = 45.7663, lon: Double = 10.8088) = DeviceLocationSample(
        clientSampleId = "00000000-0000-4000-8000-00000000000$id",
        recordedAt = "2026-07-10T08:00:0${id}Z",
        latitude = lat, longitude = lon, accuracyMeters = 6.0, speedMetersPerSecond = 8.0
    )

    @Test
    fun slowSyncDoesNotBlockDurablePointCountsAndNeverShowsActiveWithResume() = runTest {
        val recorder = FakeRecorder()
        val outbox = OfflineOutbox(MapSettings(), "synth")
        val gate = CompletableDeferred<Unit>()
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            localStorage = SessionCacheStorage(),
            onDeviceOnlyProvider = { false },
            cloudTrackSyncProvider = { true }
        ) { gate.await() }
        session.restore(trip)
        assertFalse(session.running)
        assertFalse(session.hasConflictingActiveAndResume())
        session.begin("pl", strings)
        assertTrue(session.waitingForFix)
        recorder.emit(sample(1))
        yield()
        recorder.emit(sample(2))
        yield()
        assertFalse(session.waitingForFix)
        assertTrue(session.hasReceivedFix)
        assertEquals(5L, session.trip?.trackPointCount)
        assertFalse(session.hasConflictingActiveAndResume())
        // Stale server refresh cannot rewind sequence or restart recorder.
        session.restore(trip)
        session.begin("pl", strings)
        assertEquals(1, recorder.starts)
        recorder.emit(sample(3))
        yield()
        assertEquals(6L, session.trip?.trackPointCount)
        assertEquals(listOf(3L, 4L, 5L), outbox.pending().map {
            Json.decodeFromString<RoadTripTrackAppendOfflinePayload>(it.payloadJson).roadTripTrackAppend.points.single().sequenceNo
        })
        gate.complete(Unit)
        session.clear()
    }

    @Test
    fun onDeviceOnlyPersistsLocallyWithoutOutboxUploadAndNeverRetroactivelySyncs() = runTest {
        val recorder = FakeRecorder()
        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(MapSettings(), "synth-local")
        var onDeviceOnly = true
        var cloudSync = false
        var flushCalls = 0
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            accountId = "acct-local",
            localStorage = storage,
            onDeviceOnlyProvider = { onDeviceOnly },
            cloudTrackSyncProvider = { cloudSync }
        ) { flushCalls++ }
        session.restore(trip)
        session.begin("pl", strings)
        recorder.emit(sample(1))
        recorder.emit(sample(2))
        session.awaitInFlightWrites()

        assertEquals(5L, session.trip?.trackPointCount)
        assertEquals(0, outbox.pending().size)
        assertEquals(0, flushCalls)
        assertTrue(session.isTripLocalOnly(trip.id))
        assertEquals(2, session.loadLocalTrack(trip.id).first.size)

        // Enabling sync later MUST NOT retroactively upload the trip recorded local-only.
        onDeviceOnly = false
        cloudSync = true
        recorder.emit(sample(3))
        session.awaitInFlightWrites()
        assertEquals(0, outbox.pending().size)
        assertEquals(0, flushCalls)

        val api = StubRoadTripApi(trip)
        session.finish(api, FinishReason.USER_FINISH)
        assertTrue(api.stoppedIds.isEmpty())
        assertEquals(FinishReason.USER_FINISH, session.lastFinishReason)
    }

    @Test
    fun atomicFinishDrainsAcceptedInFlightSamplesBeforeStopping() = runTest {
        val recorder = FakeRecorder()
        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(MapSettings(), "synth-finish")
        val api = StubRoadTripApi(trip)
        val flushedIds = mutableListOf<String>()
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            accountId = "acct-finish",
            localStorage = storage,
            onDeviceOnlyProvider = { false },
            cloudTrackSyncProvider = { true }
        ) {
            val items = outbox.pending()
            items.forEach { flushedIds += it.clientMutationId }
            outbox.replaceMatching(emptyList()) { true }
        }
        session.restore(trip)
        session.begin("pl", strings)
        recorder.emit(sample(1))
        recorder.emit(sample(2))
        recorder.emit(sample(3))
        // Call finish immediately without yielding first — all 3 tail samples MUST be drained.
        session.finish(api, FinishReason.USER_FINISH)
        assertEquals(listOf(trip.id), api.stoppedIds)
        assertEquals(3, flushedIds.distinct().size, "All 3 tail samples must flush before stopRecording: $flushedIds")
        assertEquals(3, session.loadLocalTrack(trip.id).first.size)
    }

    @Test
    fun providerFailureStopsCleanlyAndObsoleteCallbacksCannotWrite() = runTest {
        val recorder = FakeRecorder()
        val outbox = OfflineOutbox(MapSettings(), "synth2")
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            localStorage = SessionCacheStorage(),
            onDeviceOnlyProvider = { false },
            cloudTrackSyncProvider = { true }
        ) {}
        session.restore(trip)
        session.begin("pl", strings)
        val oldEmit = recorder.emit
        recorder.fail(DeviceLocationError.GPS_DISABLED)
        assertFalse(session.running)
        assertFalse(session.hasConflictingActiveAndResume())
        session.begin("pl", strings)
        oldEmit(sample(1))
        yield()
        recorder.emit(sample(2))
        yield()
        session.clear()
        recorder.emit(sample(3))
        yield()
        assertEquals(listOf(sample(2).clientSampleId), outbox.pending().map { it.clientMutationId })
    }

    @Test
    fun failedLocalWriteStopsWithoutCountingUnsavedFix() = runTest {
        val recorder = FakeRecorder()
        val settings = MapSettings()
        val outbox = OfflineOutbox(settings, "synth3")
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            localStorage = SessionCacheStorage(),
            onDeviceOnlyProvider = { false },
            cloudTrackSyncProvider = { true }
        ) {}
        session.restore(trip)
        session.begin("pl", strings)
        settings.failedStringWrites = { true }
        recorder.emit(sample(1))
        yield()
        assertFalse(session.running)
        assertEquals(3L, session.trip?.trackPointCount)
        settings.failedStringWrites = { false }
        session.begin("pl", strings)
        recorder.emit(sample(2))
        yield()
        assertEquals(4L, session.trip?.trackPointCount)
    }

    @Test
    fun privacyZoneAndIncognitoBlockCaptureAndWatchRejectsExpiredCommands() = runTest {
        val recorder = FakeRecorder()
        val outbox = OfflineOutbox(MapSettings(), "synth4")
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            localStorage = SessionCacheStorage(),
            onDeviceOnlyProvider = { false },
            cloudTrackSyncProvider = { true }
        ) {}
        session.setPrivacyZones(listOf(LocalPrivacyZone("home", "Home", 45.7663, 10.8088, 200.0)))
        session.restore(trip)
        session.begin("pl", strings)
        recorder.emit(sample(1, 45.7663, 10.8088)) // Inside privacy zone -> dropped
        yield()
        assertEquals(3L, session.trip?.trackPointCount)

        session.enterIncognito(IncognitoPreset.MIN_15, Long.MAX_VALUE)
        recorder.emit(sample(2, 45.8000, 10.8500)) // Incognito -> dropped
        yield()
        assertEquals(3L, session.trip?.trackPointCount)

        val stale = WatchCommandEnvelope("cmd-1", trip.id, WatchCommandKind.PAUSE_RECORDING, 1_000L, 2_000L, "sig")
        assertTrue(session.applyWatchCommand(stale, connected = true) is WatchCommandResult.RejectedExpired)
    }

    @Test
    fun autoVisitStoreEncryptsAndFailsClosedOnTamperOrKeyLoss() {
        var failDecrypt = false
        val fakeCipher = object : AutoVisitPayloadCipher {
            override val isAvailable = true
            override fun encrypt(plaintext: String) = AutoVisitPayloadCipher.ENVELOPE_PREFIX + plaintext.reversed()
            override fun decrypt(envelope: String) = if (failDecrypt) null else envelope.removePrefix(AutoVisitPayloadCipher.ENVELOPE_PREFIX).reversed()
            override fun keyedDigest(input: String) = "hmac:$input"
        }
        val settings = MapSettings()
        val store = AutoVisitStore(settings, "acct-crypto", fakeCipher)
        store.save(AutoVisitLocalState(lastRevision = 42L, needsRenewal = false))
        assertEquals(42L, store.load().lastRevision)
        failDecrypt = true
        val failedClosed = store.load()
        assertTrue(failedClosed.needsRenewal)
        assertTrue(failedClosed.consent == null)
    }
}
