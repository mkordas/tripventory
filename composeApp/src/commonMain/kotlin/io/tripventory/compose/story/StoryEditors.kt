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
import io.tripventory.compose.TravelModeSelector
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.StoryVisitDraftDto
import io.tripventory.shared.domain.TravelMode

/**
 * Inline, Compose-Web-safe editor for a journey's title, chronology, tap-only period, origin,
 * transport legs, and notes. Reused by both Story Review and Saved Journey Detail (§5, §6).
 *
 * - Zero Material DatePicker dialogs and zero typed date inputs (PRODUCT_PRINCIPLES §3).
 * - Always clears focus before collapsing or applying changes.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineJourneyEditor(
    initialTitle: String,
    initialOrderMode: String,
    initialTime: StoryTimeDto,
    initialOriginLabel: String?,
    initialNotes: String?,
    initialLegs: List<StoryLegDraftDto>,
    onApply: (
        title: String,
        orderMode: String,
        time: StoryTimeDto,
        originLabel: String?,
        originCleared: Boolean,
        notes: String?,
        legs: List<StoryLegDraftDto>
    ) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var title by remember(initialTitle) { mutableStateOf(initialTitle) }
    var orderMode by remember(initialOrderMode) { mutableStateOf(initialOrderMode) }
    var time by remember(initialTime) { mutableStateOf(initialTime) }
    var originLabel by remember(initialOriginLabel) { mutableStateOf(initialOriginLabel ?: "") }
    var originCleared by remember(initialOriginLabel) { mutableStateOf(initialOriginLabel.isNullOrBlank()) }
    var notes by remember(initialNotes) { mutableStateOf(initialNotes ?: "") }
    var legs by remember(initialLegs) { mutableStateOf(initialLegs) }
    var selectedDecade by remember { mutableStateOf<Int?>(null) }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = StoryPalette.Surface,
        border = BorderStroke(1.dp, StoryPalette.BrandBlue.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().testTag("story-inline-journey-editor")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = strings.text(UiTextStory.EDITOR_JOURNEY_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground
            )

            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Title") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("story-editor-title")
            )

            // Chronology selector (never fabricates order unless user explicitly selects ORDERED).
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(strings.text(UiTextStory.EDITOR_VISIT_ORDER), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "UNORDERED" to strings.text(UiTextStory.EDITOR_ORDER_UNKNOWN),
                        "PARTIAL" to strings.text(UiTextStory.EDITOR_ORDER_PARTIAL),
                        "ORDERED" to strings.text(UiTextStory.EDITOR_ORDER_ORDERED)
                    ).forEach { (code, label) ->
                        FilterChip(
                            selected = orderMode == code,
                            onClick = { orderMode = code },
                            label = { Text(label) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = StoryPalette.BrandBlueContainer,
                                selectedLabelColor = StoryPalette.BrandBlue
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("story-order-chip-${code.lowercase()}")
                        )
                    }
                }
            }

            // Tap-only period precision editor (no typed date fields, no popups!).
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "When: ${formatStoryPeriod(time).ifBlank { "Unknown" }}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = time.precision == "UNKNOWN",
                        onClick = {
                            selectedDecade = null
                            time = StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED")
                        },
                        label = { Text("Unknown") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    listOf(1960, 1970, 1980, 1990, 2000, 2010, 2020).forEach { dec ->
                        FilterChip(
                            selected = selectedDecade == dec,
                            onClick = { selectedDecade = if (selectedDecade == dec) null else dec },
                            label = { Text("${dec}s") },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                selectedDecade?.let { dec ->
                    val maxYear = io.tripventory.compose.story.currentUtcYear()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        (dec..(dec + 9).coerceAtMost(maxYear)).forEach { y ->
                            OutlinedButton(
                                onClick = {
                                    time = StoryTimeDto(
                                        precision = "YEAR",
                                        semantics = "WINDOW",
                                        startsOn = "$y-01-01",
                                        endsOn = "$y-12-31"
                                    )
                                    selectedDecade = null
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("$y") }
                        }
                    }
                }
            }

            // Origin edit / clear
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = originLabel,
                    onValueChange = { originLabel = it; originCleared = it.isBlank() },
                    label = { Text("Started from (optional)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f).testTag("story-editor-origin")
                )
                TextButton(
                    onClick = { originLabel = ""; originCleared = true },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Clear") }
            }

            // Multimodal transport legs mode pickers
            if (legs.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(strings.text(UiTextStory.JOURNEY_TRANSPORT), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (optional)") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("story-editor-notes")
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
                            title.trim().ifBlank { initialTitle },
                            orderMode,
                            time,
                            originLabel.trim().ifBlank { null },
                            originCleared,
                            notes.trim().ifBlank { null },
                            legs
                        )
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StoryPalette.BrandBlue,
                        contentColor = StoryPalette.Background
                    ),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-editor-apply")
                ) { Text(strings.text(UiTextStory.REVIEW_APPLY)) }
            }
        }
    }
}

/** Inline visit note + date-precision editor inside Story Review (zero popup DatePickers!). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun InlineVisitEditor(
    visit: StoryVisitDraftDto,
    journeyTime: StoryTimeDto,
    onApply: (StoryVisitDraftDto) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focus = LocalFocusManager.current
    val strings = LocalUiStrings.current
    var notes by remember(visit.clientKey) { mutableStateOf(visit.notes ?: "") }
    var time by remember(visit.clientKey) { mutableStateOf(visit.time) }
    var orderRank by remember(visit.clientKey) { mutableStateOf(visit.orderRank) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = StoryPalette.Surface,
        border = BorderStroke(1.dp, StoryPalette.BrandBlue.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().testTag("story-inline-visit-editor")
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = visit.displayName ?: visit.rawMention,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = time.precision == "UNKNOWN",
                    onClick = { time = StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED") },
                    label = { Text("Date unknown") },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
                if (journeyTime.precision != "UNKNOWN" && journeyTime.startsOn != null) {
                    FilterChip(
                        selected = time.inheritedFromJourney,
                        onClick = {
                            time = journeyTime.copy(semantics = "WINDOW", inheritedFromJourney = true)
                        },
                        label = { Text("Within ${formatStoryPeriod(journeyTime)}") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (optional)") },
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
                        onApply(visit.copy(time = time, notes = notes.trim().ifBlank { null }, orderRank = orderRank))
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StoryPalette.BrandBlue, contentColor = StoryPalette.Background),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                ) { Text(strings.text(UiTextStory.REVIEW_APPLY)) }
            }
        }
    }
}
