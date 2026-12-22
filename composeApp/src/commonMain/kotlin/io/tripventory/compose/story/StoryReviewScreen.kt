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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.api.StoryAssumptionDto
import io.tripventory.shared.api.StoryCandidatePlaceDto
import io.tripventory.shared.api.StoryJourneyDraftDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryVisitDraftDto

/**
 * Key editorial Story Review screen (§5, §6, §9–§11).
 * - Mobile-first 390 px layout; recomposes into two panes (overview beside selected journey) at `≥ 840.dp`.
 * - Listen-first inline skippable birth-year prompt (tap-only down to 1900).
 * - OD-64 one-tap **"Just the town" / "Tylko miasto"** toggle on substituted visits.
 * - Fuzzy candidate picker (e.g. `"Mariacel"` → Mariazell), editable assumptions, repeat badges, flights.
 * - Sticky brand-blue Save CTA showing exact counts to write (including preselected Signature Places).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryReviewScreen(
    reconstruction: StoryReconstructionDto,
    saving: Boolean,
    saveError: String?,
    passengerNameMatches: Boolean?,
    onToggleJourneyIncluded: (journeyKey: String) -> Unit,
    onToggleVisitIncluded: (journeyKey: String, visitKey: String) -> Unit,
    onToggleJustTheTown: (journeyKey: String, visitKey: String) -> Unit,
    onPickCandidate: (journeyKey: String, visitKey: String, candidate: StoryCandidatePlaceDto) -> Unit,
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
    var selectedJourneyKey by remember(reconstruction.journeys) {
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
    val canSave = !saving && totalToSave > 0 && (!needsPassenger || passengerNameMatches == true)

    Column(
        modifier = modifier.fillMaxWidth().testTag("story-review-screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Editorial header
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = strings.text(UiTextStory.REVIEW_TITLE),
                style = MaterialTheme.typography.headlineSmall,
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

        // Assumptions strip (inferred origins, editable/removable in one tap)
        reconstruction.assumptions.forEach { assumption ->
            AssumptionStrip(
                assumption = assumption,
                onRemove = { focus.clearFocus(force = true); onRemoveAssumption(assumption.assumptionKey) }
            )
        }

        // Signature Places review banner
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
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.text(UiTextStory.REVIEW_SUGGESTIONS_BANNER, reconstruction.suggestions.size),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${strings.text(UiTextStory.REVIEW_REVIEW_ACTION)} ($selectedSuggestionsCount)",
                        style = MaterialTheme.typography.labelLarge,
                        color = StoryPalette.BrandBlue
                    )
                }
            }
        }

        // Responsive journey layout: stacked cards at < 840.dp, side-by-side overview + detail at ≥ 840.dp
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            if (wide && reconstruction.journeys.size > 1) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(0.45f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        reconstruction.journeys.forEach { journey ->
                            JourneyOverviewTile(
                                journey = journey,
                                selected = journey.clientKey == selectedJourneyKey,
                                onSelect = { selectedJourneyKey = journey.clientKey },
                                onToggleIncluded = { onToggleJourneyIncluded(journey.clientKey) }
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(0.55f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val active = reconstruction.journeys.firstOrNull { it.clientKey == selectedJourneyKey }
                            ?: reconstruction.journeys.first()
                        StoryJourneyCard(
                            journey = active,
                            onToggleIncluded = { onToggleJourneyIncluded(active.clientKey) },
                            onToggleVisitIncluded = { vKey -> onToggleVisitIncluded(active.clientKey, vKey) },
                            onToggleJustTheTown = { vKey -> onToggleJustTheTown(active.clientKey, vKey) },
                            onOpenPicker = { vKey, cands -> candidatePickerTarget = Triple(active.clientKey, vKey, cands) }
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    reconstruction.journeys.forEach { journey ->
                        StoryJourneyCard(
                            journey = journey,
                            onToggleIncluded = { onToggleJourneyIncluded(journey.clientKey) },
                            onToggleVisitIncluded = { vKey -> onToggleVisitIncluded(journey.clientKey, vKey) },
                            onToggleJustTheTown = { vKey -> onToggleJustTheTown(journey.clientKey, vKey) },
                            onOpenPicker = { vKey, cands -> candidatePickerTarget = Triple(journey.clientKey, vKey, cands) }
                        )
                    }
                }
            }
        }

        // Unresolved mentions (honestly listed, never silently dropped)
        if (reconstruction.unresolvedMentions.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.Surface,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("story-unresolved-card")
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.text(UiTextStory.REVIEW_UNRESOLVED),
                        style = MaterialTheme.typography.labelLarge,
                        color = StoryPalette.Warning
                    )
                    reconstruction.unresolvedMentions.forEach { mention ->
                        Text("• $mention", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                    Text(
                        text = strings.text(UiTextStory.REVIEW_PASSENGER_CONFIRM),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = passengerNameMatches == true,
                        onCheckedChange = onPassengerConfirmedChanged,
                        modifier = Modifier.testTag("story-passenger-confirm-switch")
                    )
                }
            }
        }

        if (saveError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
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

        // Primary Save CTA (brand blue before confirmation, explicit count including preselected suggestions)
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
                text = if (saving) strings.text(UiTextStory.REVIEW_SAVING)
                else strings.text(UiTextStory.REVIEW_SAVE, totalToSave),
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
            TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp)) {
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
    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) StoryPalette.BrandBlueContainer else StoryPalette.Surface,
        border = BorderStroke(1.dp, if (selected) StoryPalette.BrandBlue else StoryPalette.SubtleBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(journey.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val period = formatStoryPeriod(journey.time)
                if (period.isNotBlank()) {
                    Text(period, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(if (journey.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoryJourneyCard(
    journey: StoryJourneyDraftDto,
    onToggleIncluded: () -> Unit,
    onToggleVisitIncluded: (String) -> Unit,
    onToggleJustTheTown: (String) -> Unit,
    onOpenPicker: (String, List<StoryCandidatePlaceDto>) -> Unit
) {
    val strings = LocalUiStrings.current
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = StoryPalette.Surface,
        border = BorderStroke(1.dp, if (journey.included) StoryPalette.SubtleBorder else StoryPalette.Warning.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("story-journey-card-${journey.clientKey}")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(journey.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    val period = formatStoryPeriod(journey.time)
                    val flags = journey.visits.mapNotNull { it.flagEmoji }.distinct().joinToString(" ")
                    Text(
                        text = listOfNotNull(flags.ifBlank { null }, period.ifBlank { null }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(if (journey.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE))
                }
            }

            if (journey.orderMode == "UNORDERED" && journey.visits.size > 1) {
                Text(strings.text(UiTextStory.REVIEW_UNORDERED_NOTE), style = MaterialTheme.typography.bodySmall, color = StoryPalette.Warning)
            } else if (journey.orderMode == "PARTIAL") {
                Text(strings.text(UiTextStory.REVIEW_PARTIAL_NOTE), style = MaterialTheme.typography.bodySmall, color = StoryPalette.Warning)
            }

            if (journey.legs.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    journey.legs.forEach { leg ->
                        Surface(shape = RoundedCornerShape(10.dp), color = StoryPalette.SurfaceHigh) {
                            Text(
                                text = leg.travelMode.lowercase().replaceFirstChar(Char::uppercase),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = StoryPalette.SubtleBorder)

            journey.visits.forEach { visit ->
                StoryVisitRow(
                    visit = visit,
                    onToggleIncluded = { onToggleVisitIncluded(visit.clientKey) },
                    onToggleJustTheTown = { onToggleJustTheTown(visit.clientKey) },
                    onOpenPicker = { onOpenPicker(visit.clientKey, visit.candidates) }
                )
            }

            journey.flights.forEach { flight ->
                Surface(shape = RoundedCornerShape(12.dp), color = StoryPalette.SurfaceHigh, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "${flight.originIata ?: flight.originLabel ?: "?"} → ${flight.destinationIata ?: flight.destinationLabel ?: "?"}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = listOfNotNull(flight.flightNumber, flight.departureDate).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StoryVisitRow(
    visit: StoryVisitDraftDto,
    onToggleIncluded: () -> Unit,
    onToggleJustTheTown: () -> Unit,
    onOpenPicker: () -> Unit
) {
    val strings = LocalUiStrings.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag("story-visit-row-${visit.clientKey}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(shape = RoundedCornerShape(10.dp), color = StoryPalette.SurfaceHigh, modifier = Modifier.size(36.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Text(visit.flagEmoji ?: "·", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = visit.displayName ?: visit.rawMention,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (visit.included) FontWeight.Medium else FontWeight.Normal,
                color = if (visit.included) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (visit.isRepeatInStory) {
                    Text(strings.text(UiTextStory.REVIEW_REPEAT_BADGE), style = MaterialTheme.typography.labelSmall, color = StoryPalette.BrandBlue)
                } else if (visit.alreadyInHistory) {
                    Text(strings.text(UiTextStory.REVIEW_EXISTING_BADGE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (visit.geoEntityId != null) {
                    Text(strings.text(UiTextStory.REVIEW_NEW_BADGE), style = MaterialTheme.typography.labelSmall, color = StoryPalette.BrandBlue)
                }
                if (visit.rawMention != visit.displayName && visit.displayName != null) {
                    Text("“${visit.rawMention}”", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (visit.mappedFromCityId != null || visit.justTheTown) {
                TextButton(
                    onClick = onToggleJustTheTown,
                    modifier = Modifier.heightIn(min = 36.dp).testTag("story-just-town-${visit.clientKey}")
                ) {
                    Text(
                        text = if (visit.justTheTown) strings.text(UiTextStory.REVIEW_SHOW_ATTRACTION)
                        else strings.text(UiTextStory.REVIEW_JUST_THE_TOWN),
                        style = MaterialTheme.typography.labelSmall,
                        color = StoryPalette.BrandBlue
                    )
                }
            }
            if (visit.needsResolution && visit.candidates.isNotEmpty()) {
                TextButton(
                    onClick = onOpenPicker,
                    modifier = Modifier.heightIn(min = 36.dp).testTag("story-pick-place-${visit.clientKey}")
                ) {
                    Text(strings.text(UiTextStory.REVIEW_PICK_PLACE), style = MaterialTheme.typography.labelSmall, color = StoryPalette.Warning)
                }
            }
        }
        TextButton(onClick = onToggleIncluded, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(if (visit.included) strings.text(UiTextStory.REVIEW_REMOVE) else strings.text(UiTextStory.REVIEW_RESTORE))
        }
    }
}
