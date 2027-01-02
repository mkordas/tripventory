package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material3.Icon
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.launch

internal fun shouldOfferHistoryRetry(snapshot: ExploreStoreSnapshot, requestFailed: Boolean): Boolean =
    requestFailed || snapshot.freshness == ExploreFreshness.AUTHORIZATION_DENIED || (snapshot.historyRevision == null &&
        snapshot.freshness == ExploreFreshness.STALE_OFFLINE && snapshot.lastError != null)

internal fun canRetryHistory(
    refreshing: Boolean,
    loading: Boolean,
    handoffRevision: String? = null,
    eligibleRevision: String? = null,
): Boolean = !refreshing && !loading && (handoffRevision == null || handoffRevision != eligibleRevision)

internal data class ExploreAccessEpoch(
    val namespace: String,
    val accountEpoch: Long,
    val revocation: Long?,
)

internal fun ExploreStoreSnapshot.accessEpoch(): ExploreAccessEpoch? =
    privateReadStamp?.takeIf { freshness != ExploreFreshness.AUTHORIZATION_DENIED }?.let {
        ExploreAccessEpoch(accountNamespace, it.accountEpoch, it.scopes[OfflineReadCache.KEY_EXPLORE_STATE])
    }

internal data class EntityHistoryAccess(val epoch: ExploreAccessEpoch, val revision: String)

internal fun ExploreStoreSnapshot.closedHistoryAccess(): EntityHistoryAccess? =
    accessEpoch()?.let { epoch -> serverRevision?.takeUnless { editionMismatch }?.let { EntityHistoryAccess(epoch, it) } }

internal fun eligibleEntityHistory(access: EntityHistoryAccess?, revision: String, current: ExploreStoreSnapshot): Boolean =
    access != null && access == current.closedHistoryAccess() && current.historyRevision == revision

internal fun guardedEntityClosedHistory(
    history: List<WantEpisodeDto>, access: EntityHistoryAccess?, current: ExploreStoreSnapshot,
): List<WantEpisodeDto> = history.takeIf { access != null && access == current.closedHistoryAccess() }.orEmpty()

@Composable
internal fun EntityWantActions(
    store: ExploreStateStore,
    entityId: String,
    placeName: String,
    onBeen: () -> Unit,
    afterChange: suspend () -> Unit,
    visitedOnCard: Boolean,
) {
    val strings = LocalUiStrings.current
    val observed by store.snapshot.collectAsState()
    val snap = store.snapshot.value.let { if (it == observed) observed else it }
    val epoch = snap.accessEpoch()
    val historyAccess = snap.closedHistoryAccess()
    val scope = rememberCoroutineScope()
    val session = remember(store, entityId, scope, epoch) { ExploreActionSession(store, scope) }
    session.onBeen = { onBeen() }
    session.afterChange = afterChange
    var history by remember(store, entityId, historyAccess) { mutableStateOf(emptyList<io.tripventory.shared.api.WantEpisodeDto>()) }
    var historyFailed by remember(store, entityId, historyAccess) { mutableStateOf(false) }
    var historyRetry by remember(store, entityId, epoch) { mutableStateOf(0) }
    var refreshingHistory by remember(store, entityId, epoch) { mutableStateOf(false) }
    var historyHandoffRevision by remember(store, entityId, epoch) { mutableStateOf<String?>(null) }
    var historyRequest by remember(store, entityId, epoch) { mutableStateOf<Any?>(null) }
    LaunchedEffect(store, entityId, historyAccess, snap.historyRevision, historyRetry) {
        val eligible = store.snapshot.value.historyRevision
        if (historyHandoffRevision != eligible) historyHandoffRevision = null
        val revision = snap.historyRevision ?: return@LaunchedEffect
        // A manual refresh launches exactly one effect via historyRetry after it finishes.
        if (eligible != revision || !eligibleEntityHistory(historyAccess, revision, store.snapshot.value) || refreshingHistory) return@LaunchedEffect
        val request = Any()
        historyRequest = request
        historyHandoffRevision = null
        try {
            cancellableRunCatching { store.closedHistory(entityId, revision) }
                .onSuccess {
                    if (historyRequest === request && eligibleEntityHistory(historyAccess, revision, store.snapshot.value)) {
                        history = it
                        historyFailed = false
                    }
                }
                .onFailure {
                    if (historyRequest === request && eligibleEntityHistory(historyAccess, revision, store.snapshot.value)) historyFailed = true
                }
        } finally {
            // A cancelled older effect cannot release a newer request's gate.
            if (historyRequest === request) historyRequest = null
        }
    }
    if (snap.serverRevision == null || snap.editionMismatch) {
        ActionPill(
            text = strings.text(if (visitedOnCard) UiTextEntity.MARK_AGAIN else UiTextEntity.MARK_VISITED),
            icon = StatIcons.Check, filled = true,
            modifier = Modifier.testTag("entity-mark-visited"),
            onClick = onBeen,
        )
        Text(strings.text(UiText.STATE_UNKNOWN), style = MaterialTheme.typography.labelSmall)
        TextButton(onClick = { scope.launch { store.refresh() } }) { Text(strings.text(UiText.STATE_RETRY)) }
    } else {
        val model = session.model(snap, entityId)
        PlaceActions(
            model = model,
            placeId = entityId,
            placeName = placeName,
            enabled = !session.busy,
            detailed = true,
            beenTestTag = "entity-mark-visited",
            visitedOnCard = visitedOnCard,
            closedHistory = visibleClosedHistory(guardedEntityClosedHistory(history, historyAccess, store.snapshot.value), snap, entityId),
            onBeen = onBeen,
            onWant = { session.launch { session.want(entityId, model.wantAction) } },
            onLink = { evidenceId -> session.launch { session.want(entityId, WantAction.LINK, evidenceId = evidenceId) } },
            onUnlink = { session.launch { session.want(entityId, WantAction.UNLINK) } },
            onDeleteHistory = { episodeId -> session.launch { session.want(entityId, WantAction.DELETE_HISTORY, episodeId = episodeId) } },
            onRetryConflict = { conflictId -> session.launch { session.retry(conflictId) } },
            onDiscardConflict = { conflictId -> session.launch { session.discard(conflictId) } },
        )
        if (snap.isStale) Text(strings.text(UiText.STATE_OFFLINE), style = MaterialTheme.typography.labelSmall)
        if (shouldOfferHistoryRetry(snap, historyFailed)) {
            TextButton(
                enabled = canRetryHistory(refreshingHistory, historyRequest != null, historyHandoffRevision, snap.historyRevision),
                onClick = {
                    val eligible = store.snapshot.value.historyRevision
                    if (canRetryHistory(refreshingHistory, historyRequest != null, historyHandoffRevision, eligible)) {
                        refreshingHistory = true
                        scope.launch {
                            try {
                                val refreshed = store.refresh()
                                if (epoch != null && refreshed.accessEpoch() == epoch && store.snapshot.value.accessEpoch() == epoch) {
                                    historyHandoffRevision = refreshed.historyRevision
                                    if (refreshed.historyRevision != null) historyRetry++
                                }
                            } finally {
                                // Only this coroutine owns the refresh lock. The handoff can
                                // block Retry only while the same revision is still eligible.
                                refreshingHistory = false
                            }
                        }
                    }
                },
                modifier = Modifier.testTag("entity-history-retry"),
            ) { Text(strings.text(UiText.STATE_RETRY)) }
        }
        ExploreActionError(session)
    }
}

@Composable
internal fun VisitTargets(
    parts: List<io.tripventory.shared.api.EntityRefDto>,
    catalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?,
    store: ExploreStateStore?,
    onOpen: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val snapshot = store?.snapshot?.collectAsState()?.value
    val revision = catalogue?.snapshotUpdates?.collectAsState()?.value
    Text(strings.text(UiTextEntity.INSIDE), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.fillMaxWidth().testTag("entity-children"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { part ->
            var entry by remember(part.id, catalogue, revision) {
                mutableStateOf<io.tripventory.shared.api.PlaceSnapshotEntryDto?>(null)
            }
            LaunchedEffect(part.id, catalogue, revision) {
                entry = cancellableRunCatching { catalogue?.findById(part.id) }.getOrNull()
            }
            val meta = entry?.takeIf { it.lifecycleStatus == "ACTIVE" }?.explore?.takeIf { it.cataloguePublished }
            Surface(
                onClick = { onOpen(part.id) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(entityTypeIcon(part.entityType), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(part.name, style = MaterialTheme.typography.titleSmall)
                        meta?.resolveDescription(strings.language.code, supportsAttribution = false)?.text?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (snapshot != null && !snapshot.editionMismatch && !snapshot.isStale &&
                            snapshot.state.project(part.id).isBeen) {
                            Text(strings.text(UiTextEntity.VISITED), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    meta?.publishedScore?.let { SightScoreBadge(it.score) }
                }
            }
        }
    }
}
