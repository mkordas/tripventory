package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.shared.api.TimelineImportReceiptDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Receipts belong to the account, not to the local JSON. Recover after another file, mode change or app restart. */
@Composable
internal fun TimelineReceiptPanel(account: TimelineAccount, onUndo: (io.tripventory.shared.api.TimelineUndoResultDto) -> Unit) {
    val strings = LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    val scope = rememberCoroutineScope()
    var open by remember(account) { mutableStateOf(false) }
    var rows by remember(account) { mutableStateOf<List<TimelineImportReceiptDto>?>(null) }
    var failed by remember(account) { mutableStateOf(false) }
    var undoing by remember(account) { mutableStateOf<String?>(null) }
    var retry by remember(account) { mutableStateOf(0) }
    LaunchedEffect(open, account, account.receiptsRevision, retry) {
        if (!open) return@LaunchedEffect
        failed = false
        try {
            account.ensureCurrent()
            val result = account.stories.timelineReceipts()
            account.ensureCurrent()
            rows = result
            result.mapNotNull { it.undo }.forEach(onUndo)
        } catch (e: CancellationException) { throw e } catch (_: Throwable) { rows = null; failed = true }
    }
    StudioDrawer(t("receipts"), StatIcons.Luggage, open, "timeline-receipts", { open = !open }) {
        when {
            failed -> {
                StudioNote(t("receipts_failed"), "timeline-receipts-failed", warning = true)
                OutlinedButton(onClick = { retry++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("receipts_retry")) }
            }
            rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            rows.isNullOrEmpty() -> StudioNote(t("receipts_empty"), "timeline-receipts-empty")
            else -> rows.orEmpty().forEach { receipt ->
                Column(Modifier.fillMaxWidth().testTag("timeline-receipt-${receipt.operationId}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(receipt.createdAt.take(10), style = MaterialTheme.typography.labelMedium)
                    Text(t("receipts_count", receipt.visitsAdded), style = MaterialTheme.typography.titleSmall)
                    val undo = receipt.undo
                    if (undo != null) {
                        Text(t("import_undone", undo.retainedVisits), style = MaterialTheme.typography.bodyMedium)
                    } else OutlinedButton(onClick = {
                        if (undoing == null && account.current()) {
                            undoing = receipt.operationId
                            scope.launch {
                                try {
                                    account.ensureCurrent()
                                    val result = account.stories.undoTimeline(receipt.operationId)
                                    account.ensureCurrent()
                                    rows = rows.orEmpty().map { if (it.operationId == receipt.operationId) it.copy(undo = result) else it }
                                    account.recordSaved()
                                    onUndo(result)
                                } catch (e: CancellationException) { throw e } catch (_: Throwable) { failed = true }
                                finally { undoing = null }
                            }
                        }
                    }, enabled = undoing == null, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-receipt-undo-${receipt.operationId}")) { Text(t("import_undo")) }
                }
            }
        }
        if (undoing != null) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
