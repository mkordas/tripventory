package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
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

internal val LocalExploreActions = staticCompositionLocalOf<ExploreActionSession?> { null }

/**
 * List-scoped Been/Want session. Bulk changes record only the places that actually changed,
 * and undo replays the inverse of that exact list.
 */
internal class ExploreActionSession(private val store: ExploreStateStore) {
    var onBeen: (String) -> Unit = {}
    var afterChange: suspend () -> Unit = {}
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<Set<String>>(emptySet())
    var undoSteps by mutableStateOf<List<BulkWantStep>>(emptyList())
    var busy by mutableStateOf(false)

    fun model(snapshot: ExploreStoreSnapshot, placeId: String): PlaceActionModel =
        placeActionModel(snapshot.state, placeId, wantConflictIds(snapshot.conflicts, placeId))

    fun been(placeId: String) {
        if (!busy) onBeen(placeId)
    }

    fun toggle(placeId: String) {
        selected = if (placeId in selected) selected - placeId else selected + placeId
    }

    fun stopSelecting() {
        selecting = false
        selected = emptySet()
    }

    suspend fun want(
        placeId: String,
        action: WantAction,
        evidenceId: String? = null,
        episodeId: String? = null,
    ) = runChange {
        store.enqueueWant(placeId, action, episodeId = episodeId, evidenceId = evidenceId)
    }

    suspend fun retry(conflictId: String) = runChange { store.retryConflictWithLatestRevision(conflictId) }

    suspend fun discard(conflictId: String) = runChange { store.discardConflict(conflictId) }

    suspend fun applyBulk(action: WantAction) = runChange {
        val steps = bulkWantSteps(selected, action) { placeId -> store.snapshot.value.state.hasOpenWant(placeId) }
        for (step in steps) store.enqueueWant(step.placeId, step.action)
        if (steps.isNotEmpty()) undoSteps = steps
    }

    suspend fun undo() = runChange {
        val steps = undoBulkWant(undoSteps)
        undoSteps = emptyList()
        for (step in steps) store.enqueueWant(step.placeId, step.action)
    }

    private suspend fun runChange(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        try {
            block()
            runCatching { store.syncAndRefresh() }
            runCatching { afterChange() }
        } finally {
            busy = false
        }
    }
}

private fun ExploreState.hasOpenWant(placeId: String): Boolean = project(placeId).hasOpenWant

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreBulkWantBar(session: ExploreActionSession) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val canEdit = session.selecting && session.selected.isNotEmpty() && !session.busy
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
                    scope.launch { session.applyBulk(WantAction.SET) }
                },
                enabled = canEdit,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-want"),
            ) { Text(strings.text(UiTextWorld.EXPLORE_BULK_WANT)) }
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    scope.launch { session.applyBulk(WantAction.CLEAR) }
                },
                enabled = canEdit,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-clear"),
            ) { Text(strings.text(UiTextWorld.EXPLORE_ACTION_CLEAR_WANT)) }
        }
        if (session.undoSteps.isNotEmpty()) {
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    scope.launch { session.undo() }
                },
                enabled = !session.busy,
                modifier = Modifier.heightIn(min = 48.dp).testTag("explore-bulk-undo"),
            ) { Text(strings.text(UiText.UNDO)) }
        }
    }
}
