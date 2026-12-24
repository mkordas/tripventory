package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.QuickCaptureIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextQuickCapture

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
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var showInfo by remember { mutableStateOf(false) }
    var showExample by remember { mutableStateOf(false) }
    val busy = processingStageKey != null

    Box(
        modifier = modifier.fillMaxSize().testTag("travel-story-screen"),
        contentAlignment = Alignment.TopCenter
    ) {
    Column(
        modifier = Modifier
            .widthIn(max = 680.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { focus.clearFocus(force = true); onBack() },
                modifier = Modifier.size(48.dp).testTag("story-back-button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = strings.text(UiTextQuickCapture.BACK),
                    tint = scheme.onBackground
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = strings.text(UiTextStory.INPUT_TITLE),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = strings.text(UiTextStory.ENTRY_INVITE),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = { showInfo = true },
                modifier = Modifier.size(48.dp).testTag("story-info-button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = strings.text(UiTextStory.INPUT_INFO_DESC),
                    tint = scheme.onSurfaceVariant
                )
            }
        }

        if (hasActiveDraft && transcript.isBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.primaryContainer,
                border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.5f)),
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
                        color = scheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onResumeDraft,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("story-resume-draft-btn")
                    ) { Text(strings.text(UiTextStory.REVIEW_REVIEW_ACTION), color = scheme.primary) }
                }
            }
        }

        if (!aiAvailable) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag("story-ai-unavailable")
            ) {
                Text(
                    text = strings.text(UiTextStory.INPUT_AI_UNAVAILABLE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TripventorySemanticColors.onWarningContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        // Collapsible example disclosure (never auto-inserted into user text).
        if (transcript.isBlank()) {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(
                    onClick = { showExample = !showExample },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-example-toggle")
                ) {
                    Text(
                        text = strings.text(UiTextStory.ENTRY_NEED_EXAMPLE),
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.primary
                    )
                }
                if (showExample) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = scheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth().testTag("story-example-body")
                    ) {
                        Text(
                            text = strings.text(UiTextStory.ENTRY_EXAMPLE_BODY),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = transcript,
            onValueChange = onTranscriptChanged,
            enabled = !busy,
            placeholder = { Text(strings.text(UiTextStory.INPUT_PLACEHOLDER)) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = scheme.surface,
                unfocusedContainerColor = scheme.surface,
                focusedBorderColor = scheme.primary,
                unfocusedBorderColor = scheme.outlineVariant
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
                color = scheme.onSurfaceVariant,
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
            EarthHorizonArt(height = 76.dp, shallow = true, modifier = Modifier.fillMaxWidth())
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surface,
                border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.testTag("story-processing-card")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(
                        color = scheme.primary,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = strings.text(processingStageKey),
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurface,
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
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }.testTag("story-error-banner")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = TripventorySemanticColors.onWarningContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (transcript.isNotBlank() && aiAvailable) {
                        TextButton(
                            onClick = { focus.clearFocus(force = true); onReconstruct() },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("story-retry-btn")
                        ) { Text(strings.text(UiTextStory.INPUT_RETRY), color = scheme.primary) }
                    }
                }
            }
        }

        if (!busy) {
            val canReconstruct = transcript.isNotBlank() && aiAvailable
            val reconstructAction: @Composable () -> Unit = {
                StoryInputAction(
                    primary = canReconstruct,
                    onClick = { focus.clearFocus(force = true); onReconstruct() },
                    enabled = canReconstruct,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("story-reconstruct-btn")
                ) {
                    Text(
                        text = strings.text(UiTextStory.INPUT_RECONSTRUCT),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (canReconstruct) FontWeight.SemiBold else FontWeight.Medium
                    )
                }
            }
            // Once notes are ready, reconstruction is the next step, not recording again.
            if (canReconstruct) reconstructAction()
            if (voiceSupported) {
                StoryInputAction(
                    primary = !canReconstruct,
                    onClick = { focus.clearFocus(force = true); onStartVoice() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("story-start-voice-btn")
                ) {
                    Icon(QuickCaptureIcons.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = strings.text(UiTextStory.ENTRY_START_VOICE),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (canReconstruct) FontWeight.Medium else FontWeight.SemiBold
                    )
                }
            }
            if (!canReconstruct) reconstructAction()
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = { focus.clearFocus(force = true); onBack() },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 8.dp),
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


@Composable
private fun StoryInputAction(
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    if (primary) {
        Button(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier, enabled = enabled, content = content)
    }
}
