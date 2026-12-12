package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.runtime.mutableStateListOf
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
    onOpenEntity: (String) -> Unit,
) {
    val strings = LocalUiStrings.current
    val ids = remember(sets) { sets.mapNotNull { it.collectionId }.distinct() }
    var progress by remember(ids) { mutableStateOf<Map<String, SetProgressDto>>(emptyMap()) }
    var stale by remember(ids) { mutableStateOf(false) }
    var openId by remember(ids) { mutableStateOf<String?>(null) }

    LaunchedEffect(ids, reloadKey) {
        if (ids.isEmpty()) return@LaunchedEffect
        try {
            progress = api.setProgress(ids).associateBy { it.collectionId }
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
                onClick = id?.let { { openId = if (openId == it) null else it } },
                description = id?.let { strings.text(UiTextEntity.SET_OPEN, name) },
            )
        }
    }
    if (stale && progress.isNotEmpty()) {
        Text(strings.text(UiTextEntity.SET_STALE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-set-stale"))
    }
    val open = openId
    val openSet = sets.firstOrNull { it.collectionId == open }
    if (open != null && openSet != null) {
        SetMembersPanel(api, open, setDisplayName(openSet.collectionCode), progress[open], reloadKey, onOpenEntity) { openId = null }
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
    onOpenEntity: (String) -> Unit,
    onClose: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var filter by remember(collectionId) { mutableStateOf(SetMemberFilter.ALL) }
    val members = remember(collectionId) { mutableStateListOf<SetMemberDto>() }
    var next by remember(collectionId) { mutableStateOf<String?>(null) }
    var failed by remember(collectionId) { mutableStateOf(false) }
    var expanded by remember(collectionId) { mutableStateOf(false) }
    var loadMore by remember(collectionId) { mutableStateOf(0) }
    var loaded by remember(collectionId) { mutableStateOf(false) }
    var restart by remember(collectionId) { mutableStateOf(0) }

    // First page: reloads when the filter or a check-in changes, or when a stale cursor forces a restart. The old list never stays under a new filter.
    LaunchedEffect(collectionId, filter, reloadKey, restart) {
        failed = false; loaded = false; members.clear(); next = null; expanded = false
        try {
            val page = api.setMembersPage(collectionId, filter.name, null, SET_TILE_PREVIEW)
            members.addAll(page.items); next = page.nextCursor; loaded = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    // Further pages. Keyed on the filter so a response for another filter is cancelled; a rejected cursor (edition moved) restarts from page 1.
    LaunchedEffect(collectionId, filter, loadMore) {
        val cursor = next
        if (loadMore == 0 || cursor == null) return@LaunchedEffect
        try {
            val page = api.setMembersPage(collectionId, filter.name, cursor, PAGE_SIZE)
            members.addAll(page.items.filter { n -> members.none { it.geoEntityId == n.geoEntityId } }); next = page.nextCursor; failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            restart++
        }
    }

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
                    FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(strings.text(label)) }, modifier = Modifier.testTag("entity-set-filter-${f.name.lowercase()}"))
                }
            }
            when {
                failed && members.isEmpty() -> Text(strings.text(UiTextEntity.SET_LOAD_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("entity-set-error"))
                loaded && members.isEmpty() && failed.not() ->
                    Text(strings.text(UiTextEntity.SET_EMPTY), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("entity-set-empty"))
                else -> {
                    val shown = if (expanded) members.toList() else members.take(SET_TILE_PREVIEW)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        shown.forEach { m -> MemberTile(m, strings.text(if (m.visited) UiTextEntity.SET_FILTER_COLLECTED else UiTextEntity.SET_FILTER_MISSING), onOpenEntity) }
                    }
                    if (next != null) {
                        val remaining = progress?.matching(filter)?.let { remainingMembers(it, shown.size) }
                        TextButton(
                            onClick = { expanded = true; loadMore++ },
                            modifier = Modifier.testTag("entity-set-more"),
                        ) {
                            Text(if (remaining != null && remaining > 0) strings.text(UiTextEntity.SET_REMAINING, remaining) else strings.text(UiTextEntity.SET_SHOW_MORE))
                        }
                    }
                    if (failed) Text(strings.text(UiTextEntity.SET_LOAD_FAILED), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("entity-set-error"))
                }
            }
        }
    }
}

private const val PAGE_SIZE = 24

/** A member tile; wraps so large text grows the tile instead of clipping it. */
@Composable
private fun MemberTile(member: SetMemberDto, stateLabel: String, onOpenEntity: (String) -> Unit) {
    val accent = if (member.visited) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = if (member.visited) 0.14f else 0.05f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f)),
        modifier = Modifier.heightIn(min = 48.dp).clickable { onOpenEntity(member.geoEntityId) }.testTag(if (member.visited) "entity-set-member-collected" else "entity-set-member-missing")
            .semantics { contentDescription = "${member.name}, $stateLabel" },
    ) {
        Text(member.name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp))
    }
}
