package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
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
    onConflicts: () -> Unit
) {
    val strings = LocalUiStrings.current
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .testTag("global-action-dock"),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (syncConflictCount > 0) {
                OutlinedButton(onClick = onConflicts, modifier = Modifier.weight(1f).testTag("open-sync-conflicts")) {
                    Text(strings.text(UiText.SYNC_CONFLICTS, syncConflictCount))
                }
                if (showCapture) FloatingActionButton(onClick = onCapture, modifier = Modifier.testTag("global-quick-capture")) {
                    Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE))
                }
            } else if (showCapture) {
                Spacer(Modifier.weight(1f))
                ExtendedFloatingActionButton(
                    onClick = onCapture,
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(strings.text(UiTextQuickCapture.TITLE)) },
                    modifier = Modifier.testTag("global-quick-capture")
                )
            }
        }
    }
}
