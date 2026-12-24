package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextQuickCapture
import io.tripventory.compose.platform.StoryRecorderError
import io.tripventory.compose.platform.StoryRecordingState

/**
 * Focused long-session voice recording screen (§5, §6, §7).
 * - Waveform bars are driven strictly by **real microphone amplitude** (`amplitude` 0f..1f) and
 *   calmly collapse to a static level meter when system reduced motion is enabled.
 * - Uses shared `MaterialTheme.colorScheme` and `TripventorySemanticColors` exclusively.
 * - Supports pause, resume, finish, discard with confirmation, retry failed segments,
 *   and an explicit opt-in path to proceed with completed segments when recovery fails.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryRecordingScreen(
    recordingState: StoryRecordingState,
    elapsedSeconds: Int,
    amplitude: Float,
    transcriptPreview: String,
    recorderError: StoryRecorderError?,
    backgroundNotice: String?,
    pendingUploadsCount: Int = 0,
    stalePendingChunksCount: Int = 0,
    completedChunksCount: Int = 0,
    failedChunkIndices: List<Int> = emptyList(),
    finalizing: Boolean = false,
    syncError: String? = null,
    onRetryFailedChunk: (Int) -> Unit = {},
    onProceedPartial: () -> Unit = {},
    onPause: () -> Unit,
    onResume: () -> Unit,
    onFinish: () -> Unit,
    onDiscardConfirmed: () -> Unit,
    onPasteInstead: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var showDiscardDialog by remember { mutableStateOf(false) }
    var systemReduced by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f }
    }
    val hasRecoverableIssues = failedChunkIndices.isNotEmpty() || stalePendingChunksCount > 0
    val pasteEnabled = !finalizing && pendingUploadsCount == 0 && !hasRecoverableIssues
    val failedBeforeRecording = recorderError != null && recordingState == StoryRecordingState.IDLE &&
        completedChunksCount == 0 && pendingUploadsCount == 0 && transcriptPreview.isBlank() && !hasRecoverableIssues

    // Rolling real-amplitude waveform history (28 bars, initialized to 0f).
    val bars = remember { mutableStateListOf<Float>().apply { repeat(28) { add(0f) } } }
    LaunchedEffect(amplitude, recordingState, systemReduced) {
        if (!systemReduced && recordingState == StoryRecordingState.RECORDING) {
            if (bars.size >= 28) bars.removeAt(0)
            bars.add(amplitude.coerceIn(0f, 1f))
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val shortRec = maxHeight < 660.dp
    val horizonH = if (shortRec) 44.dp else 74.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(top = if (shortRec) 8.dp else 12.dp, bottom = 24.dp)
            .testTag("story-recording-screen"),
        verticalArrangement = Arrangement.spacedBy(if (shortRec) 8.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = {
                    focus.clearFocus(force = true)
                    if (failedBeforeRecording) onPasteInstead() else showDiscardDialog = true
                },
                enabled = !finalizing,
                modifier = Modifier.size(48.dp).testTag("story-record-back")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = strings.text(UiTextQuickCapture.BACK),
                    tint = scheme.onBackground
                )
            }
            Text(
                text = strings.text(if (failedBeforeRecording) UiTextStory.RECORD_START_FAILED else UiTextStory.RECORD_TITLE),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onBackground,
                modifier = Modifier.weight(1f).semantics { heading() }
            )
        }

        if (!failedBeforeRecording) {
            EarthHorizonArt(height = if (shortRec) 62.dp else 108.dp, shallow = true, modifier = Modifier.fillMaxWidth())

            Column(
                modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(if (shortRec) 10.dp else 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
            val isRecordingNow = recordingState == StoryRecordingState.RECORDING
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isRecordingNow) scheme.primaryContainer else scheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    if (isRecordingNow) scheme.primary.copy(alpha = 0.45f) else scheme.outlineVariant
                ),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("story-record-status-pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (isRecordingNow) scheme.primary else TripventorySemanticColors.warning)
                    )
                    Text(
                        text = strings.text(
                            if (isRecordingNow) UiTextStory.RECORD_STATUS_RECORDING
                            else UiTextStory.RECORD_STATUS_PAUSED
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = if (isRecordingNow) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                    )
                }
            }

            // Tabular elapsed clock (no liveRegion so screen readers never announce every second)
            Text(
                text = formatElapsedClock(elapsedSeconds),
                style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Light,
                color = if (isRecordingNow) scheme.onBackground else scheme.onSurfaceVariant,
                modifier = Modifier.testTag("story-record-clock")
            )

            // Real-amplitude waveform visualizer (static calm indicator under reduced motion)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = scheme.surfaceContainerLow,
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().height(if (shortRec) 64.dp else 78.dp).testTag("story-record-waveform")
            ) {
                if (systemReduced) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        val level = amplitude.coerceIn(0.05f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(level)
                                .height(6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (recordingState == StoryRecordingState.RECORDING) scheme.primary
                                    else scheme.outlineVariant
                                )
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        bars.forEach { level ->
                            val heightDp = (6f + level * 46f).dp
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(heightDp)
                                    .clip(CircleShape)
                                    .background(
                                        if (recordingState == StoryRecordingState.RECORDING && level > 0.02f) scheme.primary
                                        else scheme.outlineVariant
                                    )
                            )
                        }
                    }
                }
            }
            }
        }

        Column(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        if (backgroundNotice != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TripventorySemanticColors.warningContainer,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }
            ) {
                Text(
                    text = backgroundNotice,
                    style = MaterialTheme.typography.bodySmall,
                    color = TripventorySemanticColors.onWarningContainer,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (recorderError != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }.testTag("story-record-error")
            ) {
                val messageKey = when (recorderError) {
                    StoryRecorderError.PERMISSION_DENIED -> UiTextStory.RECORD_PERMISSION_DENIED
                    StoryRecorderError.UNSUPPORTED_CODEC -> UiTextStory.RECORD_CODEC_ERROR
                    StoryRecorderError.INTERRUPTED -> UiTextStory.RECORD_INTERRUPTED
                    StoryRecorderError.BACKGROUND_LIMIT -> UiTextStory.RECORD_BACKGROUND_LIMIT
                    StoryRecorderError.STORAGE_LIMIT -> UiTextStory.RECORD_STORAGE_LIMIT
                    StoryRecorderError.UNAVAILABLE -> UiTextStory.RECORD_UNAVAILABLE
                }
                Text(
                    text = strings.text(messageKey),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TripventorySemanticColors.onWarningContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
            Button(
                onClick = { focus.clearFocus(force = true); onPasteInstead() },
                enabled = pasteEnabled,
                colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("story-record-paste-instead")
            ) {
                Text(
                    strings.text(UiTextStory.RECORD_PASTE_INSTEAD),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (!pasteEnabled) {
                Text(
                    text = strings.text(UiTextStory.RECORD_PASTE_DISABLED_HINT),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (completedChunksCount > 0 || pendingUploadsCount > 0 || finalizing) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = scheme.surfaceContainerHigh,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("story-record-sync-status")
            ) {
                val statusLabel = when {
                    finalizing -> strings.text(UiTextStory.RECORD_SYNCING)
                    pendingUploadsCount > 0 -> strings.text(UiTextStory.RECORD_CHUNKS_SYNCING, completedChunksCount, pendingUploadsCount)
                    else -> strings.text(UiTextStory.RECORD_CHUNKS_SYNCED, completedChunksCount)
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (pendingUploadsCount > 0 || finalizing) scheme.primary else TripventorySemanticColors.success,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        if (syncError != null) {
            Text(
                text = syncError,
                color = TripventorySemanticColors.warning,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Assertive }.testTag("story-record-sync-error")
            )
        }

        if (hasRecoverableIssues) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().testTag("story-record-failed-chunks")
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = strings.text(UiTextStory.RECORD_PARTIAL_WARNING),
                        style = MaterialTheme.typography.bodySmall,
                        color = TripventorySemanticColors.onWarningContainer
                    )
                    if (stalePendingChunksCount > 0) {
                        Text(
                            text = strings.text(UiTextStory.RECORD_STALE_PENDING, stalePendingChunksCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = TripventorySemanticColors.onWarningContainer,
                            modifier = Modifier.testTag("story-record-stale-pending")
                        )
                    }
                    if (failedChunkIndices.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            failedChunkIndices.forEach { idx ->
                                OutlinedButton(
                                    onClick = { focus.clearFocus(force = true); onRetryFailedChunk(idx) },
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-retry-chunk-$idx")
                                ) { Text(strings.text(UiTextStory.RECORD_RETRY_CHUNK, idx + 1)) }
                            }
                        }
                    }
                    if (!finalizing && pendingUploadsCount == 0 && (completedChunksCount > 0 || transcriptPreview.isNotBlank())) {
                        OutlinedButton(
                            onClick = { focus.clearFocus(force = true); onProceedPartial() },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("story-record-proceed-partial")
                        ) {
                            Text(strings.text(UiTextStory.RECORD_PROCEED_PARTIAL))
                        }
                    }
                }
            }
        }

        if (!failedBeforeRecording) {
            // Transcript preview (honest fallback when live chunks have not arrived yet)
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = scheme.surface,
                modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp)
            ) {
                Text(
                    text = transcriptPreview.ifBlank { strings.text(UiTextStory.RECORD_TRANSCRIPT_LATER) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (transcriptPreview.isBlank()) scheme.onSurfaceVariant else scheme.onSurface,
                    modifier = Modifier.padding(12.dp).testTag("story-record-transcript")
                )
            }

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
                } else if (recordingState == StoryRecordingState.PAUSED) {
                    OutlinedButton(
                        onClick = { focus.clearFocus(force = true); onResume() },
                        enabled = !finalizing && !hasRecoverableIssues,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-record-resume")
                    ) { Text(strings.text(UiTextStory.RECORD_RESUME)) }
                }
                Button(
                    onClick = { focus.clearFocus(force = true); onFinish() },
                    enabled = !finalizing,
                    colors = ButtonDefaults.buttonColors(containerColor = scheme.primary, contentColor = scheme.onPrimary),
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("story-record-finish")
                ) { Text(if (finalizing) strings.text(UiTextStory.RECORD_SYNCING) else strings.text(UiTextStory.RECORD_FINISH)) }
            }
        }

        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (recorderError == null) Arrangement.SpaceBetween else Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = { focus.clearFocus(force = true); showDiscardDialog = true },
                    enabled = !finalizing,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("story-record-discard")
                ) { Text(strings.text(UiTextStory.RECORD_DISCARD), color = scheme.onSurfaceVariant) }

                if (recorderError == null) {
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onPasteInstead() },
                        enabled = pasteEnabled,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) { Text(strings.text(UiTextStory.RECORD_PASTE_INSTEAD), color = if (pasteEnabled) scheme.primary else scheme.onSurfaceVariant) }
                }
            }
            if (recorderError == null && !pasteEnabled) {
                Text(
                    text = strings.text(UiTextStory.RECORD_PASTE_DISABLED_HINT),
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().testTag("story-record-paste-disabled-hint")
                )
            }
        }
        }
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
                TextButton(onClick = { showDiscardDialog = false }) { Text(strings.text(UiText.COMMON_CANCEL)) }
            }
        )
    }
}
