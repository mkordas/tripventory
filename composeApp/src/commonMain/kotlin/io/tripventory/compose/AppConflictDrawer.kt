package io.tripventory.compose

import androidx.compose.runtime.Composable
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun AppConflictDrawer(
    pendingMutations: List<PendingMutation>, offlineOutbox: OfflineOutbox,
    controller: AppSessionController, scope: CoroutineScope, dismiss: () -> Unit,
) {
    io.tripventory.compose.offline.SyncConflictDrawer(
        queue = pendingMutations,
        onDismiss = dismiss,
        onSaveTimes = { mutation, payload ->
            scope.launch {
                bestEffort { offlineOutbox.resolveConflict(mutation.clientMutationId, payload, mutation.baseVersion) }
                controller.refreshPendingMutations()
                controller.performOfflineSync()
            }
        },
        onChoice = { mutation, choice ->
            scope.launch {
                bestEffort {
                    // Time edits stay in drawer.
                    if (choice != io.tripventory.shared.offline.ConflictChoice.EDIT_TIMES) io.tripventory.shared.offline.ConflictResolution.apply(offlineOutbox, mutation, choice)
                }
                controller.refreshPendingMutations()
                controller.performOfflineSync()
            }
        }
    )
}
