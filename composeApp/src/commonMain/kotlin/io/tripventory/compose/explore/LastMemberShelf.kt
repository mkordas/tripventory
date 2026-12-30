package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.art.InkState
import io.tripventory.compose.explore.ExplorePlaceArt as PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.LastMemberSetDto

internal const val ONE_AWAY_PREVIEW_SIZE = 3

internal fun oneAwayVisibleRows(rows: List<LastMemberDto>, expanded: Boolean): List<LastMemberDto> =
    if (expanded) rows else rows.take(ONE_AWAY_PREVIEW_SIZE)

internal fun oneAwaySetName(set: LastMemberSetDto, strings: UiStrings): String =
    set.nameKey?.let { key -> strings.text(key).takeIf { it != key } } ?: set.name

/** Older servers omit total; never invent progress in that case. */
internal fun oneAwayProgress(set: LastMemberSetDto): Pair<Int, Int>? =
    set.total?.takeIf { it >= 2 }?.let { it - 1 to it }

/** Each canonical missing place appears once; the compact preview never crowds out World Sets. */
@Composable
internal fun LastMemberShelf(
    rows: List<LastMemberDto>,
    onOpen: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    countryNames: Map<String, String> = emptyMap(),
    onShowOnMap: ((Set<String>) -> Unit)? = null,
) {
    if (rows.isEmpty()) return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var expanded by remember(rows.map { it.geoEntityId }) { mutableStateOf(false) }
    Column(modifier = modifier.fillMaxWidth().testTag("explore-last-members"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_SUBTITLE),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onShowOnMap != null) {
                io.tripventory.compose.explore.lens.HuntShowOnMapButton(
                    onClick = { onShowOnMap(rows.map { it.geoEntityId }.toSet()) },
                    tag = "explore-last-members-show-map",
                )
            }
        }
        oneAwayVisibleRows(rows, expanded).forEach { row ->
            OneAwayCard(row, countryNames[row.geoEntityId], onOpen)
        }
        if (rows.size > ONE_AWAY_PREVIEW_SIZE) {
            TextButton(
                onClick = {
                    focus.clearFocus(force = true)
                    expanded = !expanded
                },
                modifier = Modifier.align(Alignment.CenterHorizontally).testTag("explore-last-members-toggle")
            ) {
                Text(
                    if (expanded) strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_HIDE)
                    else strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_SHOW, rows.size - ONE_AWAY_PREVIEW_SIZE)
                )
            }
        }
    }
}

@Composable
private fun OneAwayCard(row: LastMemberDto, country: String?, onOpen: ((String) -> Unit)?) {
    val strings = LocalUiStrings.current
    val tint = MaterialTheme.colorScheme.tertiary
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, tint.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth().testTag("explore-last-member-${row.geoEntityId}")
            .let { if (onOpen != null) it.clickable(role = Role.Button) { onOpen(row.geoEntityId) } else it }
    ) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            if (row.entityType == "ATTRACTION") {
                PlaceArt(
                    artKey = row.artKey,
                    category = CollectibleCategory.fromPlaceCode(row.categoryCode) ?: CollectibleCategory.LANDMARK,
                    state = InkState.GHOST,
                    size = 56.dp
                )
            } else {
                Icon(entityTypeIcon(row.entityType), contentDescription = null, tint = tint, modifier = Modifier.size(40.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(row.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                country?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_SETS, row.setCount),
                    style = MaterialTheme.typography.labelMedium, color = tint
                )
                row.sets.forEach { set ->
                    val progress = oneAwayProgress(set)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(oneAwaySetName(set, strings), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            progress?.let { (collected, total) ->
                                Text("$collected / $total", style = MaterialTheme.typography.labelSmall, color = tint, softWrap = false)
                            }
                        }
                        progress?.let { (collected, total) -> WorldSetProgressBar(collected.toFloat() / total, tint) }
                    }
                }
                val extra = row.setCount - row.sets.size
                if (extra > 0) Text(strings.text(UiTextWorld.EXPLORE_LAST_MEMBER_MORE, extra), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
