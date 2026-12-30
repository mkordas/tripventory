package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.RoadTripTrackAppendOfflinePayload
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.AutoVisitLocalState
import io.tripventory.compose.autovisit.AutoVisitStore
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.autopilot.AutopilotProfile
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCommandKind
import io.tripventory.shared.autopilot.WatchCommandResult
import io.tripventory.shared.offline.AutoVisitPayloadCipher
import io.tripventory.shared.offline.OfflineOutbox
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
        val session = AutopilotCaptureSession(recorder, this, outbox) { gate.await() }
        session.restore(trip)
        assertFalse(session.running)
        assertFalse(session.hasConflictingActiveAndResume())
        session.begin("pl", strings)
        recorder.emit(sample(1))
        yield()
        recorder.emit(sample(2))
        yield()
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
    fun providerFailureStopsCleanlyAndObsoleteCallbacksCannotWrite() = runTest {
        val recorder = FakeRecorder()
        val outbox = OfflineOutbox(MapSettings(), "synth2")
        val session = AutopilotCaptureSession(recorder, this, outbox) {}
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
        val session = AutopilotCaptureSession(recorder, this, outbox) {}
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
        val session = AutopilotCaptureSession(recorder, this, outbox) {}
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
