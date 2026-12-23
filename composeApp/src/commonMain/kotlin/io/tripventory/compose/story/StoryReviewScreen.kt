package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.StoryAssumptionDto
import io.tripventory.shared.api.StoryCandidatePlaceDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.GeoCoordinate

/**
 * Redesigned editorial Story Review screen (§5, §6, §9–§11, PRODUCT_PRINCIPLES §5).
 * - Destination-led hero compositions with canonical [PlaceArt].
 * - Genuine interactive maps ([StoryJourneyMap]): independent pins for `UNORDERED`,
 *   cluster halo + outbound/return anchor arcs for `PARTIAL`, numbered path only for `ORDERED`.
 * - Distinct multimodal transport stages ([MultimodalTransportStages]) & [PartialOrderDiagram].
 * - Visual visited-place grid ([ReviewPlacesGrid]) with OD-64 `"Just the town"`, fuzzy picker,
 *   and inline editors ([InlineJourneyEditor], [InlineVisitEditor]).
 * - Intentional mobile (390 px) & wide desktop (≥ 840 dp two-pane) compositions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryReviewScreen(
    reconstruction: StoryReconstructionDto,
    saving: Boolean,
    recomputing: Boolean,
    recomputeError: String?,
    onRetryRecompute: () -> Unit,
    saveError: String?,
    passengerNameMatches: Boolean?,
    onToggleJourneyIncluded: (journeyKey: String) -> Unit,
    onToggleVisitIncluded: (journeyKey: String, visitKey: String) -> Unit,
    onToggleJustTheTown: (journeyKey: String, visitKey: String) -> Unit,
    onPickCandidate: (journeyKey: String, visitKey: String, candidate: StoryCandidatePlaceDto) -> Unit,
    onUpdateJourney: (
        journeyKey: String,
        title: String,
        orderMode: String,
        time: StoryTimeDto,
        originLabel: String?,
        originCleared: Boolean,
        notes: String?,
        legs: List<StoryLegDraftDto>
    ) -> Unit,
    onUpdateVisit: (journeyKey: String, updated: StoryVisitDraftDto) -> Unit,
    onToggleFlightIncluded: (journeyKey: String, flightKey: String) -> Unit,
    onRemoveAssumption: (assumptionKey: String) -> Unit,
    onAcceptBirthYear: (Int) -> Unit,
    onSkipQuestion: (questionKey: String) -> Unit,
    onOpenSuggestions: () -> Unit,
    onPassengerConfirmedChanged: (Boolean) -> Unit,
    onEditTranscript: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var birthDecade by remember { mutableStateOf<Int?>(null) }
    var candidatePickerTarget by remember { mutableStateOf<Triple<String, String, List<StoryCandidatePlaceDto>>?>(null) }
    var editingJourneyKey by remember { mutableStateOf<String?>(null) }
    var editingVisitTarget by remember { mutableStateOf<Pair<String, StoryVisitDraftDto>?>(null) }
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
    val canSave = !saving && !recomputing && recomputeError == null && totalToSave > 0 && (!needsPassenger || passengerNameMatches == true)

    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = 28.dp).testTag("story-review-screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Editorial header + compact stat strip
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = strings.text(UiTextStory.REVIEW_TITLE),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = strings.text(
                    UiTextStory.REVIEW_SUMMARY,
                    includedJourneys.size,
                    includedVisitsCount,
                    includedFlightsCount
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("story-review-summary")
            )
        }

        // Listen first, ask later — skippable inline follow-up (e.g. birth year)
        reconstruction.followUpQuestions.forEach { q ->
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("story-followup-${q.questionKey}")
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = q.prompt.ifBlank { strings.text(UiTextStory.REVIEW_ASK_BIRTH_TITLE) },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(q.reason, style = MaterialTheme.typography.bodySmall, color = StoryPalette.Warning)
                    if (q.kind == "BIRTH_YEAR") {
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
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onSkipQuestion(q.questionKey) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-followup-skip-${q.questionKey}")
                    ) { Text(strings.text(UiTextStory.REVIEW_SKIP)) }
                }
            }
        }

        // Editable inferred-origin assumptions
        reconstruction.assumptions.forEach { assumption ->
            AssumptionStrip(
                assumption = assumption,
                onRemove = { focus.clearFocus(force = true); onRemoveAssumption(assumption.assumptionKey) }
            )
        }

        // Signature Places memory-recovery banner with PlaceArt preview
        if (reconstruction.suggestions.isNotEmpty()) {
            Surface(
                onClick = { focus.clearFocus(force = true); onOpenSuggestions() },
                shape = RoundedCornerShape(18.dp),
                color = StoryPalette.BrandBlueContainer,
                border = BorderStroke(1.dp, StoryPalette.BrandBlue.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().testTag("story-suggestions-banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = StoryPalette.Surface.copy(alpha = 0.8f),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            PlaceArt(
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
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "$selectedSuggestionsCount included in save",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = strings.text(UiTextStory.REVIEW_REVIEW_ACTION),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = StoryPalette.BrandBlue
                    )
                }
            }
        }

        // Responsive editorial journey showcase
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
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
                            onApplyEdit = { t, om, tm, orig, cleared, n, legs ->
                                onUpdateJourney(active.clientKey, t, om, tm, orig, cleared, n, legs)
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
                            onToggleFlightIncluded = { fKey -> onToggleFlightIncluded(active.clientKey, fKey) }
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
                            onApplyEdit = { t, om, tm, orig, cleared, n, legs ->
                                onUpdateJourney(journey.clientKey, t, om, tm, orig, cleared, n, legs)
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
                            onToggleFlightIncluded = { fKey -> onToggleFlightIncluded(journey.clientKey, fKey) }
                        )
                    }
                }
            }
        }

        // Unresolved mentions (honestly surfaced, never dropped)
        if (reconstruction.unresolvedMentions.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.Surface,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("story-unresolved-card")
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.text(UiTextStory.REVIEW_UNRESOLVED), style = MaterialTheme.typography.labelLarge, color = StoryPalette.Warning)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        reconstruction.unresolvedMentions.forEach { mention ->
                            Surface(shape = RoundedCornerShape(8.dp), color = StoryPalette.SurfaceHigh) {
                                Text(mention, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        }
                    }
                }
            }
        }

        if (needsPassenger) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.Surface,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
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
                color = StoryPalette.WarningContainer,
                modifier = Modifier.fillMaxWidth().testTag("story-recompute-error")
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(recomputeError.ifBlank { strings.text(UiTextStory.REVIEW_SAVE_ERROR) },
                        modifier = Modifier.weight(1f), color = StoryPalette.Warning,
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = onRetryRecompute, modifier = Modifier.testTag("story-recompute-retry")) {
                        Text(strings.text(UiTextStory.INPUT_RETRY))
                    }
                }
            }
        }

        if (saveError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("story-save-error")
            ) {
                Text(
                    text = saveError.ifBlank { strings.text(UiTextStory.REVIEW_SAVE_ERROR) },
                    style = MaterialTheme.typography.bodySmall,
                    color = StoryPalette.Warning,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        // Primary Save CTA (brand blue before confirmation, exact write count)
        Button(
            onClick = { focus.clearFocus(force = true); onSave() },
            enabled = canSave,
            colors = ButtonDefaults.buttonColors(
                containerColor = StoryPalette.BrandBlue,
                contentColor = StoryPalette.Background
            ),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("story-save-btn")
        ) {
            Text(
                text = when {
                    saving -> strings.text(UiTextStory.REVIEW_SAVING)
                    recomputing -> strings.text(UiTextStory.STAGE_CHECKING)
                    else -> strings.text(UiTextStory.REVIEW_SAVE, totalToSave)
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        }

        TextButton(
            onClick = { focus.clearFocus(force = true); onEditTranscript() },
            modifier = Modifier.heightIn(min = 48.dp)
        ) { Text(strings.text(UiTextStory.REVIEW_EDIT), color = MaterialTheme.colorScheme.onSurfaceVariant) }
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
                            Text(listOfNotNull(cand.flagEmoji, cand.displayName, cand.countryName).joinToString(" · "))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { candidatePickerTarget = null }) { Text(strings.text(UiTextStory.INPUT_CANCEL)) }
            }
        )
    }
}

@Composable
private fun AssumptionStrip(assumption: StoryAssumptionDto, onRemove: () -> Unit) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StoryPalette.WarningContainer,
        border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().testTag("story-assumption-${assumption.assumptionKey}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = strings.text(UiTextStory.REVIEW_ASSUMED_ORIGIN, assumption.label),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(assumption.reason, style = MaterialTheme.typography.bodySmall, color = StoryPalette.Warning)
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

@Composable
private fun JourneyOverviewTile(
    journey: StoryJourneyDraftDto,
    selected: Boolean,
    onSelect: () -> Unit,
    onToggleIncluded: () -> Unit
) {
    val strings = LocalUiStrings.current
    val lead = journey.visits.firstOrNull()
    val flags = journey.visits.mapNotNull { it.flagEmoji }.distinct().joinToString(" ")
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) StoryPalette.BrandBlueContainer else StoryPalette.Surface,
        border = BorderStroke(1.dp, if (selected) StoryPalette.BrandBlue else StoryPalette.SubtleBorder),
        modifier = Modifier.fillMaxWidth().testTag("story-journey-tile-${journey.clientKey}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(shape = RoundedCornerShape(12.dp), color = StoryPalette.SurfaceHigh, modifier = Modifier.size(44.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    PlaceArt(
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    flags.ifBlank { null },
                    formatStoryPeriod(journey.time).ifBlank { null },
                    "${journey.visits.count { it.included }} places"
                ).joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    if (journey.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

@Composable
private fun StoryJourneyShowcase(
    journey: StoryJourneyDraftDto,
    isEditing: Boolean,
    editingVisit: StoryVisitDraftDto?,
    mapHeightDp: Int,
    onStartEdit: () -> Unit,
    onApplyEdit: (String, String, StoryTimeDto, String?, Boolean, String?, List<StoryLegDraftDto>) -> Unit,
    onCancelEdit: () -> Unit,
    onToggleIncluded: () -> Unit,
    onToggleVisitIncluded: (String) -> Unit,
    onToggleJustTheTown: (String) -> Unit,
    onOpenPicker: (StoryVisitDraftDto) -> Unit,
    onStartEditVisit: (StoryVisitDraftDto) -> Unit,
    onApplyVisit: (StoryVisitDraftDto) -> Unit,
    onCancelVisit: () -> Unit,
    onToggleFlightIncluded: (String) -> Unit
) {
    val strings = LocalUiStrings.current
    val lead = journey.visits.firstOrNull { it.included } ?: journey.visits.firstOrNull()
    val flags = journey.visits.mapNotNull { it.flagEmoji }.distinct()
    val pins = journey.visits.filter { it.included && it.latitude != null && it.longitude != null }.map {
        StoryMapPin(it.clientKey, it.displayName ?: it.rawMention, it.latitude!!, it.longitude!!, it.orderRank, it.isRepeatInStory)
    }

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
            trailingAction = {
                Column(horizontalAlignment = Alignment.End) {
                    TextButton(onClick = onStartEdit, modifier = Modifier.heightIn(min = 40.dp).testTag("story-edit-journey-${journey.clientKey}")) {
                        Text(strings.text(UiTextStory.REVIEW_EDIT), style = MaterialTheme.typography.labelSmall, color = StoryPalette.BrandBlue)
                    }
                    TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 40.dp)) {
                        Text(
                            if (journey.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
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
                initialNotes = journey.notes,
                initialLegs = journey.legs,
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
                originCoord = approximateCountryCenter(journey.originLabel),
                returnCoord = approximateCountryCenter(journey.returnLabel),
                mapHeightDp = mapHeightDp
            )
        }

        if (journey.orderMode == "PARTIAL") {
            PartialOrderDiagram(
                legs = journey.legs,
                stopNames = journey.visits.filter { it.included }.map { it.displayName ?: it.rawMention },
                hasAdditionalStops = journey.hasAdditionalUnlistedStops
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
            StoryFlightCard(flight = flight, onToggleIncluded = { onToggleFlightIncluded(flight.clientKey) })
        }
    }
}

/** Optional coarse anchor coordinate strictly for schematic outbound/return map arcs when origin is country-level. */
internal fun approximateCountryCenter(label: String?): GeoCoordinate? = when (label?.trim()?.lowercase()) {
    "poland", "polska", "polen" -> GeoCoordinate(52.0, 19.0)
    "germany", "niemcy", "deutschland" -> GeoCoordinate(51.1, 10.4)
    "austria", "österreich" -> GeoCoordinate(47.5, 14.5)
    "italy", "włochy", "italien" -> GeoCoordinate(42.5, 12.6)
    "france", "francja", "frankreich" -> GeoCoordinate(46.2, 2.2)
    "united kingdom", "uk", "england" -> GeoCoordinate(53.4, -2.0)
    "spain", "hiszpania", "spanien" -> GeoCoordinate(40.2, -3.7)
    else -> null
}
