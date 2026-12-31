package io.tripventory.compose.story

import kotlinx.coroutines.test.runCurrent
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.platform.StoryAudioChunk
import io.tripventory.compose.platform.StoryAudioSession
import io.tripventory.compose.platform.StoryRecorderError
import io.tripventory.compose.platform.StoryRecorderNotice
import io.tripventory.compose.platform.StoryRecordingState
import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.StoryCandidatePlaceDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryDraftDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryMissingFlightDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelContextDto
import io.tripventory.shared.api.TravelParserStatusDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.api.UpdateStoryDraftRequestDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkResponseDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Unit tests exercising the REAL production [StorySessionController] against deterministic fakes:
 * - Resumed `nextChunkIndex` passed to platform recorder session.
 * - `finishRecording()` awaits in-flight chunk uploads and stays in `RECORD` on failed finalize.
 * - Failed/stale chunks block finalize until retried or explicit `proceedWithPartialDraft()`.
 * - Discard increments generation and blocks stale chunk completion from mutating state.
 * - Debounced transcript auto-save persists intentional clear to `""` and recovers from `409`.
 * - Async `recompute` locks `commit()` while in flight and ignores stale out-of-order responses.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StorySessionControllerTest {

    @Test
    fun `retired story login cannot open microphone after a held draft response`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        api.getDraftHandler = { entered.complete(Unit); release.await(); api.draft }
        var current = true
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1",
            loginCurrent = { current })
        controller.startRecording()
        runCurrent()
        assertTrue(entered.isCompleted)
        current = false
        release.complete(Unit)
        runCurrent()
        assertNull(audio.lastInitialChunkIndex)
        assertEquals(StoryRecordingState.IDLE, audio.state.value)
        controller.clearForAccountSwitch()
        assertTrue(audio.clearedForAccountSwitch)
    }

    @Test
    fun `same login retirement rejects stale resume and chunk callback before disposal`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        var current = true
        var uploads = 0
        api.uploadHandler = { _, _ -> uploads++; error("Retired audio must never be uploaded") }
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1",
            loginCurrent = { current })
        controller.startRecording()
        advanceUntilIdle()
        assertEquals(StoryRecordingState.RECORDING, audio.state.value)
        val oldChunk = requireNotNull(audio.onChunkCallback)
        controller.pauseRecording()
        current = false
        controller.resumeRecording()
        oldChunk(StoryAudioChunk(chunkIndex = 2, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        runCurrent()
        assertEquals(StoryRecordingState.PAUSED, audio.state.value)
        assertEquals(0, uploads)
        controller.clearForAccountSwitch()
        assertTrue(audio.clearedForAccountSwitch)
        assertEquals(StoryRecordingState.IDLE, audio.state.value)
    }

    private class FakeAudioSession : StoryAudioSession {
        private val _state = MutableStateFlow(StoryRecordingState.IDLE)
        override val state: StateFlow<StoryRecordingState> = _state
        private val _elapsed = MutableStateFlow(0)
        override val elapsedSeconds: StateFlow<Int> = _elapsed
        private val _amplitude = MutableStateFlow(0f)
        override val amplitude: StateFlow<Float> = _amplitude
        private val _error = MutableStateFlow<StoryRecorderError?>(null)
        override val error: StateFlow<StoryRecorderError?> = _error
        private val _bgNotice = MutableStateFlow<String?>(null)
        override val backgroundNotice: StateFlow<String?> = _bgNotice
        private val _noticeCode = MutableStateFlow<StoryRecorderNotice?>(null)
        override val noticeCode: StateFlow<StoryRecorderNotice?> = _noticeCode

        var lastInitialChunkIndex: Int? = null
        var onChunkCallback: ((StoryAudioChunk) -> Unit)? = null
        var discarded: Boolean = false
        var clearedForAccountSwitch: Boolean = false

        override fun start(onChunk: (StoryAudioChunk) -> Unit, onStarted: (Boolean) -> Unit, initialChunkIndex: Int) {
            lastInitialChunkIndex = initialChunkIndex
            onChunkCallback = onChunk
            _state.value = StoryRecordingState.RECORDING
            onStarted(true)
        }

        override fun pause() { _state.value = StoryRecordingState.PAUSED }
        override fun resume() { _state.value = StoryRecordingState.RECORDING }
        var finishCalls = 0
        override fun finish(onComplete: () -> Unit) {
            finishCalls++
            _state.value = StoryRecordingState.STOPPED
            onComplete()
        }
        override fun discard() {
            discarded = true
            _noticeCode.value = null
            _state.value = StoryRecordingState.IDLE
        }
        override fun clearForAccountSwitch() {
            clearedForAccountSwitch = true
            _noticeCode.value = null
            _state.value = StoryRecordingState.IDLE
        }
    }

    private class FakeStoryApi : StoryApi {
        var draft = StoryDraftDto(
            id = "draft-1",
            status = "RECORDING",
            transcript = "hello",
            nextChunkIndex = 2,
            completedChunksCount = 2,
            rowVersion = 1L,
            createdAt = "2026-01-01T00:00:00Z",
            expiresAt = "2026-01-08T00:00:00Z",
            updatedAt = "2026-01-01T00:01:00Z"
        )
        var uploadHandler: suspend (String, UploadStoryAudioChunkRequestDto) -> UploadStoryAudioChunkResponseDto = { dId, req ->
            UploadStoryAudioChunkResponseDto(
                draftId = dId, chunkIndex = req.chunkIndex, segmentTranscript = "seg",
                fullTranscript = "full-${req.chunkIndex}", totalDurationSeconds = 30, nextChunkIndex = req.chunkIndex + 1
            )
        }
        var finalizeHandler: suspend (String, Boolean) -> StoryDraftDto = { _, _ -> draft.copy(status = "EDITING") }
        var updateDraftCalls = mutableListOf<UpdateStoryDraftRequestDto>()
        var updateDraftHandler: suspend (String, UpdateStoryDraftRequestDto) -> StoryDraftDto = { _, req ->
            draft = draft.copy(transcript = req.transcript, rowVersion = draft.rowVersion + 1)
            draft
        }
        var parseHandler: suspend (StoryParseRequestDto) -> StoryReconstructionDto = { req ->
            StoryReconstructionDto(
                draftId = req.draftId,
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j1",
                        title = "Italy 1994",
                        visits = listOf(
                            StoryVisitDraftDto(clientKey = "v1", rawMention = "Siena", displayName = "Siena", geoEntityId = "siena"),
                            StoryVisitDraftDto(clientKey = "v2", rawMention = "Assisi", displayName = "Assisi", geoEntityId = "assisi")
                        )
                    )
                )
            )
        }
        var recomputeHandler: suspend (StoryRecomputeRequestDto) -> StoryReconstructionDto = { req ->
            StoryReconstructionDto(draftId = req.draftId, journeys = req.journeys, suggestions = req.suggestions)
        }
        var commitHandler: suspend (StoryCommitRequestDto) -> StoryCommitResponseDto = { request ->
            StoryCommitResponseDto(operationId = request.operationId)
        }
        var commitCount = 0
        var lastAllowPartialOnParse: Boolean? = null
        var lastAllowPartialOnFinalize: Boolean? = null

        var statusAvailable = true
        override suspend fun status() = TravelParserStatusDto(available = statusAvailable)
        override suspend fun parse(request: StoryParseRequestDto): StoryReconstructionDto {
            lastAllowPartialOnParse = request.allowPartialDraft
            return parseHandler(request)
        }
        override suspend fun recompute(request: StoryRecomputeRequestDto) = recomputeHandler(request)
        override suspend fun commit(request: StoryCommitRequestDto): StoryCommitResponseDto {
            commitCount++
            return commitHandler(request)
        }
        var createDraftCalls = mutableListOf<CreateStoryDraftRequestDto>()
        override suspend fun createDraft(request: CreateStoryDraftRequestDto): StoryDraftDto {
            createDraftCalls += request
            draft = draft.copy(id = "created-text-draft", transcript = request.transcript, rowVersion = 1L)
            return draft
        }
        override suspend fun getActiveDraft(): StoryDraftDto? = draft
        var getDraftHandler: suspend (String) -> StoryDraftDto = { draft }
        override suspend fun getDraft(draftId: String) = getDraftHandler(draftId)
        override suspend fun updateDraft(draftId: String, request: UpdateStoryDraftRequestDto): StoryDraftDto {
            updateDraftCalls += request
            return updateDraftHandler(draftId, request)
        }
        override suspend fun uploadChunk(draftId: String, request: UploadStoryAudioChunkRequestDto) = uploadHandler(draftId, request)
        override suspend fun retryChunk(draftId: String, chunkIndex: Int) = UploadStoryAudioChunkResponseDto(
            draftId = draftId, chunkIndex = chunkIndex, segmentTranscript = "retried",
            fullTranscript = "recovered", totalDurationSeconds = 60, nextChunkIndex = draft.nextChunkIndex
        )
        override suspend fun finalizeDraft(draftId: String, allowPartial: Boolean): StoryDraftDto {
            lastAllowPartialOnFinalize = allowPartial
            return finalizeHandler(draftId, allowPartial)
        }
        override suspend fun parseDraft(draftId: String, hemisphereHint: String?, allowPartial: Boolean) = StoryReconstructionDto(draftId = draftId)
        override suspend fun deleteDraft(draftId: String) {}
        override suspend fun listJourneys(): List<SavedJourneyDto> = emptyList()
        override suspend fun getJourney(journeyId: String): SavedJourneyDto = error("unused")
        override suspend fun updateJourney(journeyId: String, request: UpdateJourneyRequestDto): SavedJourneyDto = error("unused")
        override suspend fun deleteJourney(journeyId: String, deleteCreatedActivities: Boolean) {}
        override suspend fun restoreJourney(journeyId: String, restoreCreatedActivities: Boolean): SavedJourneyDto = error("unused")
        override suspend fun getTravelContext() = TravelContextDto()
        override suspend fun updateBirth(request: UpdateTravelContextRequestDto) = TravelContextDto()
        override suspend fun saveBase(request: TravelBaseDto) = TravelContextDto()
        override suspend fun deleteBase(baseId: String) = TravelContextDto()
        override suspend fun dismissSuggestedBase(request: DismissInferredBaseRequestDto) = TravelContextDto()
        override suspend fun lookupCityEquivalents(cityIds: List<String>): List<CityEquivalentDto> = emptyList()
    }

    @Test
    fun `resumed session keeps persisted nextChunkIndex and awaits in-flight chunk before finalize`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val gate = CompletableDeferred<UploadStoryAudioChunkResponseDto>()
        api.uploadHandler = { _, _ -> gate.await() }

        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.startRecording()
        advanceUntilIdle()

        assertEquals(2, audio.lastInitialChunkIndex)
        audio.onChunkCallback!!.invoke(StoryAudioChunk(chunkIndex = 2, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        advanceUntilIdle()
        assertEquals(1, controller.state.value.pendingUploadsCount)

        controller.finishRecording()
        advanceUntilIdle()
        assertEquals(StoryStage.RECORD, controller.state.value.stage, "Must remain in RECORD while chunk upload is pending")
        assertTrue(controller.state.value.finalizing)

        gate.complete(
            UploadStoryAudioChunkResponseDto(
                draftId = "draft-1", chunkIndex = 2, segmentTranscript = "tail",
                fullTranscript = "hello tail", totalDurationSeconds = 45, nextChunkIndex = 3
            )
        )
        api.draft = api.draft.copy(transcript = "hello tail", nextChunkIndex = 3, completedChunksCount = 3)
        advanceUntilIdle()
        assertEquals(StoryStage.WRITE, controller.state.value.stage)
        assertEquals("hello tail", controller.state.value.transcript)
        assertFalse(controller.state.value.finalizing)
    }

    @Test
    fun `stop from pause releases microphone and waits for explicit send without stopping twice`() = runTest {
        val audio = FakeAudioSession()
        val api = FakeStoryApi()
        var sends = 0
        api.finalizeHandler = { _, _ -> sends++; api.draft.copy(status = "EDITING") }
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.startRecording()
        advanceUntilIdle()
        controller.pauseRecording()
        controller.stopRecording()
        advanceUntilIdle()
        assertEquals(StoryRecordingState.STOPPED, audio.state.value)
        assertEquals(StoryStage.RECORD, controller.state.value.stage)
        assertEquals(0, sends)
        assertFalse(controller.state.value.finalizing)
        controller.finishRecording()
        controller.finishRecording()
        advanceUntilIdle()
        assertEquals(1, audio.finishCalls)
        assertEquals(1, sends)
        assertEquals(StoryStage.WRITE, controller.state.value.stage)
    }

    @Test
    fun `failed finalize keeps user in RECORD and surfaces error`() = runTest {
        val api = FakeStoryApi()
        api.finalizeHandler = { _, _ -> throw ApiCallException(500, "Server error") }
        val audio = FakeAudioSession()

        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.startRecording()
        advanceUntilIdle()

        controller.finishRecording()
        advanceUntilIdle()

        assertEquals(StoryStage.RECORD, controller.state.value.stage, "Failed finalize must NEVER transition to WRITE")
        assertFalse(controller.state.value.finalizing)
        assertEquals("Server error", controller.state.value.errorMsg)
    }

    @Test
    fun `failed chunk blocks normal finalize until explicit proceedWithPartialDraft`() = runTest {
        val api = FakeStoryApi()
        api.uploadHandler = { _, _ -> throw RuntimeException("network drop") }
        val audio = FakeAudioSession()

        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.startRecording()
        advanceUntilIdle()

        audio.onChunkCallback!!.invoke(StoryAudioChunk(chunkIndex = 2, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        advanceUntilIdle()
        assertEquals(listOf(2), controller.state.value.failedChunkIndices)

        controller.finishRecording(allowPartial = false)
        advanceUntilIdle()
        assertEquals(StoryStage.RECORD, controller.state.value.stage)
        assertNull(api.lastAllowPartialOnFinalize)

        controller.proceedWithPartialDraft()
        advanceUntilIdle()
        assertEquals(StoryStage.WRITE, controller.state.value.stage)
        assertEquals(true, api.lastAllowPartialOnFinalize)
        assertTrue(controller.state.value.allowPartialDraft)

        controller.reconstruct()
        advanceUntilIdle()
        assertEquals(true, api.lastAllowPartialOnParse)
    }

    @Test
    fun `upload lost before reaching server retries the same audio and does not record until recovered`() = runTest {
        val api = FakeStoryApi()
        val attempts = mutableListOf<UploadStoryAudioChunkRequestDto>()
        api.uploadHandler = { id, request ->
            attempts += request
            if (attempts.size == 1) throw RuntimeException("network drop before server receipt")
            UploadStoryAudioChunkResponseDto(id, request.chunkIndex, "recovered", "hello recovered", 45, nextChunkIndex = 3)
        }
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1")
        controller.startRecording()
        advanceUntilIdle()
        audio.onChunkCallback!!.invoke(StoryAudioChunk(2, "audio/webm", "AAAA", 15, 123))
        advanceUntilIdle()
        assertEquals(listOf(2), controller.state.value.failedChunkIndices)
        assertEquals(StoryRecordingState.PAUSED, audio.state.value)
        controller.resumeRecording()
        assertEquals(StoryRecordingState.PAUSED, audio.state.value)
        controller.resumeDraft()
        advanceUntilIdle()
        assertEquals(listOf(2), controller.state.value.failedChunkIndices)
        controller.retryFailedChunk(2)
        controller.retryFailedChunk(2)
        advanceUntilIdle()
        assertEquals(2, attempts.size)
        assertEquals(attempts[0], attempts[1])
        assertEquals(emptyList(), controller.state.value.failedChunkIndices)
        assertEquals("hello recovered", controller.state.value.transcript)
        controller.resumeRecording()
        assertEquals(StoryRecordingState.RECORDING, audio.state.value)
    }

    @Test
    fun `discarding recording blocks stale upload completion from mutating transcript`() = runTest {
        val api = FakeStoryApi()
        val gate = CompletableDeferred<UploadStoryAudioChunkResponseDto>()
        api.uploadHandler = { _, _ -> gate.await() }
        val audio = FakeAudioSession()

        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.startRecording()
        advanceUntilIdle()
        audio.onChunkCallback!!.invoke(StoryAudioChunk(chunkIndex = 2, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        advanceUntilIdle()

        controller.discardRecording()
        assertTrue(audio.discarded)

        gate.complete(
            UploadStoryAudioChunkResponseDto(
                draftId = "draft-1", chunkIndex = 2, segmentTranscript = "STALE",
                fullTranscript = "STALE", totalDurationSeconds = 45, nextChunkIndex = 3
            )
        )
        advanceUntilIdle()
        assertEquals("", controller.state.value.transcript)
        assertNull(controller.state.value.activeDraftId)
    }

    @Test
    fun `intentional clear persists empty transcript and 409 conflict reloads authoritative draft`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 50L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()

        controller.onTranscriptChanged("")
        advanceTimeBy(100L)
        advanceUntilIdle()
        assertEquals(1, api.updateDraftCalls.size)
        assertEquals("", api.updateDraftCalls.first().transcript)
        assertEquals(1L, api.updateDraftCalls.first().expectedRowVersion)

        // Simulate cross-device edit conflict (409)
        api.draft = api.draft.copy(transcript = "remote-edit", rowVersion = 5L)
        api.updateDraftHandler = { _, _ -> throw ApiCallException(409, "Version conflict") }
        controller.onTranscriptChanged("local-edit")
        advanceTimeBy(100L)
        advanceUntilIdle()

        assertEquals("remote-edit", controller.state.value.transcript)
        assertEquals(5L, controller.state.value.draftRowVersion)
    }

    @Test
    fun `typing text with no active draft creates a text-only draft and later clear persists empty string`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = null, debounceMs = 50L)

        controller.onTranscriptChanged("In 1994 I visited Siena")
        advanceTimeBy(100L)
        advanceUntilIdle()

        assertEquals(1, api.createDraftCalls.size)
        assertEquals("In 1994 I visited Siena", api.createDraftCalls.single().transcript)
        assertEquals("created-text-draft", controller.state.value.activeDraftId)

        controller.onTranscriptChanged("")
        advanceTimeBy(100L)
        advanceUntilIdle()

        assertEquals(1, api.updateDraftCalls.size)
        assertEquals("", api.updateDraftCalls.single().transcript)
        assertEquals(1L, api.updateDraftCalls.single().expectedRowVersion)
    }

    @Test
    fun `recording flushes a typed edit before opening the microphone`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 1200L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Typed just before recording")
        controller.startRecording()
        advanceUntilIdle()
        assertEquals("Typed just before recording", api.draft.transcript)
        assertEquals("Typed just before recording", api.updateDraftCalls.single().transcript)
        assertEquals(2, audio.lastInitialChunkIndex)
        controller.dispose()
    }

    @Test
    fun `immediate reconstruction persists text and uses the confirmed draft identity`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        var parsed: StoryParseRequestDto? = null
        api.parseHandler = { req -> parsed = req; StoryReconstructionDto(draftId = req.draftId) }
        val controller = StorySessionController(this, api, audio, audioSupported = true, debounceMs = 1200L)
        controller.onTranscriptChanged("New text")
        controller.reconstruct()
        advanceUntilIdle()
        assertEquals("created-text-draft", parsed?.draftId)
        assertEquals("New text", api.draft.transcript)
        assertEquals("New text", parsed?.text)
        assertEquals(StoryStage.REVIEW, controller.state.value.stage)
        controller.dispose()
    }

    @Test
    fun `late audio acknowledgement cannot overwrite newer transcript revision`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val first = CompletableDeferred<UploadStoryAudioChunkResponseDto>()
        val second = CompletableDeferred<UploadStoryAudioChunkResponseDto>()
        api.uploadHandler = { _, request -> if (request.chunkIndex == 2) first.await() else second.await() }
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1")
        controller.startRecording()
        advanceUntilIdle()
        audio.onChunkCallback!!.invoke(StoryAudioChunk(chunkIndex = 2, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        audio.onChunkCallback!!.invoke(StoryAudioChunk(chunkIndex = 3, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        advanceUntilIdle()
        second.complete(UploadStoryAudioChunkResponseDto("draft-1", 3, "second", "hello first second", 60, nextChunkIndex = 4, rowVersion = 3))
        advanceUntilIdle()
        first.complete(UploadStoryAudioChunkResponseDto("draft-1", 2, "first", "hello first", 45, nextChunkIndex = 3, rowVersion = 2))
        advanceUntilIdle()
        assertEquals("hello first second", controller.state.value.transcript)
        assertEquals(3L, controller.state.value.draftRowVersion)
        controller.dispose()
    }

    @Test
    fun `a stalled commit releases Saving and retries the same operation`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val operations = mutableListOf<String>()
        val gate = CompletableDeferred<StoryCommitResponseDto>()
        api.commitHandler = { req ->
            operations += req.operationId
            if (operations.size == 1) gate.await() else StoryCommitResponseDto(operationId = req.operationId)
        }
        val controller = StorySessionController(this, api, audio, audioSupported = true, saveTimeoutMs = 100L)
        controller.onTranscriptChanged("New text")
        controller.reconstruct()
        advanceUntilIdle()
        val before = controller.state.value.reconstruction
        controller.commit()
        advanceUntilIdle()
        assertFalse(controller.state.value.saving)
        assertTrue(controller.state.value.saveError != null)
        assertEquals(before, controller.state.value.reconstruction)
        controller.commit()
        advanceUntilIdle()
        assertEquals(2, operations.size)
        assertEquals(operations.first(), operations.last())
        assertFalse(controller.state.value.saving)
        assertTrue(controller.state.value.commitReveal != null)
        controller.dispose()
    }

    @Test
    fun `transport failure on commit releases Saving, preserves edits, and retries same operation`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val operations = mutableListOf<String>()
        api.commitHandler = { req ->
            operations += req.operationId
            if (operations.size == 1) throw ApiCallException(0, "Network error")
            StoryCommitResponseDto(operationId = req.operationId)
        }
        val controller = StorySessionController(this, api, audio, audioSupported = true)
        controller.onTranscriptChanged("New text")
        controller.reconstruct()
        advanceUntilIdle()
        val before = controller.state.value.reconstruction
        controller.commit()
        advanceUntilIdle()
        assertFalse(controller.state.value.saving)
        assertEquals("", controller.state.value.saveError)
        assertEquals(before, controller.state.value.reconstruction)
        controller.commit()
        advanceUntilIdle()
        assertEquals(2, operations.size)
        assertEquals(operations.first(), operations.last())
        assertFalse(controller.state.value.saving)
        assertTrue(controller.state.value.commitReveal != null)
        controller.dispose()
    }

    @Test
    fun `recomputing blocks commit and ignores stale out-of-order recompute responses`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val firstGate = CompletableDeferred<StoryReconstructionDto>()
        val secondGate = CompletableDeferred<StoryReconstructionDto>()
        var callNum = 0
        api.recomputeHandler = { _ ->
            callNum++
            if (callNum == 1) firstGate.await() else secondGate.await()
        }

        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Italy 1994")
        controller.reconstruct()
        advanceUntilIdle()

        controller.toggleJustTheTown("j1", "v1")
        advanceUntilIdle()
        assertTrue(controller.state.value.recomputing)

        controller.commit()
        advanceUntilIdle()
        assertEquals(0, api.commitCount, "commit() must NOT execute while recomputing == true")

        controller.acceptBirthYear(1984)
        advanceUntilIdle()

        val stale = StoryReconstructionDto(journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "STALE TITLE")))
        val fresh = StoryReconstructionDto(journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "FRESH TITLE")))
        secondGate.complete(fresh)
        advanceUntilIdle()
        firstGate.complete(stale)
        advanceUntilIdle()

        assertFalse(controller.state.value.recomputing)
        assertEquals("FRESH TITLE", controller.state.value.reconstruction?.journeys?.firstOrNull()?.title)

        controller.commit()
        advanceUntilIdle()
        assertEquals(1, api.commitCount)
    }

    @Test
    fun `repair and undo retain journey membership and explicit skips can be restored`() = runTest {
        val api = FakeStoryApi()
        val missing = StoryMissingFlightDto("j-f-1", "Berlin", "Oslo", "2018-01-12", "j", 0)
        val onward = StoryFlightDraftDto("j-f-2", "OSL", "TOS", departureDate = "2018-01-12", timePrecision = "DATE_ONLY", sourceIndex = 1)
        val journey = StoryJourneyDraftDto("j", "Trip", flights = listOf(onward))
        api.parseHandler = { StoryReconstructionDto(journeys = listOf(journey), missingFlights = listOf(missing)) }
        api.recomputeHandler = { StoryReconstructionDto(journeys = it.journeys, standaloneFlights = it.standaloneFlights, missingFlights = it.missingFlights) }
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, debounceMs = 10L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Flights to Norway")
        controller.reconstruct()
        advanceUntilIdle()
        fun current() = requireNotNull(controller.state.value.reconstruction)
        controller.toggleJourneyIncluded("j")
        advanceUntilIdle()
        assertFalse(current().hasMissingFlight())
        controller.toggleJourneyIncluded("j")
        advanceUntilIdle()
        assertTrue(current().hasMissingFlight())
        controller.addFlight(onward.copy(originAirportId = "BER", destinationAirportId = "OSL"), missing)
        advanceUntilIdle()
        assertTrue(current().standaloneFlights.isEmpty())
        val repaired = current().journeys.single().flights
        assertEquals(listOf("BER", "OSL"), repaired.map { it.originAirportId })
        controller.toggleFlightIncluded("j", repaired.first().clientKey)
        advanceUntilIdle()
        assertEquals(listOf(missing), current().missingFlights)
        assertEquals(listOf(onward), current().journeys.single().flights)
        controller.toggleMissingFlight(missing.clientKey)
        advanceUntilIdle()
        assertFalse(current().hasMissingFlight())
        controller.toggleMissingFlight(missing.clientKey)
        advanceUntilIdle()
        assertTrue(current().hasMissingFlight())
        controller.dispose()
    }

    @Test
    fun `unresolved connections block commit until a complete manual segment is recomputed`() = runTest {
        val api = FakeStoryApi()
        val route = StoryMissingFlightDto("missing-2", "Berlin", "Oslo", "2018-01-12")
        val first = StoryFlightDraftDto("sf-1", "KRK", "BER", departureDate = "2018-01-12", timePrecision = "DATE_ONLY")
        api.parseHandler = { StoryReconstructionDto(standaloneFlights = listOf(first), missingFlights = listOf(route)) }
        api.recomputeHandler = { req ->
            StoryReconstructionDto(standaloneFlights = req.standaloneFlights, missingFlights = req.missingFlights)
        }
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, debounceMs = 10L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Flights via Berlin")
        controller.reconstruct()
        advanceUntilIdle()
        controller.addFlight(StoryFlightDraftDto("incomplete"), route)
        controller.commit()
        advanceUntilIdle()
        assertEquals(0, api.commitCount)
        val onward = first.copy(originAirportId = "BER", destinationAirportId = "OSL")
        controller.addFlight(onward, route)
        controller.commit()
        advanceUntilIdle()
        assertEquals(0, api.commitCount)
        val reviewed = requireNotNull(controller.state.value.reconstruction)
        assertTrue(reviewed.missingFlights.isEmpty())
        assertEquals(listOf("BER", "OSL"), reviewed.standaloneFlights.map { it.destinationAirportId })
        controller.toggleFlightIncluded(null, reviewed.standaloneFlights.last().clientKey)
        advanceUntilIdle()
        controller.commit()
        advanceUntilIdle()
        assertEquals(0, api.commitCount)
        assertEquals(listOf(route), controller.state.value.reconstruction?.missingFlights)
        controller.addFlight(onward, route)
        advanceUntilIdle()
        controller.commit()
        advanceUntilIdle()
        assertEquals(1, api.commitCount)
        controller.dispose()
    }

    @Test
    fun `review-only canonical base survives subsequent edits and blocks stale save`() = runTest {
        val api = FakeStoryApi()
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, debounceMs = 10L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Italy 1994")
        controller.reconstruct()
        advanceUntilIdle()

        val requests = mutableListOf<StoryRecomputeRequestDto>()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        api.recomputeHandler = { req ->
            requests += req
            gate.await()
            StoryReconstructionDto(draftId = req.draftId, journeys = req.journeys, suggestions = req.suggestions)
        }
        controller.acceptTravelBase(PlaceDto("invalid", "ATTRACTION", "Not a base", "ACTIVE"))
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        val city = PlaceDto("city-id", "CITY", "Kraków", "ACTIVE")
        controller.acceptTravelBase(city)
        advanceUntilIdle()
        assertEquals(city.geoEntityId, requests.single().overrideBaseGeoEntityId)
        assertEquals(city.name, requests.single().overrideBaseLabel)
        assertTrue(controller.state.value.recomputing)
        controller.commit()
        advanceUntilIdle()
        assertEquals(0, api.commitCount)
        gate.complete(Unit)
        advanceUntilIdle()
        controller.acceptBirthYear(1984)
        advanceUntilIdle()
        assertEquals(2, requests.size)
        assertEquals(city.geoEntityId, requests.last().overrideBaseGeoEntityId)
        assertEquals(1984, requests.last().birthYear)
        controller.editTranscript()
        controller.reconstruct()
        advanceUntilIdle()
        assertEquals(null, controller.state.value.answeredBase)
        controller.dispose()
    }

    @Test
    fun `navigating from voice route to text route leaves RECORD and refreshes aiAvailable`() = runTest {
        val api = FakeStoryApi()
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true)

        controller.initialize(startVoice = true)
        advanceUntilIdle()
        assertEquals(StoryStage.RECORD, controller.state.value.stage)
        assertTrue(controller.state.value.aiAvailable)

        api.statusAvailable = false
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        assertEquals(StoryStage.WRITE, controller.state.value.stage)
        assertFalse(controller.state.value.aiAvailable)
        controller.dispose()
    }

    @Test
    fun `standalone records can be reviewed and excluded before commit without inventing a journey`() = runTest {
        val api = FakeStoryApi()
        val standalone = StoryVisitDraftDto(clientKey = "sv-1", rawMention = "Siena", displayName = "Siena")
        val flight = StoryFlightDraftDto(clientKey = "sf-1", originIata = "KRK", destinationIata = "FRA")
        val unrelated = StoryJourneyDraftDto(clientKey = "j1", title = "Other trip")
        api.parseHandler = { req ->
            StoryReconstructionDto(draftId = req.draftId, journeys = listOf(unrelated),
                standaloneVisits = listOf(standalone), standaloneFlights = listOf(flight))
        }
        api.recomputeHandler = { req ->
            StoryReconstructionDto(draftId = req.draftId, journeys = req.journeys,
                standaloneVisits = req.standaloneVisits, standaloneFlights = req.standaloneFlights)
        }
        var commitRequest: StoryCommitRequestDto? = null
        api.commitHandler = { req -> commitRequest = req; StoryCommitResponseDto(operationId = req.operationId) }
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, debounceMs = 10L)
        controller.onTranscriptChanged("I visited Siena and flew KRK–FRA")
        controller.reconstruct()
        advanceUntilIdle()

        controller.commit()
        advanceUntilIdle()
        assertEquals(0, api.commitCount, "Unresolved selected standalone place must not save")
        controller.toggleVisitIncluded(null, "sv-1")
        advanceUntilIdle()
        assertFalse(controller.state.value.reconstruction!!.standaloneVisits.single().included)
        controller.toggleVisitIncluded(null, "sv-1")
        advanceUntilIdle()
        controller.toggleJustTheTown(null, "sv-1")
        advanceUntilIdle()
        assertTrue(controller.state.value.reconstruction!!.standaloneVisits.single().justTheTown)
        controller.pickCandidate(null, "sv-1", StoryCandidatePlaceDto(
            geoEntityId = "selected-place", canonicalName = "Siena", displayName = "Siena", entityType = "CITY"))
        advanceUntilIdle()
        val selected = controller.state.value.reconstruction!!.standaloneVisits.single()
        assertEquals("selected-place", selected.geoEntityId)
        assertFalse(selected.justTheTown)
        controller.toggleVisitIncluded(null, "sv-1")
        advanceUntilIdle()
        controller.updateVisit(null, selected.copy(notes = "Reviewed"))
        advanceUntilIdle()
        assertFalse(controller.state.value.reconstruction!!.standaloneVisits.single().included,
            "An editor opened before exclusion must never resurrect that visit")
        controller.toggleVisitIncluded(null, "sv-1")
        advanceUntilIdle()
        controller.toggleFlightIncluded(null, "sf-1")
        advanceUntilIdle()
        assertFalse(controller.state.value.reconstruction!!.standaloneFlights.single().included)
        assertEquals(listOf(unrelated), controller.state.value.reconstruction!!.journeys)

        controller.commit()
        advanceUntilIdle()
        assertEquals("Reviewed", commitRequest!!.standaloneVisits.single().notes)
        assertFalse(commitRequest!!.standaloneFlights.single().included)
        assertEquals(listOf(unrelated), commitRequest!!.journeys)
        controller.dispose()
    }

    @Test
    fun `saving blocks all review mutations`() = runTest {
        val api = FakeStoryApi()
        val commitGate = CompletableDeferred<StoryCommitResponseDto>()
        api.commitHandler = { commitGate.await() }
        var recomputeCalls = 0
        api.recomputeHandler = { req ->
            recomputeCalls++
            StoryReconstructionDto(draftId = req.draftId, journeys = req.journeys, suggestions = req.suggestions)
        }
        api.parseHandler = { req ->
            StoryReconstructionDto(
                draftId = req.draftId,
                journeys = listOf(
                    StoryJourneyDraftDto(
                        clientKey = "j1",
                        title = "Italy 1994",
                        visits = listOf(StoryVisitDraftDto(clientKey = "v1", rawMention = "Rome", displayName = "Rome", geoEntityId = "rome"))
                    )
                )
            )
        }
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, debounceMs = 10L)
        controller.onTranscriptChanged("Italy 1994")
        controller.reconstruct()
        advanceUntilIdle()

        val snapshot = controller.state.value.reconstruction
        controller.commit()
        runCurrent()
        assertTrue(controller.state.value.saving)

        controller.toggleJourneyIncluded("j1")
        controller.toggleVisitIncluded("j1", "v1")
        controller.toggleJustTheTown("j1", "v1")
        controller.pickCandidate(
            "j1",
            "v1",
            StoryCandidatePlaceDto(
                geoEntityId = "other-id",
                canonicalName = "Rome",
                displayName = "Rome",
                entityType = "CITY"
            )
        )
        controller.updateJourney(
            "j1",
            JourneyEditPayload(
                title = "CHANGED",
                orderMode = "UNORDERED",
                time = StoryTimeDto(),
                originLabel = null,
                clearOrigin = false,
                returnLabel = null,
                clearReturn = false,
                notes = null,
                clearNotes = false,
                legs = emptyList(),
                orderedVisitIds = emptyList()
            )
        )
        controller.updateVisit("j1", StoryVisitDraftDto(clientKey = "v1", rawMention = "Rome", displayName = "Rome", geoEntityId = "rome"))
        runCurrent()

        assertEquals(snapshot, controller.state.value.reconstruction)
        assertEquals(0, recomputeCalls)
        commitGate.complete(StoryCommitResponseDto(operationId = controller.state.value.commitOpId))
        advanceUntilIdle()
        assertFalse(controller.state.value.saving)
        controller.dispose()
    }

    @Test
    fun `discardDraft with null activeDraftId clears local state`() = runTest {
        val api = FakeStoryApi()
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, initialDraftId = null, debounceMs = 5000L)
        controller.onTranscriptChanged("unsaved local draft text")
        assertNull(controller.state.value.activeDraftId)
        assertEquals("unsaved local draft text", controller.state.value.transcript)

        controller.discardDraft()
        advanceUntilIdle()

        assertEquals("", controller.state.value.transcript)
        assertEquals(StoryStage.WRITE, controller.state.value.stage)
        assertNull(controller.state.value.activeDraftId)
        assertNull(controller.state.value.reconstruction)
        controller.dispose()
    }

    @Test
    fun `dismissRevealForNextStory cancels stale recompute and parse responses`() = runTest {
        val api = FakeStoryApi()
        val recomputeGate = CompletableDeferred<StoryReconstructionDto>()
        val parseGate = CompletableDeferred<StoryReconstructionDto>()
        var parseCount = 0
        api.parseHandler = { req ->
            parseCount++
            if (parseCount == 1) {
                StoryReconstructionDto(
                    draftId = req.draftId,
                    journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "First"))
                )
            } else {
                parseGate.await()
            }
        }
        api.recomputeHandler = { recomputeGate.await() }

        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, debounceMs = 10L)
        controller.onTranscriptChanged("First story")
        controller.reconstruct()
        advanceUntilIdle()
        controller.toggleJourneyIncluded("j1")
        // Trigger a second in-flight parse while recompute is still pending.
        controller.reconstruct()
        controller.dismissRevealForNextStory()

        recomputeGate.complete(
            StoryReconstructionDto(journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "STALE_RECOMPUTE")))
        )
        parseGate.complete(
            StoryReconstructionDto(journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "STALE_PARSE")))
        )
        advanceUntilIdle()

        assertEquals(StoryStage.WRITE, controller.state.value.stage)
        assertNull(controller.state.value.reconstruction)
        assertEquals("", controller.state.value.transcript)
        assertFalse(controller.state.value.recomputing)
        controller.dispose()
    }

    @Test
    fun `replayed chunk upload does not double-increment completedChunksCount`() = runTest {
        val api = FakeStoryApi()
        api.uploadHandler = { dId, req ->
            UploadStoryAudioChunkResponseDto(
                draftId = dId,
                chunkIndex = req.chunkIndex,
                segmentTranscript = "dup",
                fullTranscript = "hello dup",
                totalDurationSeconds = 30,
                nextChunkIndex = req.chunkIndex + 1,
                replayed = true,
                rowVersion = 2L
            )
        }
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.startRecording()
        advanceUntilIdle()
        val before = controller.state.value.completedChunksCount

        audio.onChunkCallback!!.invoke(StoryAudioChunk(chunkIndex = 2, mimeType = "audio/webm", base64Data = "AAAA", durationSeconds = 15))
        advanceUntilIdle()

        assertEquals(before, controller.state.value.completedChunksCount)
        assertEquals("hello dup", controller.state.value.transcript)
        controller.dispose()
    }

    @Test
    fun `clearForAccountSwitch resets session state and notifies audio session`() = runTest {
        val api = FakeStoryApi()
        api.parseHandler = { req ->
            StoryReconstructionDto(
                draftId = req.draftId,
                journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "Account A"))
            )
        }
        val audio = FakeAudioSession()
        val controller = StorySessionController(this, api, audio, audioSupported = true, initialDraftId = "draft-1", debounceMs = 10L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Account A secret text")
        controller.reconstruct()
        advanceUntilIdle()
        assertEquals(StoryStage.REVIEW, controller.state.value.stage)

        controller.clearForAccountSwitch()
        advanceUntilIdle()

        assertTrue(audio.clearedForAccountSwitch)
        assertEquals(StoryStage.WRITE, controller.state.value.stage)
        assertEquals("", controller.state.value.transcript)
        assertNull(controller.state.value.activeDraftId)
        assertNull(controller.state.value.reconstruction)
        controller.dispose()
    }

    @Test
    fun `recompute falls back to activeDraftId and ignores completion after discardDraft`() = runTest {
        val api = FakeStoryApi()
        val capturedDraftIds = mutableListOf<String?>()
        val gate = CompletableDeferred<StoryReconstructionDto>()
        api.parseHandler = { _ ->
            // Return reconstruction with null draftId to verify fallback to activeDraftId.
            StoryReconstructionDto(
                draftId = null,
                journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "Italy 1994"))
            )
        }
        api.recomputeHandler = { req ->
            capturedDraftIds += req.draftId
            gate.await()
        }
        val controller = StorySessionController(this, api, FakeAudioSession(), audioSupported = false, initialDraftId = "draft-1", debounceMs = 10L)
        controller.initialize(startVoice = false)
        advanceUntilIdle()
        controller.onTranscriptChanged("Italy 1994")
        controller.reconstruct()
        advanceUntilIdle()

        controller.toggleJourneyIncluded("j1")
        advanceUntilIdle()
        assertEquals(listOf<String?>("draft-1"), capturedDraftIds)

        controller.discardDraft()
        gate.complete(StoryReconstructionDto(journeys = listOf(StoryJourneyDraftDto(clientKey = "j1", title = "STALE"))))
        advanceUntilIdle()

        assertNull(controller.state.value.reconstruction)
        assertFalse(controller.state.value.recomputing)
        controller.dispose()
    }
}
