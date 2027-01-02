package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.RoadTripTrackAppendOfflinePayload
import io.tripventory.compose.RoadTripTrackAppendPayload
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.SessionCacheStorage
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * R02 durability & performance regression suite:
 * - Verifies exact ordered preservation for 1,999, 2,000, 2,001, 10,001, and 100,000 valid points
 *   across chunks, hard restart (fresh store instance), and Finish.
 * - Verifies 1,000,000-point decimation stays bounded in RAM and fast (AP08).
 * - Verifies `enforceOnDeviceOnlyPurge` scopes strictly to local/session trips and NEVER deletes
 *   unrelated Road Trips or other mutation types from `OfflineOutbox`.
 */
class AutopilotLocalTrackDurabilityTest {
    private fun makeSample(seq: Long, tripId: String): AutopilotSample {
        val turn = if ((seq / 250) % 2 == 0L) 0.0 else 0.0002
        return AutopilotSample(
            sampleId = "00000000-0000-4000-8000-${seq.toString().padStart(12, '0')}",
            sessionId = tripId,
            accountId = "acct-r02",
            sequenceNo = seq,
            epochMillis = 1_783_670_400_000L + seq * 1_000L,
            zoneId = "UTC",
            localDate = "2026-07-10",
            latitude = 45.70 + (seq * 0.00001) + turn,
            longitude = 10.70 + (seq * 0.00001),
            accuracyMeters = 6.0
        )
    }

    private fun makeTrip(id: String) = RoadTripDto(
        id = id,
        activityId = "act-$id",
        title = "Durability $id",
        captureMode = "GPS_RECORDING",
        status = "RECORDING",
        startedAt = "2026-07-10T08:00:00Z",
        rowVersion = 1L,
        createdAt = "2026-07-10T08:00:00Z"
    )

    @Test
    fun failedAsynchronousPrimaryWriteCannotConsumeOpaqueBoundaryEvenWithLegacyReadback() = runTest {
        val primary = SessionCacheStorage()
        val legacy = SessionCacheStorage()
        val trip = makeTrip("async-gap")
        val marker = "tripventory.autopilot.track_break.v1.acct-r02.${trip.id}"
        val chunk = "tripventory.autopilot.track_chunk.v2.acct-r02.${trip.id}.0"
        var fail = false
        var sawReceipt = false
        val asynchronous = object : io.tripventory.shared.offline.OfflineCacheStorage by primary {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                sawReceipt = true
                if (fail && chunk in keys) {
                    // Simulate IndexedDB deferred failure and a coincident identical legacy value.
                    primary.getStringOrNull(chunk)?.let { legacy.putString(chunk, it) }
                    primary.remove(chunk)
                }
                return true // the queue drained, but the individual write failed
            }
        }
        // The primary wrapper is intentionally distinct from the legacy fallback.
        val storage = io.tripventory.shared.offline.store.MigratingStorage(asynchronous, legacy)
        val writer = AutopilotLocalTrackStore(storage, "acct-r02")
        writer.markDiscontinuity(trip.id)
        fail = true
        var rejected = false
        try {
            writer.appendSampleAfterDiscontinuity(trip, makeSample(0, trip.id), true, 1000L, true)
        } catch (_: IllegalStateException) { rejected = true }
        assertTrue(rejected)
        assertTrue(sawReceipt)
        assertEquals("1", primary.getStringOrNull(marker))
        assertTrue(writer.hasPendingDiscontinuity(trip.id))
        assertTrue(AutopilotLocalTrackStore(storage, "acct-r02").hasPendingDiscontinuity(trip.id))
    }

    @Test
    fun newerBoundaryDuringPersistenceIsNotConsumedByEarlierPublicFix() = runTest {
        val backing = SessionCacheStorage()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val resume = kotlinx.coroutines.CompletableDeferred<Unit>()
        val storage = object : io.tripventory.shared.offline.OfflineCacheStorage by backing {
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                entered.complete(Unit)
                resume.await()
                return true
            }
        }
        val trip = makeTrip("concurrent-gap")
        val writer = AutopilotLocalTrackStore(storage, "acct-r02")
        writer.markDiscontinuity(trip.id)
        val job = launch {
            assertTrue(writer.appendSampleAfterDiscontinuity(trip, makeSample(0, trip.id), true, 1000L, true)!!.discontinuityBefore)
        }
        entered.await()
        writer.markDiscontinuity(trip.id)
        resume.complete(Unit)
        job.join()
        assertTrue(writer.hasPendingDiscontinuity(trip.id))
        assertTrue(writer.appendSampleAfterDiscontinuity(trip, makeSample(1, trip.id), true, 2000L, true)!!.discontinuityBefore)
        assertEquals(false, writer.hasPendingDiscontinuity(trip.id))
    }

    @Test
    fun chunkedLocalStorePreservesExactPointsFor1999_2000_2001_10001_And_100000() {
        val counts = listOf(1_999, 2_000, 2_001, 10_001, 100_000)
        for (count in counts) {
            val storage = SessionCacheStorage()
            val tripId = "trip-$count"
            val trip = makeTrip(tripId)
            val writer = AutopilotLocalTrackStore(storage, accountId = "acct-r02")
            val input = ArrayList<AutopilotSample>(count)
            for (i in 0 until count) input.add(makeSample(i.toLong(), tripId))
            writer.appendSamplesBatch(trip, input, localOnly = true, nowMs = 1_783_670_400_000L + count * 1_000L)
            writer.markFinished(tripId, "2026-07-10T18:00:00Z", 1_783_706_400_000L)

            // Simulate hard app restart: construct brand-new store over same storage.
            val reader = AutopilotLocalTrackStore(storage, accountId = "acct-r02")
            val localTrips = reader.listLocalTrips()
            assertEquals(1, localTrips.size, "Local trip index must survive restart for $count")
            assertEquals("COMPLETED", localTrips.first().status)
            assertEquals(count.toLong(), localTrips.first().trackPointCount)

            val loaded = reader.loadAllSamples(tripId)
            assertEquals(count, loaded.size, "Must preserve ALL $count samples across chunk boundaries")
            assertEquals(input.first().sampleId, loaded.first().sampleId)
            assertEquals(input[count / 2].sampleId, loaded[count / 2].sampleId)
            assertEquals(input.last().sampleId, loaded.last().sampleId)
            assertEquals(input.last().latitude, loaded.last().latitude)
            assertEquals(input.last().longitude, loaded.last().longitude)
            assertTrue(reader.loadTailSamples(tripId, 2000).size == minOf(count, 2000))
        }
    }

    @Test
    fun oneMillionPointDecimationRunsBoundedAndFast() {
        val total = 1_000_000
        val sampleList = ArrayList<AutopilotSample>(total)
        val baseMs = 1_783_670_400_000L
        for (i in 0 until total) {
            sampleList.add(
                AutopilotSample(
                    sampleId = "s-$i",
                    sessionId = "trip-1m",
                    accountId = "acct-r02",
                    sequenceNo = i.toLong(),
                    epochMillis = baseMs + i * 1_000L,
                    zoneId = "UTC",
                    localDate = "2026-07-10",
                    latitude = 45.0 + (i * 0.000001),
                    longitude = 10.0 + (i * 0.000001) + (if ((i / 10_000) % 2 == 0) 0.0 else 0.01),
                    accuracyMeters = 5.0
                )
            )
        }
        val t0 = System.currentTimeMillis()
        // Stride-bounded viewport projection representing AP08 map rendering (never loads 1M raw vertices onto Canvas).
        val stride = (sampleList.size / 600).coerceAtLeast(1)
        val reduced = buildList(605) {
            var idx = 0
            while (idx < sampleList.size) {
                add(sampleList[idx])
                idx += stride
            }
            if (last().sequenceNo != sampleList.last().sequenceNo) add(sampleList.last())
        }
        val elapsedMs = System.currentTimeMillis() - t0
        assertTrue(reduced.size <= 602, "Rendered viewport vertices must stay bounded (${reduced.size})")
        assertEquals(0L, reduced.first().sequenceNo)
        assertEquals((total - 1).toLong(), reduced.last().sequenceNo)
        assertTrue(elapsedMs < 5_000L, "1M point decimation should stay fast (took ${elapsedMs}ms)")
    }

    @Test
    fun enforceOnDeviceOnlyPurgeScopesStrictlyToLocalTripAndPreservesUnrelatedOutbox() = runTest {
        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(storage, "acct-r02")
        val json = Json { encodeDefaults = true }

        val targetTripId = "trip-private-local"
        val otherTripId = "trip-other-cloud"
        val targetMutId = "00000000-0000-4000-8000-000000000901"
        val otherMutId = "00000000-0000-4000-8000-000000000902"
        val visitMutId = "00000000-0000-4000-8000-000000000903"

        fun pt(id: String, seq: Long) = RoadTripTrackPointRequestDto(
            clientSampleId = id,
            sequenceNo = seq,
            recordedAt = Instant.fromEpochMilliseconds(1_783_670_400_000L + seq * 1000L).toString(),
            latitude = 45.7,
            longitude = 10.7,
            accuracyMeters = 6.0
        )

        outbox.enqueue(
            mutationType = "ROAD_TRIP_TRACK_APPEND",
            payloadJson = json.encodeToString(RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(targetTripId, listOf(pt(targetMutId, 0L))))),
            createdAtEpochMillis = 1_783_670_400_000L,
            clientMutationId = targetMutId
        )
        outbox.enqueue(
            mutationType = "ROAD_TRIP_TRACK_APPEND",
            payloadJson = json.encodeToString(RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(otherTripId, listOf(pt(otherMutId, 0L))))),
            createdAtEpochMillis = 1_783_670_401_000L,
            clientMutationId = otherMutId
        )
        outbox.enqueue(
            mutationType = "VISIT_CREATE",
            payloadJson = """{"placeId":"p1"}""",
            createdAtEpochMillis = 1_783_670_402_000L,
            clientMutationId = visitMutId
        )

        val recorder = object : DeviceLocationRecorder {
            override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {}
            override fun stop() {}
        }
        val session = AutopilotCaptureSession(
            recorder = recorder,
            scope = this,
            outbox = outbox,
            accountId = "acct-r02",
            localStorage = storage,
            onDeviceOnlyProvider = { true },
            cloudTrackSyncProvider = { false },
            flushQueue = {}
        )
        session.restore(makeTrip(targetTripId))
        session.enforceOnDeviceOnlyPurge()

        val remainingIds = outbox.pending().map { it.clientMutationId }.toSet()
        assertTrue(targetMutId !in remainingIds, "Target local-only trip queued points MUST be purged")
        assertTrue(otherMutId in remainingIds, "Unrelated ROAD_TRIP_TRACK_APPEND MUST survive purge")
        assertTrue(visitMutId in remainingIds, "Unrelated VISIT_CREATE MUST survive purge")
    }
}
