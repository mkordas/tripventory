package io.tripventory.compose

import com.russhwolf.settings.Settings
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.offline.MutationState
import kotlinx.serialization.encodeToString
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoadCaptureSessionTest {
    private val strings = UiStrings(UiLanguages.fromTag("pl"))
    private val trip = RoadTripDto(
        id = "trip", activityId = "activity", title = "Synthetic", captureMode = "GPS_RECORDING",
        status = "RECORDING", rowVersion = 1L, createdAt = "2026-01-01T00:00:00Z",
        trackPointCount = 3L, lastSequenceNo = 2L
    )

    private class Recorder : DeviceLocationRecorder {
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

    /** Inject invalidation at the queue's storage read, after callback admission but before its locked write. */
    private class HookSettings(private val backing: MapSettings = MapSettings()) : Settings by backing {
        var beforeRead: (() -> Unit)? = null
        override fun getStringOrNull(key: String): String? {
            beforeRead?.let { hook -> beforeRead = null; hook() }
            return backing.getStringOrNull(key)
        }
    }

    private fun sample(id: Int) = DeviceLocationSample("00000000-0000-4000-8000-00000000000$id", "2026-01-01T00:00:0${id}Z", 1.0, 2.0, 3.0)

    @Test
    fun slowSyncDoesNotBlockPointsAndStaleListCannotRewindSequence() = runTest {
        val recorder = Recorder()
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val connection = CompletableDeferred<Unit>()
        val capture = RoadCaptureSession(recorder, this, outbox) { connection.await() }
        capture.restore(trip)
        assertFalse(capture.running)
        capture.begin("pl", strings)
        recorder.emit(sample(1))
        yield()
        recorder.emit(sample(2))
        assertEquals(5L, capture.trip?.trackPointCount)
        capture.restore(trip)
        capture.begin("pl", strings)
        assertTrue(capture.running)
        assertEquals(1, recorder.starts)
        recorder.emit(sample(3))
        assertEquals(6L, capture.trip?.trackPointCount)
        assertEquals(listOf(3L, 4L, 5L), outbox.pending().map {
            Json.decodeFromString<RoadTripTrackAppendOfflinePayload>(it.payloadJson).roadTripTrackAppend.points.single().sequenceNo
        })
        connection.complete(Unit)
        capture.clear()
        val reopened = RoadCaptureSession(recorder, this, outbox) {}
        reopened.restore(trip.copy(trackPointCount = 4L, lastSequenceNo = 3L))
        assertEquals(6L, reopened.trip?.trackPointCount)
        assertFalse(reopened.running)
    }

    @Test
    fun replayedSampleDoesNotInflateCountOrAdvanceSequence() = runTest {
        val recorder = Recorder()
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val capture = RoadCaptureSession(recorder, this, outbox) {}
        capture.restore(trip)
        capture.begin("pl", strings)
        recorder.emit(sample(1))
        recorder.emit(sample(1))
        recorder.emit(sample(2))
        assertEquals(5L, capture.trip?.trackPointCount)
        assertEquals(listOf(3L, 4L), outbox.pending().map {
            Json.decodeFromString<RoadTripTrackAppendOfflinePayload>(it.payloadJson).roadTripTrackAppend.points.single().sequenceNo
        })
        capture.clear()
    }

    @Test
    fun resumedGenerationSchedulesSyncAfterOldGenerationEvenWithOnePoint() = runTest {
        val recorder = Recorder()
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val firstSync = CompletableDeferred<Unit>()
        val secondSync = CompletableDeferred<Unit>()
        var calls = 0
        val capture = RoadCaptureSession(recorder, this, outbox) {
            if (++calls == 1) firstSync.await() else secondSync.complete(Unit)
        }
        capture.restore(trip)
        capture.begin("pl", strings)
        recorder.emit(sample(1))
        yield()
        assertEquals(1, calls)
        recorder.fail(DeviceLocationError.GPS_DISABLED)
        capture.begin("pl", strings)
        recorder.emit(sample(2))
        assertEquals(1, calls)
        firstSync.complete(Unit)
        secondSync.await()
        assertEquals(2, calls)
        capture.clear()
    }

    @Test
    fun stopCannotRaceWithResumeAcrossPanelRecreation() = runTest {
        val recorder = Recorder()
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val capture = RoadCaptureSession(recorder, this, outbox) {}
        val finishing = CompletableDeferred<Unit>()
        val response = CompletableDeferred<Unit>()
        capture.restore(trip)
        capture.begin("pl", strings)
        val stop = async {
            capture.finish { id ->
                assertEquals(trip.id, id)
                finishing.complete(Unit)
                response.await()
            }
        }
        finishing.await()
        assertTrue(capture.finishing)
        assertFalse(capture.running)
        capture.restore(trip)
        capture.begin("pl", strings)
        assertEquals(1, recorder.starts)
        response.complete(Unit)
        stop.await()
        assertFalse(capture.finishing)
        assertEquals(null, capture.trip)
    }

    @Test
    fun providerFailureAllowsResumeAndOldCallbacksCannotWriteAfterStop() = runTest {
        val recorder = Recorder()
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val capture = RoadCaptureSession(recorder, this, outbox) {}
        capture.restore(trip)
        capture.begin("pl", strings)
        val old = recorder.emit
        recorder.fail(DeviceLocationError.GPS_DISABLED)
        assertFalse(capture.running)
        capture.begin("pl", strings)
        old(sample(1))
        recorder.emit(sample(2))
        capture.clear()
        recorder.emit(sample(3))
        assertEquals(listOf(sample(2).clientSampleId), outbox.pending().map { it.clientMutationId })
        assertFalse(capture.running)
    }

    @Test
    fun failedLocalWriteStopsWithoutCountingAnUnsavedFix() = runTest {
        val recorder = Recorder()
        val settings = MapSettings()
        val outbox = OfflineOutbox(settings, "synthetic")
        val capture = RoadCaptureSession(recorder, this, outbox) {}
        capture.restore(trip)
        capture.begin("pl", strings)
        settings.failedStringWrites = { true }
        recorder.emit(sample(1))
        assertFalse(capture.running)
        assertEquals(3L, capture.trip?.trackPointCount)
        settings.failedStringWrites = { false }
        capture.begin("pl", strings)
        recorder.emit(sample(2))
        assertEquals(4L, capture.trip?.trackPointCount)
        assertEquals(sample(2).clientSampleId, outbox.pending().single().clientMutationId)
    }
    @Test
    fun clearingAtLockedQueueReadCannotEnqueueOrRewindSameTripReopen() = runTest {
        val recorder = Recorder()
        val settings = HookSettings()
        val outbox = OfflineOutbox(settings, "synthetic")
        val capture = RoadCaptureSession(recorder, this, outbox) {}
        capture.restore(trip)
        capture.begin("pl", strings)
        recorder.emit(sample(1))
        val oldCallback = recorder.emit
        settings.beforeRead = { capture.clear() }
        oldCallback(sample(2))
        assertNull(capture.trip)
        assertEquals(listOf(sample(1).clientSampleId), outbox.pending().map { it.clientMutationId })
        capture.restore(trip)
        capture.begin("pl", strings)
        oldCallback(sample(3))
        recorder.emit(sample(4))
        assertEquals(listOf(3L, 4L), outbox.pending().map {
            Json.decodeFromString<RoadTripTrackAppendOfflinePayload>(it.payloadJson).roadTripTrackAppend.points.single().sequenceNo
        })
        capture.dispose()
    }

    @Test
    fun accountChangeAtLockedQueueReadAndDisposalKeepOnlyPriorAcceptedPoints() = runTest {
        val recorder = Recorder()
        val settings = HookSettings()
        val outbox = OfflineOutbox(settings, "synthetic")
        var current = true
        val capture = RoadCaptureSession(recorder, this, outbox, accountStillCurrent = { current }) {}
        capture.restore(trip)
        capture.begin("pl", strings)
        recorder.emit(sample(1))
        settings.beforeRead = { current = false }
        recorder.emit(sample(2))
        recorder.emit(sample(3))
        capture.dispose()
        current = true // same subject's new login cannot revive a disposed composition
        capture.restore(trip)
        capture.begin("pl", strings)
        assertNull(capture.trip)
        assertFalse(capture.running)
        assertEquals(1, recorder.starts)
        assertEquals(listOf(sample(1).clientSampleId), outbox.pending().map { it.clientMutationId })
    }

    @Test
    fun stopStillDrainsAnAcceptedFixBeforeFinalSync() = runTest {
        val recorder = Recorder()
        val settings = HookSettings()
        val outbox = OfflineOutbox(settings, "synthetic")
        val capture = RoadCaptureSession(recorder, this, outbox) {}
        capture.restore(trip)
        capture.begin("pl", strings)
        settings.beforeRead = { capture.stop() }
        recorder.emit(sample(1))
        assertFalse(capture.running)
        assertEquals(4L, capture.trip?.trackPointCount)
        assertEquals(sample(1).clientSampleId, outbox.pending().single().clientMutationId)
        capture.begin("pl", strings)
        recorder.emit(sample(2))
        assertEquals(listOf(3L, 4L), outbox.pending().map {
            Json.decodeFromString<RoadTripTrackAppendOfflinePayload>(it.payloadJson).roadTripTrackAppend.points.single().sequenceNo
        })
        capture.dispose()
    }

    @Test
    fun unreadableGpsPayloadBlocksRestoreAndFinishWithoutDiscardOrSync() = runTest {
        val recorder = Recorder()
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        var synced = false
        var finished = false
        val capture = RoadCaptureSession(recorder, this, outbox) { synced = true }
        capture.restore(trip)
        val malformed = outbox.enqueue("ROAD_TRIP_TRACK_APPEND", "{broken", 1L)
        assertEquals(RoadStopBlock.LOCAL_QUEUE_UNREADABLE,
            assertFailsWith<RoadStopBlocked> { capture.finish { finished = true } }.block)
        assertFalse(synced)
        assertFalse(finished)
        assertEquals(malformed, outbox.pending().single())
        capture.dispose()
        val reopened = RoadCaptureSession(recorder, this, outbox) {}
        assertFailsWith<Exception> { reopened.restore(trip) }
        assertNull(reopened.trip)
        assertEquals(malformed, outbox.pending().single())
    }

    private suspend fun queueOnePoint(outbox: OfflineOutbox): String {
        val sample = sample(1)
        val point = RoadTripTrackPointRequestDto(sample.clientSampleId, 0, sample.recordedAt,
            sample.latitude, sample.longitude, sample.accuracyMeters)
        return outbox.enqueue("ROAD_TRIP_TRACK_APPEND", Json.encodeToString(
            RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(trip.id, listOf(point)))
        ), 1L, clientMutationId = sample.clientSampleId).clientMutationId
    }

    @Test
    fun uploadedSingleFixCanFinishWithoutSyncingUnrelatedOfflineEdits() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val unrelated = outbox.enqueue("VISIT_CREATE", "{}", 1L)
        val capture = RoadCaptureSession(Recorder(), this, outbox) { error("Unrelated offline sync cannot stop this trip") }
        capture.restore(trip.copy(trackPointCount = 1, lastSequenceNo = 0))
        var stopped = 0
        capture.finish { id -> assertEquals(trip.id, id); stopped++ }
        assertEquals(1, stopped)
        assertNull(capture.trip)
        assertEquals(listOf(unrelated), outbox.pending())
    }

    @Test
    fun pendingSingleFixStaysDurableUntilItCanBeUploadedAndStopCanBeRetried() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val mutationId = queueOnePoint(outbox)
        var online = false
        val capture = RoadCaptureSession(Recorder(), this, outbox) {
            if (online) outbox.remove(mutationId) else error("Synthetic transport unavailable")
        }
        capture.restore(trip.copy(trackPointCount = 0, lastSequenceNo = null))
        assertEquals(1L, capture.trip?.trackPointCount)
        val blocked = assertFailsWith<RoadStopBlocked> { capture.finish { error("Stop must not reach the server") } }
        assertEquals(RoadStopBlock.QUEUED_POINTS, blocked.block)
        assertFalse(capture.running)
        assertFalse(capture.finishing)
        assertEquals(mutationId, outbox.pending().single().clientMutationId)
        online = true
        capture.finish { id -> assertEquals(trip.id, id) }
        assertNull(capture.trip)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun queueConflictIsDifferentFromOfflineAndCannotDiscardTheFix() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val mutationId = queueOnePoint(outbox)
        outbox.markConflict(mutationId, "Synthetic rejected point")
        val capture = RoadCaptureSession(Recorder(), this, outbox) { error("Conflict must not be discarded") }
        capture.restore(trip.copy(trackPointCount = 0, lastSequenceNo = null))
        val blocked = assertFailsWith<RoadStopBlocked> { capture.finish { error("Stop must not reach the server") } }
        assertEquals(RoadStopBlock.QUEUE_CONFLICT, blocked.block)
        assertEquals(MutationState.CONFLICT, outbox.pending().single().state)
        assertEquals(1L, capture.trip?.trackPointCount)
        assertFalse(capture.finishing)
    }

    @Test
    fun lostStopResponsePreservesThePausedTripForAnIdempotentRetry() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "synthetic")
        val capture = RoadCaptureSession(Recorder(), this, outbox) {}
        capture.restore(trip.copy(trackPointCount = 1, lastSequenceNo = 0))
        val blocked = assertFailsWith<RoadStopBlocked> {
            capture.finish { id -> assertEquals(trip.id, id); error("Synthetic stop response lost") }
        }
        assertEquals(RoadStopBlock.UNCONFIRMED, blocked.block)
        assertEquals(trip.id, capture.trip?.id)
        assertFalse(capture.running)
        assertFalse(capture.finishing)
        capture.finish { id -> assertEquals(trip.id, id) }
        assertNull(capture.trip)
    }

}
