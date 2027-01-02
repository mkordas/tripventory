package io.tripventory.compose.story

import io.tripventory.compose.common.userFacingError
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.DecadeAndYearRow
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.api.DismissInferredBaseRequestDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelContextDto
import io.tripventory.shared.api.UpdateTravelContextRequestDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Private Travel Context section inside Settings (OD-60, §5, §9).
 * Uses shared tap-only [DecadeAndYearRow] reaching back to 1900 (no typed dates, no Material DatePicker dialogs).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TravelContextCard(
    api: StoryApi,
    modifier: Modifier = Modifier,
    onAddBase: (() -> Unit)? = null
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
        try {
            context = api.getTravelContext()
            errorText = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            errorText = userFacingError(err, strings.text(UiTextStory.CONTEXT_BASE_ERROR)).message
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag("travel-context-card"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = strings.text(UiTextStory.CONTEXT_TITLE),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface,
            modifier = Modifier.semantics { heading() }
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
                    text = ctx?.birthDate ?: ctx?.birthYear?.toString() ?: strings.text(UiTextStory.CONTEXT_NOT_SET),
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("travel-context-birth-value")
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { focus.clearFocus(force = true); editingYear = !editingYear; selectedDecade = null },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("travel-context-edit-birth")
                ) { Text(strings.text(UiTextStory.REVIEW_EDIT)) }
                if (ctx?.birthYear != null || ctx?.birthDate != null) {
                    TextButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            scope.launch {
                                try {
                                    context = api.updateBirth(UpdateTravelContextRequestDto(clearBirth = true))
                                    editingYear = false
                                    errorText = null
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (err: Exception) {
                                    errorText = userFacingError(err, strings.text(UiTextStory.CONTEXT_BIRTH_ERROR)).message
                                }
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
                        try {
                            context = api.updateBirth(UpdateTravelContextRequestDto(birthYear = year))
                            editingYear = false
                            selectedDecade = null
                            errorText = null
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (err: Exception) {
                            errorText = userFacingError(err, strings.text(UiTextStory.CONTEXT_BIRTH_ERROR)).message
                        }
                    }
                }
            )
        }

        if (ctx != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    strings.text(UiTextStory.CONTEXT_BASES),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.semantics { heading() }
                )
                if (onAddBase != null) {
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onAddBase() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("travel-context-add-base")
                    ) { Text(strings.text(UiTextStory.REVIEW_CHOOSE_BASE)) }
                }
            }
            if (ctx.bases.isEmpty()) {
                Text(
                    text = strings.text(UiTextStory.CONTEXT_BASES_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.testTag("travel-context-bases-empty")
                )
            } else {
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
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    base.flagEmoji?.takeIf { it.isNotBlank() }?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true, emojiSize = 15.sp) }
                                    Text(
                                        text = base.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                val period = listOfNotNull(base.startsOn?.take(4), base.endsOn?.take(4)).joinToString("–")
                                if (base.isCurrent || period.isNotBlank()) {
                                    Text(
                                        text = listOfNotNull(
                                            if (base.isCurrent) strings.text(UiTextStory.CONTEXT_CURRENT_BASE) else null,
                                            period.ifBlank { null }
                                        ).joinToString(" · "),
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
                                            try {
                                                context = api.deleteBase(baseId)
                                                errorText = null
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (err: Exception) {
                                                errorText = userFacingError(err, strings.text(UiTextStory.CONTEXT_BASE_ERROR)).message
                                            }
                                        }
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) { Text(strings.text(UiTextStory.REVIEW_REMOVE)) }
                            }
                        }
                    }
                }
            }
        }

        if (ctx != null && ctx.suggestedBases.isNotEmpty()) {
            Text(
                strings.text(UiTextStory.CONTEXT_SUGGESTED_BASE),
                style = MaterialTheme.typography.labelLarge,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.semantics { heading() }
            )
            ctx.suggestedBases.forEach { sug ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = TripventorySemanticColors.warningContainer,
                    border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth().testTag("suggested-base-${sug.geoEntityId}")
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            sug.flagEmoji?.takeIf { it.isNotBlank() }?.let { TripFlagRow(listOf(it), preferStableCountryCodes = true, emojiSize = 15.sp) }
                            Text(
                                text = sug.label,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = TripventorySemanticColors.onWarningContainer
                            )
                        }
                        Text(sug.reason, style = MaterialTheme.typography.bodySmall, color = TripventorySemanticColors.onWarningContainer)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    focus.clearFocus(force = true)
                                    scope.launch {
                                        try {
                                            context = api.saveBase(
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
                                            errorText = null
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (err: Exception) {
                                            errorText = userFacingError(err, strings.text(UiTextStory.CONTEXT_BASE_ERROR)).message
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text(strings.text(UiTextStory.CONTEXT_ACCEPT)) }
                            OutlinedButton(
                                onClick = {
                                    focus.clearFocus(force = true)
                                    scope.launch {
                                        try {
                                            context = api.dismissSuggestedBase(
                                                DismissInferredBaseRequestDto(
                                                    geoEntityId = sug.geoEntityId,
                                                    periodStartYear = sug.periodStartYear,
                                                    periodEndYear = sug.periodEndYear,
                                                    tripCount = sug.tripCount
                                                )
                                            )
                                            errorText = null
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (err: Exception) {
                                            errorText = userFacingError(err, strings.text(UiTextStory.CONTEXT_BASE_ERROR)).message
                                        }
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
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
            )
        }
    }
}

/** Tap-only decade → year picker reaching back to 1900; delegates to shared [DecadeAndYearRow]. */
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
    DecadeAndYearRow(
        today = today,
        selectedYear = null,
        onSelectYear = onSelectYear,
        decadeChipMode = false,
        activeDecadeOverride = selectedDecade,
        onActiveDecadeChange = onSelectDecade,
        decadeTagPrefix = "birth-decade-",
        yearTagPrefix = "birth-year-",
        onSelectDecadeBack = { onSelectDecade(null) }
    )
}
