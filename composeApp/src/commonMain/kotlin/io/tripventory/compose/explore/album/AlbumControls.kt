package io.tripventory.compose.explore.album

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextEvidence
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.explore.ExploreStatusFilter

/** Keep a 48 dp hit target while drawing only a small selection indicator. */
@Composable
internal fun AlbumTabs(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
internal fun AlbumTab(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Box(
        Modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .selectable(selected, role = Role.Tab) {
                focus.clearFocus(force = true)
                onClick()
            }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            color = if (selected) colors.primary else colors.onSurfaceVariant,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            softWrap = false,
        )
        if (selected) Box(
            Modifier.align(Alignment.BottomCenter).size(24.dp, 3.dp)
                .clip(RoundedCornerShape(2.dp)).background(colors.primary)
        )
    }
}

@Composable
internal fun AlbumControls(
    scope: AlbumScope,
    mode: AlbumDisplayMode,
    onMode: (AlbumDisplayMode) -> Unit,
    grouped: Boolean,
    onGroup: (Boolean) -> Unit,
    status: ExploreStatusFilter,
    onStatus: (ExploreStatusFilter) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    searching: Boolean,
    onSearching: (Boolean) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    val requester = remember { FocusRequester() }
    var requestSearchFocus by remember(scope) { mutableStateOf(false) }
    val searchLabel = strings.text(UiTextWorld.EXPLORE_ALBUM_SEARCH_PLACEHOLDER)
    val list = mode == AlbumDisplayMode.LIST
    Column(Modifier.fillMaxWidth().testTag("stamp-album-controls")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AlbumTabs(Modifier.weight(1f)) {
                listOf(
                    ExploreStatusFilter.ALL to UiTextEntity.SET_FILTER_ALL,
                    ExploreStatusFilter.BEEN to UiTextEntity.SET_FILTER_COLLECTED,
                    ExploreStatusFilter.NOT_BEEN to UiTextEntity.SET_FILTER_MISSING,
                    ExploreStatusFilter.WANT to UiTextWorld.EXPLORE_STATE_WANT,
                ).forEach { (filter, key) ->
                    AlbumTab(strings.text(key), status == filter, "stamp-album-filter-${filter.name.lowercase()}") {
                        onStatus(filter)
                    }
                }
            }
            IconButton(
                onClick = {
                    focus.clearFocus(force = true)
                    if (searching) onQuery("")
                    requestSearchFocus = !searching
                    onSearching(!searching)
                },
                modifier = Modifier.size(48.dp).testTag("stamp-album-search-toggle"),
            ) {
                Icon(
                    if (searching) Icons.Filled.Clear else Icons.Filled.Search,
                    if (searching) strings.text(UiTextEvidence.CLOSE) else searchLabel,
                    Modifier.size(20.dp), tint = if (searching) colors.primary else colors.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    focus.clearFocus(force = true)
                    onMode(if (list) AlbumDisplayMode.ALBUM else AlbumDisplayMode.LIST)
                },
                modifier = Modifier.size(48.dp).testTag(if (list) "stamp-album-mode-album" else "stamp-album-mode-list"),
            ) {
                Icon(
                    if (list) TripventoryIcons.AlbumGrid else TripventoryIcons.AlbumList,
                    strings.text(if (list) UiTextWorld.EXPLORE_ALBUM_MODE_ALBUM else UiTextWorld.EXPLORE_ALBUM_MODE_LIST),
                    Modifier.size(21.dp), tint = colors.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.4f))
        if (searching) {
            OutlinedTextField(
                query, onQuery, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).focusRequester(requester).testTag("stamp-album-search"),
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text(searchLabel) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = if (query.isEmpty()) null else {
                    {
                        IconButton({ requester.requestFocus(); onQuery("") }, Modifier.testTag("stamp-album-search-clear")) {
                            Icon(Icons.Filled.Clear, strings.text(UiTextWorld.EXPLORE_FILTER_RESET_SEARCH))
                        }
                    }
                },
            )
            LaunchedEffect(requestSearchFocus) {
                if (requestSearchFocus) {
                    requester.requestFocus()
                    requestSearchFocus = false
                }
            }
        }
        if (list && scope.kind != AlbumScopeKind.COUNTRY) {
            FilterChip(
                selected = grouped,
                onClick = { focus.clearFocus(force = true); onGroup(!grouped) },
                label = { Text(strings.text(UiTextWorld.EXPLORE_ALBUM_GROUP_BY_COUNTRY), style = MaterialTheme.typography.labelMedium) },
                leadingIcon = if (grouped) ({ Icon(Icons.Filled.Check, null, Modifier.size(16.dp)) }) else null,
                modifier = Modifier.testTag("stamp-album-group-country"),
            )
        }
    }
}
