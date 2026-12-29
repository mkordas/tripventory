package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextQuickCapture
import io.tripventory.compose.art.InkState
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.StoryAssumptionDto
import io.tripventory.shared.api.StoryCandidatePlaceDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.needsTimes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * Editorial Story Review screen (§5, §6, §9–§11, PRODUCT_PRINCIPLES §5).
 * - Focused full-screen layout with single top back bar and sticky bottom Save CTA bar.
 * - Uses canonical DTO coordinates from `geo_entity_geometry` (zero hardcoded country centers).
 * - Disables Save while an async recomputation is in flight so stale results are never committed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryReviewScreen(
    reconstruction: StoryReconstructionDto,
    saving: Boolean,
    recomputing: Boolean = false,
    recomputeError: String? = null,
    onRetryRecompute: () -> Unit = {},
    saveError: String?,
    passengerNameMatches: Boolean?,
    onToggleJourneyIncluded: (journeyKey: String) -> Unit,
    onToggleVisitIncluded: (journeyKey: String?, visitKey: String) -> Unit,
    onToggleJustTheTown: (journeyKey: String?, visitKey: String) -> Unit,
    onPickCandidate: (journeyKey: String?, visitKey: String, candidate: StoryCandidatePlaceDto) -> Unit,
    onUpdateJourney: (journeyKey: String, payload: JourneyEditPayload) -> Unit,
    onUpdateVisit: (journeyKey: String?, updated: StoryVisitDraftDto) -> Unit,
    onToggleFlightIncluded: (journeyKey: String?, flightKey: String) -> Unit,
    onUpdateFlight: (journeyKey: String?, updated: StoryFlightDraftDto) -> Unit,
    onRemoveAssumption: (assumptionKey: String) -> Unit,
    onAcceptBirthYear: (Int) -> Unit,
    travelDataApi: TravelDataApi,
    onAcceptTravelBase: (PlaceDto) -> Unit,
    reviewBaseId: String?,
    onSkipQuestion: (questionKey: String) -> Unit,
    onOpenSuggestions: () -> Unit,
    onPassengerConfirmedChanged: (Boolean) -> Unit,
    onEditTranscript: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var candidatePickerTarget by remember { mutableStateOf<Triple<String?, String, List<StoryCandidatePlaceDto>>?>(null) }
    var editingJourneyKey by remember { mutableStateOf<String?>(null) }
    var editingVisitTarget by remember { mutableStateOf<Pair<String?, StoryVisitDraftDto>?>(null) }
    var selectedJourneyKey by remember(reconstruction.journeys.map { it.clientKey }) {
        mutableStateOf(reconstruction.journeys.firstOrNull()?.clientKey)
    }

    val includedJourneys = reconstruction.journeys.filter { it.included }
    val includedVisitsCount = includedJourneys.sumOf { j -> j.visits.count { it.included } } +
        reconstruction.standaloneVisits.count { it.included }
    val includedFlightsCount = includedJourneys.sumOf { j -> j.flights.count { it.included } } +
        reconstruction.standaloneFlights.count { it.included }
    val selectedSuggestionsCount = reconstruction.suggestions.count { it.selected && !it.rejected }
    val totalToSave = includedVisitsCount + includedFlightsCount + selectedSuggestionsCount
    val needsPassenger = includedJourneys.any { j -> j.flights.any { it.included && it.needsPassengerConfirmation } } ||
        reconstruction.standaloneFlights.any { it.included && it.needsPassengerConfirmation }
    val hasUnresolvedSelected = reconstruction.hasUnresolvedSelectedVisit()
    val includedFlights = includedJourneys.flatMap { it.flights } + reconstruction.standaloneFlights
    val missingTimes = includedFlights.any { it.included && it.needsTimes }
    val canSave = !saving && !recomputing && recomputeError == null && totalToSave > 0 &&
        !hasUnresolvedSelected && !missingTimes && (!needsPassenger || passengerNameMatches == true)

    Column(modifier = modifier.fillMaxSize().testTag("story-review-screen")) {
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Single compact top bar + editorial stat strip (global header/nav hidden on focused task routes).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(
                    onClick = { focus.clearFocus(force = true); onEditTranscript() },
                    modifier = Modifier.size(48.dp).testTag("story-review-back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.text(UiTextQuickCapture.BACK),
                        tint = scheme.onBackground
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = strings.text(UiTextStory.REVIEW_TITLE),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onBackground,
                        modifier = Modifier.semantics { heading() }
                    )
                    Text(
                        text = storyReviewSummary(strings, includedJourneys.size, includedVisitsCount, includedFlightsCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.testTag("story-review-summary")
                    )
                }
            }

        // Honest truncation warning if a very long story hit model output limits even after auto-splitting
        if (reconstruction.truncated) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("story-truncated-warning")
            ) {
                Text(
                    text = strings.text(UiTextStory.REVIEW_TRUNCATED_WARNING),
                    style = MaterialTheme.typography.bodySmall,
                    color = TripventorySemanticColors.onWarningContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        // Listen first, ask later — slim collapsible banner for birth year, standard card for travel base.
        reconstruction.followUpQuestions.forEach { q ->
            val birthQuestion = q.kind == "BIRTH_YEAR"
            val baseQuestion = q.kind == "TRAVEL_BASE"
            var expanded by remember(q.questionKey) { mutableStateOf(false) }
            var birthDecade by remember(q.questionKey) { mutableStateOf<Int?>(null) }
            val titleText = when {
                birthQuestion -> strings.text(UiTextStory.REVIEW_ASK_BIRTH_TITLE)
                baseQuestion -> strings.text(UiTextStory.REVIEW_ASK_BASE_TITLE)
                else -> q.prompt.ifBlank { strings.text(UiTextStory.REVIEW_UNRESOLVED) }
            }
            val reasonText = when {
                birthQuestion -> strings.text(UiTextStory.REVIEW_ASK_BIRTH_REASON)
                baseQuestion -> strings.text(UiTextStory.REVIEW_ASK_BASE_REASON)
                else -> q.reason
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = scheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("story-followup-${q.questionKey}")
            ) {
                if (birthQuestion && !expanded) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { expanded = true },
                            enabled = !recomputing && !saving,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("story-followup-open-birth")
                        ) { Text(strings.text(UiTextStory.REVIEW_CHOOSE_BIRTH_YEAR), color = scheme.primary) }
                        if (q.skippable) {
                            TextButton(
                                onClick = { focus.clearFocus(force = true); onSkipQuestion(q.questionKey) },
                                enabled = !recomputing && !saving,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("story-followup-skip-${q.questionKey}")
                            ) { Text(strings.text(UiTextStory.REVIEW_SKIP), color = scheme.onSurfaceVariant) }
                        }
                    }
                } else {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = titleText,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        Text(
                            text = reasonText,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                        if (birthQuestion && expanded) {
                            TapOnlyBirthYearPicker(
                                selectedDecade = birthDecade,
                                onSelectDecade = { birthDecade = it },
                                onSelectYear = { year ->
                                    focus.clearFocus(force = true)
                                    birthDecade = null
                                    onAcceptBirthYear(year)
                                }
                            )
                        }
                        if (baseQuestion && expanded) {
                            StoryTravelBasePicker(
                                api = travelDataApi,
                                enabled = !recomputing && !saving,
                                onChoose = { place ->
                                    focus.clearFocus(force = true)
                                    expanded = false
                                    onAcceptTravelBase(place)
                                }
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (baseQuestion && !expanded) {
                                Button(
                                    onClick = { expanded = true },
                                    enabled = !recomputing && !saving,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-followup-open-base")
                                ) { Text(strings.text(UiTextStory.REVIEW_CHOOSE_BASE)) }
                            }
                            if (q.skippable) {
                                TextButton(
                                    onClick = { focus.clearFocus(force = true); onSkipQuestion(q.questionKey) },
                                    enabled = !recomputing && !saving,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-followup-skip-${q.questionKey}")
                                ) { Text(strings.text(UiTextStory.REVIEW_SKIP)) }
                            }
                        }
                    }
                }
            }
        }

        // Editable inferred-origin assumptions
        reconstruction.assumptions.forEach { assumption ->
            AssumptionStrip(
                assumption = assumption,
                chosenForStory = reviewBaseId != null && assumption.geoEntityId == reviewBaseId && assumption.kind == "SAVED_BASE",
                onRemove = { focus.clearFocus(force = true); onRemoveAssumption(assumption.assumptionKey) }
            )
        }

        // Signature Places memory-recovery banner with PlaceArt preview
        if (reconstruction.suggestions.isNotEmpty()) {
            Surface(
                onClick = { focus.clearFocus(force = true); onOpenSuggestions() },
                shape = RoundedCornerShape(18.dp),
                color = scheme.primaryContainer,
                border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().testTag("story-suggestions-banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.surface.copy(alpha = 0.8f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            StoryPlaceArt(
                                artKey = null,
                                category = CollectibleCategory.UNESCO,
                                state = InkState.WANT,
                                size = 30.dp,
                                darkTheme = true,
                                plateBackground = false
                            )
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = strings.text(UiTextStory.REVIEW_SUGGESTIONS_BANNER, reconstruction.suggestions.size),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        Text(
                            text = strings.text(UiTextStory.REVIEW_SUGGESTIONS_INCLUDED, selectedSuggestionsCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = strings.text(UiTextStory.REVIEW_REVIEW_ACTION),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.primary
                    )
                }
            }
        }

        // Responsive editorial journey showcase
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wide = effectiveWidth >= 840f
            if (wide && reconstruction.journeys.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(0.38f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        reconstruction.journeys.forEach { journey ->
                            JourneyOverviewTile(
                                journey = journey,
                                selected = journey.clientKey == selectedJourneyKey,
                                onSelect = {
                                    selectedJourneyKey = journey.clientKey
                                    editingJourneyKey = null
                                    editingVisitTarget = null
                                },
                                onToggleIncluded = { onToggleJourneyIncluded(journey.clientKey) }
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(0.62f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        val active = reconstruction.journeys.firstOrNull { it.clientKey == selectedJourneyKey }
                            ?: reconstruction.journeys.first()
                        StoryJourneyShowcase(
                            journey = active,
                            isEditing = editingJourneyKey == active.clientKey,
                            editingVisit = editingVisitTarget?.takeIf { it.first == active.clientKey }?.second,
                            mapHeightDp = 280,
                            onStartEdit = { editingJourneyKey = if (editingJourneyKey == active.clientKey) null else active.clientKey },
                            onApplyEdit = { payload ->
                                onUpdateJourney(active.clientKey, payload)
                                editingJourneyKey = null
                            },
                            onCancelEdit = { editingJourneyKey = null },
                            onToggleIncluded = { onToggleJourneyIncluded(active.clientKey) },
                            onToggleVisitIncluded = { vKey -> onToggleVisitIncluded(active.clientKey, vKey) },
                            onToggleJustTheTown = { vKey -> onToggleJustTheTown(active.clientKey, vKey) },
                            onOpenPicker = { v -> candidatePickerTarget = Triple(active.clientKey, v.clientKey, v.candidates) },
                            onStartEditVisit = { v -> editingVisitTarget = active.clientKey to v },
                            onApplyVisit = { u -> onUpdateVisit(active.clientKey, u); editingVisitTarget = null },
                            onCancelVisit = { editingVisitTarget = null },
                            onToggleFlightIncluded = { fKey -> onToggleFlightIncluded(active.clientKey, fKey) },
                            onUpdateFlight = { onUpdateFlight(active.clientKey, it) }
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    reconstruction.journeys.forEach { journey ->
                        StoryJourneyShowcase(
                            journey = journey,
                            isEditing = editingJourneyKey == journey.clientKey,
                            editingVisit = editingVisitTarget?.takeIf { it.first == journey.clientKey }?.second,
                            mapHeightDp = 216,
                            onStartEdit = { editingJourneyKey = if (editingJourneyKey == journey.clientKey) null else journey.clientKey },
                            onApplyEdit = { payload ->
                                onUpdateJourney(journey.clientKey, payload)
                                editingJourneyKey = null
                            },
                            onCancelEdit = { editingJourneyKey = null },
                            onToggleIncluded = { onToggleJourneyIncluded(journey.clientKey) },
                            onToggleVisitIncluded = { vKey -> onToggleVisitIncluded(journey.clientKey, vKey) },
                            onToggleJustTheTown = { vKey -> onToggleJustTheTown(journey.clientKey, vKey) },
                            onOpenPicker = { v -> candidatePickerTarget = Triple(journey.clientKey, v.clientKey, v.candidates) },
                            onStartEditVisit = { v -> editingVisitTarget = journey.clientKey to v },
                            onApplyVisit = { u -> onUpdateVisit(journey.clientKey, u); editingVisitTarget = null },
                            onCancelVisit = { editingVisitTarget = null },
                            onToggleFlightIncluded = { fKey -> onToggleFlightIncluded(journey.clientKey, fKey) },
                            onUpdateFlight = { onUpdateFlight(journey.clientKey, it) }
                        )
                    }
                }
            }
        }

        // A standalone mention is a real record, not a synthetic journey. It must
        // be visible and editable before the user gives consent to save it.
        if (reconstruction.standaloneVisits.isNotEmpty() || reconstruction.standaloneFlights.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("story-standalone-records"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = strings.text(
                        when {
                            reconstruction.standaloneFlights.isEmpty() -> if (reconstruction.journeys.isEmpty()) UiTextStory.JOURNEY_PLACES else UiTextStory.REVIEW_STANDALONE
                            reconstruction.journeys.isEmpty() && reconstruction.standaloneVisits.isEmpty() -> UiTextStory.JOURNEY_FLIGHTS
                            else -> UiTextStory.REVIEW_STANDALONE
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() }
                )
                editingVisitTarget?.takeIf { it.first == null }?.second?.let { visit ->
                    InlineVisitEditor(
                        visit = visit,
                        journeyTime = null,
                        onApply = { updated -> onUpdateVisit(null, updated); editingVisitTarget = null },
                        onCancel = { editingVisitTarget = null }
                    )
                }
                if (reconstruction.standaloneVisits.isNotEmpty()) {
                    ReviewPlacesGrid(
                        visits = reconstruction.standaloneVisits,
                        orderMode = "UNORDERED",
                        onToggleIncluded = { onToggleVisitIncluded(null, it) },
                        onToggleJustTheTown = { onToggleJustTheTown(null, it) },
                        onOpenPicker = { visit -> candidatePickerTarget = Triple(null, visit.clientKey, visit.candidates) },
                        onEditVisit = { visit -> editingVisitTarget = null to visit }
                    )
                }
                reconstruction.standaloneFlights.forEach { flight ->
                    key(flight.clientKey) {
                        StoryFlightCard(
                            flight = flight,
                            onToggleIncluded = { onToggleFlightIncluded(null, flight.clientKey) },
                            onUpdate = { onUpdateFlight(null, it) }
                        )
                    }
                }
            }
        }

        // Unresolved mentions (honestly surfaced, never dropped)
        if (reconstruction.unresolvedMentions.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surface,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("story-unresolved-card")
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        strings.text(UiTextStory.REVIEW_UNRESOLVED),
                        style = MaterialTheme.typography.labelLarge,
                        color = TripventorySemanticColors.warning
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        reconstruction.unresolvedMentions.forEach { mention ->
                            Surface(shape = RoundedCornerShape(8.dp), color = scheme.surfaceContainerHigh) {
                                Text(
                                    mention,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (needsPassenger) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surface,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(strings.text(UiTextStory.REVIEW_PASSENGER_CONFIRM), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    Switch(
                        checked = passengerNameMatches == true,
                        onCheckedChange = onPassengerConfirmedChanged,
                        modifier = Modifier.testTag("story-passenger-confirm-switch")
                    )
                }
            }
        }

        if (recomputeError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }.testTag("story-recompute-error")
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = recomputeError.ifBlank { strings.text(UiTextStory.REVIEW_SAVE_ERROR) },
                        modifier = Modifier.weight(1f),
                        color = TripventorySemanticColors.onWarningContainer,
                        style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = onRetryRecompute, modifier = Modifier.heightIn(min = 48.dp).testTag("story-recompute-retry")) {
                        Text(strings.text(UiTextStory.INPUT_RETRY))
                    }
                }
            }
        }

        if (hasUnresolvedSelected) {
            Text(
                text = strings.text(UiTextStory.REVIEW_RESOLVE_BEFORE_SAVE),
                style = MaterialTheme.typography.bodySmall,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.fillMaxWidth().testTag("story-resolve-before-save")
            )
        }

        if (saveError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }.testTag("story-save-error")
            ) {
                Text(
                    text = strings.text(saveError.ifBlank { UiTextStory.REVIEW_SAVE_ERROR }),
                    style = MaterialTheme.typography.bodySmall,
                    color = TripventorySemanticColors.onWarningContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (missingTimes) {
            Text(
                text = strings.text(UiTextStory.FLIGHT_TIMES_BEFORE_SAVE),
                style = MaterialTheme.typography.bodySmall,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.fillMaxWidth().testTag("story-flight-times-before-save")
            )
        }

        TextButton(
            onClick = { focus.clearFocus(force = true); onEditTranscript() },
            modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp).testTag("story-review-edit-text")
        ) {
            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
            Text(strings.text(UiTextStory.REVIEW_EDIT_TEXT))
        }
        }

        // Sticky bottom action bar so primary Save CTA is always reachable without scrolling.
        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.6f))
        Surface(
            color = scheme.background,
            tonalElevation = 2.dp,
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().testTag("story-review-footer")
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Button(
                    onClick = { focus.clearFocus(force = true); onSave() },
                    enabled = canSave,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary
                    ),
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .testTag("story-save-btn")
                ) {
                    Text(
                        text = when {
                            saving -> strings.text(UiTextStory.REVIEW_SAVING)
                            recomputing -> strings.text(UiTextStory.REVIEW_RECOMPUTING)
                            else -> strings.text(UiTextStory.REVIEW_SAVE, totalToSave)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    candidatePickerTarget?.let { (jKey, vKey, candidates) ->
        AlertDialog(
            onDismissRequest = { candidatePickerTarget = null },
            title = { Text(strings.text(UiTextStory.REVIEW_PICK_PLACE)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    candidates.forEach { cand ->
                        OutlinedButton(
                            onClick = {
                                focus.clearFocus(force = true)
                                candidatePickerTarget = null
                                onPickCandidate(jKey, vKey, cand)
                            },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("candidate-${cand.geoEntityId}")
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                cand.flagEmoji?.takeIf { it.isNotBlank() }?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true, emojiSize = 15.sp) }
                                Text(listOfNotNull(cand.displayName, cand.countryName).joinToString(" · "))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { candidatePickerTarget = null }) { Text(strings.text(UiText.COMMON_CANCEL)) }
            }
        )
    }
}

/** A review-only choice of a canonical city or country, never free-text or a settings write. */
@Composable
private fun StoryTravelBasePicker(api: TravelDataApi, enabled: Boolean, onChoose: (PlaceDto) -> Unit) {
    val strings = LocalUiStrings.current
    var query by remember { mutableStateOf("") }
    var retry by remember { mutableStateOf(0) }
    val term = query.trim()
    var results by remember(api, term, retry) { mutableStateOf<List<PlaceDto>>(emptyList()) }
    var failed by remember(api, term, retry) { mutableStateOf(false) }
    var loading by remember(api, term, retry) { mutableStateOf(term.length >= 2) }
    LaunchedEffect(api, term, retry) {
        if (term.length < 2) return@LaunchedEffect
        delay(300)
        try {
            val cities = api.searchPlaces(term, "CITY")
            val countries = api.searchPlaces(term, "TERRITORIAL_UNIT")
            results = (cities + countries)
                .filter { it.lifecycleStatus == "ACTIVE" && it.entityType in setOf("CITY", "TERRITORIAL_UNIT") }
                .distinctBy { it.geoEntityId }
                .sortedByDescending { it.name.equals(term, ignoreCase = true) }
                .take(6)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        enabled = enabled,
        label = { Text(strings.text(UiTextStory.REVIEW_BASE_QUERY)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("story-base-query")
    )
    when {
        loading -> Text(strings.text(UiTextStory.REVIEW_BASE_LOADING), style = MaterialTheme.typography.bodySmall)
        failed -> {
            Text(strings.text(UiTextStory.REVIEW_BASE_ERROR), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { retry++ }, enabled = enabled) { Text(strings.text(UiTextStory.REVIEW_BASE_RETRY)) }
        }
        term.length >= 2 && results.isEmpty() -> Text(strings.text(UiTextStory.REVIEW_BASE_EMPTY), style = MaterialTheme.typography.bodySmall)
    }
    results.forEach { place ->
        OutlinedButton(
            onClick = { onChoose(place) },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("story-base-result-${place.geoEntityId}")
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(place.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                place.countryName?.takeIf { it.isNotBlank() && it != place.name }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun AssumptionStrip(assumption: StoryAssumptionDto, chosenForStory: Boolean, onRemove: () -> Unit) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = TripventorySemanticColors.warningContainer,
        border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().testTag("story-assumption-${assumption.assumptionKey}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (chosenForStory) {
                        strings.text(UiTextStory.REVIEW_BASE_DEPARTURE, assumption.geoEntityName.orEmpty())
                    } else strings.text(UiTextStory.REVIEW_ASSUMED_ORIGIN, assumption.label),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = TripventorySemanticColors.onWarningContainer
                )
                Text(
                    if (chosenForStory) strings.text(UiTextStory.REVIEW_BASE_CHOSEN) else assumption.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = TripventorySemanticColors.onWarningContainer
                )
            }
            TextButton(
                onClick = onRemove,
                modifier = Modifier.heightIn(min = 48.dp).testTag("story-assumption-remove-${assumption.assumptionKey}")
            ) {
                Text(strings.text(UiTextStory.REVIEW_REMOVE))
            }
        }
    }
}

private fun sortedStoryFlags(journey: StoryJourneyDraftDto): List<String> =
    journey.visits
        .filter { !it.flagEmoji.isNullOrBlank() }
        .sortedBy { (it.countryName ?: it.flagEmoji).orEmpty().lowercase() }
        .mapNotNull { it.flagEmoji }
        .distinct()

@Composable
private fun JourneyOverviewTile(
    journey: StoryJourneyDraftDto,
    selected: Boolean,
    onSelect: () -> Unit,
    onToggleIncluded: () -> Unit
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val lead = journey.visits.firstOrNull()
    val flags = sortedStoryFlags(journey)
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) scheme.primaryContainer else scheme.surface,
        border = BorderStroke(1.dp, if (selected) scheme.primary else scheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("story-journey-tile-${journey.clientKey}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(shape = RoundedCornerShape(12.dp), color = scheme.surfaceContainerHigh, modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    StoryPlaceArt(
                        artKey = lead?.artSlug,
                        category = storyArtCategoryFor(lead?.entityType, lead?.mappedFromCityId, lead?.displayName),
                        state = if (journey.included) InkState.WANT else InkState.GHOST,
                        size = 34.dp,
                        darkTheme = true,
                        plateBackground = false
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    journey.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (flags.isNotEmpty()) TripFlagRow(flags, preferStableCountryCodes = true)
                val meta = listOfNotNull(
                    formatStoryPeriod(journey.time, strings).ifBlank { null },
                    strings.text(UiTextStory.HERO_PLACES_COUNT, journey.visits.count { it.included })
                ).joinToString(" · ")
                Text(
                    meta,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    if (journey.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (journey.included) scheme.onSurfaceVariant else scheme.primary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoryJourneyShowcase(
    journey: StoryJourneyDraftDto,
    isEditing: Boolean,
    editingVisit: StoryVisitDraftDto?,
    mapHeightDp: Int,
    onStartEdit: () -> Unit,
    onApplyEdit: (JourneyEditPayload) -> Unit,
    onCancelEdit: () -> Unit,
    onToggleIncluded: () -> Unit,
    onToggleVisitIncluded: (String) -> Unit,
    onToggleJustTheTown: (String) -> Unit,
    onOpenPicker: (StoryVisitDraftDto) -> Unit,
    onStartEditVisit: (StoryVisitDraftDto) -> Unit,
    onApplyVisit: (StoryVisitDraftDto) -> Unit,
    onCancelVisit: () -> Unit,
    onToggleFlightIncluded: (String) -> Unit,
    onUpdateFlight: (StoryFlightDraftDto) -> Unit
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val lead = journey.visits.firstOrNull { it.included } ?: journey.visits.firstOrNull()
    val flags = sortedStoryFlags(journey)
    val pins = journey.visits.filter { it.included && it.latitude != null && it.longitude != null }.map {
        StoryMapPin(it.clientKey, it.displayName ?: it.rawMention, it.latitude!!, it.longitude!!, it.orderRank, it.isRepeatInStory)
    }
    val originCoord = if (journey.originLatitude != null && journey.originLongitude != null) {
        GeoCoordinate(journey.originLatitude!!, journey.originLongitude!!)
    } else null
    val returnCoord = if (journey.returnLatitude != null && journey.returnLongitude != null) {
        GeoCoordinate(journey.returnLatitude!!, journey.returnLongitude!!)
    } else null

    Column(
        modifier = Modifier.fillMaxWidth().testTag("story-journey-card-${journey.clientKey}"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        StoryDestinationHero(
            title = journey.title,
            time = journey.time,
            orderMode = journey.orderMode,
            flags = flags,
            originLabel = journey.originLabel,
            originSource = journey.originSource,
            originReason = journey.originReason,
            returnLabel = journey.returnLabel,
            confirmed = false,
            leadArtKey = lead?.artSlug,
            leadCategory = storyArtCategoryFor(lead?.entityType, lead?.mappedFromCityId, lead?.displayName),
            stopsCount = journey.visits.count { it.included },
            flightsCount = journey.flights.count { it.included },
            trailingAction = { stackedBelowIdentity ->
                val actions: @Composable () -> Unit = {
                    TextButton(onClick = onStartEdit, modifier = Modifier.heightIn(min = 48.dp).testTag("story-edit-journey-${journey.clientKey}")) {
                        Text(strings.text(UiTextStory.REVIEW_EDIT), style = MaterialTheme.typography.labelSmall, color = scheme.primary)
                    }
                    TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp).testTag("story-toggle-journey-${journey.clientKey}")) {
                        Text(
                            if (journey.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (journey.included) scheme.onSurfaceVariant else scheme.primary
                        )
                    }
                }
                if (stackedBelowIdentity) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        actions()
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        actions()
                    }
                }
            }
        )

        if (isEditing) {
            InlineJourneyEditor(
                initialTitle = journey.title,
                initialOrderMode = journey.orderMode,
                initialTime = journey.time,
                initialOriginLabel = journey.originLabel,
                initialReturnLabel = journey.returnLabel,
                initialNotes = journey.notes,
                initialLegs = journey.legs,
                orderedVisits = journey.visits
                    .filter { it.included }
                    .sortedBy { it.orderRank ?: Int.MAX_VALUE }
                    .map { it.clientKey to (it.displayName ?: it.rawMention) },
                onApply = onApplyEdit,
                onCancel = onCancelEdit
            )
        }

        if (pins.isNotEmpty()) {
            StoryJourneyMap(
                pins = pins,
                legs = journey.legs,
                orderMode = journey.orderMode,
                confirmed = false,
                originCoord = originCoord,
                returnCoord = returnCoord,
                mapHeightDp = mapHeightDp
            )
        }

        if (journey.orderMode == "PARTIAL") {
            PartialOrderDiagram(
                legs = journey.legs,
                stopNames = journey.visits.filter { it.included }.map { it.displayName ?: it.rawMention },
                hasAdditionalStops = journey.hasAdditionalUnlistedStops,
                originLabel = journey.originLabel,
                returnLabel = journey.returnLabel
            )
        }

        MultimodalTransportStages(
            legs = journey.legs,
            journeyOriginLabel = journey.originLabel,
            journeyReturnLabel = journey.returnLabel
        )

        editingVisit?.let { v ->
            InlineVisitEditor(
                visit = v,
                journeyTime = journey.time,
                onApply = onApplyVisit,
                onCancel = onCancelVisit
            )
        }

        if (journey.visits.isNotEmpty()) {
            ReviewPlacesGrid(
                visits = journey.visits,
                orderMode = journey.orderMode,
                onToggleIncluded = onToggleVisitIncluded,
                onToggleJustTheTown = onToggleJustTheTown,
                onOpenPicker = onOpenPicker,
                onEditVisit = onStartEditVisit
            )
        }

        journey.flights.forEach { flight ->
            key(flight.clientKey) {
                StoryFlightCard(flight = flight, onToggleIncluded = { onToggleFlightIncluded(flight.clientKey) }, onUpdate = onUpdateFlight)
            }
        }
    }
}
