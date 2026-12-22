package io.tripventory.compose.overview

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.domain.DashboardDisplayState
import io.tripventory.shared.domain.DashboardUiState

/** Labels owned by the first-atlas entry (NH-01/02). */
internal object UiTextFirstAtlas {
    const val TITLE = "firstatlas.title"
    const val BODY = "firstatlas.body"
    const val IMPORT = "firstatlas.import"
    const val IMPORT_HINT = "firstatlas.import_hint"
    const val ADD_FLIGHT = "firstatlas.add_flight"
    const val MARK_PLACE = "firstatlas.mark_place"
    const val SKIP = "firstatlas.skip"
}

/**
 * Shows the first-atlas entry only for a loaded Overview that is genuinely empty. Loading, error and offline-unknown
 * states never show it, and a dismissal lasts for the current session only.
 */
internal fun firstAtlasEntryVisible(state: DashboardUiState, dismissed: Boolean): Boolean =
    !dismissed && state.displayState == DashboardDisplayState.EMPTY

/**
 * The entry for a brand-new atlas. Every action only navigates to an existing flow, so nothing is written from here.
 * Skip leaves the ordinary atlas in place.
 */
@Composable
internal fun FirstAtlasEntry(
    onImportFlights: () -> Unit,
    onAddFlight: () -> Unit,
    onMarkPlace: () -> Unit,
    onSkip: () -> Unit,
    onStartVoiceStory: (() -> Unit)? = null,
    onStartTextStory: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = modifier.fillMaxWidth().testTag("first-atlas-entry")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (onStartVoiceStory != null || onStartTextStory != null) strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_TITLE)
                else strings.text(UiTextFirstAtlas.TITLE),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = if (onStartVoiceStory != null || onStartTextStory != null) strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_SUBTITLE)
                else strings.text(UiTextFirstAtlas.BODY),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            if (onStartVoiceStory != null || onStartTextStory != null) {
                Text(
                    text = strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_EXAMPLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
            if (onStartVoiceStory != null) {
                Button(
                    onClick = onStartVoiceStory,
                    modifier = Modifier.fillMaxWidth().testTag("first-atlas-story-voice")
                ) {
                    Text(strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_START_VOICE))
                }
            }
            if (onStartTextStory != null) {
                OutlinedButton(
                    onClick = onStartTextStory,
                    modifier = Modifier.fillMaxWidth().testTag("first-atlas-story-text")
                ) {
                    Text(strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_PASTE_TEXT))
                }
            }
            if (onStartVoiceStory == null) {
                Button(
                    onClick = onImportFlights,
                    modifier = Modifier.fillMaxWidth().testTag("first-atlas-import")
                ) {
                    Text(strings.text(UiTextFirstAtlas.IMPORT))
                }
            } else {
                OutlinedButton(
                    onClick = onImportFlights,
                    modifier = Modifier.fillMaxWidth().testTag("first-atlas-import")
                ) {
                    Text(strings.text(UiTextFirstAtlas.IMPORT))
                }
            }
            Text(
                text = strings.text(UiTextFirstAtlas.IMPORT_HINT),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            OutlinedButton(
                onClick = onAddFlight,
                modifier = Modifier.fillMaxWidth().testTag("first-atlas-add-flight")
            ) {
                Text(strings.text(UiTextFirstAtlas.ADD_FLIGHT))
            }
            OutlinedButton(
                onClick = onMarkPlace,
                modifier = Modifier.fillMaxWidth().testTag("first-atlas-mark-place")
            ) {
                Text(strings.text(UiTextFirstAtlas.MARK_PLACE))
            }
            TextButton(
                onClick = onSkip,
                modifier = Modifier.testTag("first-atlas-skip")
            ) {
                Text(strings.text(UiTextFirstAtlas.SKIP))
            }
        }
    }
}
