package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.tripventory.compose.story.StoryScope
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Global route overlays retain the host's session, navigation and mutation owners. */
@Composable
internal fun RouteCaptureOverlays(
    showConflictDrawerState: MutableState<Boolean>,
    showQuickCaptureState: MutableState<Boolean>,
    pendingMutations: List<PendingMutation>,
    offlineOutbox: OfflineOutbox,
    scope: CoroutineScope,
    controller: AppSessionController,
    openCapture: (QuickCaptureTarget) -> Unit,
    activeFlightApi: FlightApi,
    reloadsAfterFlightChange: () -> List<AppLoad>,
    storyScope: StoryScope?,
    activeStoryDraftId: String?,
    navigate: (AppRoute) -> Unit,
) {
    var showConflictDrawer by showConflictDrawerState
    var showQuickCapture by showQuickCaptureState
    if (showConflictDrawer) {
        io.tripventory.compose.offline.SyncConflictDrawer(
            queue = pendingMutations,
            onDismiss = { showConflictDrawer = false },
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
    if (showQuickCapture) {
        QuickCaptureSheet(
            onDismiss = { showQuickCapture = false },
            onAddFlight = { openCapture(QuickCaptureTarget.FLIGHT) },
            onAddTrip = { openCapture(QuickCaptureTarget.TRIP) },
            onCheckIn = { openCapture(QuickCaptureTarget.CHECK_IN) },
            onImport = { openCapture(QuickCaptureTarget.IMPORT) },
            api = activeFlightApi,
            onPasted = { controller.launchLoadsAfterHistoryMutation(reloadsAfterFlightChange()) },
            onOpenTravelStory = { draftId ->
                if (storyScope?.current() != false) {
                    showQuickCapture = false
                    navigate(AppRoute.TravelStory(draftId = draftId))
                }
            },
            activeDraftId = activeStoryDraftId
        )
    }
}
