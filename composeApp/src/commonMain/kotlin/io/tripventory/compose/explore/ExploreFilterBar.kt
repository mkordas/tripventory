package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.labelKey
import io.tripventory.shared.domain.RarityTier as SharedRarityTier
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreStatusFilter

/** Compact map toolbar control for the expandable Living Atlas filter panel. */
@Composable
internal fun ExploreFilterToggle(
    activeCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val label = strings.text(UiTextWorld.EXPLORE_FILTERS)
    FilterChip(
        selected = expanded || activeCount > 0,
        onClick = onToggle,
        label = { Text(if (activeCount > 0) "$label · $activeCount" else label) },
        modifier = modifier.heightIn(min = 48.dp).testTag("explore-filter-toggle"),
    )
}

/**
 * Overlapping public facets for the Living Atlas. The union of each facet's selections is shown once;
 * UNESCO remains in its shared dedicated bar so clearing it never clears unrelated criteria.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExploreFilterBar(
    catalogue: ExploreCatalogue?,
    filter: ExploreFilter,
    onStatusChange: (ExploreStatusFilter) -> Unit,
    onToggleCategory: (String) -> Unit,
    onToggleRarity: (SharedRarityTier) -> Unit,
    onToggleSet: (String) -> Unit,
    onToggleCountry: (String) -> Unit,
    onToggleContinent: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val categories = remember(catalogue) {
        catalogue?.places?.mapNotNull { it.categoryCode }?.distinct()?.sorted().orEmpty()
    }
    val rarities = remember(catalogue) {
        catalogue?.places?.mapNotNull { it.rarity }?.distinct()?.sortedByDescending { it.ordinal }.orEmpty()
    }
    val sets = remember(catalogue) {
        catalogue?.places?.flatMap { it.setCodes }?.distinct()?.sorted().orEmpty()
    }
    val countries = remember(catalogue) {
        catalogue?.places?.flatMap { it.countryIso3 }?.distinct()?.sorted().orEmpty()
    }
    val continents = remember(catalogue) {
        catalogue?.places?.flatMap { it.continentCodes }?.distinct()?.sorted().orEmpty()
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("explore-filter-bar"),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ExploreStatusFilter.entries.forEach { status ->
                FilterFacetChip(
                    label = strings.text(status.label()),
                    selected = filter.status == status,
                    tag = "explore-filter-status-${status.name.lowercase()}",
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onStatusChange(status)
                    },
                )
            }
            categories.forEach { category ->
                FilterFacetChip(
                    label = categoryLabel(category),
                    selected = category in filter.categories,
                    tag = "explore-filter-category-$category",
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onToggleCategory(category)
                    },
                )
            }
            rarities.forEach { rarity ->
                FilterFacetChip(
                    label = strings.text(rarity.labelKey()),
                    selected = rarity in filter.rarities,
                    tag = "explore-filter-rarity-${rarity.name.lowercase()}",
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onToggleRarity(rarity)
                    },
                )
            }
            sets.forEach { set ->
                FilterFacetChip(
                    label = setDisplayName(set),
                    selected = set in filter.setCodes,
                    tag = "explore-filter-set-$set",
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onToggleSet(set)
                    },
                )
            }
            countries.forEach { country ->
                FilterFacetChip(
                    label = country,
                    selected = country in filter.countryIso3,
                    tag = "explore-filter-country-$country",
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onToggleCountry(country)
                    },
                )
            }
            continents.forEach { continent ->
                FilterFacetChip(
                    label = continent,
                    selected = continent in filter.continentCodes,
                    tag = "explore-filter-continent-$continent",
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onToggleContinent(continent)
                    },
                )
            }
            if (filter.status != ExploreStatusFilter.ALL ||
                filter.categories.isNotEmpty() ||
                filter.rarities.isNotEmpty() ||
                filter.setCodes.isNotEmpty() ||
                filter.countryIso3.isNotEmpty() ||
                filter.continentCodes.isNotEmpty() ||
                filter.unescoKinds.isNotEmpty() ||
                !filter.queryText.isNullOrBlank()
            ) {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onClear()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-filter-clear"),
                ) {
                    Text(strings.text(UiTextWorld.EXPLORE_FILTER_CLEAR), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FilterFacetChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(tag)
            .semantics { this.selected = selected },
    )
}

@Composable
private fun ExploreStatusFilter.label(): String = when (this) {
    ExploreStatusFilter.ALL -> UiTextWorld.EXPLORE_CAT_ALL
    ExploreStatusFilter.NOT_BEEN -> UiTextWorld.EXPLORE_STATE_NOT_BEEN
    ExploreStatusFilter.WANT -> UiTextWorld.EXPLORE_STATE_WANT
    ExploreStatusFilter.BEEN -> UiTextWorld.EXPLORE_STATE_INKED
    ExploreStatusFilter.GO_AGAIN -> UiTextWorld.EXPLORE_STATE_GO_AGAIN
}

@Composable
private fun categoryLabel(code: String): String {
    val strings = LocalUiStrings.current
    return strings.text(UiTextEntity.CATEGORY_PREFIX + code.lowercase())
}
