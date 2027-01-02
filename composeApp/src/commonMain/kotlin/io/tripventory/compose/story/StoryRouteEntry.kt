package io.tripventory.compose.story

import io.tripventory.compose.UiText
import io.tripventory.compose.UiStrings
import io.tripventory.compose.REJECTED_FETCH
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.imports.WorldRevealModal
import io.tripventory.compose.platform.createPlatformStoryAudioSession
import io.tripventory.compose.platform.platformStoryAudioSupported
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect

/**
 * Thin Compose route host for `AppRoute.TravelStory` and `AppRoute.JourneyDetail`.
 * All workflow state, recording coordination, draft auto-save, optimistic concurrency,
 * recomputation gating, and commit live in [StorySessionController] (§3.6, §4).
 */
@Composable
internal fun StoryRouteEntry(
    route: AppRoute,
    storyApi: StoryApi,
    travelDataApi: TravelDataApi,
    onNavigate: (AppRoute) -> Unit,
    onSavedRefresh: () -> Unit,
    accountNamespace: String = ""
) {
    val storyScope = LocalStoryScope.current
    if (storyScope?.current() == false) return
    val navigateCurrent: (AppRoute) -> Unit = { target ->
        if (storyScope?.current() != false) onNavigate(target)
    }
    val refreshCurrent: () -> Unit = { if (storyScope?.current() != false) onSavedRefresh() }
    when (route) {
        is AppRoute.TravelStory -> TravelStoryFlow(
            initialDraftId = route.draftId,
            startVoice = route.startVoice,
            api = storyApi,
            travelDataApi = travelDataApi,
            accountNamespace = accountNamespace,
            onNavigate = navigateCurrent,
            onSavedRefresh = refreshCurrent
        )
        is AppRoute.JourneyDetail -> SavedJourneyFlow(
            journeyId = route.journeyId,
            api = storyApi,
            onBack = { navigateCurrent(AppRoute.RoadTrips) },
            onOpenEntity = { entityId -> navigateCurrent(AppRoute.EntityCard(entityId)) },
            onDeleted = {
                refreshCurrent()
                navigateCurrent(AppRoute.RoadTrips)
            }
        )
        else -> Unit
    }
}

@Composable
private fun TravelStoryFlow(
    initialDraftId: String?,
    startVoice: Boolean,
    api: StoryApi,
    travelDataApi: TravelDataApi,
    accountNamespace: String,
    onNavigate: (AppRoute) -> Unit,
    onSavedRefresh: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val strings = LocalUiStrings.current
    val storyScope = LocalStoryScope.current
    val reviewApi = remember(travelDataApi, storyScope) {
        if (storyScope == null) travelDataApi else storyScope.reviewApi(travelDataApi)
    } ?: return
    val audioSession = remember(api, accountNamespace, initialDraftId, startVoice, storyScope) {
        createPlatformStoryAudioSession { storyScope?.canRecordVoice() != false }
    }
    val audioSupported = remember(storyScope) { storyScope?.canRecordVoice() != false && platformStoryAudioSupported() }
    val controller = remember(api, accountNamespace, initialDraftId, startVoice, storyScope) {
        StorySessionController(
            scope = scope,
            api = api,
            audioSession = audioSession,
            audioSupported = audioSupported,
            initialDraftId = initialDraftId,
            startVoice = startVoice && storyScope == null,
            onSavedRefresh = onSavedRefresh,
            loginCurrent = { storyScope?.current() != false },
        )
    }

    val uiState by controller.state.collectAsState()
    val recState by audioSession.state.collectAsState()
    val elapsed by audioSession.elapsedSeconds.collectAsState()
    val amplitude by audioSession.amplitude.collectAsState()
    val recError by audioSession.error.collectAsState()
    val bgNotice by audioSession.backgroundNotice.collectAsState()
    val noticeCode by audioSession.noticeCode.collectAsState()
    val resolvedNotice = when (noticeCode) {
        io.tripventory.compose.platform.StoryRecorderNotice.PAUSED_BACKGROUND ->
            strings.text(UiTextStory.RECORD_NOTICE_PAUSED_BACKGROUND)
        io.tripventory.compose.platform.StoryRecorderNotice.LIMIT_REACHED ->
            strings.text(UiTextStory.RECORD_NOTICE_LIMIT_REACHED)
        null -> bgNotice
    }

    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    LaunchedEffect(controller, storyScope) {
        storyScope?.let { captured ->
            captured.loginChanges?.collect {
                // Live generation retirement stops the old capture independently of recomposition.
                if (!captured.current()) controller.clearForAccountSwitch()
            }
        }
    }
    LaunchedEffect(controller, startVoice) {
        controller.initialize(startVoice = automaticStoryVoiceStart(startVoice, storyScope))
    }

    when (uiState.stage) {
        StoryStage.RECORD -> StoryRecordingScreen(
            recordingState = recState,
            elapsedSeconds = elapsed,
            amplitude = amplitude,
            transcriptPreview = uiState.transcript,
            recorderError = recError,
            backgroundNotice = resolvedNotice,
            pendingUploadsCount = uiState.pendingUploadsCount,
            stalePendingChunksCount = uiState.stalePendingChunksCount,
            completedChunksCount = uiState.completedChunksCount,
            failedChunkIndices = uiState.failedChunkIndices,
            finalizing = uiState.finalizing,
            syncError = uiState.errorMsg.readable(strings),
            onRetryFailedChunk = controller::retryFailedChunk,
            onProceedPartial = controller::proceedWithPartialDraft,
            onPause = controller::pauseRecording,
            onResume = controller::resumeRecording,
            onStop = controller::stopRecording,
            onFinish = { controller.finishRecording(allowPartial = false) },
            onDiscardConfirmed = controller::discardRecording,
            onPasteInstead = controller::pasteInstead
        )

        StoryStage.WRITE -> TravelStoryScreen(
            transcript = uiState.transcript,
            booking = uiState.booking,
            aiAvailable = uiState.aiAvailable,
            voiceSupported = audioSupported,
            hasActiveDraft = uiState.activeDraftId != null,
            processingStageKey = uiState.processingKey,
            errorMessage = uiState.errorMsg.readable(strings),
            onTranscriptChanged = controller::onTranscriptChanged,
            onBookingChanged = controller::onBookingChanged,
            onStartVoice = {
                if (audioSupported && storyScope?.canRecordVoice() != false)
                    controller.startRecording(strings.text(UiTextStory.INPUT_AI_UNAVAILABLE))
            },
            onReconstruct = controller::reconstruct,
            onCancelProcessing = controller::cancelProcessing,
            onResumeDraft = controller::resumeDraft,
            onDiscardDraft = controller::discardDraft,
            onBack = { onNavigate(AppRoute.Overview) }
        )

        StoryStage.REVIEW -> {
            val current = uiState.reconstruction ?: return
            StoryReviewScreen(
                reconstruction = current,
                saving = uiState.saving,
                recomputing = uiState.recomputing,
                recomputeError = uiState.recomputeError,
                onRetryRecompute = controller::retryRecompute,
                saveError = uiState.saveError,
                passengerNameMatches = uiState.passengerMatches,
                onToggleJourneyIncluded = controller::toggleJourneyIncluded,
                onToggleVisitIncluded = controller::toggleVisitIncluded,
                onToggleJustTheTown = controller::toggleJustTheTown,
                onPickCandidate = controller::pickCandidate,
                onUpdateJourney = controller::updateJourney,
                onUpdateVisit = controller::updateVisit,
                onToggleFlightIncluded = controller::toggleFlightIncluded,
                onUpdateFlight = controller::updateFlight,
                onAddFlight = controller::addFlight,
                onToggleMissingFlight = controller::toggleMissingFlight,
                onRemoveAssumption = controller::removeAssumption,
                onAcceptBirthYear = controller::acceptBirthYear,
                travelDataApi = reviewApi,
                onAcceptTravelBase = controller::acceptTravelBase,
                reviewBaseId = uiState.answeredBase?.geoEntityId,
                onSkipQuestion = controller::skipQuestion,
                onOpenSuggestions = { controller.setShowSuggestions(true) },
                onPassengerConfirmedChanged = controller::setPassengerMatches,
                onEditTranscript = controller::editTranscript,
                onSave = controller::commit
            )

            if (uiState.showSuggestions) {
                SignaturePlacesSheet(
                    suggestions = current.suggestions,
                    onToggle = controller::toggleSuggestion,
                    onAcceptAll = controller::acceptAllSuggestions,
                    onClearAll = controller::clearAllSuggestions,
                    onDismiss = { controller.setShowSuggestions(false) }
                )
            }
        }
    }

    uiState.commitReveal?.let { saved ->
        val revealDto = saved.reveal
        if (revealDto != null) {
            androidx.compose.foundation.text.selection.DisableSelection {
                WorldRevealModal(
                    reveal = revealDto,
                    repeatVisitsNote = if (saved.repeatVisitsAdded > 0) saved.repeatVisitsAdded else null,
                    subtitleOverride = strings.text(
                        UiTextStory.REVEAL_SUBTITLE,
                        saved.journeysAdded,
                        saved.totalVisitsAdded,
                        saved.flightsAdded
                    ),
                    emptyOverride = strings.text(UiTextStory.REVEAL_EMPTY),
                    onExploreMap = {
                        controller.clearReveal()
                        onNavigate(AppRoute.Explore())
                    },
                    onTellAnotherStory = {
                        controller.dismissRevealForNextStory()
                    },
                    onDismiss = {
                        controller.clearReveal()
                        val firstJourney = saved.createdJourneyIds.firstOrNull()
                        if (firstJourney != null) onNavigate(AppRoute.JourneyDetail(firstJourney))
                        else onNavigate(AppRoute.Overview)
                    }
                )
            }
        } else {
            LaunchedEffect(saved) {
                controller.clearReveal()
                val firstJourney = saved.createdJourneyIds.firstOrNull()
                if (firstJourney != null) onNavigate(AppRoute.JourneyDetail(firstJourney))
                else onNavigate(AppRoute.Overview)
            }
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
    var journey by remember(journeyId, api) { mutableStateOf<SavedJourneyDto?>(null) }
    val strings = LocalUiStrings.current
    var errorMsg by remember(journeyId, api) { mutableStateOf<String?>(null) }

    LaunchedEffect(journeyId, api) {
        runCatchingCancellable { api.getJourney(journeyId) }
            .onSuccess { journey = it }
            .onFailure { errorMsg = it.message }
    }

    JourneyDetailScreen(
        journey = journey,
        errorMessage = errorMsg.readable(strings),
        onBack = onBack,
        onOpenEntity = onOpenEntity,
        onUpdateJourney = { id, version, payload ->
            scope.launch {
                runCatchingCancellable {
                    api.updateJourney(
                        id,
                        UpdateJourneyRequestDto(
                            rowVersion = version,
                            title = payload.title,
                            orderMode = payload.orderMode,
                            time = payload.time,
                            originLabel = if (payload.clearOrigin) null else payload.originLabel,
                            originSource = if (payload.clearOrigin) "UNKNOWN" else null,
                            clearOrigin = payload.clearOrigin,
                            returnLabel = if (payload.clearReturn) null else payload.returnLabel,
                            returnSource = if (payload.clearReturn) "UNKNOWN" else null,
                            clearReturn = payload.clearReturn,
                            notes = if (payload.clearNotes) null else payload.notes,
                            clearNotes = payload.clearNotes,
                            legs = payload.legs,
                            orderedMemberIds = if (payload.orderMode == "ORDERED") payload.orderedVisitIds else null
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
                runCatchingCancellable { api.deleteJourney(id, deleteCreatedActivities = false) }
                    .onSuccess { onDeleted() }
                    .onFailure { err -> errorMsg = err.message }
            }
        },
        onDeleteWithCreated = { id ->
            scope.launch {
                runCatchingCancellable { api.deleteJourney(id, deleteCreatedActivities = true) }
                    .onSuccess { onDeleted() }
                    .onFailure { err -> errorMsg = err.message }
            }
        }
    )
}

private fun String?.readable(strings: UiStrings): String? =
    if (this == REJECTED_FETCH) strings.text(UiText.STATE_NO_COPY) else this
