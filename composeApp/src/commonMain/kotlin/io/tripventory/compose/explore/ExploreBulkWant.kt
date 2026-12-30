package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.isAuthoritativeDenial
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.offline.MutationStream
import io.tripventory.shared.offline.streamOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException

internal val LocalExploreActions = staticCompositionLocalOf<ExploreActionSession?> { null }

/**
 * List-scoped Been/Want session. Bulk changes record only the places that actually changed,
 * and undo targets the original operation's receipt, never an inverse SET/CLEAR.
 */
internal data class AppliedBulkWant(val placeId: String, val operationId: String)

internal class ExploreActionSession(
    private val store: ExploreStateStore,
    private val scope: CoroutineScope,
    private val visitSaveScope: CoroutineScope = scope,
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
    var quickVisitOffline by mutableStateOf(false)
        private set
    var savedAwaitingRefresh by mutableStateOf(false)
        private set
    private var retryAction: (suspend () -> Unit)? = null
    val canRetry: Boolean get() = retryAction != null
    val snapshot = store.snapshot

    private val sessionEpoch = snapshot.value.accessEpoch()
    fun launch(block: suspend () -> Unit) = launchIn(scope, block)
    fun launchVisit(block: suspend () -> Unit) = launchIn(visitSaveScope, block)

    private fun launchIn(owner: CoroutineScope, block: suspend () -> Unit) {
        val epoch = snapshot.value.accessEpoch()
        if (epoch == null || epoch != sessionEpoch) return
        owner.launch {
            if (snapshot.value.accessEpoch() == epoch) block()
        }
    }

    fun model(snapshot: ExploreStoreSnapshot, placeId: String): PlaceActionModel {
        val conflicts = wantConflictRefs(snapshot.conflicts, placeId)
        return placeActionModel(
            snapshot.state,
            placeId,
            conflicts.map { it.id },
            conflicts.filter { it.retryable }.map { it.id }.toSet(),
            streamBlocked = blocked(snapshot, placeId),
        )
    }

    fun been(placeId: String) {
        if (!busy && !selecting) onBeen(placeId)
    }

    fun quickVisitUnavailableOffline() {
        if (busy) return
        failed = true
        quickVisitOffline = true
        savedAwaitingRefresh = false
        retryAction = null
    }

    suspend fun quickVisit(
        placeId: String,
        api: TravelDataApi?,
        onReconciled: () -> Unit = {},
        save: suspend () -> QuickVisitResult,
    ) {
        if (busy) return
        if (OfflineMode.disconnected.value) { quickVisitUnavailableOffline(); return }
        busy = true
        failed = false
        quickVisitOffline = false
        savedAwaitingRefresh = false
        retryAction = null
        var acknowledged = false
        val connection = OfflineMode.connectionEpoch
        try {
            val scoped = requireNotNull(api)
            fun checkCurrent() {
                if (!scoped.isExploreQuickVisitCurrent()) throw CancellationException("Explore visit owner changed")
            }
            checkCurrent()
            val current = snapshot.value
            require(current.serverRevision != null && !current.editionMismatch)
            if (selecting) return
            val result = if (current.state.project(placeId).isBeen) QuickVisitResult.ALREADY_VISITED else save()
            if (result == QuickVisitResult.CHOICE_REQUIRED) return
            acknowledged = result == QuickVisitResult.SAVED
            checkCurrent()
            refreshQuickVisit(scoped, onReconciled)
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (OfflineMode.disconnected.value || connection != OfflineMode.connectionEpoch) {
                failed = true
                quickVisitOffline = OfflineMode.disconnected.value && !acknowledged
                savedAwaitingRefresh = acknowledged
            } else throw cancelled
        } catch (error: Exception) {
            failed = true
            savedAwaitingRefresh = acknowledged
            // A refused action or obsolete session must not retain an executable retry.
            if (api != null && api.isExploreQuickVisitCurrent() && !isAuthoritativeDenial(error)) {
                retryAction = if (acknowledged) ({ retryQuickVisitRefresh(api, onReconciled) })
                    else ({ quickVisit(placeId, api, onReconciled, save) })
            }
        } finally {
            busy = false
        }
    }

    private suspend fun refreshQuickVisit(api: TravelDataApi, onReconciled: () -> Unit) {
        val refreshed = store.refreshAfterQuickVisit(api)
        if (!api.isExploreQuickVisitCurrent()) throw CancellationException("Explore visit owner changed")
        check(refreshed.serverRevision != null && refreshed.lastError == null && !refreshed.editionMismatch &&
            refreshed.freshness != ExploreFreshness.AUTHORIZATION_DENIED) { "Explore refresh unavailable" }
        onReconciled()
        afterChange()
    }

    private suspend fun retryQuickVisitRefresh(api: TravelDataApi, onReconciled: () -> Unit) {
        if (busy) return
        if (!api.isExploreQuickVisitCurrent()) { failed = true; retryAction = null; return }
        busy = true
        failed = false
        retryAction = null
        try {
            refreshQuickVisit(api, onReconciled)
            savedAwaitingRefresh = false
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            if (OfflineMode.disconnected.value) failed = true else throw cancelled
        } catch (error: Exception) {
            failed = true
            if (api.isExploreQuickVisitCurrent() && !isAuthoritativeDenial(error))
                retryAction = { retryQuickVisitRefresh(api, onReconciled) }
        } finally {
            busy = false
        }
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
            selected.isNotEmpty() && selected.none { blocked(snapshot, it) }

    private fun blocked(snapshot: ExploreStoreSnapshot, placeId: String): Boolean =
        snapshot.conflicts.any { streamOf(it) == MutationStream.entity(placeId) }

    private fun requireKnown(placeId: String) {
        val current = store.snapshot.value
        require(current.serverRevision != null && !current.editionMismatch && !blocked(current, placeId))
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
        val chosen = selected.toList()
        runChange {
            val state = store.snapshot.value
            val steps = bulkWantSteps(chosen, action) { state.state.hasOpenWant(it) }
            steps.forEach { requireKnown(it.placeId) }
            val queued = store.enqueueWantBatch(steps.map { WantEdit(it.placeId, it.action) })
            if (queued.isNotEmpty()) {
                undoSteps = steps.zip(queued).map { (step, mutation) ->
                    AppliedBulkWant(step.placeId, mutation.clientMutationId)
                }
            }
        }
    }

    suspend fun undo() = runChange {
        pruneRejectedUndo()
        val snapshot = store.snapshot.value
        val steps = undoSteps.asReversed().filterNot { blocked(snapshot, it.placeId) }
        steps.forEach { requireKnown(it.placeId) }
        store.enqueueWantBatch(steps.map { WantEdit(it.placeId, WantAction.UNDO, episodeId = it.operationId) })
        val queuedIds = steps.mapTo(hashSetOf()) { it.operationId }
        undoSteps = undoSteps.filterNot { it.operationId in queuedIds }
        check(undoSteps.isEmpty()) { "Resolve blocked places before undoing them." }
    }

    suspend fun retryFailure() {
        retryAction?.invoke()
    }

    private suspend fun runChange(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        quickVisitOffline = false
        savedAwaitingRefresh = false
        retryAction = null
        val epoch = store.snapshot.value.accessEpoch()
        fun current() = epoch != null && epoch == sessionEpoch && store.snapshot.value.accessEpoch() == epoch
        fun retire() { failed = true; retryAction = null }
        try {
            if (!current()) { retire(); return }
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                if (!current()) { retire(); return }
                retryAction = { if (current()) runChange(block) else retire() }
                // Failed or rejected actions must not trigger unrelated pending sends.
                // Any already-durable part remains owned by the normal outbox driver.
                return
            }
            if (!current()) { retire(); return }
            try {
                store.syncAndRefresh(stillAllowed = ::current)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                if (retryAction == null) retryAction = { if (current()) runChange {} else retire() }
            }
            if (!current()) { retire(); return }
            try {
                afterChange()
                if (current()) pruneRejectedUndo() else retire()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
                if (retryAction == null) retryAction = { if (current()) runChange {} else retire() }
            }
        } finally {
            busy = false
        }
    }

    suspend fun pruneRejectedUndo() {
        if (undoSteps.isEmpty()) return
        val checked = undoSteps
        val valid = store.eligibleUndoOperations(checked.associate { it.operationId to it.placeId })
        val invalid = checked.map { it.operationId }.toSet() - valid
        undoSteps = undoSteps.filterNot { it.operationId in invalid }
    }
}

@Composable
internal fun ExploreActionError(session: ExploreActionSession) {
    if (!session.failed) return
    val strings = LocalUiStrings.current
    val key = when {
        session.savedAwaitingRefresh -> UiTextWorld.EXPLORE_VISIT_REFRESH_FAILED
        session.quickVisitOffline -> UiTextWorld.EXPLORE_VISIT_OFFLINE
        else -> UiText.GENERIC_ERROR
    }
    Text(strings.text(key), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("explore-action-error"))
    if (session.canRetry) TextButton(onClick = { session.launch { session.retryFailure() } }, enabled = !session.busy) {
        Text(strings.text(UiText.STATE_RETRY))
    }
}

private fun ExploreState.hasOpenWant(placeId: String): Boolean = project(placeId).hasOpenWant

/** The idle selection affordance belongs to the counter header, not another list row. */
@Composable
internal fun ExploreBulkSelectButton(session: ExploreActionSession, compact: Boolean) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val label = strings.text(if (session.selecting) UiText.DONE else UiTextWorld.EXPLORE_BULK_SELECT)
    val toggle = {
        focus.clearFocus(force = true)
        if (session.selecting) session.stopSelecting() else session.selecting = true
    }
    val modifier = Modifier.testTag("explore-bulk-select").semantics { selected = session.selecting }
    if (compact) {
        IconButton(onClick = toggle, enabled = !session.busy, modifier = modifier.size(48.dp)) {
            Icon(
                if (session.selecting) StatIcons.Close else StatIcons.SelectMultiple,
                contentDescription = label,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    } else {
        TextButton(onClick = toggle, enabled = !session.busy, modifier = modifier.heightIn(min = 48.dp)) {
            Text(label)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreBulkWantBar(session: ExploreActionSession) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val snapshot by session.snapshot.collectAsState()
    LaunchedEffect(snapshot.intentRevisionsByPlace, snapshot.conflicts, snapshot.appliedPendingCount, session.busy) {
        if (!session.busy) session.pruneRejectedUndo()
    }
    val canEdit = session.selecting && session.canBulk(snapshot) && !session.busy
    if (!session.selecting && session.undoSteps.isEmpty() && !session.failed) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.testTag("explore-bulk-bar"),
    ) {
        if (session.selecting) {
            Text(
                text = strings.text(UiText.SELECTED, session.selected.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically).testTag("explore-bulk-count"),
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
