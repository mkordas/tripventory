package io.tripventory.compose.offline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.offlineConflictDetailMessage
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
    const val EDIT_TITLE = "offline.edit_times_title"
    const val EDIT_START = "offline.edit_times_start"
    const val EDIT_END = "offline.edit_times_end"
    const val EDIT_START_OFFSET = "offline.edit_times_start_offset"
    const val EDIT_END_OFFSET = "offline.edit_times_end_offset"
    const val EDIT_ZONE = "offline.edit_times_zone"
    const val EDIT_SAVE = "offline.edit_times_save"
    const val EDIT_CANCEL = "offline.edit_times_cancel"
    const val EDIT_INVALID = "offline.edit_times_invalid"
    const val FOOTPRINT_TITLE = "offline.footprint_title"
    const val FOOTPRINT_COUNTRIES = "offline.footprint_countries"
    const val FOOTPRINT_TP = "offline.footprint_tp"
    const val FOOTPRINT_HELD = "offline.footprint_held"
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
    /** Called with the reviewed payload from *Edit Times*; the caller resolves it through `OfflineOutbox.resolveConflict`. */
    onSaveTimes: (PendingMutation, String) -> Unit = { _, _ -> },
) {
    val strings = LocalUiStrings.current
    var editing by remember { mutableStateOf<PendingMutation?>(null) }
    val conflicts = queue.filter { it.state == MutationState.CONFLICT }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("sync-conflict-drawer")) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(strings.text(UiTextOffline.DRAWER_TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextOffline.HINT), style = MaterialTheme.typography.bodySmall)
            if (conflicts.isEmpty()) TextButton(onClick = onDismiss) { Text(strings.text(UiText.SYNC_DONE)) }
            conflicts.forEach { mutation ->
                val waiting = queue.count { it !== mutation && it.state != MutationState.CONFLICT && streamOf(it) == streamOf(mutation) }
                Column(Modifier.fillMaxWidth().testTag("sync-conflict-${mutation.clientMutationId}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        offlineConflictDetailMessage(mutation.conflictMessage, strings.text(UiText.CONFLICT_REVIEW)),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (waiting > 0) Text(strings.text(UiTextOffline.BLOCKED, waiting), style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ConflictResolution.choices(mutation).forEach { choice ->
                            val label = strings.text(when (choice) {
                                ConflictChoice.EDIT_TIMES -> UiTextOffline.EDIT_TIMES
                                ConflictChoice.SAVE_DATE_ONLY -> UiTextOffline.SAVE_DATE_ONLY
                                ConflictChoice.DISCARD -> UiTextOffline.DISCARD
                            })
                            val tag = "sync-conflict-${choice.name.lowercase()}"
                            val act = { if (choice == ConflictChoice.EDIT_TIMES) editing = mutation else onChoice(mutation, choice) }
                            if (choice == ConflictChoice.SAVE_DATE_ONLY) Button(onClick = act, modifier = Modifier.testTag(tag)) { Text(label) }
                            else OutlinedButton(onClick = act, modifier = Modifier.testTag(tag)) { Text(label) }
                        }
                    }
                }
            }
        }
    }
    // Composed after the sheet so its dialog layer sits above the sheet and its scrim.
    editing?.let { target ->
        ConflictTimesEditor(
            mutation = target,
            onSave = { payload -> editing = null; onSaveTimes(target, payload) },
            onCancel = { editing = null },
        )
    }
}
