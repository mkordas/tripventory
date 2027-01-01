package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import io.tripventory.compose.StepStoryTimeField
import io.tripventory.compose.TravelModeSelector
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.TravelMode

/** Cohesive payload emitted by [InlineJourneyEditor] for both Story Review and Saved Journey Detail. */
internal data class JourneyEditPayload(
    val title: String,
    val orderMode: String,
    val time: StoryTimeDto,
    val originLabel: String?,
    val clearOrigin: Boolean,
    val returnLabel: String?,
    val clearReturn: Boolean,
    val notes: String?,
    val clearNotes: Boolean,
    val legs: List<StoryLegDraftDto>,
    val orderedVisitIds: List<String>
)

/**
 * Inline, Compose-Web-safe editor for a journey's title, chronology, visit ordering,
 * shared tap-only [StepStoryTimeField], origin/return, transport legs, and notes.
 * Reused by both Story Review and Saved Journey Detail (§3.2, §3.8, §10).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineJourneyEditor(
    initialTitle: String,
    initialOrderMode: String,
    initialTime: StoryTimeDto,
    initialOriginLabel: String?,
    initialReturnLabel: String? = null,
    initialNotes: String?,
    initialLegs: List<StoryLegDraftDto>,
    hasFlights: Boolean,
    orderedVisits: List<Pair<String, String>> = emptyList(),
    onApply: (JourneyEditPayload) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current

    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var orderMode by remember(initialOrderMode) { mutableStateOf(initialOrderMode) }
    var time by remember(initialTime) { mutableStateOf(initialTime) }
    var originLabel by remember(initialOriginLabel) { mutableStateOf(initialOriginLabel ?: "") }
    var clearOrigin by remember(initialOriginLabel) { mutableStateOf(false) }
    var returnLabel by remember(initialReturnLabel) { mutableStateOf(initialReturnLabel ?: "") }
    var clearReturn by remember(initialReturnLabel) { mutableStateOf(false) }
    var notes by remember(initialNotes) { mutableStateOf(initialNotes ?: "") }
    var clearNotes by remember(initialNotes) { mutableStateOf(false) }
    var legs by remember(initialLegs) { mutableStateOf(initialLegs) }
    var visitOrder by remember(orderedVisits) { mutableStateOf(orderedVisits) }
    val showPeriod = offersJourneyPeriod(hasFlights, visitOrder.isNotEmpty(), legs)

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().testTag("story-inline-journey-editor")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = strings.text(UiTextStory.EDITOR_JOURNEY_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onBackground
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(strings.text(UiTextStory.EDITOR_TITLE_LABEL)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("story-editor-title")
            )

            // Chronology selector (never fabricates order unless user explicitly selects ORDERED).
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    strings.text(UiTextStory.EDITOR_VISIT_ORDER),
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        "UNORDERED" to strings.text(UiTextStory.EDITOR_ORDER_UNKNOWN),
                        "PARTIAL" to strings.text(UiTextStory.EDITOR_ORDER_PARTIAL),
                        "ORDERED" to strings.text(UiTextStory.EDITOR_ORDER_ORDERED)
                    ).forEach { (code, label) ->
                        FilterChip(
                            selected = orderMode == code,
                            onClick = { focus.clearFocus(force = true); orderMode = code },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = scheme.primaryContainer,
                                selectedLabelColor = scheme.primary
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("story-order-chip-${code.lowercase()}")
                        )
                    }
                }
            }

            // Explicit visit reordering when user chooses ORDERED.
            if (orderMode == "ORDERED" && visitOrder.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("story-editor-order-list")) {
                    visitOrder.forEachIndexed { idx, (id, label) ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = scheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${idx + 1}. $label",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = {
                                        focus.clearFocus(force = true)
                                        if (idx > 0) {
                                            val mutable = visitOrder.toMutableList()
                                            val item = mutable.removeAt(idx)
                                            mutable.add(idx - 1, item)
                                            visitOrder = mutable
                                        }
                                    },
                                    enabled = idx > 0,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-move-up-$id")
                                ) { Text(strings.text(UiTextStory.EDITOR_MOVE_UP)) }
                                TextButton(
                                    onClick = {
                                        focus.clearFocus(force = true)
                                        if (idx < visitOrder.lastIndex) {
                                            val mutable = visitOrder.toMutableList()
                                            val item = mutable.removeAt(idx)
                                            mutable.add(idx + 1, item)
                                            visitOrder = mutable
                                        }
                                    },
                                    enabled = idx < visitOrder.lastIndex,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-move-down-$id")
                                ) { Text(strings.text(UiTextStory.EDITOR_MOVE_DOWN)) }
                            }
                        }
                    }
                }
            }

            // Flight dates belong to individual segments, even when grouped in a journey.
            if (showPeriod) {
                StepStoryTimeField(
                    value = time,
                    onValueChange = { time = it },
                    label = strings.text(UiTextStory.EDITOR_WHEN_LABEL),
                    tag = "story-editor-time"
                )
            }

            // Origin edit / explicit clear
            ClearableFieldRow(
                value = originLabel,
                onValueChange = { originLabel = it; clearOrigin = it.isBlank() },
                label = strings.text(UiTextStory.EDITOR_ORIGIN_LABEL),
                clearLabel = strings.text(UiTextStory.EDITOR_CLEAR),
                fieldTag = "story-editor-origin",
                clearTag = "story-editor-clear-origin",
                showClear = true,
                onClear = { focus.clearFocus(force = true); originLabel = ""; clearOrigin = true }
            )

            // Return edit / explicit clear
            ClearableFieldRow(
                value = returnLabel,
                onValueChange = { returnLabel = it; clearReturn = it.isBlank() },
                label = strings.text(UiTextStory.EDITOR_RETURN_LABEL),
                clearLabel = strings.text(UiTextStory.EDITOR_CLEAR),
                fieldTag = "story-editor-return",
                clearTag = "story-editor-clear-return",
                showClear = true,
                onClear = { focus.clearFocus(force = true); returnLabel = ""; clearReturn = true }
            )

            // Multimodal transport legs mode pickers
            if (legs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        strings.text(UiTextStory.JOURNEY_TRANSPORT),
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.onSurfaceVariant
                    )
                    legs.forEachIndexed { idx, leg ->
                        TravelModeSelector(
                            selected = TravelMode.fromStoryApi(leg.travelMode),
                            strings = strings,
                            enabled = true,
                            tagPrefix = "story-editor-leg-$idx",
                            onSelect = { nextMode ->
                                legs = legs.mapIndexed { i, l -> if (i == idx) l.copy(travelMode = nextMode.name) else l }
                            }
                        )
                    }
                }
            }

            // Notes edit / explicit clear
            ClearableFieldRow(
                value = notes,
                onValueChange = { notes = it; clearNotes = it.isBlank() },
                label = strings.text(UiTextStory.EDITOR_NOTES_LABEL),
                clearLabel = strings.text(UiTextStory.EDITOR_CLEAR),
                fieldTag = "story-editor-notes",
                clearTag = "story-editor-clear-notes",
                singleLine = false,
                minLines = 2,
                maxLines = 4,
                showClear = notes.isNotBlank() || !initialNotes.isNullOrBlank(),
                onClear = { focus.clearFocus(force = true); notes = ""; clearNotes = true }
            )

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { focus.clearFocus(force = true); onCancel() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text(strings.text(UiTextStory.INPUT_CANCEL)) }
                Button(
                    onClick = {
                        focus.clearFocus(force = true)
                        onApply(
                            JourneyEditPayload(
                                title = title.trim().ifBlank { initialTitle },
                                orderMode = orderMode,
                                time = if (showPeriod) time else initialTime,
                                originLabel = originLabel.trim().ifBlank { null },
                                clearOrigin = clearOrigin || (originLabel.isBlank() && !initialOriginLabel.isNullOrBlank()),
                                returnLabel = returnLabel.trim().ifBlank { null },
                                clearReturn = clearReturn || (returnLabel.isBlank() && !initialReturnLabel.isNullOrBlank()),
                                notes = notes.trim().ifBlank { null },
                                clearNotes = clearNotes || (notes.isBlank() && !initialNotes.isNullOrBlank()),
                                legs = legs,
                                orderedVisitIds = visitOrder.map { it.first }
                            )
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-editor-apply")
                ) { Text(strings.text(UiTextStory.REVIEW_APPLY)) }
            }
        }
    }
}

/** Inline visit note + shared [StepStoryTimeField] editor inside Story Review (zero popup DatePickers!). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineVisitEditor(
    visit: StoryVisitDraftDto,
    journeyTime: StoryTimeDto?,
    onApply: (StoryVisitDraftDto) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focus = LocalFocusManager.current
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    var notes by remember(visit.clientKey) { mutableStateOf(visit.notes ?: "") }
    var time by remember(visit.clientKey) { mutableStateOf(visit.time) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().testTag("story-inline-visit-editor")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = visit.displayName ?: visit.rawMention,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface
            )
            if (journeyTime != null && journeyTime.precision != "UNKNOWN" && journeyTime.startsOn != null) {
                val periodText = formatStoryPeriod(journeyTime, strings)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = time.inheritedFromJourney,
                        onClick = {
                            focus.clearFocus(force = true)
                            time = journeyTime.copy(semantics = "WINDOW", inheritedFromJourney = true)
                        },
                        label = { Text(strings.text(UiTextStory.TIME_WITHIN, periodText)) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            StepStoryTimeField(
                value = time,
                onValueChange = { time = it.copy(inheritedFromJourney = false) },
                label = strings.text(UiTextStory.EDITOR_WHEN_LABEL),
                tag = "story-visit-editor-time"
            )
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text(strings.text(UiTextStory.EDITOR_NOTES_LABEL)) },
                minLines = 2,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { focus.clearFocus(force = true); onCancel() },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text(strings.text(UiTextStory.INPUT_CANCEL)) }
                Button(
                    onClick = {
                        focus.clearFocus(force = true)
                        onApply(visit.copy(time = time, notes = notes.trim().ifBlank { null }))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text(strings.text(UiTextStory.REVIEW_APPLY)) }
            }
        }
    }
}

@Composable
private fun ClearableFieldRow(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    clearLabel: String,
    fieldTag: String,
    clearTag: String,
    showClear: Boolean,
    onClear: () -> Unit,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (effectiveWidth < 360f) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    label = { Text(label) },
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    modifier = Modifier.fillMaxWidth().testTag(fieldTag)
                )
                if (showClear) {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag(clearTag)
                    ) { Text(clearLabel) }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = value,
                    onValueChange = onValueChange,
                    label = { Text(label) },
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    modifier = Modifier.weight(1f).testTag(fieldTag)
                )
                if (showClear) {
                    TextButton(
                        onClick = onClear,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(clearTag)
                    ) { Text(clearLabel) }
                }
            }
        }
    }
}
