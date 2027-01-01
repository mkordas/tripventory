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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors

/** Flight gaps have their own repair action above the records. Keep other warnings visible. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryReviewNotices(
    otherMentions: List<String>,
    needsPassenger: Boolean,
    passengerNameMatches: Boolean?,
    onPassengerConfirmedChanged: (Boolean) -> Unit,
    recomputeError: String?,
    onRetryRecompute: () -> Unit,
    hasUnresolvedSelected: Boolean,
    saveError: String?,
    missingTimes: Boolean
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    if (otherMentions.isNotEmpty()) {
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
                    otherMentions.forEach { mention ->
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
}
