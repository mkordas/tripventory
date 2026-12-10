package io.tripventory.compose.offline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.shared.offline.ConflictChoice
import io.tripventory.shared.offline.ConflictResolution
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.streamOf

internal object UiTextOffline {
    const val DRAWER_TITLE = "offline.drawer_title"
    const val EDIT_TIMES = "offline.drawer_edit_times"
    const val SAVE_DATE_ONLY = "offline.drawer_save_date_only"
    const val DISCARD = "offline.drawer_discard"
    const val HINT = "offline.drawer_hint"
    const val BLOCKED = "offline.drawer_blocked"
    const val FOOTPRINT_PENDING = "offline.footprint_pending"
}

/**
 * Conflict Drawer: lists every edit the server refused, with the server's reason, and lets the user decide
 * (*Edit Times* · *Save Date-Only* · *Discard*). Nothing is resolved without a tap, and a conflicted edit
 * keeps blocking only its own stream until then.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SyncConflictDrawer(
    queue: List<PendingMutation>,
    onChoice: (PendingMutation, ConflictChoice) -> Unit,
    onDismiss: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val conflicts = queue.filter { it.state == MutationState.CONFLICT }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("sync-conflict-drawer")) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(strings.text(UiTextOffline.DRAWER_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextOffline.HINT), style = MaterialTheme.typography.bodySmall)
            if (conflicts.isEmpty()) TextButton(onClick = onDismiss) { Text(strings.text(UiText.SYNC_DONE)) }
            conflicts.forEach { mutation ->
                val waiting = queue.count { it !== mutation && it.state != MutationState.CONFLICT && streamOf(it) == streamOf(mutation) }
                Column(Modifier.fillMaxWidth().testTag("sync-conflict-${mutation.clientMutationId}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(mutation.conflictMessage ?: strings.text(UiText.CONFLICT_REVIEW), style = MaterialTheme.typography.bodyMedium)
                    if (waiting > 0) Text(strings.text(UiTextOffline.BLOCKED, waiting), style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ConflictResolution.choices(mutation).forEach { choice ->
                            val label = strings.text(when (choice) {
                                ConflictChoice.EDIT_TIMES -> UiTextOffline.EDIT_TIMES
                                ConflictChoice.SAVE_DATE_ONLY -> UiTextOffline.SAVE_DATE_ONLY
                                ConflictChoice.DISCARD -> UiTextOffline.DISCARD
                            })
                            val tag = "sync-conflict-${choice.name.lowercase()}"
                            if (choice == ConflictChoice.SAVE_DATE_ONLY) Button(onClick = { onChoice(mutation, choice) }, modifier = Modifier.testTag(tag)) { Text(label) }
                            else OutlinedButton(onClick = { onChoice(mutation, choice) }, modifier = Modifier.testTag(tag)) { Text(label) }
                        }
                    }
                }
            }
        }
    }
}
