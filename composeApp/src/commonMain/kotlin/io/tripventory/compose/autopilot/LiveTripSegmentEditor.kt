package io.tripventory.compose.autopilot

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import kotlin.math.roundToInt

/**
 * Point-level boundary editor & topology controls for Tripventory Autopilot (N08 / G10).
 *
 * Provides both slider and accessible non-gesture step buttons (`-1` / `+1`) selecting an exact
 * GPS sample (`sequenceNo`, UTC/local time, previewed on [LiveTripMapCanvas]), plus:
 * - Split trip at selected GPS point (`expectedRowVersion`-guarded)
 * - Merge with another completed trip (`expectedRowVersion`-guarded)
 * - Transport mode override chips
 * - Privacy toggle & Undo
 * - Explicit conflict reload prompt on HTTP 409 (`ROW_VERSION_CONFLICT`)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LiveTripPointBoundaryEditor(
    strings: UiStrings,
    samples: List<AutopilotSample>,
    segments: List<AutopilotSegment>,
    selectedIndex: Int,
    canSplitBackendTrip: Boolean,
    conflictMessage: String?,
    onSelectIndex: (Int) -> Unit,
    onSplitTripAtSample: (AutopilotSample) -> Unit,
    onOverrideModeAtSample: (AutopilotSegment, AutopilotMode) -> Unit,
    onReloadTrip: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth().testTag("autopilot-point-editor")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = strings.text(UiTextAutopilot.EDITOR_POINT_BOUNDARY),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (conflictMessage != null) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().testTag("autopilot-editor-conflict")
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = strings.text(UiTextAutopilot.EDITOR_CONFLICT_RELOAD),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(
                            onClick = onReloadTrip,
                            modifier = Modifier.testTag("autopilot-editor-reload")
                        ) { Text(strings.text(UiTextAutopilot.ACTION_RETRY)) }
                    }
                }
            }
            if (samples.size < 2) {
                Text(
                    text = "Need at least 2 recorded GPS points to edit a point boundary.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val safeIdx = selectedIndex.coerceIn(0, samples.lastIndex)
                val point = samples[safeIdx]
                val ownerSeg = segments.firstOrNull { point.sequenceNo in it.startSequenceNo..it.endSequenceNo }
                Text(
                    text = "#${point.sequenceNo} · ${point.localDate} · ${humanizeAutopilotMode(ownerSeg?.mode ?: AutopilotMode.UNKNOWN)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("autopilot-point-editor-label")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSelectIndex((safeIdx - 1).coerceAtLeast(0)) },
                        enabled = safeIdx > 0,
                        modifier = Modifier.testTag("autopilot-point-prev")
                    ) { Text("-1", color = if (safeIdx > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)) }
                    Slider(
                        value = safeIdx.toFloat(),
                        onValueChange = { onSelectIndex(it.roundToInt().coerceIn(0, samples.lastIndex)) },
                        valueRange = 0f..samples.lastIndex.toFloat(),
                        modifier = Modifier.weight(1f).testTag("autopilot-point-slider")
                    )
                    OutlinedButton(
                        onClick = { onSelectIndex((safeIdx + 1).coerceAtMost(samples.lastIndex)) },
                        enabled = safeIdx < samples.lastIndex,
                        modifier = Modifier.testTag("autopilot-point-next")
                    ) { Text("+1", color = if (safeIdx < samples.lastIndex) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)) }
                }
                if (canSplitBackendTrip && safeIdx in 0 until samples.lastIndex) {
                    Button(
                        onClick = { onSplitTripAtSample(point) },
                        modifier = Modifier.testTag("autopilot-point-split-trip")
                    ) { Text(strings.text(UiTextAutopilot.EDITOR_SPLIT_AT_POINT)) }
                }
                if (ownerSeg != null) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(
                            AutopilotMode.WALK,
                            AutopilotMode.TREKKING,
                            AutopilotMode.CAR,
                            AutopilotMode.FERRY,
                            AutopilotMode.TRAIN,
                            AutopilotMode.PLANE
                        ).forEach { mode ->
                            FilterChip(
                                selected = ownerSeg.mode == mode,
                                onClick = { onOverrideModeAtSample(ownerSeg, mode) },
                                label = { Text(humanizeAutopilotMode(mode)) },
                                modifier = Modifier.testTag("autopilot-mode-${mode.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun humanizeAutopilotMode(mode: AutopilotMode): String = humanizeEnumToken(mode.name)

internal fun humanizeEnumToken(raw: String): String =
    raw.split('_').filter { it.isNotBlank() }.joinToString(" ") { part ->
        part.lowercase().replaceFirstChar { it.uppercase() }
    }.ifBlank { "Unknown" }
