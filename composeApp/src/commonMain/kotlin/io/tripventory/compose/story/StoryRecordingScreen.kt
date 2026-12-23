package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.platform.StoryRecorderError
import io.tripventory.compose.platform.StoryRecordingState

/**
 * Focused long-session voice recording screen (§5, §6, §7).
 * - Waveform bars are driven strictly by **real microphone amplitude** (`amplitude` 0f..1f).
 * - Supports pause, resume, finish, discard with confirmation, honest error recovery, and paste fallback.
 */
@Composable
internal fun StoryRecordingScreen(
    recordingState: StoryRecordingState,
    elapsedSeconds: Int,
    amplitude: Float,
    transcriptPreview: String,
    recorderError: StoryRecorderError?,
    backgroundNotice: String?,
    pendingUploadsCount: Int = 0,
    completedChunksCount: Int = 0,
    failedChunkIndices: List<Int> = emptyList(),
    finalizing: Boolean = false,
    syncError: String? = null,
    onRetryFailedChunk: (Int) -> Unit = {},
    onPause: () -> Unit,
    onResume: () -> Unit,
    onFinish: () -> Unit,
    onDiscardConfirmed: () -> Unit,
    onPasteInstead: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var showDiscardDialog by remember { mutableStateOf(false) }

    // Rolling real-amplitude waveform history (28 bars, initialized to 0f).
    val bars = remember { mutableStateListOf<Float>().apply { repeat(28) { add(0f) } } }
    LaunchedEffect(amplitude, recordingState) {
        if (recordingState == StoryRecordingState.RECORDING) {
            if (bars.size >= 28) bars.removeAt(0)
            bars.add(amplitude.coerceIn(0f, 1f))
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp)
            .testTag("story-recording-screen"),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = strings.text(UiTextStory.RECORD_TITLE),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )

        // Tabular elapsed clock
        Text(
            text = formatElapsedClock(elapsedSeconds),
            style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Light,
            color = if (recordingState == StoryRecordingState.RECORDING) StoryPalette.BrandBlue else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("story-record-clock")
        )

        // Real-amplitude waveform visualizer
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = StoryPalette.Surface,
            border = BorderStroke(1.dp, StoryPalette.SubtleBorder),
            modifier = Modifier.fillMaxWidth().height(92.dp).testTag("story-record-waveform")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                bars.forEach { level ->
                    val heightDp = (6f + level * 54f).dp
                    Box(
                        modifier = Modifier
                            .width(4.dp)
                            .height(heightDp)
                            .clip(CircleShape)
                            .background(
                                if (recordingState == StoryRecordingState.RECORDING && level > 0.02f) StoryPalette.BrandBlue
                                else StoryPalette.SubtleBorder
                            )
                    )
                }
            }
        }

        if (backgroundNotice != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StoryPalette.WarningContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = backgroundNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = StoryPalette.Warning,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (recorderError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().testTag("story-record-error")
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val messageKey = when (recorderError) {
                        StoryRecorderError.PERMISSION_DENIED -> UiTextStory.RECORD_PERMISSION_DENIED
                        StoryRecorderError.UNSUPPORTED_CODEC -> UiTextStory.RECORD_CODEC_ERROR
                        else -> UiTextStory.INPUT_AI_UNAVAILABLE
                    }
                    Text(
                        text = strings.text(messageKey),
                        style = MaterialTheme.typography.bodyMedium,
                        color = StoryPalette.Warning
                    )
                    Button(
                        onClick = { focus.clearFocus(force = true); onPasteInstead() },
                        enabled = !finalizing && pendingUploadsCount == 0 && failedChunkIndices.isEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = StoryPalette.BrandBlue, contentColor = StoryPalette.Background),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("story-record-paste-instead")
                    ) {
                        Text(strings.text(UiTextStory.RECORD_PASTE_INSTEAD))
                    }
                }
            }
        }

        if (completedChunksCount > 0 || pendingUploadsCount > 0 || finalizing) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StoryPalette.SurfaceHigh,
                modifier = Modifier.testTag("story-record-sync-status")
            ) {
                val statusLabel = when {
                    finalizing -> "Syncing final audio segments…"
                    pendingUploadsCount > 0 -> "$completedChunksCount synced · $pendingUploadsCount transcribing…"
                    else -> "$completedChunksCount audio segment(s) synced"
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pendingUploadsCount > 0 || finalizing) StoryPalette.BrandBlue else StoryPalette.Confirmed,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (syncError != null) {
            Text(syncError, color = StoryPalette.Warning, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().testTag("story-record-sync-error"))
        }

        if (failedChunkIndices.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("story-record-failed-chunks")
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        failedChunkIndices.forEach { idx ->
                            OutlinedButton(
                                onClick = { onRetryFailedChunk(idx) },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("story-retry-chunk-$idx")
                            ) { Text(strings.text(UiTextStory.RECORD_RETRY_CHUNK, idx + 1)) }
                        }
                    }
                }
            }
        }

        // Transcript preview (honest fallback when live chunks have not arrived yet)
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = StoryPalette.Surface,
            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp)
        ) {
            Text(
                text = transcriptPreview.ifBlank { strings.text(UiTextStory.RECORD_TRANSCRIPT_LATER) },
                style = MaterialTheme.typography.bodyMedium,
                color = if (transcriptPreview.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(16.dp).testTag("story-record-transcript")
            )
        }

        Spacer(Modifier.height(4.dp))

        // Primary controls (48 dp touch targets)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (recordingState == StoryRecordingState.RECORDING) {
                OutlinedButton(
                    onClick = { focus.clearFocus(force = true); onPause() },
                    enabled = !finalizing,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-record-pause")
                ) { Text(strings.text(UiTextStory.RECORD_PAUSE)) }
            } else {
                OutlinedButton(
                    onClick = { focus.clearFocus(force = true); onResume() },
                    enabled = !finalizing,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-record-resume")
                ) { Text(strings.text(UiTextStory.RECORD_RESUME)) }
            }
            Button(
                onClick = { focus.clearFocus(force = true); onFinish() },
                enabled = !finalizing,
                colors = ButtonDefaults.buttonColors(containerColor = StoryPalette.BrandBlue, contentColor = StoryPalette.Background),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-record-finish")
            ) { Text(if (finalizing) strings.text(UiTextStory.RECORD_SYNCING) else strings.text(UiTextStory.RECORD_FINISH)) }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = { focus.clearFocus(force = true); showDiscardDialog = true },
                enabled = !finalizing,
                modifier = Modifier.heightIn(min = 48.dp).testTag("story-record-discard")
            ) { Text(strings.text(UiTextStory.RECORD_DISCARD), color = MaterialTheme.colorScheme.onSurfaceVariant) }

            TextButton(
                onClick = { focus.clearFocus(force = true); onPasteInstead() },
                enabled = !finalizing && pendingUploadsCount == 0 && failedChunkIndices.isEmpty(),
                modifier = Modifier.heightIn(min = 48.dp)
            ) { Text(strings.text(UiTextStory.RECORD_PASTE_INSTEAD), color = StoryPalette.BrandBlue) }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(strings.text(UiTextStory.RECORD_DISCARD)) },
            text = { Text(strings.text(UiTextStory.RECORD_DISCARD_CONFIRM)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        focus.clearFocus(force = true)
                        showDiscardDialog = false
                        onDiscardConfirmed()
                    },
                    modifier = Modifier.testTag("story-record-discard-confirm")
                ) { Text(strings.text(UiTextStory.RECORD_DISCARD)) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text(strings.text(UiTextStory.INPUT_CANCEL)) }
            }
        )
    }
}
