package io.tripventory.compose.offline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.offline.ConflictResolution
import io.tripventory.shared.offline.PendingMutation

/**
 * *Edit Times*: the flight or road-trip times of a conflicted edit, pre-filled from its own payload. Saving hands back a
 * validated payload (never a guessed time); an invalid entry only shows a message and changes nothing.
 */
@Composable
internal fun ConflictTimesEditor(mutation: PendingMutation, onSave: (String) -> Unit, onCancel: () -> Unit) {
    val strings = LocalUiStrings.current
    val initial = remember(mutation.clientMutationId) { ConflictResolution.timesDraft(mutation) }
    if (initial == null) { androidx.compose.runtime.SideEffect { onCancel() }; return }
    var draft by remember(mutation.clientMutationId) { mutableStateOf(initial) }
    var invalid by remember(mutation.clientMutationId) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.testTag("conflict-times-editor"),
        title = { Text(strings.text(UiTextOffline.EDIT_TITLE)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable
                fun field(label: String, value: String, tag: String, change: (String) -> Unit) = OutlinedTextField(
                    value = value, onValueChange = { change(it); invalid = false }, label = { Text(label) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().testTag(tag)
                )
                field(strings.text(UiTextOffline.EDIT_START), draft.startLocal, "conflict-times-start") { draft = draft.copy(startLocal = it) }
                if (draft.isFlight) field(strings.text(UiTextOffline.EDIT_START_OFFSET), draft.startOffset, "conflict-times-start-offset") { draft = draft.copy(startOffset = it) }
                field(strings.text(UiTextOffline.EDIT_END), draft.endLocal, "conflict-times-end") { draft = draft.copy(endLocal = it) }
                if (draft.isFlight) field(strings.text(UiTextOffline.EDIT_END_OFFSET), draft.endOffset, "conflict-times-end-offset") { draft = draft.copy(endOffset = it) }
                else field(strings.text(UiTextOffline.EDIT_ZONE), draft.zoneId, "conflict-times-zone") { draft = draft.copy(zoneId = it) }
                if (invalid) Text(strings.text(UiTextOffline.EDIT_INVALID), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("conflict-times-invalid"))
            }
        },
        confirmButton = {
            TextButton(modifier = Modifier.testTag("conflict-times-save"), onClick = {
                val payload = ConflictResolution.editedPayload(mutation, draft)
                if (payload == null) invalid = true else onSave(payload)
            }) { Text(strings.text(UiTextOffline.EDIT_SAVE)) }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(strings.text(UiTextOffline.EDIT_CANCEL)) } },
    )
}
