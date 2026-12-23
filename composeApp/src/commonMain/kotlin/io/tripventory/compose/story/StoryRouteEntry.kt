package io.tripventory.compose.story

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.imports.WorldRevealModal
import io.tripventory.compose.platform.createPlatformStoryAudioSession
import io.tripventory.compose.platform.platformStoryAudioSupported
import io.tripventory.shared.api.CreateStoryDraftRequestDto
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.StoryParseRequestDto
import io.tripventory.shared.api.StoryRecomputeRequestDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.api.UpdateStoryDraftRequestDto
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private enum class StoryStage { WRITE, RECORD, REVIEW }

/**
 * Cohesive route host for `AppRoute.TravelStory` and `AppRoute.JourneyDetail`, with:
 * - Draft generation token guarding against stale chunk uploads after discard/account switch.
 * - Tracked chunk upload `Job`s awaited on Finish before calling server `finalizeDraft`.
 * - Persisted `nextChunkIndex` passed to resumed platform recording sessions.
 * - A versioned review gate rejects stale recomputations and blocks premature saves.
 * - Debounced auto-save of transcript edits into the encrypted temporary draft.
 * - Authoritative origin clearing, visit removal invalidation, and candidate re-resolution.
 */
@OptIn(ExperimentalUuidApi::class)
@Composable
internal fun StoryRouteEntry(
    route: AppRoute,
    storyApi: StoryApi,
    onNavigate: (AppRoute) -> Unit,
    onSavedRefresh: () -> Unit
) {
    when (route) {
        is AppRoute.TravelStory -> TravelStoryFlow(
            initialDraftId = route.draftId,
            startVoice = route.startVoice,
            api = storyApi,
            onNavigate = onNavigate,
            onSavedRefresh = onSavedRefresh
        )
        is AppRoute.JourneyDetail -> SavedJourneyFlow(
            journeyId = route.journeyId,
            api = storyApi,
            onBack = { onNavigate(AppRoute.RoadTrips) },
            onOpenEntity = { entityId -> onNavigate(AppRoute.EntityCard(entityId)) },
            onDeleted = {
                onSavedRefresh()
                onNavigate(AppRoute.RoadTrips)
            }
        )
        else -> Unit
    }
}

@OptIn(ExperimentalUuidApi::class)
@Composable
private fun TravelStoryFlow(
    initialDraftId: String?,
    startVoice: Boolean,
    api: StoryApi,
    onNavigate: (AppRoute) -> Unit,
    onSavedRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current
    val audioSession = remember { createPlatformStoryAudioSession() }
    val recState by audioSession.state.collectAsState()
    val elapsed by audioSession.elapsedSeconds.collectAsState()
    val amplitude by audioSession.amplitude.collectAsState()
    val recError by audioSession.error.collectAsState()
    val bgNotice by audioSession.backgroundNotice.collectAsState()

    var stage by remember { mutableStateOf(if (startVoice && platformStoryAudioSupported()) StoryStage.RECORD else StoryStage.WRITE) }
    var transcript by remember { mutableStateOf("") }
    var booking by remember { mutableStateOf(false) }
    var aiAvailable by remember { mutableStateOf(true) }
    var activeDraftId by remember { mutableStateOf(initialDraftId) }
    var draftGeneration by remember { mutableIntStateOf(0) }
    var nextChunkIndex by remember { mutableIntStateOf(0) }
    var completedChunksCount by remember { mutableIntStateOf(0) }
    var pendingUploadsCount by remember { mutableIntStateOf(0) }
    var failedChunkIndices by remember { mutableStateOf(emptyList<Int>()) }
    var finalizing by remember { mutableStateOf(false) }
    val inFlightChunkJobs = remember { mutableStateListOf<Job>() }

    var processingKey by remember { mutableStateOf<String?>(null) }
    var parseJob by remember { mutableStateOf<Job?>(null) }
    var recomputeJob by remember { mutableStateOf<Job?>(null) }
    val reviewRevision = remember { StoryReviewRevision() }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var reconstruction by remember { mutableStateOf<StoryReconstructionDto?>(null) }
    var showSuggestions by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var commitOpId by remember { mutableStateOf(Uuid.random().toString()) }
    var passengerMatches by remember { mutableStateOf<Boolean?>(null) }
    var commitReveal by remember { mutableStateOf<StoryCommitResponseDto?>(null) }

    var skippedQuestions by remember { mutableStateOf(emptySet<String>()) }
    var rejectedSuggestions by remember { mutableStateOf(emptySet<String>()) }
    var justTheTownKeys by remember { mutableStateOf(emptySet<String>()) }
    var clearedOriginKeys by remember { mutableStateOf(emptySet<String>()) }
    var answeredBirthYear by remember { mutableStateOf<Int?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            draftGeneration++
            inFlightChunkJobs.forEach { it.cancel() }
            inFlightChunkJobs.clear()
            reviewRevision.invalidate()
            recomputeJob?.cancel()
            parseJob?.cancel()
            audioSession.clearForAccountSwitch()
        }
    }

    LaunchedEffect(api) {
        runCatching { api.status() }.onSuccess { aiAvailable = it.available }
        val existing = if (activeDraftId != null) {
            runCatching { api.getDraft(activeDraftId!!) }.getOrNull()
        } else {
            runCatching { api.getActiveDraft() }.getOrNull()
        }
        if (existing != null && stage == StoryStage.WRITE && !finalizing) {
            activeDraftId = existing.id
            nextChunkIndex = existing.nextChunkIndex
            completedChunksCount = existing.completedChunksCount
            failedChunkIndices = existing.failedChunkIndices
        }
    }

    // Debounced draft auto-save while editing text so long stories survive navigation/interruption.
    LaunchedEffect(transcript, stage, activeDraftId) {
        val dId = activeDraftId ?: return@LaunchedEffect
        if (stage != StoryStage.WRITE || transcript.isBlank()) return@LaunchedEffect
        val gen = draftGeneration
        delay(1200L)
        if (gen == draftGeneration && dId == activeDraftId) {
            runCatching { api.updateDraft(dId, UpdateStoryDraftRequestDto(transcript)) }
        }
    }

    fun handleRetryFailedChunk(chunkIndex: Int) {
        val dId = activeDraftId ?: return
        val gen = draftGeneration
        pendingUploadsCount++
        val job = scope.launch {
            runCatching { api.retryChunk(dId, chunkIndex) }
                .onSuccess { res ->
                    if (gen == draftGeneration && dId == activeDraftId) {
                        transcript = res.fullTranscript
                        nextChunkIndex = maxOf(nextChunkIndex, res.nextChunkIndex)
                        failedChunkIndices = failedChunkIndices - chunkIndex
                        if (failedChunkIndices.isEmpty()) errorMsg = null
                        completedChunksCount++
                    }
                }
                .onFailure { err ->
                    if (gen == draftGeneration && dId == activeDraftId) {
                        errorMsg = err.message
                    }
                }
            if (gen == draftGeneration) {
                pendingUploadsCount = (pendingUploadsCount - 1).coerceAtLeast(0)
            }
        }
        inFlightChunkJobs.add(job)
        job.invokeOnCompletion { inFlightChunkJobs.remove(job) }
    }

    fun startRecordingSession() {
        if (finalizing) return
        stage = StoryStage.RECORD
        finalizing = true
        errorMsg = null
        val gen = draftGeneration
        scope.launch {
            // No microphone until the server confirms the draft identity. A failed
            // request must never leave the user recording into an unsavable session.
            val draft = try {
                val id = activeDraftId
                if (id != null) api.getDraft(id)
                else (if (transcript.isBlank()) api.getActiveDraft() else null)
                    ?: api.createDraft(CreateStoryDraftRequestDto(transcript = transcript, optedIn = true))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (gen == draftGeneration) {
                    finalizing = false
                    stage = StoryStage.WRITE
                    errorMsg = err.message ?: strings.text(UiTextStory.INPUT_AI_UNAVAILABLE)
                }
                return@launch
            }
            if (gen != draftGeneration) return@launch
            val draftId = draft.id
            activeDraftId = draft.id
            nextChunkIndex = draft.nextChunkIndex
            completedChunksCount = draft.completedChunksCount
            failedChunkIndices = draft.failedChunkIndices
            if (transcript.isBlank()) transcript = draft.transcript
            finalizing = false
            audioSession.start(
                initialChunkIndex = nextChunkIndex,
                onChunk = { chunk ->
                    if (gen == draftGeneration && draftId == activeDraftId) {
                        nextChunkIndex = maxOf(nextChunkIndex, chunk.chunkIndex + 1)
                        pendingUploadsCount++
                        val job = scope.launch {
                            runCatching {
                                api.uploadChunk(
                                    draftId,
                                    UploadStoryAudioChunkRequestDto(
                                        chunkIndex = chunk.chunkIndex,
                                        idempotencyKey = "$draftId-${chunk.chunkIndex}",
                                        mimeType = chunk.mimeType,
                                        audioBase64 = chunk.base64Data,
                                        durationSeconds = chunk.durationSeconds,
                                        overlapMs = chunk.overlapMs
                                    )
                                )
                            }.onSuccess { res ->
                                if (gen == draftGeneration && draftId == activeDraftId) {
                                    transcript = res.fullTranscript
                                    nextChunkIndex = maxOf(nextChunkIndex, res.nextChunkIndex)
                                    failedChunkIndices = failedChunkIndices - chunk.chunkIndex
                                    completedChunksCount++
                                }
                            }.onFailure { err ->
                                if (gen == draftGeneration && draftId == activeDraftId) {
                                    if (chunk.chunkIndex !in failedChunkIndices) {
                                        failedChunkIndices = (failedChunkIndices + chunk.chunkIndex).sorted()
                                    }
                                    errorMsg = err.message
                                }
                            }
                            if (gen == draftGeneration) {
                                pendingUploadsCount = (pendingUploadsCount - 1).coerceAtLeast(0)
                            }
                        }
                        inFlightChunkJobs.add(job)
                        job.invokeOnCompletion { inFlightChunkJobs.remove(job) }
                    }
                },
                onStarted = { }
            )
        }
    }

    LaunchedEffect(startVoice) {
        if (startVoice && platformStoryAudioSupported()) {
            startRecordingSession()
        }
    }

    fun runReconstruct() {
        if (transcript.isBlank()) return
        errorMsg = null
        processingKey = UiTextStory.STAGE_READING
        parseJob?.cancel()
        val gen = draftGeneration
        parseJob = scope.launch {
            runCatching {
                api.parse(StoryParseRequestDto(text = transcript, optedIn = true, booking = booking, draftId = activeDraftId))
            }.onSuccess { res ->
                if (gen == draftGeneration) {
                    reconstruction = res
                    commitOpId = Uuid.random().toString()
                    skippedQuestions = emptySet()
                    rejectedSuggestions = emptySet()
                    justTheTownKeys = emptySet()
                    clearedOriginKeys = emptySet()
                    answeredBirthYear = null
                    stage = StoryStage.REVIEW
                }
            }.onFailure { err ->
                if (gen == draftGeneration) errorMsg = err.message
            }
            if (gen == draftGeneration) processingKey = null
        }
    }

    fun recompute(
        current: StoryReconstructionDto,
        birthYear: Int? = answeredBirthYear,
        nextSkipped: Set<String> = skippedQuestions,
        nextRejected: Set<String> = rejectedSuggestions,
        nextTownKeys: Set<String> = justTheTownKeys,
        nextClearedOrigins: Set<String> = clearedOriginKeys
    ) {
        if (saving || stage != StoryStage.REVIEW) return
        val seq = reviewRevision.begin()
        recomputeJob?.cancel()
        recomputeJob = scope.launch {
            try {
                val updated = api.recompute(
                    StoryRecomputeRequestDto(
                        journeys = current.journeys,
                        suggestions = current.suggestions,
                        birthYear = birthYear,
                        skippedQuestionKeys = nextSkipped.toList(),
                        rejectedSuggestionKeys = nextRejected.toList(),
                        justTheTownKeys = nextTownKeys.toList(),
                        clearedOriginJourneyKeys = nextClearedOrigins.toList(),
                        draftId = current.draftId,
                        standaloneVisits = current.standaloneVisits,
                        standaloneFlights = current.standaloneFlights,
                        suppressedMentions = current.suppressedMentions,
                        unresolvedMentions = current.unresolvedMentions
                    )
                )
                if (stage == StoryStage.REVIEW && reviewRevision.succeed(seq)) {
                    reconstruction = updated
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Exception) {
                if (stage == StoryStage.REVIEW) {
                    reviewRevision.fail(seq, err.message ?: strings.text(UiTextStory.REVIEW_SAVE_ERROR))
                }
            }
        }
    }

    when (stage) {
        StoryStage.RECORD -> StoryRecordingScreen(
            recordingState = recState,
            elapsedSeconds = elapsed,
            amplitude = amplitude,
            transcriptPreview = transcript,
            recorderError = recError,
            backgroundNotice = bgNotice,
            pendingUploadsCount = pendingUploadsCount,
            completedChunksCount = completedChunksCount,
            failedChunkIndices = failedChunkIndices,
            finalizing = finalizing,
            syncError = errorMsg,
            onRetryFailedChunk = ::handleRetryFailedChunk,
            onPause = { audioSession.pause() },
            onResume = { audioSession.resume() },
            onFinish = {
                val gen = draftGeneration
                val dId = activeDraftId
                finalizing = true
                audioSession.finish {
                    scope.launch {
                        // Await EVERY in-flight chunk upload before finalizing & leaving RECORD!
                        inFlightChunkJobs.toList().joinAll()
                        if (gen != draftGeneration) {
                            finalizing = false
                            return@launch
                        }
                        if (failedChunkIndices.isNotEmpty()) {
                            finalizing = false
                            return@launch
                        }
                        if (dId != null && dId == activeDraftId) {
                            runCatching { api.finalizeDraft(dId) }
                                .onSuccess { finalized ->
                                    if (gen == draftGeneration && dId == activeDraftId) {
                                        transcript = finalized.transcript
                                        nextChunkIndex = finalized.nextChunkIndex
                                        completedChunksCount = finalized.completedChunksCount
                                        failedChunkIndices = finalized.failedChunkIndices
                                        errorMsg = null
                                        stage = StoryStage.WRITE
                                    }
                                }
                                .onFailure { err ->
                                    if (gen == draftGeneration) errorMsg = err.message
                                }
                        }
                        if (gen == draftGeneration) finalizing = false
                    }
                }
            },
            onDiscardConfirmed = {
                draftGeneration++
                inFlightChunkJobs.forEach { it.cancel() }
                inFlightChunkJobs.clear()
                pendingUploadsCount = 0
                completedChunksCount = 0
                failedChunkIndices = emptyList()
                nextChunkIndex = 0
                finalizing = false
                audioSession.discard()
                val id = activeDraftId
                activeDraftId = null
                transcript = ""
                if (id != null) scope.launch { runCatching { api.deleteDraft(id) } }
                stage = StoryStage.WRITE
            },
            onPasteInstead = {
                if (!finalizing && pendingUploadsCount == 0 && failedChunkIndices.isEmpty()) {
                    audioSession.pause()
                    stage = StoryStage.WRITE
                }
            }
        )

        StoryStage.WRITE -> TravelStoryScreen(
            transcript = transcript,
            booking = booking,
            aiAvailable = aiAvailable,
            voiceSupported = platformStoryAudioSupported(),
            hasActiveDraft = activeDraftId != null,
            processingStageKey = processingKey,
            errorMessage = errorMsg,
            onTranscriptChanged = { transcript = it },
            onBookingChanged = { booking = it },
            onStartVoice = { startRecordingSession() },
            onReconstruct = { runReconstruct() },
            onCancelProcessing = {
                parseJob?.cancel()
                processingKey = null
            },
            onResumeDraft = {
                val id = activeDraftId ?: return@TravelStoryScreen
                scope.launch {
                    runCatching { api.getDraft(id) }.onSuccess { draft ->
                        transcript = draft.transcript
                        nextChunkIndex = draft.nextChunkIndex
                        completedChunksCount = draft.completedChunksCount
                        failedChunkIndices = draft.failedChunkIndices
                    }
                }
            },
            onDiscardDraft = {
                draftGeneration++
                inFlightChunkJobs.forEach { it.cancel() }
                inFlightChunkJobs.clear()
                val id = activeDraftId ?: return@TravelStoryScreen
                activeDraftId = null
                transcript = ""
                nextChunkIndex = 0
                completedChunksCount = 0
                failedChunkIndices = emptyList()
                scope.launch { runCatching { api.deleteDraft(id) } }
            },
            onBack = { onNavigate(AppRoute.Overview) }
        )

        StoryStage.REVIEW -> {
            val current = reconstruction ?: return
            StoryReviewScreen(
                reconstruction = current,
                saving = saving,
                recomputing = reviewRevision.pending,
                recomputeError = reviewRevision.error,
                onRetryRecompute = { reconstruction?.let { recompute(it) } },
                saveError = saveError,
                passengerNameMatches = passengerMatches,
                onToggleJourneyIncluded = { jKey ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val updated = current.copy(
                        journeys = current.journeys.map { if (it.clientKey == jKey) it.copy(included = !it.included) else it },
                        suggestions = current.suggestions.filterNot { it.journeyClientKey == jKey && current.journeys.any { j -> j.clientKey == jKey && j.included } }
                    )
                    reconstruction = updated
                    recompute(updated)
                },
                onToggleVisitIncluded = { jKey, vKey ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val updatedJourneys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { if (it.clientKey == vKey) it.copy(included = !it.included) else it }) else j
                    }
                    val visitNowExcluded = updatedJourneys.firstOrNull { it.clientKey == jKey }
                        ?.visits?.firstOrNull { it.clientKey == vKey }?.included == false
                    val updated = current.copy(
                        journeys = updatedJourneys,
                        suggestions = if (visitNowExcluded) current.suggestions.filterNot { it.journeyClientKey == jKey && it.visitClientKey == vKey } else current.suggestions
                    )
                    reconstruction = updated
                    recompute(updated)
                },
                onToggleJustTheTown = { jKey, vKey ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val next = if (vKey in justTheTownKeys) justTheTownKeys - vKey else justTheTownKeys + vKey
                    justTheTownKeys = next
                    val updated = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { if (it.clientKey == vKey) it.copy(justTheTown = !it.justTheTown) else it }) else j
                    })
                    reconstruction = updated
                    recompute(updated, nextTownKeys = next)
                },
                onPickCandidate = { jKey, vKey, cand ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    justTheTownKeys = justTheTownKeys - vKey
                    val updated = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { v ->
                            if (v.clientKey == vKey) v.copy(
                                geoEntityId = cand.geoEntityId,
                                displayName = cand.displayName,
                                entityType = cand.entityType,
                                countryName = cand.countryName,
                                countryCode = cand.countryCode,
                                flagEmoji = cand.flagEmoji,
                                latitude = cand.latitude,
                                longitude = cand.longitude,
                                mappedFromCityId = null,
                                mappedFromCityName = null,
                                justTheTown = false,
                                needsResolution = false
                            ) else v
                        }) else j
                    })
                    reconstruction = updated
                    recompute(updated)
                },
                onUpdateJourney = { jKey, title, orderMode, time, originLabel, originCleared, notes, legs ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val nextCleared = if (originCleared) clearedOriginKeys + jKey else clearedOriginKeys - jKey
                    clearedOriginKeys = nextCleared
                    val updated = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(
                            title = title,
                            orderMode = orderMode,
                            time = time,
                            originLabel = originLabel,
                            originGeoEntityId = if (originCleared) null else j.originGeoEntityId,
                            originSource = if (originCleared) "UNKNOWN" else if (originLabel != j.originLabel) "EXPLICIT" else j.originSource,
                            originReason = if (originCleared) null else j.originReason,
                            originClearedByUser = originCleared,
                            notes = notes,
                            legs = legs
                        ) else j
                    })
                    reconstruction = updated
                    recompute(updated, nextClearedOrigins = nextCleared)
                },
                onUpdateVisit = { jKey, updatedVisit ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val updated = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { if (it.clientKey == updatedVisit.clientKey) updatedVisit else it }) else j
                    })
                    reconstruction = updated
                    recompute(updated)
                },
                onToggleFlightIncluded = { jKey, fKey ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val updated = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(flights = j.flights.map { if (it.clientKey == fKey) it.copy(included = !it.included) else it }) else j
                    })
                    reconstruction = updated
                    recompute(updated)
                },
                onRemoveAssumption = { key ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val removed = current.assumptions.firstOrNull { it.assumptionKey == key }
                    val jKey = removed?.journeyClientKey
                    val nextCleared = if (jKey != null) clearedOriginKeys + jKey else clearedOriginKeys
                    clearedOriginKeys = nextCleared
                    val updatedJourneys = if (jKey != null) {
                        current.journeys.map { j ->
                            if (j.clientKey == jKey) j.copy(
                                originGeoEntityId = null,
                                originLabel = null,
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
                    reconstruction = updated
                    recompute(updated, nextClearedOrigins = nextCleared)
                },
                onAcceptBirthYear = { year ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    answeredBirthYear = year
                    recompute(current, birthYear = year)
                },
                onSkipQuestion = { key ->
                    if (saving) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    val next = skippedQuestions + key
                    skippedQuestions = next
                    val updated = current.copy(followUpQuestions = current.followUpQuestions.filterNot { it.questionKey == key })
                    reconstruction = updated
                    recompute(updated, nextSkipped = next)
                },
                onOpenSuggestions = { if (!saving) showSuggestions = true },
                onPassengerConfirmedChanged = { if (!saving) passengerMatches = it },
                onEditTranscript = {
                    if (!saving) {
                        reviewRevision.invalidate()
                        recomputeJob?.cancel()
                        showSuggestions = false
                        stage = StoryStage.WRITE
                    }
                },
                onSave = {
                    if (saving || !reviewRevision.canSave) return@StoryReviewScreen
                    val current = reconstruction ?: return@StoryReviewScreen
                    saving = true
                    saveError = null
                    scope.launch {
                        runCatching {
                            api.commit(
                                StoryCommitRequestDto(
                                    operationId = commitOpId,
                                    draftId = activeDraftId,
                                    journeys = current.journeys,
                                    standaloneVisits = current.standaloneVisits,
                                    standaloneFlights = current.standaloneFlights,
                                    acceptedSuggestions = current.suggestions.filter { it.selected && !it.rejected },
                                    passengerNameMatches = passengerMatches
                                )
                            )
                        }.onSuccess { res ->
                            commitReveal = res
                            activeDraftId = null
                            onSavedRefresh()
                        }.onFailure { err ->
                            saveError = err.message
                        }
                        saving = false
                    }
                }
            )

            if (showSuggestions) {
                SignaturePlacesSheet(
                    suggestions = current.suggestions,
                    onToggle = { key ->
                        if (saving) return@SignaturePlacesSheet
                        val current = reconstruction ?: return@SignaturePlacesSheet
                        val updated = current.suggestions.map { s ->
                            if (s.suggestionKey == key) {
                                val nextSel = !(s.selected && !s.rejected)
                                s.copy(selected = nextSel, rejected = !nextSel)
                            } else s
                        }
                        rejectedSuggestions = updated.filter { it.rejected }.map { it.suggestionKey }.toSet()
                        val edited = current.copy(suggestions = updated)
                        reconstruction = edited
                        recompute(edited, nextRejected = rejectedSuggestions)
                    },
                    onAcceptAll = {
                        if (saving) return@SignaturePlacesSheet
                        val current = reconstruction ?: return@SignaturePlacesSheet
                        rejectedSuggestions = emptySet()
                        val edited = current.copy(suggestions = current.suggestions.map { it.copy(selected = true, rejected = false) })
                        reconstruction = edited
                        recompute(edited, nextRejected = rejectedSuggestions)
                    },
                    onClearAll = {
                        if (saving) return@SignaturePlacesSheet
                        val current = reconstruction ?: return@SignaturePlacesSheet
                        rejectedSuggestions = current.suggestions.map { it.suggestionKey }.toSet()
                        val edited = current.copy(suggestions = current.suggestions.map { it.copy(selected = false, rejected = true) })
                        reconstruction = edited
                        recompute(edited, nextRejected = rejectedSuggestions)
                    },
                    onDismiss = { showSuggestions = false }
                )
            }
        }
    }

    commitReveal?.let { saved ->
        val revealDto = saved.reveal
        if (revealDto != null) {
            WorldRevealModal(
                reveal = revealDto,
                repeatVisitsNote = if (saved.repeatVisitsAdded > 0) saved.repeatVisitsAdded else null,
                onExploreMap = {
                    commitReveal = null
                    onNavigate(AppRoute.Explore())
                },
                onTellAnotherStory = {
                    commitReveal = null
                    transcript = ""
                    reconstruction = null
                    stage = StoryStage.WRITE
                },
                onDismiss = {
                    commitReveal = null
                    val firstJourney = saved.createdJourneyIds.firstOrNull()
                    if (firstJourney != null) onNavigate(AppRoute.JourneyDetail(firstJourney))
                    else onNavigate(AppRoute.Overview)
                }
            )
        }
    }
}

@Composable
private fun SavedJourneyFlow(
    journeyId: String,
    api: StoryApi,
    onBack: () -> Unit,
    onOpenEntity: (String) -> Unit,
    onDeleted: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var journey by remember(journeyId) { mutableStateOf<SavedJourneyDto?>(null) }
    var errorMsg by remember(journeyId) { mutableStateOf<String?>(null) }

    LaunchedEffect(journeyId, api) {
        runCatching { api.getJourney(journeyId) }
            .onSuccess { journey = it }
            .onFailure { errorMsg = it.message }
    }

    JourneyDetailScreen(
        journey = journey,
        errorMessage = errorMsg,
        onBack = onBack,
        onOpenEntity = onOpenEntity,
        onUpdateJourney = { id, version, title, orderMode, time, originLabel, originCleared, notes ->
            scope.launch {
                runCatching {
                    api.updateJourney(
                        id,
                        UpdateJourneyRequestDto(
                            rowVersion = version,
                            title = title,
                            orderMode = orderMode,
                            time = time,
                            originLabel = originLabel,
                            originSource = if (originCleared) "UNKNOWN" else null,
                            notes = notes
                        )
                    )
                }.onSuccess { updated ->
                    journey = updated
                    errorMsg = null
                }.onFailure { err ->
                    errorMsg = err.message
                }
            }
        },
        onDeleteGroupOnly = { id ->
            scope.launch {
                runCatching { api.deleteJourney(id, deleteCreatedActivities = false) }.onSuccess { onDeleted() }
            }
        },
        onDeleteWithCreated = { id ->
            scope.launch {
                runCatching { api.deleteJourney(id, deleteCreatedActivities = true) }.onSuccess { onDeleted() }
            }
        }
    )
}
