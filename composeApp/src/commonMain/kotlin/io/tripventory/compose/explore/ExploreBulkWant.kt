package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.explore.ExploreState
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import io.tripventory.shared.explore.WantEpisode

internal val LocalExploreActions = staticCompositionLocalOf<ExploreActionSession?> { null }

/**
 * List-scoped Been/Want session. Bulk changes record only the places that actually changed,
 * and undo replays the inverse of that exact list.
 */
internal data class AppliedBulkWant(val placeId: String, val operationId: String, val previous: WantEpisode?)

internal class ExploreActionSession(
    private val store: ExploreStateStore,
    private val scope: CoroutineScope,
) {
    var onBeen: (String) -> Unit = {}
    var afterChange: suspend () -> Unit = {}
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var undoSteps by mutableStateOf<List<AppliedBulkWant>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    private var retryAction: (suspend () -> Unit)? = null
    val snapshot = store.snapshot

    fun launch(block: suspend () -> Unit) { scope.launch { block() } }

    fun model(snapshot: ExploreStoreSnapshot, placeId: String): PlaceActionModel {
        val conflicts = wantConflictRefs(snapshot.conflicts, placeId)
        return placeActionModel(
            snapshot.state,
            placeId,
            conflicts.map { it.id },
            conflicts.filter { it.retryable }.map { it.id }.toSet(),
        )
    }

    fun been(placeId: String) {
        if (!busy && !selecting) onBeen(placeId)
    }

    fun toggle(placeId: String) {
        if (!busy) selected = if (placeId in selected) selected - placeId else selected + placeId
    }

    fun stopSelecting() {
        if (busy) return
        selecting = false
        selected = emptySet()
    }

    fun canBulk(snapshot: ExploreStoreSnapshot): Boolean =
        snapshot.serverRevision != null && !snapshot.editionMismatch &&
            selected.isNotEmpty() && selected.none { model(snapshot, it).wantBlocked }

    private fun requireKnown(placeId: String) {
        val current = store.snapshot.value
        require(current.serverRevision != null && !current.editionMismatch && !model(current, placeId).wantBlocked)
    }

    suspend fun want(
        placeId: String,
        action: WantAction,
        evidenceId: String? = null,
        episodeId: String? = null,
    ) = runChange {
        requireKnown(placeId)
        store.enqueueWant(placeId, action, episodeId = episodeId, evidenceId = evidenceId)
        // Do not undo a later individual choice.
        undoSteps = undoSteps.filterNot { it.placeId == placeId }
    }

    suspend fun retry(conflictId: String) = runChange {
        // A rejected bulk change is no longer an exact undo target.
        undoSteps = undoSteps.filterNot { it.operationId == conflictId }
        store.retryConflictWithLatestRevision(conflictId)
    }

    suspend fun discard(conflictId: String) = runChange {
        store.discardConflict(conflictId)
        undoSteps = undoSteps.filterNot { it.operationId == conflictId }
    }

    suspend fun applyBulk(action: WantAction) {
        if (busy || !canBulk(store.snapshot.value)) return
        val steps = bulkWantSteps(selected, action) { placeId -> store.snapshot.value.state.hasOpenWant(placeId) }
        val remaining = steps.toMutableList()
        val applied = mutableListOf<AppliedBulkWant>()
        runChange {
            while (remaining.isNotEmpty()) {
                val step = remaining.first()
                requireKnown(step.placeId)
                val state = store.snapshot.value.state
                val open = state.hasOpenWant(step.placeId)
                if ((step.action == WantAction.SET && !open) || (step.action == WantAction.CLEAR && open)) {
                    val previous = state.wantEpisodesByPlace[step.placeId].orEmpty().lastOrNull { it.isOpen }
                    val mutation = store.enqueueWant(step.placeId, step.action)
                    applied += AppliedBulkWant(step.placeId, mutation.clientMutationId, previous)
                    // Retain every durable enqueue, including a partially successful batch.
                    undoSteps = applied.toList()
                }
                remaining.removeAt(0)
            }
        }
    }

    suspend fun undo() = runChange {
        pruneRejectedUndo()
        for (step in undoSteps.asReversed()) {
            requireKnown(step.placeId)
            store.enqueueWant(step.placeId, WantAction.UNDO, episodeId = step.operationId, undoPrevious = step.previous)
            undoSteps = undoSteps.filterNot { it.operationId == step.operationId }
        }
    }

    suspend fun retryFailure() {
        retryAction?.let { runChange(it) }
    }

    private suspend fun runChange(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        retryAction = null
        try {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                retryAction = block
            }
            // Even a partially successful batch must be synced and reflected in the queue.
            try {
                store.syncAndRefresh()
                afterChange()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                if (retryAction == null) retryAction = {}
            }
            pruneRejectedUndo()
        } finally {
            busy = false
        }
    }

    private fun pruneRejectedUndo() {
        undoSteps = offeredUndoSteps(undoSteps, store.snapshot.value.conflicts)
    }
}

@Composable
internal fun ExploreActionError(session: ExploreActionSession) {
    if (!session.failed) return
    val strings = LocalUiStrings.current
    Text(strings.text(UiText.GENERIC_ERROR), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("explore-action-error"))
    TextButton(onClick = { session.launch { session.retryFailure() } }, enabled = !session.busy) {
        Text(strings.text(UiText.STATE_RETRY))
    }
}

private fun ExploreState.hasOpenWant(placeId: String): Boolean = project(placeId).hasOpenWant

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreBulkWantBar(session: ExploreActionSession) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val snapshot by session.snapshot.collectAsState()
    val canEdit = session.selecting && session.canBulk(snapshot) && !session.busy
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.testTag("explore-bulk-bar"),
    ) {
        TextButton(
            onClick = {
                focus.clearFocus(force = true)
                if (session.selecting) session.stopSelecting() else session.selecting = true
            },
            enabled = !session.busy,
            modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-select"),
        ) {
            Text(strings.text(if (session.selecting) UiText.DONE else UiTextWorld.EXPLORE_BULK_SELECT))
        }
        if (session.selecting) {
            Text(
                text = strings.text(UiText.SELECTED, session.selected.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("explore-bulk-count"),
            )
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    session.launch { session.applyBulk(WantAction.SET) }
                },
                enabled = canEdit,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-want"),
            ) { Text(strings.text(UiTextWorld.EXPLORE_BULK_WANT)) }
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    session.launch { session.applyBulk(WantAction.CLEAR) }
                },
                enabled = canEdit,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-clear"),
            ) { Text(strings.text(UiTextWorld.EXPLORE_ACTION_CLEAR_WANT)) }
        }
        if (session.undoSteps.isNotEmpty()) {
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    session.launch { session.undo() }
                },
                enabled = !session.busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-undo"),
            ) { Text(strings.text(UiText.UNDO)) }
        }
    }
    if (session.selecting && session.selected.isNotEmpty() && !session.canBulk(snapshot)) {
        Text(strings.text(UiTextWorld.EXPLORE_ACTION_CONFLICT), color = MaterialTheme.colorScheme.error)
    }
    ExploreActionError(session)
}
