package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.icons.CollectibleCategory
import androidx.compose.material3.Icon

/** Keep shortcut positions stable while panning. Counts follow the viewport and all other filters. */
@Composable
internal fun ExploreCategoryShortcuts(state: ExploreUiState, toggle: (String) -> Unit) {
    val catalogue = state.catalogue ?: return
    val codes = remember(catalogue) {
        catalogue.places.mapNotNull { it.categoryCode }.groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(9).map { it.key }
    }
    if (codes.isEmpty()) return
    val selected = state.query.filter.categories
    val counts = remember(catalogue, state.query, state.effectiveExploreState, state.viewportResult) {
        val ids = if (selected.isEmpty()) state.viewportResult.mappedIds else {
            val query = state.query.copy(filter = state.query.filter.copy(categories = emptySet()))
            catalogue.index.query(query, state.effectiveExploreState).mappedIds
        }
        ids.mapNotNull { catalogue.index.findById(it)?.categoryCode }.groupingBy { it }.eachCount()
    }
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainerLow, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(strings.text(UiTextWorld.EXPLORE_FILTER_CATEGORY), Modifier.padding(vertical = 6.dp),
                style = MaterialTheme.typography.titleSmall)
            codes.chunked(3).forEach { row ->
                HorizontalDivider(color = colors.outlineVariant.copy(alpha = .35f))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { code ->
                        val active = code in selected
                        val count = counts[code] ?: 0
                        val color = when {
                            active -> colors.primary
                            count == 0 -> colors.outline
                            else -> colors.onSurfaceVariant
                        }
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).testTag("explore-shortcut-$code")
                                .toggleable(active, enabled = active || count > 0, role = Role.Checkbox) { toggle(code) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CollectibleCategory.fromPlaceCode(code)?.let { Icon(AtlasSymbols.of(it), null, Modifier.size(18.dp), tint = color) }
                            Text(strings.text(UiTextEntity.CATEGORY_PREFIX + code.lowercase()), Modifier.weight(1f),
                                color = color, style = MaterialTheme.typography.labelMedium,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(strings.integer(count.toLong()), color = color,
                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
                        }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
