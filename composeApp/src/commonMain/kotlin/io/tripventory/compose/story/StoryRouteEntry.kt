package io.tripventory.compose.story

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import io.tripventory.shared.api.UploadStoryAudioChunkRequestDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

private enum class StoryStage { WRITE, RECORD, REVIEW }

/**
 * Cohesive route host for `AppRoute.TravelStory` and `AppRoute.JourneyDetail`, keeping `AppRouteHost.kt`
 * well under the 52 KB file-size limit.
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
    var processingKey by remember { mutableStateOf<String?>(null) }
    var parseJob by remember { mutableStateOf<Job?>(null) }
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

    DisposableEffect(Unit) {
        onDispose { audioSession.clearForAccountSwitch() }
    }

    LaunchedEffect(api) {
        runCatching { api.status() }.onSuccess { aiAvailable = it.available }
        if (activeDraftId == null) {
            runCatching { api.getActiveDraft() }.onSuccess { draft ->
                if (draft != null) activeDraftId = draft.id
            }
        }
    }

    fun startRecordingSession() {
        stage = StoryStage.RECORD
        scope.launch {
            val draftId = activeDraftId ?: runCatching {
                api.createDraft(CreateStoryDraftRequestDto(transcript = transcript, optedIn = true)).id
            }.getOrNull().also { activeDraftId = it }
            audioSession.start(
                onChunk = { chunk ->
                    if (draftId != null) {
                        scope.launch {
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
                            }.onSuccess { res -> transcript = res.fullTranscript }
                                .onFailure { err -> errorMsg = err.message }
                        }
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
        parseJob = scope.launch {
            runCatching {
                api.parse(StoryParseRequestDto(text = transcript, optedIn = true, booking = booking, draftId = activeDraftId))
            }.onSuccess { res ->
                reconstruction = res
                commitOpId = Uuid.random().toString()
                stage = StoryStage.REVIEW
            }.onFailure { err ->
                errorMsg = err.message
            }
            processingKey = null
        }
    }

    fun recompute(
        current: StoryReconstructionDto,
        birthYear: Int? = null,
        nextSkipped: Set<String> = skippedQuestions,
        nextRejected: Set<String> = rejectedSuggestions,
        nextTownKeys: Set<String> = justTheTownKeys
    ) {
        scope.launch {
            runCatching {
                api.recompute(
                    StoryRecomputeRequestDto(
                        journeys = current.journeys,
                        suggestions = current.suggestions,
                        birthYear = birthYear,
                        skippedQuestionKeys = nextSkipped.toList(),
                        rejectedSuggestionKeys = nextRejected.toList(),
                        justTheTownKeys = nextTownKeys.toList(),
                        draftId = current.draftId,
                        standaloneVisits = current.standaloneVisits,
                        standaloneFlights = current.standaloneFlights,
                        suppressedMentions = current.suppressedMentions,
                        unresolvedMentions = current.unresolvedMentions
                    )
                )
            }.onSuccess { updated ->
                reconstruction = updated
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
            onPause = { audioSession.pause() },
            onResume = { audioSession.resume() },
            onFinish = {
                audioSession.finish {
                    stage = StoryStage.WRITE
                }
            },
            onDiscardConfirmed = {
                audioSession.discard()
                val id = activeDraftId
                activeDraftId = null
                transcript = ""
                if (id != null) scope.launch { runCatching { api.deleteDraft(id) } }
                stage = StoryStage.WRITE
            },
            onPasteInstead = {
                audioSession.pause()
                stage = StoryStage.WRITE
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
                    runCatching { api.getDraft(id) }.onSuccess { draft -> transcript = draft.transcript }
                }
            },
            onDiscardDraft = {
                val id = activeDraftId ?: return@TravelStoryScreen
                activeDraftId = null
                transcript = ""
                scope.launch { runCatching { api.deleteDraft(id) } }
            },
            onBack = { onNavigate(AppRoute.Overview) }
        )

        StoryStage.REVIEW -> {
            val current = reconstruction ?: return
            StoryReviewScreen(
                reconstruction = current,
                saving = saving,
                saveError = saveError,
                passengerNameMatches = passengerMatches,
                onToggleJourneyIncluded = { jKey ->
                    reconstruction = current.copy(journeys = current.journeys.map { if (it.clientKey == jKey) it.copy(included = !it.included) else it })
                },
                onToggleVisitIncluded = { jKey, vKey ->
                    reconstruction = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { if (it.clientKey == vKey) it.copy(included = !it.included) else it }) else j
                    })
                },
                onToggleJustTheTown = { jKey, vKey ->
                    val next = if (vKey in justTheTownKeys) justTheTownKeys - vKey else justTheTownKeys + vKey
                    justTheTownKeys = next
                    val updated = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { if (it.clientKey == vKey) it.copy(justTheTown = !it.justTheTown) else it }) else j
                    })
                    reconstruction = updated
                    recompute(updated, nextTownKeys = next)
                },
                onPickCandidate = { jKey, vKey, cand ->
                    reconstruction = current.copy(journeys = current.journeys.map { j ->
                        if (j.clientKey == jKey) j.copy(visits = j.visits.map { v ->
                            if (v.clientKey == vKey) v.copy(
                                geoEntityId = cand.geoEntityId,
                                displayName = cand.displayName,
                                entityType = cand.entityType,
                                countryName = cand.countryName,
                                countryCode = cand.countryCode,
                                flagEmoji = cand.flagEmoji,
                                needsResolution = false
                            ) else v
                        }) else j
                    })
                },
                onRemoveAssumption = { key ->
                    reconstruction = current.copy(assumptions = current.assumptions.filterNot { it.assumptionKey == key })
                },
                onAcceptBirthYear = { year -> recompute(current, birthYear = year) },
                onSkipQuestion = { key ->
                    val next = skippedQuestions + key
                    skippedQuestions = next
                    reconstruction = current.copy(followUpQuestions = current.followUpQuestions.filterNot { it.questionKey == key })
                },
                onOpenSuggestions = { showSuggestions = true },
                onPassengerConfirmedChanged = { passengerMatches = it },
                onEditTranscript = { stage = StoryStage.WRITE },
                onSave = {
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
                        val updated = current.suggestions.map { s ->
                            if (s.suggestionKey == key) {
                                val nextSel = !(s.selected && !s.rejected)
                                s.copy(selected = nextSel, rejected = !nextSel)
                            } else s
                        }
                        rejectedSuggestions = updated.filter { it.rejected }.map { it.suggestionKey }.toSet()
                        reconstruction = current.copy(suggestions = updated)
                    },
                    onAcceptAll = {
                        rejectedSuggestions = emptySet()
                        reconstruction = current.copy(suggestions = current.suggestions.map { it.copy(selected = true, rejected = false) })
                    },
                    onClearAll = {
                        rejectedSuggestions = current.suggestions.map { it.suggestionKey }.toSet()
                        reconstruction = current.copy(suggestions = current.suggestions.map { it.copy(selected = false, rejected = true) })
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
