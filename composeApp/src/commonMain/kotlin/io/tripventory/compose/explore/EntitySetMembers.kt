package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.StatIcons
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.EntitySetDto
import io.tripventory.shared.api.SetMemberDto
import io.tripventory.shared.api.SetProgressDto
import kotlinx.coroutines.CancellationException

/**
 * "In sets" block of the Entity Card (TV-336): each chip shows k/N from one progress call and opens that set's
 * members with a collected/missing filter. [reloadKey] changes after a check-in so counts and lists reload.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EntitySetsSection(
    api: TravelDataApi,
    sets: List<EntitySetDto>,
    reloadKey: Int,
    currentEntityId: String,
    onOpenEntity: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val ids = remember(sets) { sets.mapNotNull { it.collectionId }.distinct() }
    var progress by remember(api, ids) { mutableStateOf<Map<String, SetProgressDto>>(emptyMap()) }
    var stale by remember(api, ids) { mutableStateOf(false) }
    var openId by remember(api, ids, currentEntityId) { mutableStateOf<String?>(null) }
    var refresh by remember(api, ids) { mutableStateOf(0) }

    LaunchedEffect(api, ids, reloadKey, refresh) {
        if (ids.isEmpty()) return@LaunchedEffect
        try {
            val result = api.setProgress(ids).associateBy { it.collectionId }
            currentCoroutineContext().ensureActive()
            progress = result
            stale = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            stale = true // keep the last known counts, labelled
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        sets.forEach { set ->
            val id = set.collectionId
            val p = id?.let(progress::get)
            val name = setDisplayName(set.collectionCode)
            val counts = if (p?.total != null && p.collected != null) strings.text(UiTextEntity.SET_PROGRESS, p.collected, p.total) else null
            SetPill(
                name, set.rank, counts,
                onClick = id?.takeUnless { p?.state == "UNAVAILABLE" }?.let { { focus.clearFocus(force = true); openId = if (openId == it) null else it } },
                description = id?.takeUnless { p?.state == "UNAVAILABLE" }?.let { strings.text(UiTextEntity.SET_OPEN, name) },
            )
        }
    }
    if (stale) {
        Text(strings.text(UiTextEntity.SET_STALE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-set-stale"))
        TextButton(onClick = { focus.clearFocus(force = true); refresh++ }) { Text(strings.text(UiTextEntity.SET_RETRY)) }
    }
    val open = openId
    val openSet = sets.firstOrNull { it.collectionId == open }
    if (open != null && openSet != null) {
        SetMembersPanel(
            api, open, setDisplayName(openSet.collectionCode), progress[open], reloadKey, currentEntityId, onOpenEntity,
            onEditionChanged = { stale = true; refresh++ },
            onClose = { focus.clearFocus(force = true); openId = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetMembersPanel(
    api: TravelDataApi,
    collectionId: String,
    name: String,
    progress: SetProgressDto?,
    reloadKey: Int,
    currentEntityId: String,
    onOpenEntity: (String) -> Unit,
    onEditionChanged: () -> Unit,
    onClose: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var filter by remember(api, collectionId) { mutableStateOf(SetMemberFilter.ALL) }
    // A generation owns both initial and subsequent requests. Replacing it cancels any in-flight page.
    val generation = remember(api, collectionId, filter, reloadKey, progress?.editionToken) { mutableStateOf(SetMemberState()) }
    var state by generation

    LaunchedEffect(generation, state.request) {
        val requested = state
        val cursor = requested.next
        try {
            val page = api.setMembersPage(collectionId, filter.name, cursor, if (cursor == null) SET_TILE_PREVIEW else PAGE_SIZE)
            currentCoroutineContext().ensureActive()
            if (!requested.accepts(page)) {
                state = requested.restart()
                onEditionChanged()
            } else {
                state = requested.append(page)
                if (progress?.editionToken != null && page.editionToken != progress.editionToken) onEditionChanged()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            // TV-327 rejects a stale/invalid cursor with 400. A transport/5xx failure must preserve the list.
            if (cursor != null && error is ApiCallException && error.statusCode == 400) {
                state = requested.restart()
                onEditionChanged()
            } else {
                state = requested.failure()
            }
        }
    }

    val matchingProgress = progress?.takeIf { state.edition == null || state.edition == it.editionToken }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth().testTag("entity-set-panel")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onClose, modifier = Modifier.testTag("entity-set-close")) { Text(strings.text(UiTextEntity.SET_CLOSE)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SetMemberFilter.entries.forEach { f ->
                    val label = when (f) {
                        SetMemberFilter.ALL -> UiTextEntity.SET_FILTER_ALL
                        SetMemberFilter.COLLECTED -> UiTextEntity.SET_FILTER_COLLECTED
                        SetMemberFilter.MISSING -> UiTextEntity.SET_FILTER_MISSING
                    }
                    FilterChip(selected = filter == f, onClick = { focus.clearFocus(force = true); filter = f }, label = { Text(strings.text(label)) }, modifier = Modifier.testTag("entity-set-filter-${f.name.lowercase()}"))
                }
            }
            val total = matchingProgress?.total
            val collected = matchingProgress?.collected
            if (total != null && total > 0 && collected != null) {
                Text(strings.text(UiTextEntity.SET_PROGRESS, collected, total), style = MaterialTheme.typography.labelLarge)
                Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(50))) {
                    Box(Modifier.fillMaxWidth((collected.toFloat() / total).coerceIn(0f, 1f)).height(6.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(50)))
                }
            }
            if (state.loaded && state.members.isEmpty() && !state.failed) {
                val emptyKey = when {
                    total == 0 || filter == SetMemberFilter.ALL -> UiTextEntity.SET_EMPTY
                    filter == SetMemberFilter.COLLECTED -> UiTextEntity.SET_NONE_COLLECTED
                    total != null && total > 0 && collected == total -> UiTextEntity.SET_COMPLETE
                    else -> UiTextEntity.SET_NONE_MISSING
                }
                Text(strings.text(emptyKey), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-set-empty"))
            }
            if (state.members.isNotEmpty()) {
                val openMember: (String) -> Unit = { id -> focus.clearFocus(force = true); onOpenEntity(id) }
                key(generation) {
                    if (state.members.size <= SET_TILE_PREVIEW) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.members.forEach { m ->
                                MemberTile(m, strings.text(if (m.visited) UiTextEntity.SET_FILTER_COLLECTED else UiTextEntity.SET_FILTER_MISSING), m.geoEntityId == currentEntityId, openMember)
                            }
                        }
                    } else {
                        // Bounded viewport inside the parent scroll: only visible rows are composed, even for UNESCO.
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(state.members, key = { it.geoEntityId }) { m ->
                                MemberTile(m, strings.text(if (m.visited) UiTextEntity.SET_FILTER_COLLECTED else UiTextEntity.SET_FILTER_MISSING), m.geoEntityId == currentEntityId, openMember)
                            }
                        }
                    }
                }
            }
            if (state.pending) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(strings.text(UiTextEntity.SET_LOADING), modifier = Modifier.testTag("entity-set-loading"))
                }
            }
            if (state.failed) {
                Text(strings.text(UiTextEntity.SET_LOAD_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("entity-set-error"))
                TextButton(onClick = { focus.clearFocus(force = true); state = state.requestMore() }, modifier = Modifier.testTag("entity-set-retry")) {
                    Text(strings.text(UiTextEntity.SET_RETRY))
                }
            } else if (state.next != null) {
                val remaining = matchingProgress?.matching(filter)?.let { remainingMembers(it, state.members.size) }
                TextButton(
                    onClick = { focus.clearFocus(force = true); state = state.requestMore() },
                    enabled = !state.pending,
                    modifier = Modifier.testTag("entity-set-more"),
                ) {
                    Text(if (remaining != null && remaining > 0) strings.text(UiTextEntity.SET_REMAINING, remaining) else strings.text(UiTextEntity.SET_SHOW_MORE))
                }
            }
        }
    }
}

private const val PAGE_SIZE = 24

/** A member tile; wraps so large text grows the tile instead of clipping it. */
@Composable
private fun MemberTile(member: SetMemberDto, stateLabel: String, current: Boolean, onOpenEntity: (String) -> Unit) {
    val accent = if (member.visited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = if (member.visited) 0.14f else 0.05f),
        border = BorderStroke(if (current) 2.dp else 1.dp, if (current) MaterialTheme.colorScheme.tertiary else accent.copy(alpha = 0.4f)),
        modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = !current) { onOpenEntity(member.geoEntityId) }.testTag(if (member.visited) "entity-set-member-collected" else "entity-set-member-missing")
            .semantics { contentDescription = "${member.name}, $stateLabel" },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(entityTypeIcon(member.entityType), contentDescription = null, modifier = Modifier.size(20.dp), tint = accent)
            Text(member.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false))
            if (member.visited) Icon(StatIcons.Check, contentDescription = null, modifier = Modifier.size(18.dp), tint = accent)
        }
    }
}
