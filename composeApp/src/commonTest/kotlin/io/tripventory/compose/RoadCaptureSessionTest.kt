package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
}
