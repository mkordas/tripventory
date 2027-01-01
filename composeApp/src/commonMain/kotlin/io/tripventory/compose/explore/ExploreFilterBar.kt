package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextExperience
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.labelKey
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.domain.RarityTier as SharedRarityTier
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.filterExploreOptionsByQuery

/** Count of active filters, sort, list mode and layers folded into the phone filter button badge (TV-1022 D3). */
internal fun explorePhoneControlBadgeCount(
    activeFilterCount: Int,
    sort: ExploreSort,
    mapHidden: Boolean,
    cityLayerVisible: Boolean,
    densityVisible: Boolean = false,
    airportLayerVisible: Boolean = false,
    dreamMapActive: Boolean,
    timeMachineActive: Boolean,
): Int = activeFilterCount +
    (if (sort != ExploreSort.PROMINENCE) 1 else 0) +
    (if (mapHidden) 1 else 0) +
    (if (cityLayerVisible) 1 else 0) +
    (if (densityVisible) 1 else 0) +
    (if (airportLayerVisible) 1 else 0) +
    (if (dreamMapActive) 1 else 0) +
    (if (timeMachineActive) 1 else 0)

/** Compact map toolbar control for the expandable Living Atlas filter panel. */
@Composable
internal fun ExploreFilterToggle(
    activeCount: Int,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val label = strings.text(UiTextWorld.EXPLORE_FILTERS)
    val active = expanded || activeCount > 0
    if (compact) {
        val description = if (activeCount > 0) "$label · $activeCount" else label
        val chipShape = MaterialTheme.shapes.small
        Surface(
            shape = chipShape,
            color = if (active) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
            border = BorderStroke(
                1.dp,
                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                else MaterialTheme.colorScheme.outlineVariant,
            ),
            modifier = modifier
                .heightIn(min = 48.dp)
                .widthIn(min = 48.dp)
                .clip(chipShape)
                .semantics {
                    contentDescription = description
                    selected = active
                }
                .clickable(role = Role.Button, onClick = onToggle)
                .testTag("explore-filter-toggle"),
        ) {
            Box(
                modifier = Modifier.padding(horizontal = if (activeCount > 0) 10.dp else 0.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = TripventoryIcons.Tune,
                        contentDescription = null,
                        tint = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    if (activeCount > 0) {
                        Text(
                            text = activeCount.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    } else {
        FilterChip(
            selected = active,
            onClick = onToggle,
            label = { Text(if (activeCount > 0) "$label · $activeCount" else label) },
            modifier = modifier.heightIn(min = 48.dp).testTag("explore-filter-toggle"),
        )
    }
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
    onCompactFacetDone: (() -> Unit)? = null,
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

    var group by remember { mutableStateOf<ExploreFacet?>(null) }
    val facetFocus = remember { ExploreFacet.entries.associateWith { FocusRequester() } }

    fun open(facet: ExploreFacet) {
        // Keep the initiating chip focused instead of sending keyboard users back to the start.
        facetFocus.getValue(facet).requestFocus()
        group = if (group == facet) null else facet
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth().testTag("explore-filter-bar"),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (filter != ExploreFilter()) {
                TextButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onClear()
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-filter-clear"),
                ) { Text(strings.text(UiTextWorld.EXPLORE_FILTER_CLEAR), fontWeight = FontWeight.SemiBold) }
            }
            listOf(
                Triple(ExploreFacet.STATUS, filter.status != ExploreStatusFilter.ALL, 0),
                Triple(ExploreFacet.CATEGORY, categories.isNotEmpty(), filter.categories.size),
                Triple(ExploreFacet.RARITY, rarities.isNotEmpty(), filter.rarities.size),
                Triple(ExploreFacet.SET, sets.isNotEmpty(), filter.setCodes.size),
                Triple(ExploreFacet.COUNTRY, countries.isNotEmpty(), filter.countryIso3.size),
                Triple(ExploreFacet.CONTINENT, continents.isNotEmpty(), filter.continentCodes.size),
            ).forEach { (facet, available, count) ->
                if (facet == ExploreFacet.STATUS || available || count > 0) {
                    val label = strings.text(facet.labelKey)
                    val status = if (facet == ExploreFacet.STATUS && available) strings.text(filter.status.label()) else null
                    FilterChip(
                        selected = status != null || count > 0,
                        onClick = { open(facet) },
                        label = { Text(status ?: if (count > 0) "$label · $count" else label) },
                        modifier = Modifier.focusRequester(facetFocus.getValue(facet)).heightIn(min = 48.dp)
                            .testTag("explore-facet-${facet.tag}"),
                    )
                }
            }
        }
    }

    val activeGroup = group ?: return
    val finish: () -> Unit = {
        // The narrow panel disappears, so its parent focuses the persistent toolbar toggle.
        // On wide screens the facet chips stay mounted and can take focus immediately.
        if (onCompactFacetDone != null) onCompactFacetDone() else facetFocus.getValue(activeGroup).requestFocus()
        group = null
    }
    val options = when (activeGroup) {
        ExploreFacet.STATUS -> ExploreStatusFilter.entries.map { status ->
            ExploreFacetOption(status.name.lowercase(), strings.text(status.label()), filter.status == status) {
                onStatusChange(status)
                finish()
            }
        }
        ExploreFacet.CATEGORY -> (categories + filter.categories).distinct().map { code ->
            ExploreFacetOption(code, categoryLabel(code), code in filter.categories) { onToggleCategory(code) }
        }
        ExploreFacet.RARITY -> (rarities + filter.rarities).distinct().map { rarity ->
            ExploreFacetOption(rarity.name.lowercase(), strings.text(rarity.labelKey()), rarity in filter.rarities) { onToggleRarity(rarity) }
        }
        ExploreFacet.SET -> (sets + filter.setCodes).distinct().map { code ->
            ExploreFacetOption(code, setDisplayName(code), code in filter.setCodes) { onToggleSet(code) }
        }
        ExploreFacet.COUNTRY -> (countries + filter.countryIso3).distinct().map { code ->
            ExploreFacetOption(code, TerritoryNames.nameFor(code, strings.language), code in filter.countryIso3) { onToggleCountry(code) }
        }.sortedBy { it.label.lowercase() }
        ExploreFacet.CONTINENT -> (continents + filter.continentCodes).distinct().map { code ->
            ExploreFacetOption(code, strings.text("explore.continent_${code.lowercase()}"), code in filter.continentCodes) { onToggleContinent(code) }
        }
    }
    ExploreFacetPicker(activeGroup, options, onDismiss = finish)
}

/** Shows which values scope the map; the expanded toolbar already owns the clear action. */
@Composable
internal fun ExploreCompactFilterSummary(filter: ExploreFilter, onClear: (() -> Unit)? = null) {
    val strings = LocalUiStrings.current
    val status = filter.status.takeUnless { it == ExploreStatusFilter.ALL }?.label()?.let { strings.text(it) }
    val categories = filter.categories.sorted().map { categoryLabel(it) }
    val rarities = filter.rarities.sortedByDescending { it.ordinal }.map { strings.text(it.labelKey()) }
    val sets = filter.setCodes.sorted().map { setDisplayName(it) }
    val countries = filter.countryIso3.map { TerritoryNames.nameFor(it, strings.language) }.sorted()
    val continents = filter.continentCodes.sorted().map { strings.text("explore.continent_${it.lowercase()}") }
    val minimum = filter.minimumScoreHundredths?.let {
        val label = filter.minimumScoreDimension?.labelKey() ?: UiTextWorld.SIGHT_SCORE_TITLE
        strings.text(label) + " " + strings.decimal(it / 100.0, 1) + "+"
    }
    val top = filter.topScoreCount?.let { strings.text(UiTextWorld.SIGHT_SCORE_TOP, strings.integer(it.toLong())) }
    val bestInMonth = filter.bestInMonth?.let {
        strings.text(UiTextExperience.FILTER_BEST_IN_MONTH, strings.shortMonthName(it))
    }
    val detour = if (filter.detourLevels.isNotEmpty()) strings.text(UiTextExperience.FILTER_DETOUR) else null
    val stepFree = if (filter.stepFreeOnly) strings.text(UiTextExperience.FILTER_STEP_FREE) else null
    val avoidCrowds = if (filter.excludeHighCrowdRisk) strings.text(UiTextExperience.FILTER_AVOID_PEAK_CROWDS) else null
    val founder = filter.founderFacets.sorted().map { strings.text(io.tripventory.compose.UiTextFounder.facet(it.name)) }
    val labels = listOfNotNull(status, minimum, top, bestInMonth, detour, stepFree, avoidCrowds) + founder +
        categories + rarities + sets + countries + continents
    if (labels.isEmpty()) return
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.medium) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = if (onClear == null) 12.dp else 4.dp, top = 4.dp, bottom = 4.dp)
                .testTag("explore-compact-filter-summary"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                labels.joinToString(" · "),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onClear != null) {
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-filter-clear"),
                ) { Text(strings.text(UiTextWorld.EXPLORE_FILTER_CLEAR)) }
            }
        }
    }
}

private enum class ExploreFacet(val tag: String, val labelKey: String) {
    STATUS("status", UiTextWorld.EXPLORE_FILTER_STATUS),
    CATEGORY("category", UiTextWorld.EXPLORE_FILTER_CATEGORY),
    RARITY("rarity", UiTextWorld.EXPLORE_SORT_RARITY),
    SET("set", UiText.COLLECTIONS),
    COUNTRY("country", UiTextWorld.EXPLORE_CAT_COUNTRIES),
    CONTINENT("continent", UiTextWorld.EXPLORE_FILTER_CONTINENT),
}

private data class ExploreFacetOption(val code: String, val label: String, val selected: Boolean, val toggle: () -> Unit)

/**
 * Keep the picker on the same canvas and in the same focus/scroll chain as the toolbar.
 * A separate dialog surface intercepts pointer input over its mirrored web semantics.
 */
@Composable
private fun ExploreFacetPicker(facet: ExploreFacet, options: List<ExploreFacetOption>, onDismiss: () -> Unit) {
    val strings = LocalUiStrings.current
    val searchFocus = remember(facet) { FocusRequester() }
    var query by remember(facet) { mutableStateOf("") }
    val visible = filterExploreOptionsByQuery(options, query, ExploreFacetOption::code, ExploreFacetOption::label)
    val radio = facet == ExploreFacet.STATUS
    Surface(
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth().testTag("explore-facet-picker-${facet.tag}"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    strings.text(facet.labelKey),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("explore-facet-done"),
                ) { Text(strings.text(UiText.DONE)) }
            }
            if (facet == ExploreFacet.COUNTRY || options.size > 12) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(100) },
                    label = { Text(strings.text(UiTextWorld.EXPLORE_FILTER_FIND)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus).testTag("explore-facet-search"),
                )
            }
            if (visible.isEmpty()) {
                Text(strings.text(UiText.STATE_EMPTY), modifier = Modifier.padding(vertical = 8.dp))
                if (query.isNotBlank()) {
                    TextButton(
                        onClick = {
                            searchFocus.requestFocus()
                            query = ""
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("explore-facet-search-reset"),
                    ) { Text(strings.text(UiTextWorld.EXPLORE_FILTER_RESET_SEARCH)) }
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 192.dp)) {
                    items(visible, key = { it.code }) { item ->
                        Row(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(value = item.selected, role = if (radio) Role.RadioButton else Role.Checkbox,
                                    onValueChange = { item.toggle() })
                                .testTag("explore-filter-${facet.tag}-${item.code}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (radio) androidx.compose.material3.RadioButton(selected = item.selected, onClick = null)
                            else Checkbox(checked = item.selected, onCheckedChange = null)
                            Text(item.label, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
                        }
                    }
                }
            }
        }
    }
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
