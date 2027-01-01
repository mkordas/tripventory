package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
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
    onStop: () -> Unit,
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
        val compactControls = maxWidth < 360.dp || LocalDensity.current.fontScale > 1.15f
        val largeText = LocalDensity.current.fontScale > 1.4f
        val shortRec = maxHeight < 660.dp || largeText
        val stopped = recordingState == StoryRecordingState.STOPPED
        val isRecordingNow = recordingState == StoryRecordingState.RECORDING
        val paused = recordingState == StoryRecordingState.PAUSED
        Column(
            modifier = Modifier.fillMaxSize().navigationBarsPadding().testTag("story-recording-screen"),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(vertical = if (shortRec) 8.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (shortRec) 8.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 12.dp),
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
                        style = if (largeText) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onBackground,
                        modifier = Modifier.weight(1f).semantics { heading() }
                    )
                }

                if (!failedBeforeRecording) {
                    if (!largeText) EarthHorizonArt(height = if (shortRec) 62.dp else 108.dp, shallow = true, modifier = Modifier.fillMaxWidth())

                    Column(
                        modifier = Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(if (shortRec) 10.dp else 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val status = when {
                            finalizing && stopped -> UiTextStory.RECORD_SYNCING
                            stopped && pendingUploadsCount > 0 -> UiTextStory.RECORD_PREPARING
                            stopped -> UiTextStory.RECORD_STATUS_STOPPED
                            paused -> UiTextStory.RECORD_STATUS_PAUSED
                            isRecordingNow -> UiTextStory.RECORD_STATUS_RECORDING
                            else -> null
                        }
                        if (status != null) {
                            Row(
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("story-record-status-pill"),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isRecordingNow) Box(Modifier.size(8.dp).background(scheme.error, CircleShape))
                                Text(strings.text(status), style = MaterialTheme.typography.titleSmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
                            }
                        }

                        // Tabular elapsed clock (no liveRegion so screen readers never announce every second)
                        Text(
                            text = formatElapsedClock(elapsedSeconds),
                            style = (if (largeText) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displayMedium)
                                .copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Light,
                            color = if (isRecordingNow) scheme.onBackground else scheme.onSurfaceVariant,
                            modifier = Modifier.testTag("story-record-clock")
                        )

                        // Real-amplitude waveform visualizer (static calm indicator under reduced motion)
                        Box(
                            modifier = Modifier.fillMaxWidth().height(if (largeText) 32.dp else if (shortRec) 56.dp else 76.dp).testTag("story-record-waveform"),
                            contentAlignment = Alignment.Center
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
                                                if (level > 0.02f && isRecordingNow) scheme.primary
                                                    else scheme.onSurfaceVariant.copy(alpha = 0.65f)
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
                    }

                    if (syncError != null && !hasRecoverableIssues && recorderError == null) {
                        Text(
                            text = strings.text(UiTextStory.RECORD_SEND_FAILED),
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

                    if (transcriptPreview.isNotBlank()) {
                        Text(
                            text = transcriptPreview,
                            style = MaterialTheme.typography.bodyLarge,
                            color = scheme.onSurface,
                            modifier = Modifier.fillMaxWidth().testTag("story-record-transcript")
                        )
                    }
                    if (!pasteEnabled && hasRecoverableIssues) {
                        Text(
                            strings.text(UiTextStory.RECORD_PASTE_DISABLED_HINT),
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.testTag("story-record-paste-disabled-hint")
                        )
                    }
                }
            }

            val stackFinish = compactControls && (isRecordingNow || paused)
            val finishButton: @Composable (Modifier) -> Unit = { buttonModifier ->
                Button(
                    onClick = { focus.clearFocus(force = true); onFinish() },
                    enabled = !finalizing && (isRecordingNow || paused || stopped) && !hasRecoverableIssues,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = buttonModifier.heightIn(min = 48.dp).testTag("story-record-finish")
                ) {
                    Icon(Icons.Filled.ArrowBack, null, Modifier.size(18.dp).rotate(90f))
                    Text(strings.text(UiTextStory.RECORD_RECOGNIZE), Modifier.padding(start = 8.dp), textAlign = TextAlign.Center)
                }
            }

            // Keep the controls within reach while a long transcript scrolls independently.
            Column(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(shape = RoundedCornerShape(32.dp), color = scheme.surfaceContainerHigh) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { focus.clearFocus(force = true); showDiscardDialog = true },
                            enabled = !finalizing,
                            modifier = Modifier.size(48.dp).testTag("story-record-discard")
                        ) {
                            Icon(Icons.Filled.Close, strings.text(UiTextStory.RECORD_DISCARD))
                        }
                        if (failedBeforeRecording) {
                            PasteStoryButton(pasteEnabled, onPasteInstead, Modifier.weight(1f))
                        } else {
                            BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                if (isRecordingNow || paused) {
                                    val label = strings.text(if (paused) UiTextStory.RECORD_RESUME else UiTextStory.RECORD_PAUSE)
                                    val showLabel = maxWidth >= 148.dp && LocalDensity.current.fontScale <= 1.15f
                                    FilledTonalButton(
                                        onClick = {
                                            focus.clearFocus(force = true)
                                            if (paused) onResume() else onPause()
                                        },
                                        enabled = !finalizing && (!paused || !hasRecoverableIssues),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                            .testTag(if (paused) "story-record-resume" else "story-record-pause")
                                    ) {
                                        val description = label.takeUnless { showLabel }
                                        if (paused) {
                                            Icon(Icons.Filled.PlayArrow, description)
                                        } else {
                                            Row(
                                                Modifier.semantics { if (description != null) contentDescription = description },
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                repeat(2) {
                                                    Box(Modifier.width(5.dp).height(18.dp)
                                                            .background(LocalContentColor.current, RoundedCornerShape(1.dp)))
                                                }
                                            }
                                        }
                                        if (showLabel) Text(label, Modifier.padding(start = 8.dp))
                                    }
                                } else if (stopped && !compactControls) {
                                    PasteStoryButton(pasteEnabled, onPasteInstead)
                                }
                            }
                            if (isRecordingNow || paused) {
                                FilledTonalIconButton(
                                    onClick = { focus.clearFocus(force = true); onStop() },
                                    enabled = !finalizing,
                                    modifier = Modifier.size(48.dp).testTag("story-record-stop")
                                ) {
                                    val label = strings.text(UiTextStory.RECORD_STOP)
                                    Box(Modifier.size(16.dp).background(LocalContentColor.current, RoundedCornerShape(3.dp))
                                            .semantics { contentDescription = label })
                                }
                            }
                            if (!stackFinish) {
                                finishButton(if (compactControls) Modifier.fillMaxWidth() else Modifier.widthIn(max = 144.dp))
                            }
                        }
                    }
                }
                if (stackFinish) finishButton(Modifier.padding(top = 8.dp).fillMaxWidth())
                if (!failedBeforeRecording && (!stopped || compactControls)) PasteStoryButton(pasteEnabled, onPasteInstead)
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
                TextButton(onClick = { focus.clearFocus(force = true); showDiscardDialog = false }) { Text(strings.text(UiText.COMMON_CANCEL)) }
            }
        )
    }
}

@Composable
private fun PasteStoryButton(enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val focus = LocalFocusManager.current
    TextButton(
        onClick = { focus.clearFocus(force = true); onClick() },
        enabled = enabled,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        modifier = modifier.heightIn(min = 48.dp).testTag("story-record-paste-instead")
    ) {
        Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
        Text(LocalUiStrings.current.text(UiTextStory.RECORD_PASTE_INSTEAD), Modifier.padding(start = 8.dp), textAlign = TextAlign.Center)
    }
}
