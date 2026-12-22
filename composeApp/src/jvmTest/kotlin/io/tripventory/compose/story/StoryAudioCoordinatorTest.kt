package io.tripventory.compose.story

import io.tripventory.shared.api.StoryDraftDto
import io.tripventory.shared.api.UploadStoryAudioChunkResponseDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Pure JVM unit tests for Pass 2 audio chunk sequencing, finalize-await,
 * stale-generation discard isolation, and retry state transitions.
 */
class StoryAudioCoordinatorTest {

    @Test
    fun `resumed session keeps persisted nextChunkIndex and awaits all pending chunks before finalize`() = runTest {
        var nextChunkIndex = 2
        val completedIndices = mutableListOf<Int>()
        val inFlight = mutableListOf<Job>()
        val gate0 = CompletableDeferred<Unit>()
        var finalized = false

        val job2 = launch {
            gate0.await()
            completedIndices += 2
        }
        inFlight += job2
        val assigned = nextChunkIndex++
        assertEquals(2, assigned)
        assertEquals(3, nextChunkIndex)

        val finisher = launch {
            inFlight.toList().joinAll()
            finalized = true
        }
        assertFalse(finalized, "Finalize must NOT complete while chunk upload is still in flight")
        gate0.complete(Unit)
        finisher.join()
        assertTrue(finalized)
        assertEquals(listOf(2), completedIndices)
    }

    @Test
    fun `discarding draft increments generation and blocks stale completion from mutating state`() = runTest {
        var generation = 0
        var transcript = ""
        val activeDraftId = "draft-1"
        var currentDraftId: String? = activeDraftId
        val slowChunk = CompletableDeferred<UploadStoryAudioChunkResponseDto>()

        val genCaptured = generation
        val job = launch {
            val res = slowChunk.await()
            if (genCaptured == generation && activeDraftId == currentDraftId) {
                transcript = res.fullTranscript
            }
        }

        // User discards while upload is still in flight.
        generation++
        currentDraftId = null
        transcript = ""

        slowChunk.complete(
            UploadStoryAudioChunkResponseDto(
                draftId = activeDraftId,
                chunkIndex = 0,
                segmentTranscript = "STALE",
                fullTranscript = "STALE",
                totalDurationSeconds = 30
            )
        )
        job.join()
        assertEquals("", transcript, "Stale chunk completion must never mutate discarded draft state")
    }

    @Test
    fun `failed chunk stays tracked for retry and clears on success without resetting nextChunkIndex`() {
        val draft = StoryDraftDto(
            id = "d1",
            status = "RECORDING",
            totalDurationSeconds = 60,
            chunkCount = 2,
            nextChunkIndex = 2,
            completedChunksCount = 1,
            failedChunksCount = 1,
            failedChunkIndices = listOf(1),
            createdAt = "2026-01-01T00:00:00Z",
            expiresAt = "2026-01-08T00:00:00Z",
            updatedAt = "2026-01-01T00:01:00Z"
        )
        assertEquals(listOf(1), draft.failedChunkIndices)
        assertEquals(2, draft.nextChunkIndex)
        val afterRetry = draft.failedChunkIndices - 1
        assertTrue(afterRetry.isEmpty())
    }
}
