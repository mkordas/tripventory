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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.explore.earlierDecades
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelContextDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import kotlinx.coroutines.launch

/**
 * Private Travel Context section inside Settings (OD-60, §5, §9).
 * Uses tap-only decade/year pickers reaching back to 1900 (no typed dates, no Material DatePicker dialogs).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TravelContextCard(
    api: StoryApi,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var context by remember { mutableStateOf<TravelContextDto?>(null) }
    var editingYear by remember { mutableStateOf(false) }
    var selectedDecade by remember { mutableStateOf<Int?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(api) {
        runCatching { api.getTravelContext() }
            .onSuccess { context = it }
            .onFailure { errorText = it.message }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("travel-context-card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = strings.text(UiTextStory.CONTEXT_TITLE),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface
        )
        Text(
            text = strings.text(UiTextStory.CONTEXT_BODY),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant
        )

        val ctx = context
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(strings.text(UiTextStory.CONTEXT_BIRTH_YEAR), style = MaterialTheme.typography.labelLarge)
                Text(
                    text = ctx?.birthDate ?: ctx?.birthYear?.toString() ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("travel-context-birth-value")
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { editingYear = !editingYear; selectedDecade = null },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("travel-context-edit-birth")
                ) { Text(strings.text(UiTextStory.REVIEW_EDIT)) }
                if (ctx?.birthYear != null || ctx?.birthDate != null) {
                    TextButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            scope.launch {
                                runCatching { api.updateBirth(UpdateTravelContextRequestDto(clearBirth = true)) }
                                    .onSuccess { context = it; editingYear = false }
                            }
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("travel-context-clear-birth")
                    ) { Text(strings.text(UiTextStory.CONTEXT_CLEAR_BIRTH)) }
                }
            }
        }

        if (editingYear) {
            TapOnlyBirthYearPicker(
                selectedDecade = selectedDecade,
                onSelectDecade = { selectedDecade = it },
                onSelectYear = { year ->
                    focus.clearFocus(force = true)
                    scope.launch {
                        runCatching { api.updateBirth(UpdateTravelContextRequestDto(birthYear = year)) }
                            .onSuccess { context = it; editingYear = false; selectedDecade = null }
                            .onFailure { errorText = it.message }
                    }
                }
            )
        }

        if (ctx != null && ctx.bases.isNotEmpty()) {
            Text(strings.text(UiTextStory.CONTEXT_BASES), style = MaterialTheme.typography.labelLarge)
            ctx.bases.forEach { base ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = scheme.surface,
                    border = BorderStroke(1.dp, scheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                base.flagEmoji?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true) }
                                Text(base.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            }
                            val period = listOfNotNull(base.startsOn?.take(4), base.endsOn?.take(4)).joinToString("–")
                            if (base.isCurrent || period.isNotBlank()) {
                                Text(
                                    text = listOfNotNull(if (base.isCurrent) strings.text(UiTextStory.CONTEXT_CURRENT_BASE) else null, period.ifBlank { null }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                        base.id?.let { baseId ->
                            TextButton(
                                onClick = {
                                    focus.clearFocus(force = true)
                                    scope.launch {
                                        runCatching { api.deleteBase(baseId) }.onSuccess { context = it }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text(strings.text(UiTextStory.REVIEW_REMOVE)) }
                        }
                    }
                }
            }
        }

        if (ctx != null && ctx.suggestedBases.isNotEmpty()) {
            Text(strings.text(UiTextStory.CONTEXT_SUGGESTED_BASE), style = MaterialTheme.typography.labelLarge, color = TripventorySemanticColors.warning)
            ctx.suggestedBases.forEach { sug ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = TripventorySemanticColors.warningContainer,
                    border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth().testTag("suggested-base-${sug.geoEntityId}")
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            sug.flagEmoji?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true) }
                            Text(sug.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                                color = TripventorySemanticColors.onWarningContainer)
                        }
                        Text(sug.reason, style = MaterialTheme.typography.bodySmall, color = TripventorySemanticColors.warning)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    focus.clearFocus(force = true)
                                    scope.launch {
                                        runCatching {
                                            api.saveBase(
                                                TravelBaseDto(
                                                    geoEntityId = sug.geoEntityId,
                                                    label = sug.label,
                                                    entityType = sug.entityType,
                                                    countryCode = sug.countryCode,
                                                    flagEmoji = sug.flagEmoji,
                                                    isCurrent = sug.periodEndYear == null,
                                                    startsOn = sug.periodStartYear?.let { "$it-01-01" },
                                                    endsOn = sug.periodEndYear?.let { "$it-12-31" },
                                                    startPrecision = if (sug.periodStartYear != null) "YEAR" else "UNKNOWN",
                                                    endPrecision = if (sug.periodEndYear != null) "YEAR" else "UNKNOWN"
                                                )
                                            )
                                        }.onSuccess { context = it }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text(strings.text(UiTextStory.CONTEXT_ACCEPT)) }
                            OutlinedButton(
                                onClick = {
                                    focus.clearFocus(force = true)
                                    scope.launch {
                                        runCatching {
                                            api.dismissSuggestedBase(
                                                DismissInferredBaseRequestDto(
                                                    geoEntityId = sug.geoEntityId,
                                                    periodStartYear = sug.periodStartYear,
                                                    periodEndYear = sug.periodEndYear,
                                                    tripCount = sug.tripCount
                                                )
                                            )
                                        }.onSuccess { context = it }
                                    }
                                },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text(strings.text(UiTextStory.CONTEXT_DISMISS)) }
                        }
                    }
                }
            }
        }

        errorText?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = TripventorySemanticColors.warning)
        }
    }
}

/** Tap-only decade → year picker reaching back to 1900 (zero typing or popups). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TapOnlyBirthYearPicker(
    selectedDecade: Int?,
    onSelectDecade: (Int?) -> Unit,
    onSelectYear: (Int) -> Unit
) {
    val today = remember {
        val now = kotlin.time.Clock.System.now()
        kotlinx.datetime.LocalDate.fromEpochDays((now.epochSeconds / 86_400L).toInt())
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (selectedDecade == null) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                earlierDecades(today).reversed().forEach { decade ->
                    OutlinedButton(
                        onClick = { onSelectDecade(decade) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("birth-decade-$decade")
                    ) { Text("${decade}s") }
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = { onSelectDecade(null) },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("←") }
                (selectedDecade..minOf(selectedDecade + 9, today.year)).forEach { year ->
                    OutlinedButton(
                        onClick = { onSelectYear(year) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("birth-year-$year")
                    ) { Text(year.toString()) }
                }
            }
        }
    }
}
