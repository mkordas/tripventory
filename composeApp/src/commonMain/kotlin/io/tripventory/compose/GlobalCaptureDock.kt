package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Separate from the scroll viewport so capture and sync actions cannot cover content. */
@Composable
internal fun GlobalCaptureDock(
    showCapture: Boolean,
    syncConflictCount: Int,
    onCapture: () -> Unit,
    onConflicts: () -> Unit,
    applyBottomSafeArea: Boolean = false,
) {
    val strings = LocalUiStrings.current
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (applyBottomSafeArea) {
                        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("global-action-dock"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (syncConflictCount > 0) {
                OutlinedButton(
                    onClick = onConflicts,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("open-sync-conflicts"),
                ) {
                    Text(strings.text(UiText.SYNC_CONFLICTS, syncConflictCount))
                }
            } else if (showCapture) {
                Spacer(Modifier.weight(1f))
            }
            if (showCapture) {
                GlobalQuickCaptureButton(strings, onCapture)
            }
        }
    }
}

/** Shared button for the dock and floating capture; caller supplies its placement. */
@Composable
internal fun GlobalQuickCaptureButton(strings: UiStrings, onCapture: () -> Unit, modifier: Modifier = Modifier) {
    FloatingActionButton(onClick = onCapture, modifier = modifier.testTag("global-quick-capture")) {
        Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
    }
}
