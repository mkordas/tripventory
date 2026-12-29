package io.tripventory.compose.motion.export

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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextMotion

/**
 * Local desktop 4K/60 MP4 export controls shown ONLY for a server-authorized owner on desktop (TV-515).
 * Never offers cloud fallback, audio, or silent profile downgrade.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WrappedMotionExportPanel(
    state: WrappedMotionExportUiState,
    onAcceptLegacyChange: (Boolean) -> Unit,
    onRender: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onSave: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.visible) return
    val strings = LocalUiStrings.current
    Surface(
        modifier = modifier.fillMaxWidth().testTag("motion-export-panel"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.text(if (state.capability.isMobile) UiTextMotion.EXPORT_MOBILE_TITLE else UiTextMotion.EXPORT_TITLE),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            // 4K/60 silent profile badge & honest resource summary (no invented speed SLA).
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = strings.text(
                            UiTextMotion.EXPORT_PROFILE,
                            state.profile.width,
                            state.profile.height,
                            state.profile.fps,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("motion-export-profile"),
                    )
                    Text(
                        text = strings.text(
                            if (state.capability.isMobile) UiTextMotion.EXPORT_MOBILE_RESOURCES else UiTextMotion.EXPORT_RESOURCES,
                            state.resourceEstimate.estimatedPeakMemoryMiB,
                            state.resourceEstimate.estimatedDiskScratchMiB,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("motion-export-resources"),
                    )
                    Text(
                        text = strings.text(if (state.capability.isMobile) UiTextMotion.EXPORT_MOBILE_SILENT_LOCAL_NOTE else UiTextMotion.EXPORT_SILENT_LOCAL_NOTE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (state.needsLegacyResampleChoice) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = state.legacyResampleAccepted,
                        onCheckedChange = onAcceptLegacyChange,
                        enabled = state.phase !is WrappedMotionExportJobPhase.Rendering &&
                            state.phase !is WrappedMotionExportJobPhase.Authorizing,
                        modifier = Modifier.testTag("motion-export-accept-legacy"),
                    )
                    Text(
                        text = strings.text(UiTextMotion.EXPORT_LEGACY_DISCLOSURE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            when (val phase = state.phase) {
                is WrappedMotionExportJobPhase.Unsupported -> {
                    val key = when (phase.reason) {
                        MotionExportUnavailableReason.CLEARANCE_PENDING -> UiTextMotion.EXPORT_UNSUPPORTED_CLEARANCE
                        MotionExportUnavailableReason.STORAGE_UNAVAILABLE -> UiTextMotion.EXPORT_STORAGE_UNAVAILABLE
                        else -> UiTextMotion.EXPORT_UNSUPPORTED
                    }
                    ExportStatusBanner(text = strings.text(key), isError = false)
                }

                WrappedMotionExportJobPhase.Offline -> {
                    ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_OFFLINE), isError = true)
                    if (state.canStartRender) {
                        OutlinedButton(
                            onClick = onRender,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-retry"),
                        ) {
                            Text(strings.text(UiTextMotion.EXPORT_RETRY))
                        }
                    }
                }

                WrappedMotionExportJobPhase.Authorizing -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag("motion-export-progress"))
                    ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_AUTHORIZING), isError = false)
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-cancel"),
                    ) {
                        Text(strings.text(UiTextMotion.EXPORT_CANCEL))
                    }
                }

                is WrappedMotionExportJobPhase.Rendering -> {
                    LinearProgressIndicator(
                        progress = { phase.progress.fraction },
                        modifier = Modifier.fillMaxWidth().testTag("motion-export-progress"),
                    )
                    Text(
                        text = strings.text(
                            UiTextMotion.EXPORT_PROGRESS,
                            phase.progress.encodedFrames,
                            phase.progress.totalFrames,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.testTag("motion-export-status").semantics {
                            liveRegion = LiveRegionMode.Polite
                        },
                    )
                    OutlinedButton(
                        onClick = onCancel,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-cancel"),
                    ) {
                        Text(strings.text(UiTextMotion.EXPORT_CANCEL))
                    }
                }

                is WrappedMotionExportJobPhase.Ready -> {
                    Text(
                        text = strings.text(UiTextMotion.EXPORT_READY_RETENTION),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("motion-export-retention"),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = onSave,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-save"),
                        ) {
                            Text(strings.text(if (state.capability.isMobile) UiTextMotion.EXPORT_SAVE_VIDEO else UiTextMotion.EXPORT_SAVE))
                        }
                        OutlinedButton(
                            onClick = onShare,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-share"),
                        ) {
                            Text(strings.text(if (state.capability.isMobile) UiTextMotion.EXPORT_SHARE_VIDEO else UiTextMotion.EXPORT_SHARE))
                        }
                        TextButton(
                            onClick = onDelete,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-delete"),
                        ) {
                            Text(strings.text(UiTextMotion.EXPORT_DELETE))
                        }
                    }
                    Text(
                        text = strings.text(UiTextMotion.EXPORT_COPY_DISCLOSURE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("motion-export-copy-disclosure"),
                    )
                    if (state.shareUnavailableSaveFallback) {
                        ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_SHARE_UNAVAILABLE), isError = true)
                    }
                    if (state.exportedCopyDelivered) {
                        ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_SAVED_NOTICE), isError = false)
                    }
                }

                WrappedMotionExportJobPhase.Cancelled -> {
                    ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_CANCELLED), isError = false)
                    Button(
                        onClick = onRender,
                        enabled = state.canStartRender,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-render"),
                    ) {
                        Text(strings.text(UiTextMotion.EXPORT_RENDER))
                    }
                }

                WrappedMotionExportJobPhase.Evicted -> {
                    ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_EVICTED), isError = true)
                    Button(
                        onClick = onRender,
                        enabled = state.canStartRender,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-render"),
                    ) {
                        Text(strings.text(UiTextMotion.EXPORT_RENDER))
                    }
                }

                is WrappedMotionExportJobPhase.Failed -> {
                    val key = when (phase.reason) {
                        MotionExportFailureReason.OFFLINE -> UiTextMotion.EXPORT_OFFLINE
                        MotionExportFailureReason.STALE_FACTS,
                        MotionExportFailureReason.STALE_RULES,
                        MotionExportFailureReason.SUPERSEDED,
                        MotionExportFailureReason.INVALID_MANIFEST,
                        -> UiTextMotion.EXPORT_STALE_REVISION
                        MotionExportFailureReason.QUOTA_EXCEEDED -> UiTextMotion.EXPORT_QUOTA_EXCEEDED
                        MotionExportFailureReason.STORAGE_UNAVAILABLE -> UiTextMotion.EXPORT_STORAGE_UNAVAILABLE
                        MotionExportFailureReason.LEGACY_CHOICE_REQUIRED -> UiTextMotion.EXPORT_LEGACY_DISCLOSURE
                        else -> UiTextMotion.EXPORT_FAILED
                    }
                    ExportStatusBanner(text = strings.text(key), isError = true)
                    if (state.canRetry) {
                        Button(
                            onClick = onRetry,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-retry"),
                        ) {
                            Text(strings.text(UiTextMotion.EXPORT_RETRY))
                        }
                    } else if (state.canStartRender) {
                        OutlinedButton(
                            onClick = onRender,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-render"),
                        ) {
                            Text(strings.text(UiTextMotion.EXPORT_RENDER))
                        }
                    }
                }

                WrappedMotionExportJobPhase.Idle -> {
                    if (state.deletedManagedCopy) {
                        ExportStatusBanner(text = strings.text(UiTextMotion.EXPORT_DELETED_NOTICE), isError = false)
                    }
                    Button(
                        onClick = onRender,
                        enabled = state.canStartRender,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("motion-export-render"),
                    ) {
                        Text(strings.text(UiTextMotion.EXPORT_RENDER))
                    }
                    Text(
                        text = strings.text(UiTextMotion.EXPORT_RETENTION_NOTE),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("motion-export-retention"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportStatusBanner(text: String, isError: Boolean) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isError) MaterialTheme.colorScheme.errorContainer
        else MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer
        else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("motion-export-status")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
