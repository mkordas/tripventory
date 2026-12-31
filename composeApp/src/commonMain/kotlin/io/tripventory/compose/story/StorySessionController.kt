package io.tripventory.compose.story

import io.tripventory.compose.ApiCallException
import io.tripventory.compose.platform.StoryAudioSession
import io.tripventory.compose.platform.StoryRecordingState
import io.tripventory.shared.flight.needsTimes
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryMissingFlightDto
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.StoryCandidatePlaceDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryDraftDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.api.UpdateStoryDraftRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal inline fun <T> runCatchingCancellable(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (err: Exception) {
    Result.failure(err)
}

internal enum class StoryStage { WRITE, RECORD, REVIEW }

internal data class StorySessionUiState(
    val stage: StoryStage = StoryStage.WRITE,
    val transcript: String = "",
    val booking: Boolean = false,
    val aiAvailable: Boolean = true,
    val activeDraftId: String? = null,
    val draftRowVersion: Long = 0L,
    val allowPartialDraft: Boolean = false,
    val nextChunkIndex: Int = 0,
    val completedChunksCount: Int = 0,
    val pendingUploadsCount: Int = 0,
    val stalePendingChunksCount: Int = 0,
    val failedChunkIndices: List<Int> = emptyList(),
    val finalizing: Boolean = false,
    val processingKey: String? = null,
    val recomputing: Boolean = false,
    val recomputeError: String? = null,
    val errorMsg: String? = null,
    val reconstruction: StoryReconstructionDto? = null,
    val showSuggestions: Boolean = false,
    val saving: Boolean = false,
    val saveError: String? = null,
    val commitOpId: String = "",
    val passengerMatches: Boolean? = null,
    val commitReveal: StoryCommitResponseDto? = null,
    val skippedQuestions: Set<String> = emptySet(),
    val rejectedSuggestions: Set<String> = emptySet(),
    val justTheTownKeys: Set<String> = emptySet(),
    val clearedOriginKeys: Set<String> = emptySet(),
    val resolvedFlightRoutes: Map<String, StoryMissingFlightDto> = emptyMap(),
    val answeredBirthYear: Int? = null,
    val answeredBase: PlaceDto? = null
)

/**
 * Authoritative production state holder for Travel Story workflows (§3.6, §4, §5).
 *
 * Guarantees:
 * - Single lifecycle coordinator for recording, draft auto-save (including intentional clearing to `""`),
 *   optimistic `rowVersion` concurrency (`409` reload), reconstruction, async recompute, and idempotent commit.
 * - `finishRecording()` awaits EVERY in-flight chunk upload and NEVER leaves `RECORD` on failed finalize
 *   or unrecovered failed/stale chunks (unless the user explicitly opts into `proceedWithPartialDraft()`).
 * - Monotonic `draftGeneration` isolates stale uploads/results after discard or account switch.
 * - [StoryReviewRevision] gates `commit()` until the latest server recompute succeeds (never commits stale or failed edits).
 */
@OptIn(ExperimentalUuidApi::class)
internal class StorySessionController(
    private val scope: CoroutineScope,
    private val api: StoryApi,
    private val audioSession: StoryAudioSession,
    private val audioSupported: Boolean,
    initialDraftId: String? = null,
    startVoice: Boolean = false,
    private val debounceMs: Long = 1200L,
    private val saveTimeoutMs: Long = 25_000L,
    private val loginCurrent: () -> Boolean = { true },
    private val onSavedRefresh: () -> Unit = {}
) {
    private val _state = MutableStateFlow(
        StorySessionUiState(
            stage = if (startVoice && audioSupported) StoryStage.RECORD else StoryStage.WRITE,
            activeDraftId = initialDraftId,
            commitOpId = Uuid.random().toString()
        )
    )
    val state: StateFlow<StorySessionUiState> = _state.asStateFlow()

    private var draftGeneration = 0
    private val inFlightChunkJobs = MutableStateFlow<List<Job>>(emptyList())
    // Keep only unacknowledged audio in memory, scoped to this draft/session. The
    // server cannot retry a chunk that never reached it; resend the exact request.
    private val failedUploads = MutableStateFlow<Map<Int, UploadStoryAudioChunkRequestDto>>(emptyMap())
    private val retryingChunks = MutableStateFlow<Set<Int>>(emptySet())
    private var debounceSaveJob: Job? = null
    private var transcriptDirty = false
    private var parseJob: Job? = null
    private var recomputeJob: Job? = null
    private val reviewRevision = StoryReviewRevision()

    private fun currentGeneration(generation: Int): Boolean = loginCurrent() && generation == draftGeneration

    fun initialize(startVoice: Boolean) {
        if (!loginCurrent()) return
        val gen = draftGeneration
        scope.launch {
            runCatchingCancellable { api.status() }.onSuccess { status ->
                if (currentGeneration(gen)) _state.update { it.copy(aiAvailable = status.available) }
            }
            val currentDraftId = _state.value.activeDraftId
            val existing = if (currentDraftId != null) {
                runCatchingCancellable { api.getDraft(currentDraftId) }.getOrNull()
            } else {
                runCatchingCancellable { api.getActiveDraft() }.getOrNull()
            }
            if (existing != null && currentGeneration(gen) && _state.value.stage == StoryStage.WRITE && !_state.value.finalizing) {
                applyDraftSnapshot(existing, fillTranscriptIfBlank = false)
            }
        }
        if (startVoice && audioSupported) {
            startRecording()
        } else if (!startVoice && _state.value.stage == StoryStage.RECORD) {
            pasteInstead()
        }
    }

    fun onTranscriptChanged(next: String) {
        if (!loginCurrent()) return
        transcriptDirty = true
        _state.update { it.copy(transcript = next) }
        debounceSaveJob?.cancel()
        val gen = draftGeneration
        debounceSaveJob = scope.launch {
            delay(debounceMs)
            if (!currentGeneration(gen) || _state.value.stage != StoryStage.WRITE) return@launch
            val dId = _state.value.activeDraftId
            if (dId == null) {
                if (next.isBlank()) return@launch
                try {
                    val created = api.createDraft(CreateStoryDraftRequestDto(transcript = next, optedIn = true))
                    if (currentGeneration(gen) && _state.value.activeDraftId == null) {
                        _state.update {
                            it.copy(
                                activeDraftId = created.id,
                                draftRowVersion = created.rowVersion,
                                nextChunkIndex = maxOf(it.nextChunkIndex, created.nextChunkIndex)
                            )
                        }
                        if (_state.value.transcript == next) transcriptDirty = false
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Best-effort draft auto-save; explicit actions surface errors.
                }
                return@launch
            }
            val expectedVersion = _state.value.draftRowVersion
            try {
                // Intentionally persists even empty strings so deliberate transcript clears survive reloads.
                val saved = api.updateDraft(
                    dId,
                    UpdateStoryDraftRequestDto(transcript = next, expectedRowVersion = expectedVersion)
                )
                if (currentGeneration(gen) && _state.value.activeDraftId == dId) {
                    _state.update { it.copy(draftRowVersion = saved.rowVersion) }
                    if (_state.value.transcript == next) transcriptDirty = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: ApiCallException) {
                if (err.statusCode == 409 && currentGeneration(gen) && _state.value.activeDraftId == dId) {
                    // Reload authoritative draft on cross-device conflict instead of silently clobbering edits.
                    runCatchingCancellable { api.getDraft(dId) }.onSuccess { latest ->
                        if (currentGeneration(gen) && _state.value.activeDraftId == dId) {
                            applyDraftSnapshot(latest, fillTranscriptIfBlank = true, overwriteTranscript = true)
                            transcriptDirty = false
                            _state.update { it.copy(errorMsg = err.message.ifBlank { null }) }
                        }
                    }
                }
            } catch (_: Exception) {
                // Best-effort auto-save; explicit actions surface errors.
            }
        }
    }

    // Explicit transitions flush the latest typed text before recording or parsing;
    // a pending debounce must not disappear when WRITE changes to RECORD/REVIEW.
    private suspend fun confirmedDraft(generation: Int): StoryDraftDto {
        debounceSaveJob?.cancelAndJoin()
        if (!currentGeneration(generation)) throw CancellationException("Draft changed")
        val current = _state.value
        val existing = current.activeDraftId?.let { api.getDraft(it) }
            ?: if (!transcriptDirty && current.transcript.isBlank()) api.getActiveDraft() else null
        if (!currentGeneration(generation)) throw CancellationException("Draft changed")
        if (existing == null) {
            return api.createDraft(CreateStoryDraftRequestDto(transcript = current.transcript, optedIn = true))
                .also { if (currentGeneration(generation)) transcriptDirty = false }
        }
        if (!transcriptDirty || existing.transcript == current.transcript) {
            transcriptDirty = false
            return existing
        }
        // Never silently overwrite a different revision from another session.
        if (existing.id != current.activeDraftId || existing.rowVersion != current.draftRowVersion) {
            applyDraftSnapshot(existing, fillTranscriptIfBlank = false)
            throw ApiCallException(409, "This draft changed before your edits were saved. Review your text and retry.")
        }
        return api.updateDraft(existing.id, UpdateStoryDraftRequestDto(
            transcript = current.transcript, expectedRowVersion = current.draftRowVersion
        )).also { if (currentGeneration(generation)) transcriptDirty = false }
    }

    fun onBookingChanged(booking: Boolean) {
        if (!loginCurrent()) return
        _state.update { it.copy(booking = booking) }
    }

    fun startRecording(unavailableFallbackMessage: String = "") {
        if (!loginCurrent()) return
        if (_state.value.finalizing || failedUploads.value.isNotEmpty()) return
        val gen = draftGeneration
        _state.update { it.copy(stage = StoryStage.RECORD, finalizing = true, errorMsg = null) }
        scope.launch {
            // Do not open the microphone until the server confirms draft identity.
            val draft = try {
                confirmedDraft(gen)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (currentGeneration(gen)) {
                    _state.update {
                        it.copy(
                            finalizing = false,
                            stage = StoryStage.WRITE,
                            errorMsg = err.message?.takeIf(String::isNotBlank) ?: unavailableFallbackMessage.ifBlank { null }
                        )
                    }
                }
                return@launch
            }
            if (!currentGeneration(gen)) return@launch
            applyDraftSnapshot(draft, fillTranscriptIfBlank = true, overwriteTranscript = true)
            val draftId = draft.id
            val startIndex = draft.nextChunkIndex
            _state.update { it.copy(finalizing = false) }
            audioSession.start(
                initialChunkIndex = startIndex,
                onChunk = { chunk ->
                    if (!currentGeneration(gen) || draftId != _state.value.activeDraftId) return@start
                    _state.update {
                        it.copy(
                            nextChunkIndex = maxOf(it.nextChunkIndex, chunk.chunkIndex + 1),
                            pendingUploadsCount = it.pendingUploadsCount + 1
                        )
                    }
                    val request = UploadStoryAudioChunkRequestDto(
                        chunkIndex = chunk.chunkIndex,
                        idempotencyKey = "$draftId-${chunk.chunkIndex}",
                        mimeType = chunk.mimeType,
                        audioBase64 = chunk.base64Data,
                        durationSeconds = chunk.durationSeconds,
                        overlapMs = chunk.overlapMs
                    )
                    val job = scope.launch {
                        if (!currentGeneration(gen)) return@launch
                        try {
                            val res = api.uploadChunk(draftId, request)
                            if (currentGeneration(gen) && draftId == _state.value.activeDraftId) {
                                _state.update {
                                    it.copy(
                                        transcript = if ((res.rowVersion ?: Long.MAX_VALUE) >= it.draftRowVersion) res.fullTranscript else it.transcript,
                                        draftRowVersion = maxOf(it.draftRowVersion, res.rowVersion ?: it.draftRowVersion),
                                        nextChunkIndex = maxOf(it.nextChunkIndex, res.nextChunkIndex),
                                        failedChunkIndices = it.failedChunkIndices - chunk.chunkIndex,
                                        completedChunksCount = it.completedChunksCount + if (res.replayed) 0 else 1
                                    )
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Exception) {
                            if (currentGeneration(gen) && draftId == _state.value.activeDraftId) {
                                failedUploads.update { it + (chunk.chunkIndex to request) }
                                // Prevent an unattended outage from accumulating a recording in memory.
                                audioSession.pause()
                                _state.update {
                                    val nextFailed = if (chunk.chunkIndex in it.failedChunkIndices) it.failedChunkIndices
                                    else (it.failedChunkIndices + chunk.chunkIndex).sorted()
                                    it.copy(failedChunkIndices = nextFailed, errorMsg = err.message)
                                }
                            }
                        } finally {
                            if (currentGeneration(gen)) {
                                _state.update { it.copy(pendingUploadsCount = (it.pendingUploadsCount - 1).coerceAtLeast(0)) }
                            }
                        }
                    }
                    inFlightChunkJobs.update { it + job }
                    job.invokeOnCompletion { inFlightChunkJobs.update { list -> list - job } }
                },
                onStarted = { }
            )
        }
    }

    fun pauseRecording() { if (loginCurrent()) audioSession.pause() }
    fun resumeRecording() {
        if (!loginCurrent()) return
        if (failedUploads.value.isEmpty()) audioSession.resume()
    }

    fun retryFailedChunk(chunkIndex: Int) {
        if (!loginCurrent()) return
        val dId = _state.value.activeDraftId ?: return
        val gen = draftGeneration
        if (chunkIndex !in _state.value.failedChunkIndices) return
        var acquired = false
        retryingChunks.update { cur ->
            acquired = chunkIndex !in cur
            if (acquired) cur + chunkIndex else cur
        }
        if (!acquired) return
        val retained = failedUploads.value[chunkIndex]
        _state.update { it.copy(pendingUploadsCount = it.pendingUploadsCount + 1) }
        val job = scope.launch {
            try {
                val res = if (retained != null) api.uploadChunk(dId, retained) else api.retryChunk(dId, chunkIndex)
                if (currentGeneration(gen) && dId == _state.value.activeDraftId) {
                    failedUploads.update { it - chunkIndex }
                    _state.update {
                        val nextFailed = it.failedChunkIndices - chunkIndex
                        it.copy(
                            transcript = if ((res.rowVersion ?: Long.MAX_VALUE) >= it.draftRowVersion) res.fullTranscript else it.transcript,
                            draftRowVersion = maxOf(it.draftRowVersion, res.rowVersion ?: it.draftRowVersion),
                            nextChunkIndex = maxOf(it.nextChunkIndex, res.nextChunkIndex),
                            failedChunkIndices = nextFailed,
                            completedChunksCount = it.completedChunksCount + if (res.replayed) 0 else 1,
                            stalePendingChunksCount = if (retained == null) (it.stalePendingChunksCount - 1).coerceAtLeast(0) else it.stalePendingChunksCount,
                            errorMsg = if (nextFailed.isEmpty()) null else it.errorMsg
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (currentGeneration(gen) && dId == _state.value.activeDraftId) {
                    _state.update { it.copy(errorMsg = err.message) }
                }
            } finally {
                if (currentGeneration(gen)) {
                    retryingChunks.update { it - chunkIndex }
                    _state.update { it.copy(pendingUploadsCount = (it.pendingUploadsCount - 1).coerceAtLeast(0)) }
                }
            }
        }
        inFlightChunkJobs.update { it + job }
        job.invokeOnCompletion { inFlightChunkJobs.update { list -> list - job } }
    }

    // Stop releases the microphone but keeps the transcript open for review.
    fun stopRecording() {
        if (!loginCurrent()) return
        if (_state.value.finalizing || audioSession.state.value !in
            listOf(StoryRecordingState.RECORDING, StoryRecordingState.PAUSED)
        ) return
        val gen = draftGeneration
        _state.update { it.copy(finalizing = true) }
        audioSession.finish {
            if (currentGeneration(gen)) _state.update { it.copy(finalizing = false) }
        }
    }

    fun finishRecording(allowPartial: Boolean = false) {
        if (!loginCurrent()) return
        if (_state.value.finalizing) return
        val gen = draftGeneration
        val dId = _state.value.activeDraftId
        _state.update { it.copy(finalizing = true, errorMsg = null) }
        val send: () -> Unit = {
            scope.launch {
                // Always await ALL in-flight chunk uploads before finalizing or leaving RECORD.
                inFlightChunkJobs.value.joinAll()
                if (!currentGeneration(gen)) {
                    return@launch
                }
                val current = _state.value
                val hasBlockingIssues = current.failedChunkIndices.isNotEmpty() || current.stalePendingChunksCount > 0
                if (hasBlockingIssues && !allowPartial) {
                    _state.update { it.copy(finalizing = false) }
                    return@launch
                }
                if (dId == null || dId != current.activeDraftId) {
                    _state.update { it.copy(finalizing = false, stage = StoryStage.WRITE) }
                    return@launch
                }
                try {
                    val finalized = api.finalizeDraft(dId, allowPartial = allowPartial)
                    if (currentGeneration(gen) && dId == _state.value.activeDraftId) {
                        // Explicit partial acceptance is the only path that drops unsent audio.
                        if (allowPartial) failedUploads.value = emptyMap()
                        applyDraftSnapshot(finalized, fillTranscriptIfBlank = true, overwriteTranscript = true)
                        _state.update {
                            it.copy(
                                allowPartialDraft = allowPartial,
                                errorMsg = null,
                                finalizing = false,
                                stage = StoryStage.WRITE
                            )
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Exception) {
                    if (currentGeneration(gen)) {
                        // Stay on RECORD — never transition to editing after failed finalization.
                        _state.update { it.copy(finalizing = false, errorMsg = err.message) }
                    }
                }
            }
        }
        // A stopped browser recorder will never call a second finish callback.
        if (audioSession.state.value == StoryRecordingState.STOPPED) send() else audioSession.finish(send)
    }

    fun proceedWithPartialDraft() {
        if (!loginCurrent()) return
        finishRecording(allowPartial = true)
    }

    fun discardRecording() {
        val id = _state.value.activeDraftId
        audioSession.discard()
        resetSessionState()
        if (id != null) scope.launch { runCatchingCancellable { api.deleteDraft(id) } }
    }

    fun pasteInstead() {
        val current = _state.value
        val hasIssues = current.failedChunkIndices.isNotEmpty() || current.stalePendingChunksCount > 0
        if (!current.finalizing && current.pendingUploadsCount == 0 && !hasIssues) {
            audioSession.pause()
            _state.update { it.copy(stage = StoryStage.WRITE) }
        }
    }

    fun resumeDraft() {
        if (!loginCurrent()) return
        val id = _state.value.activeDraftId ?: return
        val gen = draftGeneration
        scope.launch {
            runCatchingCancellable { api.getDraft(id) }.onSuccess { draft ->
                if (currentGeneration(gen)) {
                    applyDraftSnapshot(draft, fillTranscriptIfBlank = true, overwriteTranscript = true)
                    transcriptDirty = false
                }
            }
        }
    }

    fun discardDraft() {
        if (!loginCurrent()) return
        val id = _state.value.activeDraftId
        resetSessionState()
        if (id != null) scope.launch { runCatchingCancellable { api.deleteDraft(id) } }
    }

    fun reconstruct() {
        if (!loginCurrent()) return
        val current = _state.value
        if (current.transcript.isBlank()) return
        parseJob?.cancel()
        val gen = draftGeneration
        _state.update { it.copy(errorMsg = null, processingKey = UiTextStory.STAGE_READING) }
        parseJob = scope.launch {
            try {
                val draft = if (transcriptDirty || current.activeDraftId == null) confirmedDraft(gen)
                    else api.getDraft(current.activeDraftId)
                if (!currentGeneration(gen)) return@launch
                applyDraftSnapshot(draft, fillTranscriptIfBlank = false)
                if (draft.transcript != current.transcript) {
                    transcriptDirty = true
                    throw ApiCallException(409, "This draft changed before reconstruction. Review your text and retry.")
                }
                val res = api.parse(
                    StoryParseRequestDto(
                        text = current.transcript,
                        optedIn = true,
                        booking = current.booking,
                        draftId = draft.id,
                        allowPartialDraft = current.allowPartialDraft
                    )
                )
                if (currentGeneration(gen)) {
                    recomputeJob?.cancel()
                    reviewRevision.invalidate()
                    _state.update {
                        it.copy(
                            reconstruction = res,
                            resolvedFlightRoutes = emptyMap(),
                            commitOpId = Uuid.random().toString(),
                            skippedQuestions = emptySet(),
                            rejectedSuggestions = emptySet(),
                            justTheTownKeys = emptySet(),
                            clearedOriginKeys = emptySet(),
                            answeredBirthYear = null,
                            answeredBase = null,
                            recomputing = false,
                            recomputeError = null,
                            saveError = null,
                            stage = StoryStage.REVIEW
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (currentGeneration(gen)) {
                    _state.update { it.copy(errorMsg = err.message) }
                }
            } finally {
                if (currentGeneration(gen)) {
                    _state.update { it.copy(processingKey = null) }
                }
            }
        }
    }

    fun cancelProcessing() {
        parseJob?.cancel()
        _state.update { it.copy(processingKey = null) }
    }

    fun editTranscript() {
        if (_state.value.saving) return
        recomputeJob?.cancel()
        reviewRevision.invalidate()
        _state.update { it.copy(stage = StoryStage.WRITE, recomputing = false, recomputeError = null, showSuggestions = false) }
    }

    // ---- Authoritative Review Edits ----

    fun toggleJourneyIncluded(jKey: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val wasIncluded = current.journeys.firstOrNull { it.clientKey == jKey }?.included == true
        val updated = current.copy(
            journeys = current.journeys.map { if (it.clientKey == jKey) it.copy(included = !it.included) else it },
            suggestions = if (wasIncluded) current.suggestions.filterNot { it.journeyClientKey == jKey } else current.suggestions
        )
        _state.update { it.copy(reconstruction = updated) }
        recompute(updated)
    }

    /** Null identifies the standalone list, never a fabricated journey key. */
    private fun reviewVisits(current: StoryReconstructionDto, jKey: String?): List<StoryVisitDraftDto> =
        if (jKey == null) current.standaloneVisits else current.journeys.firstOrNull { it.clientKey == jKey }?.visits.orEmpty()

    private fun mapReviewVisits(
        current: StoryReconstructionDto,
        jKey: String?,
        transform: (StoryVisitDraftDto) -> StoryVisitDraftDto
    ): StoryReconstructionDto = if (jKey == null) {
        current.copy(standaloneVisits = current.standaloneVisits.map(transform))
    } else {
        current.copy(journeys = current.journeys.map { journey ->
            if (journey.clientKey == jKey) journey.copy(visits = journey.visits.map(transform)) else journey
        })
    }

    fun toggleVisitIncluded(jKey: String?, vKey: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val original = reviewVisits(current, jKey).firstOrNull { it.clientKey == vKey } ?: return
        val updated = mapReviewVisits(current, jKey) {
            if (it.clientKey == vKey) it.copy(included = !it.included) else it
        }.copy(suggestions = if (original.included) {
            current.suggestions.filterNot { it.journeyClientKey == jKey && it.visitClientKey == vKey }
        } else current.suggestions)
        _state.update { it.copy(reconstruction = updated) }
        recompute(updated)
    }

    fun toggleJustTheTown(jKey: String?, vKey: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val original = reviewVisits(current, jKey).firstOrNull { it.clientKey == vKey } ?: return
        val next = if (original.justTheTown) _state.value.justTheTownKeys - vKey else _state.value.justTheTownKeys + vKey
        val updated = mapReviewVisits(current, jKey) {
            if (it.clientKey == vKey) it.copy(justTheTown = !it.justTheTown) else it
        }
        _state.update { it.copy(justTheTownKeys = next, reconstruction = updated) }
        recompute(updated, nextTownKeys = next)
    }

    fun pickCandidate(jKey: String?, vKey: String, cand: StoryCandidatePlaceDto) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        if (reviewVisits(current, jKey).none { it.clientKey == vKey }) return
        val nextTownKeys = _state.value.justTheTownKeys - vKey
        val updated = mapReviewVisits(current, jKey) { v ->
            if (v.clientKey == vKey) v.copy(
                geoEntityId = cand.geoEntityId,
                displayName = cand.displayName,
                entityType = cand.entityType,
                countryName = cand.countryName,
                countryCode = cand.countryCode,
                flagEmoji = cand.flagEmoji,
                isVisibleCity = cand.isVisibleCity,
                latitude = cand.latitude,
                longitude = cand.longitude,
                artSlug = cand.artSlug,
                mappedFromCityId = null,
                mappedFromCityName = null,
                justTheTown = false,
                needsResolution = false,
                countrySideIds = emptyList(),
                provenanceNote = null
            ) else v
        }
        _state.update { it.copy(reconstruction = updated, justTheTownKeys = nextTownKeys) }
        recompute(updated, nextTownKeys = nextTownKeys)
    }

    fun updateJourney(jKey: String, payload: JourneyEditPayload) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val nextCleared = if (payload.clearOrigin) _state.value.clearedOriginKeys + jKey else _state.value.clearedOriginKeys - jKey
        val updated = current.copy(journeys = current.journeys.map { j ->
            if (j.clientKey == jKey) {
                val originChanged = payload.originLabel != j.originLabel
                val returnChanged = payload.returnLabel != j.returnLabel
                val rankById = if (payload.orderMode == "ORDERED") {
                    payload.orderedVisitIds.withIndex().associate { (i, id) -> id to (i + 1) }
                } else emptyMap()
                val reorderedVisits = j.visits.map { v ->
                    when (payload.orderMode) {
                        "ORDERED" -> v.copy(orderRank = rankById[v.clientKey])
                        "UNORDERED" -> v.copy(orderRank = null)
                        else -> v
                    }
                }.let { list ->
                    if (payload.orderMode == "ORDERED") list.sortedBy { it.orderRank ?: Int.MAX_VALUE } else list
                }
                j.copy(
                    title = payload.title,
                    orderMode = payload.orderMode,
                    time = payload.time,
                    originLabel = if (payload.clearOrigin) null else payload.originLabel,
                    originGeoEntityId = if (payload.clearOrigin || originChanged) null else j.originGeoEntityId,
                    originLatitude = if (payload.clearOrigin || originChanged) null else j.originLatitude,
                    originLongitude = if (payload.clearOrigin || originChanged) null else j.originLongitude,
                    originSource = when {
                        payload.clearOrigin -> "UNKNOWN"
                        originChanged -> "EXPLICIT"
                        else -> j.originSource
                    },
                    originReason = if (payload.clearOrigin || originChanged) null else j.originReason,
                    originClearedByUser = payload.clearOrigin,
                    returnLabel = if (payload.clearReturn) null else payload.returnLabel,
                    returnGeoEntityId = if (payload.clearReturn || returnChanged) null else j.returnGeoEntityId,
                    returnLatitude = if (payload.clearReturn || returnChanged) null else j.returnLatitude,
                    returnLongitude = if (payload.clearReturn || returnChanged) null else j.returnLongitude,
                    returnSource = when {
                        payload.clearReturn -> "UNKNOWN"
                        returnChanged -> "EXPLICIT"
                        else -> j.returnSource
                    },
                    notes = if (payload.clearNotes) null else payload.notes,
                    legs = payload.legs,
                    visits = reorderedVisits
                )
            } else j
        })
        _state.update { it.copy(clearedOriginKeys = nextCleared, reconstruction = updated) }
        recompute(updated, nextClearedOrigins = nextCleared)
    }

    fun updateVisit(jKey: String?, updatedVisit: StoryVisitDraftDto) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        if (reviewVisits(current, jKey).none { it.clientKey == updatedVisit.clientKey }) return
        val updated = mapReviewVisits(current, jKey) {
            // Inline editor owns only time and notes; do not restore an outdated
            // inclusion, candidate, or city-equivalent decision while it was open.
            if (it.clientKey == updatedVisit.clientKey) it.copy(time = updatedVisit.time, notes = updatedVisit.notes) else it
        }
        _state.update { it.copy(reconstruction = updated) }
        recompute(updated)
    }

    fun toggleFlightIncluded(jKey: String?, fKey: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val flights = if (jKey == null) current.standaloneFlights else current.journeys.firstOrNull { it.clientKey == jKey }?.flights.orEmpty()
        if (flights.none { it.clientKey == fKey }) return
        val resolved = _state.value.resolvedFlightRoutes
        val route = resolved[fKey]
        if (route != null && jKey == route.journeyClientKey) {
            // Removing a manual replacement reopens the specific missing segment.
            val next = current.copy(
                standaloneFlights = current.standaloneFlights.filterNot { it.clientKey == fKey },
                journeys = current.journeys.map { journey ->
                    if (journey.clientKey == jKey) journey.copy(flights = flights.filterNot { it.clientKey == fKey })
                    else journey
                },
                missingFlights = current.missingFlights + route
            )
            _state.update { it.copy(reconstruction = next, resolvedFlightRoutes = resolved - fKey) }
            recompute(next)
            return
        }
        val updatedFlights = flights.map { if (it.clientKey == fKey) it.copy(included = !it.included) else it }
        val updated = if (jKey == null) current.copy(standaloneFlights = updatedFlights) else current.copy(
            journeys = current.journeys.map { if (it.clientKey == jKey) it.copy(flights = updatedFlights) else it }
        )
        _state.update { it.copy(reconstruction = updated) }
        recompute(updated)
    }

    fun toggleMissingFlight(key: String) {
        val snapshot = _state.value
        val current = snapshot.reconstruction ?: return
        if (!loginCurrent() || snapshot.saving || snapshot.recomputing) return
        val next = current.copy(missingFlights = current.missingFlights.map {
            if (it.clientKey == key) it.copy(skipped = !it.skipped) else it
        })
        _state.update { it.copy(reconstruction = next, saveError = null) }
        recompute(next)
    }

    fun addFlight(flight: StoryFlightDraftDto, missing: StoryMissingFlightDto?) {
        val snapshot = _state.value
        val current = snapshot.reconstruction ?: return
        if (!loginCurrent() || snapshot.saving || snapshot.recomputing) return
        val original = if (missing == null) null else {
            current.visibleMissingFlights().singleOrNull { it.clientKey == missing.clientKey && !it.skipped } ?: return
        }
        if (flight.originAirportId == null || flight.destinationAirportId == null ||
            flight.originAirportId == flight.destinationAirportId || flight.departureDate == null || flight.invalidFlightDate) return
        val key = "sf-${Uuid.random()}"
        val next = current.withAddedFlight(
            flight.copy(clientKey = key, needsPassengerConfirmation = snapshot.booking, included = true), original
        )
        _state.update {
            it.copy(
                reconstruction = next, saveError = null,
                resolvedFlightRoutes = if (original == null) it.resolvedFlightRoutes else it.resolvedFlightRoutes + (key to original)
            )
        }
        recompute(next)
    }

    fun updateFlight(jKey: String?, updated: StoryFlightDraftDto) {
        val current = _state.value.reconstruction?.takeUnless { _state.value.saving } ?: return
        fun List<StoryFlightDraftDto>.replaced() = map { if (it.clientKey == updated.clientKey) updated else it }
        val next = if (jKey == null) current.copy(standaloneFlights = current.standaloneFlights.replaced()) else current.copy(
            journeys = current.journeys.map { if (it.clientKey == jKey) it.copy(flights = it.flights.replaced()) else it }
        )
        _state.update { it.copy(reconstruction = next, saveError = null) }
        recompute(next)
    }

    fun removeAssumption(key: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val removed = current.assumptions.firstOrNull { it.assumptionKey == key }
        val jKey = removed?.journeyClientKey
        val nextCleared = if (jKey != null) _state.value.clearedOriginKeys + jKey else _state.value.clearedOriginKeys
        val updatedJourneys = if (jKey != null) {
            current.journeys.map { j ->
                if (j.clientKey == jKey) j.copy(
                    originGeoEntityId = null,
                    originLabel = null,
                    originLatitude = null,
                    originLongitude = null,
                    originSource = "UNKNOWN",
                    originReason = null,
                    originClearedByUser = true,
                    legs = j.legs.map { leg ->
                        if (leg.direction == "OUTBOUND" && (leg.originInferred || leg.originSource in setOf("INFERRED_BASE", "SAVED_BASE"))) {
                            leg.copy(
                                originGeoEntityId = null,
                                originLabel = null,
                                originInferred = false,
                                originSource = "UNKNOWN",
                                originReason = null
                            )
                        } else leg
                    }
                ) else j
            }
        } else current.journeys
        val updated = current.copy(
            journeys = updatedJourneys,
            assumptions = current.assumptions.filterNot { it.assumptionKey == key }
        )
        _state.update { it.copy(clearedOriginKeys = nextCleared, reconstruction = updated) }
        recompute(updated, nextClearedOrigins = nextCleared)
    }

    fun acceptBirthYear(year: Int) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        _state.update { it.copy(answeredBirthYear = year) }
        recompute(current, birthYear = year)
    }

    fun acceptTravelBase(place: PlaceDto) {
        if (_state.value.saving || place.lifecycleStatus != "ACTIVE" ||
            place.entityType !in setOf("CITY", "TERRITORIAL_UNIT")) return
        val current = _state.value.reconstruction ?: return
        _state.update { it.copy(answeredBase = place) }
        recompute(current)
    }

    fun skipQuestion(key: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val nextSkipped = _state.value.skippedQuestions + key
        val updated = current.copy(followUpQuestions = current.followUpQuestions.filterNot { q -> q.questionKey == key })
        _state.update { it.copy(skippedQuestions = nextSkipped, reconstruction = updated) }
        recompute(updated, nextSkipped = nextSkipped)
    }

    fun setShowSuggestions(show: Boolean) {
        if (show && _state.value.saving) return
        _state.update { it.copy(showSuggestions = show) }
    }

    fun toggleSuggestion(key: String) {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val updated = current.suggestions.map { s ->
            if (s.suggestionKey == key) {
                val nextSel = !(s.selected && !s.rejected)
                s.copy(selected = nextSel, rejected = !nextSel)
            } else s
        }
        val nextRejected = updated.filter { s -> s.rejected }.map { s -> s.suggestionKey }.toSet()
        val edited = current.copy(suggestions = updated)
        _state.update { it.copy(rejectedSuggestions = nextRejected, reconstruction = edited) }
        recompute(edited, nextRejected = nextRejected)
    }

    fun acceptAllSuggestions() {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val edited = current.copy(suggestions = current.suggestions.map { s -> s.copy(selected = true, rejected = false) })
        _state.update { it.copy(rejectedSuggestions = emptySet(), reconstruction = edited) }
        recompute(edited, nextRejected = emptySet())
    }

    fun clearAllSuggestions() {
        if (_state.value.saving) return
        val current = _state.value.reconstruction ?: return
        val nextRejected = current.suggestions.map { s -> s.suggestionKey }.toSet()
        val edited = current.copy(suggestions = current.suggestions.map { s -> s.copy(selected = false, rejected = true) })
        _state.update { it.copy(rejectedSuggestions = nextRejected, reconstruction = edited) }
        recompute(edited, nextRejected = nextRejected)
    }

    fun setPassengerMatches(matches: Boolean) {
        if (_state.value.saving) return
        _state.update { it.copy(passengerMatches = matches) }
    }

    fun retryRecompute() {
        val current = _state.value.reconstruction ?: return
        if (_state.value.saving) return
        recompute(current)
    }

    fun commit() {
        if (!loginCurrent()) return
        val snapshot = _state.value
        val current = snapshot.reconstruction ?: return
        if (snapshot.saving || !reviewRevision.canSave || current.hasUnresolvedSelectedVisit() ||
            current.hasMissingFlight() || current.hasPendingAirportChoice() || current.hasInvalidFlightDate() ||
            (current.standaloneFlights + current.journeys.filter { it.included }.flatMap { it.flights }).any { it.included && it.needsTimes }
        ) return
        _state.update { it.copy(saving = true, saveError = null) }
        val gen = draftGeneration
        scope.launch {
            if (!currentGeneration(gen)) return@launch
            try {
                val res = withTimeoutOrNull(saveTimeoutMs) {
                    api.commit(
                        StoryCommitRequestDto(
                            operationId = snapshot.commitOpId,
                            draftId = current.draftId ?: snapshot.activeDraftId,
                            journeys = current.journeys,
                            standaloneVisits = current.standaloneVisits,
                            standaloneFlights = current.standaloneFlights,
                            acceptedSuggestions = current.suggestions.filter { it.selected && !it.rejected },
                            passengerNameMatches = snapshot.passengerMatches
                        )
                    )
                } ?: throw ApiCallException(408, "") // Preserve edits and the idempotent operation ID for retry.
                if (currentGeneration(gen)) {
                    _state.update { it.copy(commitReveal = res, activeDraftId = null, saving = false) }
                    onSavedRefresh()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (currentGeneration(gen)) {
                    val transient = err is ApiCallException && (err.statusCode == 0 || err.statusCode == 408 || err.statusCode >= 500)
                    _state.update { it.copy(saveError = storySaveError(err, transient), saving = false) }
                }
            } finally {
                if (currentGeneration(gen)) _state.update { it.copy(saving = false) }
            }
        }
    }

    fun dismissRevealForNextStory() {
        resetSessionState()
    }

    fun clearReveal() {
        _state.update { it.copy(commitReveal = null) }
    }

    fun clearForAccountSwitch() {
        audioSession.clearForAccountSwitch()
        resetSessionState()
    }

    fun dispose() {
        resetSessionState(resetUi = false)
        audioSession.clearForAccountSwitch()
    }

    private fun resetSessionState(resetUi: Boolean = true) {
        draftGeneration++
        transcriptDirty = false
        debounceSaveJob?.cancel()
        parseJob?.cancel()
        recomputeJob?.cancel()
        reviewRevision.invalidate()
        inFlightChunkJobs.getAndUpdate { emptyList() }.forEach { it.cancel() }
        failedUploads.value = emptyMap()
        retryingChunks.value = emptySet()
        if (resetUi) {
            _state.update {
                StorySessionUiState(
                    stage = StoryStage.WRITE,
                    aiAvailable = it.aiAvailable,
                    commitOpId = Uuid.random().toString()
                )
            }
        }
    }

    private fun recompute(
        current: StoryReconstructionDto,
        birthYear: Int? = _state.value.answeredBirthYear,
        base: PlaceDto? = _state.value.answeredBase,
        nextSkipped: Set<String> = _state.value.skippedQuestions,
        nextRejected: Set<String> = _state.value.rejectedSuggestions,
        nextTownKeys: Set<String> = _state.value.justTheTownKeys,
        nextClearedOrigins: Set<String> = _state.value.clearedOriginKeys
    ) {
        recomputeJob?.cancel()
        val gen = draftGeneration
        val fallbackDraftId = current.draftId ?: _state.value.activeDraftId
        val token = reviewRevision.begin()
        _state.update { it.copy(recomputing = reviewRevision.pending, recomputeError = reviewRevision.error) }
        recomputeJob = scope.launch {
            try {
                val updated = api.recompute(
                    StoryRecomputeRequestDto(
                        journeys = current.journeys,
                        suggestions = current.suggestions,
                        birthYear = birthYear,
                        overrideBaseGeoEntityId = base?.geoEntityId,
                        overrideBaseLabel = base?.name,
                        skippedQuestionKeys = nextSkipped.toList(),
                        rejectedSuggestionKeys = nextRejected.toList(),
                        justTheTownKeys = nextTownKeys.toList(),
                        clearedOriginJourneyKeys = nextClearedOrigins.toList(),
                        draftId = fallbackDraftId,
                        standaloneVisits = current.standaloneVisits,
                        standaloneFlights = current.standaloneFlights,
                        suppressedMentions = current.suppressedMentions,
                        unresolvedMentions = current.unresolvedMentions,
                        missingFlights = current.missingFlights
                    )
                )
                if (currentGeneration(gen) && reviewRevision.succeed(token)) {
                    _state.update {
                        it.copy(
                            reconstruction = updated,
                            recomputing = reviewRevision.pending,
                            recomputeError = reviewRevision.error
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (currentGeneration(gen) && reviewRevision.fail(token, err.message.orEmpty())) {
                    _state.update {
                        it.copy(
                            recomputing = reviewRevision.pending,
                            recomputeError = reviewRevision.error
                        )
                    }
                }
            }
        }
    }

    private fun applyDraftSnapshot(
        draft: StoryDraftDto,
        fillTranscriptIfBlank: Boolean,
        overwriteTranscript: Boolean = false
    ) {
        _state.update {
            it.copy(
                activeDraftId = draft.id,
                draftRowVersion = draft.rowVersion,
                nextChunkIndex = maxOf(it.nextChunkIndex, draft.nextChunkIndex),
                completedChunksCount = draft.completedChunksCount,
                stalePendingChunksCount = draft.stalePendingChunksCount,
                failedChunkIndices = (draft.failedChunkIndices + failedUploads.value.keys).distinct().sorted(),
                transcript = when {
                    overwriteTranscript -> draft.transcript
                    fillTranscriptIfBlank && it.transcript.isBlank() -> draft.transcript
                    else -> it.transcript
                }
            )
        }
    }
}
