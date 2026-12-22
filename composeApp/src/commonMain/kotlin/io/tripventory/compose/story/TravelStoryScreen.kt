package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.QuickCaptureIcons

/**
 * Editorial Travel Story workspace (§5):
 * - Comfortable writing surface (Ctrl/Cmd+Enter to reconstruct).
 * - Voice recording button (strong hierarchy), booking confirmation toggle (TV-354).
 * - Pressing the action opts in; no consent walls or checkboxes. Accurate `(i)` explanation dialog.
 * - Truthful processing stages (no invented percentages), Stop & Retry, offline/AI-unavailable fallback.
 */
@Composable
internal fun TravelStoryScreen(
    transcript: String,
    booking: Boolean,
    aiAvailable: Boolean,
    voiceSupported: Boolean,
    hasActiveDraft: Boolean,
    processingStageKey: String?,
    errorMessage: String?,
    onTranscriptChanged: (String) -> Unit,
    onBookingChanged: (Boolean) -> Unit,
    onStartVoice: () -> Unit,
    onReconstruct: () -> Unit,
    onCancelProcessing: () -> Unit,
    onResumeDraft: () -> Unit,
    onDiscardDraft: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var showInfo by remember { mutableStateOf(false) }
    val busy = processingStageKey != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("travel-story-screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.text(UiTextStory.INPUT_TITLE),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = strings.text(UiTextStory.ENTRY_SUBTITLE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { showInfo = true },
                modifier = Modifier.size(48.dp).testTag("story-info-button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = strings.text(UiTextStory.INPUT_INFO_DESC),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (hasActiveDraft && transcript.isBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.BrandBlueContainer,
                border = BorderStroke(1.dp, StoryPalette.BrandBlue.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().testTag("story-resume-banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.text(UiTextStory.ENTRY_RESUME_DRAFT),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onResumeDraft,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-resume-draft-btn")
                    ) { Text(strings.text(UiTextStory.REVIEW_REVIEW_ACTION), color = StoryPalette.BrandBlue) }
                }
            }
        }

        if (!aiAvailable) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("story-ai-unavailable")
            ) {
                Text(
                    text = strings.text(UiTextStory.INPUT_AI_UNAVAILABLE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = StoryPalette.Warning,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        // Example hint for empty writing surface
        if (transcript.isBlank()) {
            Text(
                text = strings.text(UiTextStory.ENTRY_EXAMPLE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        OutlinedTextField(
            value = transcript,
            onValueChange = onTranscriptChanged,
            enabled = !busy,
            placeholder = { Text(strings.text(UiTextStory.INPUT_PLACEHOLDER)) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = StoryPalette.Surface,
                unfocusedContainerColor = StoryPalette.Surface,
                focusedBorderColor = StoryPalette.BrandBlue,
                unfocusedBorderColor = StoryPalette.SubtleBorder
            ),
            shape = RoundedCornerShape(18.dp),
            minLines = 7,
            maxLines = 18,
            modifier = Modifier
                .fillMaxWidth()
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown &&
                        event.key == Key.Enter &&
                        (event.isCtrlPressed || event.isMetaPressed) &&
                        transcript.isNotBlank() && aiAvailable && !busy
                    ) {
                        focus.clearFocus(force = true)
                        onReconstruct()
                        true
                    } else {
                        false
                    }
                }
                .testTag("story-transcript-input")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = strings.text(UiTextStory.INPUT_BOOKING),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = booking,
                onCheckedChange = onBookingChanged,
                enabled = !busy,
                modifier = Modifier.testTag("story-booking-switch")
            )
        }

        if (busy) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.Surface,
                border = BorderStroke(1.dp, StoryPalette.BrandBlue.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().testTag("story-processing-card")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(
                        color = StoryPalette.BrandBlue,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = strings.text(processingStageKey),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onCancelProcessing() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-cancel-btn")
                    ) { Text(strings.text(UiTextStory.INPUT_CANCEL)) }
                }
            }
        }

        if (errorMessage != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("story-error-banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = StoryPalette.Warning,
                        modifier = Modifier.weight(1f)
                    )
                    if (transcript.isNotBlank() && aiAvailable) {
                        TextButton(
                            onClick = { focus.clearFocus(force = true); onReconstruct() },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("story-retry-btn")
                        ) { Text(strings.text(UiTextStory.INPUT_RETRY), color = StoryPalette.BrandBlue) }
                    }
                }
            }
        }

        if (!busy) {
            if (voiceSupported) {
                Button(
                    onClick = { focus.clearFocus(force = true); onStartVoice() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StoryPalette.BrandBlue,
                        contentColor = StoryPalette.Background
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("story-start-voice-btn")
                ) {
                    Icon(QuickCaptureIcons.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(
                        text = "  ${strings.text(UiTextStory.ENTRY_START_VOICE)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            OutlinedButton(
                onClick = { focus.clearFocus(force = true); onReconstruct() },
                enabled = transcript.isNotBlank() && aiAvailable,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("story-reconstruct-btn")
            ) {
                Text(
                    text = strings.text(UiTextStory.INPUT_RECONSTRUCT),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = { focus.clearFocus(force = true); onBack() },
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(strings.text(UiTextStory.ENTRY_EXPLORE_APP)) }

            if (hasActiveDraft) {
                TextButton(
                    onClick = { focus.clearFocus(force = true); onDiscardDraft() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-discard-draft-btn")
                ) { Text(strings.text(UiTextStory.INPUT_DISCARD_DRAFT), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }

    if (showInfo) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(strings.text(UiTextStory.INPUT_INFO_DESC)) },
            text = { Text(strings.text(UiTextStory.INPUT_INFO_BODY)) },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) { Text(strings.text(UiTextStory.SUGGESTIONS_DONE)) }
            }
        )
    }
}
