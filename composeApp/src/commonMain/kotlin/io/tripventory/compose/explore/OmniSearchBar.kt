package io.tripventory.compose.explore

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.drop
import io.tripventory.compose.AirportEstimateLabel
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.isEstimatedRarityExplanation
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.rarity.RarityTally
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.offline.places.PlaceSearchIndex

/** Unified Omni-Search categories on the Explore screen. */
enum class OmniSearchCategory {
    ALL,
    COUNTRIES,
    CITIES,
    UNESCO_NATURE,
    AIRPORTS
}

/** One unified search result across countries, cities, UNESCO/Nature sights, and airports. */
data class OmniSearchResult(
    val id: String,
    val title: String,
    val subtitle: String?,
    val category: OmniSearchCategory,
    val rarityTier: RarityTier? = null,
    /** An airport tier that rests on an estimated passenger figure; the pill is labelled. */
    val rarityEstimated: Boolean = false,
    val visited: Boolean = false,
    val emblem: CollectibleCategory? = null,
    val unescoKind: UnescoKind? = null,
    val attractionCategory: String? = null,
    val worldSetCodes: List<String> = emptyList(),
    val artKey: String? = null
)

/**
 * Pure search, merge, filtering, and rarity tally logic for Explore Omni-Search.
 * Kept pure so unit tests verify matching, deduplication, and rarity filtering without UI or network.
 */
internal object OmniSearchEngine {
    const val MIN_QUERY_LENGTH = 2
    const val MAX_LOCAL_PER_CATEGORY = 25

    fun parseRarityTier(raw: String?): RarityTier? =
        raw?.let { name -> RarityTier.entries.firstOrNull { it.name == name } }

    fun searchLocal(
        query: String,
        countries: List<CountryItemDto>,
        sights: List<SightCatalogItemDto>,
        airports: List<AirportSnapshotEntryDto>,
        visitedAirportIds: Set<String>,
        selectedUnescoKinds: Set<UnescoKind> = emptySet(),
        selectedRarities: Set<RarityTier> = emptySet(),
        sightLimit: Int = MAX_LOCAL_PER_CATEGORY
    ): List<OmniSearchResult> {
        val q = query.trim().lowercase()
        if (q.length < MIN_QUERY_LENGTH && (q.isNotEmpty() || selectedUnescoKinds.isEmpty())) return emptyList()

        val countryMatches = countries.asSequence()
            .filter { country ->
                country.name.lowercase().contains(q) ||
                    country.isoAlpha2?.lowercase() == q ||
                    country.isoAlpha3?.lowercase() == q
            }
            .sortedWith(
                compareByDescending<CountryItemDto> { it.name.lowercase().startsWith(q) }
                    .thenBy { it.name.lowercase() }
            )
            .take(MAX_LOCAL_PER_CATEGORY)
            .map { country ->
                OmniSearchResult(
                    id = country.geoEntityId,
                    title = listOfNotNull(country.flagEmoji, country.name).joinToString(" "),
                    subtitle = country.isoAlpha2,
                    category = OmniSearchCategory.COUNTRIES,
                    rarityTier = CountryRarity.of(country.annualVisitors)?.tier,
                    visited = country.visited,
                    emblem = CollectibleCategory.LANDMARK
                )
            }
            .toList()

        val sightMatches = matchingSights(q, sights, selectedUnescoKinds, selectedRarities).asSequence()
            .take(sightLimit)
            .map(::sightResult)
            .toList()

        val airportMatches = airports.asSequence()
            .filter { airport ->
                airport.iataCode.lowercase().contains(q) ||
                    airport.icaoCode?.lowercase()?.contains(q) == true ||
                    airport.name.lowercase().contains(q) ||
                    airport.cityName?.lowercase()?.contains(q) == true ||
                    airport.countryName?.lowercase()?.contains(q) == true
            }
            .sortedWith(
                compareByDescending<AirportSnapshotEntryDto> { it.iataCode.equals(q, ignoreCase = true) }
                    .thenByDescending { it.name.lowercase().startsWith(q) }
                    .thenBy { it.iataCode }
            )
            .take(MAX_LOCAL_PER_CATEGORY)
            .map { airport ->
                OmniSearchResult(
                    id = airport.geoEntityId,
                    title = "${airport.iataCode} · ${airport.name}",
                    subtitle = listOfNotNull(airport.cityName, airport.countryName).joinToString(", ").ifBlank { null },
                    category = OmniSearchCategory.AIRPORTS,
                    rarityTier = parseRarityTier(airport.rarityTier),
                    rarityEstimated = airport.rarityExplanation.isEstimatedRarityExplanation(),
                    visited = airport.geoEntityId in visitedAirportIds,
                    emblem = CollectibleCategory.TRANSPORT_HUB
                )
            }
            .toList()

        return if (selectedUnescoKinds.isNotEmpty()) sightMatches else countryMatches + sightMatches + airportMatches
    }

    private fun sightResult(sight: SightCatalogItemDto): OmniSearchResult = OmniSearchResult(
        id = sight.geoEntityId,
        title = sight.name,
        subtitle = sight.countryName,
        category = OmniSearchCategory.UNESCO_NATURE,
        rarityTier = parseRarityTier(sight.rarityTier),
        visited = sight.visited,
        unescoKind = unescoKind(sight.unescoKind),
        attractionCategory = sight.categoryCode,
        worldSetCodes = sight.worldSetCodes,
        artKey = sight.illustrationAssetKey,
        emblem = when (sight.categoryCode) {
            "NATURAL" -> CollectibleCategory.NATIONAL_PARK
            "CULTURAL" -> CollectibleCategory.MONUMENT
            else -> CollectibleCategory.UNESCO
        }
    )

    fun matchingSights(query: String, sights: List<SightCatalogItemDto>, kinds: Set<UnescoKind>, rarities: Set<RarityTier>): List<SightCatalogItemDto> {
        val q = PlaceSearchIndex.fold(query.trim())
        return sights.filter { sight ->
            (kinds.isEmpty() || unescoKind(sight.unescoKind)?.let { it in kinds } == true) &&
                (rarities.isEmpty() || parseRarityTier(sight.rarityTier)?.let { it in rarities } == true) &&
                (PlaceSearchIndex.fold(sight.name).contains(q) || sight.countryName?.let { PlaceSearchIndex.fold(it).contains(q) } == true)
        }.sortedWith(compareByDescending<SightCatalogItemDto> { PlaceSearchIndex.fold(it.name).startsWith(q) }.thenBy { it.rank })
    }

    /**
     * Merges server-side `GET /api/v1/places` results (Cities, Attractions, Territories, Airports) with local results.
     * Local results win on matching `geoEntityId` because they already carry rarity tiers and visited status.
     */
    fun mergeRemotePlaces(
        local: List<OmniSearchResult>,
        remote: List<PlaceDto>,
        sightMetadata: Map<String, SightCatalogItemDto> = emptyMap()
    ): List<OmniSearchResult> {
        val seenIds = local.mapTo(HashSet()) { it.id }
        val extras = remote.mapNotNull { place ->
            if (place.geoEntityId in seenIds) return@mapNotNull null
            seenIds += place.geoEntityId
            sightMetadata[place.geoEntityId]?.let { return@mapNotNull sightResult(it) }
            val (category, emblem) = when (place.entityType) {
                "CITY" -> OmniSearchCategory.CITIES to CollectibleCategory.CAPITAL
                "ATTRACTION" -> OmniSearchCategory.UNESCO_NATURE to CollectibleCategory.LANDMARK
                "TERRITORIAL_UNIT" -> OmniSearchCategory.COUNTRIES to CollectibleCategory.LANDMARK
                "AIRPORT", "TRANSPORT_HUB" -> OmniSearchCategory.AIRPORTS to CollectibleCategory.TRANSPORT_HUB
                else -> return@mapNotNull null
            }
            OmniSearchResult(
                id = place.geoEntityId,
                title = place.name,
                subtitle = place.countryName,
                category = category,
                rarityTier = null,
                visited = false,
                emblem = emblem
            )
        }
        return local + extras
    }

    fun filterResults(
        results: List<OmniSearchResult>,
        category: OmniSearchCategory,
        selectedRarities: Set<RarityTier>
    ): List<OmniSearchResult> = results.filter { item ->
        val categoryMatches = category == OmniSearchCategory.ALL || item.category == category
        val rarityMatches = selectedRarities.isEmpty() || (item.rarityTier != null && item.rarityTier in selectedRarities)
        categoryMatches && rarityMatches
    }

    /** Builds browseable rarity-filtered items when the user toggles tiers in `RarityFilterBar` without a search query. */
    fun browseByRarity(
        selectedRarities: Set<RarityTier>,
        category: OmniSearchCategory,
        countries: List<CountryItemDto>,
        airports: List<AirportSnapshotEntryDto>,
        visitedAirportIds: Set<String>,
        limit: Int = 40,
        sights: List<SightCatalogItemDto> = emptyList()
    ): List<OmniSearchResult> {
        if (selectedRarities.isEmpty()) return emptyList()
        val items = mutableListOf<OmniSearchResult>()
        if (category == OmniSearchCategory.ALL || category == OmniSearchCategory.COUNTRIES) {
            countries.forEach { country ->
                val tier = CountryRarity.of(country.annualVisitors)?.tier
                if (tier != null && tier in selectedRarities) {
                    items += OmniSearchResult(
                        id = country.geoEntityId,
                        title = listOfNotNull(country.flagEmoji, country.name).joinToString(" "),
                        subtitle = country.isoAlpha2,
                        category = OmniSearchCategory.COUNTRIES,
                        rarityTier = tier,
                        visited = country.visited,
                        emblem = CollectibleCategory.LANDMARK
                    )
                }
            }
        }
        if (category == OmniSearchCategory.ALL || category == OmniSearchCategory.AIRPORTS) {
            airports.forEach { airport ->
                val tier = parseRarityTier(airport.rarityTier)
                if (tier != null && tier in selectedRarities) {
                    items += OmniSearchResult(
                        id = airport.geoEntityId,
                        title = "${airport.iataCode} · ${airport.name}",
                        subtitle = listOfNotNull(airport.cityName, airport.countryName).joinToString(", ").ifBlank { null },
                        category = OmniSearchCategory.AIRPORTS,
                        rarityTier = tier,
                        rarityEstimated = airport.rarityExplanation.isEstimatedRarityExplanation(),
                        visited = airport.geoEntityId in visitedAirportIds,
                        emblem = CollectibleCategory.TRANSPORT_HUB
                    )
                }
            }
        }
        if (category == OmniSearchCategory.ALL || category == OmniSearchCategory.UNESCO_NATURE) {
            items += matchingSights("", sights, emptySet(), selectedRarities).map(::sightResult)
        }
        return items.sortedWith(
            compareByDescending<OmniSearchResult> { it.visited }
                .thenByDescending { it.rarityTier?.ordinal ?: -1 }
                .thenBy { it.title.lowercase() }
        ).take(limit)
    }

    /** Computes `RarityTally(collected, total)` per tier for `RarityFilterBar`. */
    fun computeRarityTallies(
        countries: List<CountryItemDto>,
        airports: List<AirportSnapshotEntryDto>,
        visitedAirportIds: Set<String>,
        category: OmniSearchCategory,
        sights: List<SightCatalogItemDto> = emptyList()
    ): Map<RarityTier, RarityTally> {
        val collected = RarityTier.entries.associateWith { 0 }.toMutableMap()
        val total = RarityTier.entries.associateWith { 0 }.toMutableMap()

        if (category == OmniSearchCategory.ALL || category == OmniSearchCategory.COUNTRIES) {
            countries.forEach { country ->
                val tier = CountryRarity.of(country.annualVisitors)?.tier ?: return@forEach
                total[tier] = total.getValue(tier) + 1
                if (country.visited) collected[tier] = collected.getValue(tier) + 1
            }
        }
        if (category == OmniSearchCategory.ALL || category == OmniSearchCategory.AIRPORTS) {
            airports.forEach { airport ->
                val tier = parseRarityTier(airport.rarityTier) ?: return@forEach
                total[tier] = total.getValue(tier) + 1
                if (airport.geoEntityId in visitedAirportIds) collected[tier] = collected.getValue(tier) + 1
            }
        }

        if (category == OmniSearchCategory.ALL || category == OmniSearchCategory.UNESCO_NATURE) {
            sights.distinctBy { it.geoEntityId }.forEach { sight ->
                val tier = parseRarityTier(sight.rarityTier) ?: return@forEach
                total[tier] = total.getValue(tier) + 1
                if (sight.visited) collected[tier] = collected.getValue(tier) + 1
            }
        }
        return RarityTier.entries.associateWith { tier ->
            RarityTally(collected = collected.getValue(tier), total = total.getValue(tier))
        }
    }
}

internal fun OmniSearchCategory.labelKey(): String = when (this) {
    OmniSearchCategory.ALL -> UiTextWorld.EXPLORE_CAT_ALL
    OmniSearchCategory.COUNTRIES -> UiTextWorld.EXPLORE_CAT_COUNTRIES
    OmniSearchCategory.CITIES -> UiTextWorld.EXPLORE_CAT_CITIES
    OmniSearchCategory.UNESCO_NATURE -> UiTextWorld.EXPLORE_CAT_UNESCO_NATURE
    OmniSearchCategory.AIRPORTS -> UiTextWorld.EXPLORE_CAT_AIRPORTS
}

@Composable
internal fun OmniSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    selectedCategory: OmniSearchCategory,
    onCategorySelected: (OmniSearchCategory) -> Unit,
    results: List<OmniSearchResult>,
    searching: Boolean,
    onResultClick: (OmniSearchResult) -> Unit,
    modifier: Modifier = Modifier,
    unescoCounts: Map<UnescoKind, Int> = emptyMap(),
    selectedUnescoKinds: Set<UnescoKind> = emptySet(),
    onUnescoKindsSelected: (Set<UnescoKind>) -> Unit = {},
    remainingUnescoResults: Int = 0,
    onShowMoreUnesco: () -> Unit = {},
    searchFocus: FocusRequester = androidx.compose.runtime.remember { FocusRequester() },
    onSearchFocusChanged: (Boolean) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    val searchPlaceholder = strings.text(UiTextWorld.EXPLORE_SEARCH_LABEL)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // The field edits a TextFieldState; `query` stays the hoisted source of truth. Parent-side resets (the clear button)
        // flow into the field, and typing flows back out through onQueryChange.
        val queryState = rememberTextFieldState(initialText = query)
        LaunchedEffect(query) {
            if (queryState.text.toString() != query) queryState.edit { replace(0, length, query) }
        }
        LaunchedEffect(queryState) {
            snapshotFlow { queryState.text.toString() }.drop(1).collect { onQueryChange(it) }
        }

        // Compact, modern pill-shaped search input without a bulky outer card.
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth().height(46.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp)
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = searchPlaceholder,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        state = queryState,
                        lineLimits = TextFieldLineLimits.SingleLine,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = searchPlaceholder }
                            .focusRequester(searchFocus)
                            .onFocusChanged { onSearchFocusChanged(it.isFocused) }
                            .testTag("explore-omni-search")
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(48.dp).testTag("explore-omni-search-clear")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = strings.text(UiText.DISMISS),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // One row on every width; on a phone the clipped last chip shows that the row scrolls.
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmniSearchCategory.entries.forEach { category ->
                val isSelected = selectedCategory == category
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
                    border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .selectable(
                            selected = isSelected,
                            role = Role.Tab,
                            onClick = { onCategorySelected(category) }
                        )
                        .testTag("explore-category-${category.name.lowercase()}")
                ) {
                    Text(
                        text = strings.text(category.labelKey()),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }
        }

        if (selectedCategory == OmniSearchCategory.UNESCO_NATURE && unescoCounts.isNotEmpty()) {
            UnescoKindFilterBar(unescoCounts, selectedUnescoKinds, onUnescoKindsSelected, compact = true)
        }

        if (searching) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(50))
            )
        }

        val trimmed = query.trim()
        if (trimmed.length >= OmniSearchEngine.MIN_QUERY_LENGTH || (trimmed.isEmpty() && selectedUnescoKinds.isNotEmpty())) {
            if (results.isEmpty() && !searching) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_SEARCH_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp).testTag("explore-search-empty")
                )
            } else if (results.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        OmniSearchResultList(results, onResultClick)
                        if (remainingUnescoResults > 0) androidx.compose.material3.TextButton(onClick = onShowMoreUnesco) {
                            Text(strings.text(UiTextWorld.EXPLORE_SET_SHOW_MORE, remainingUnescoResults))
                        }
                    }
                }
            }
        } else if (trimmed.isNotEmpty()) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_SEARCH_HINT),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

/** Two balanced results per row on a wide canvas; phones retain the familiar list. */
@Composable
internal fun OmniSearchResultList(items: List<OmniSearchResult>, onResultClick: (OmniSearchResult) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 840.dp
        if (wide) {
            Column(Modifier.fillMaxWidth().padding(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.chunked(2).forEach { group ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        group.forEach { item ->
                            OmniSearchResultRow(item, { onResultClick(item) },
                                Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainer))
                        }
                        if (group.size == 1) Box(Modifier.weight(1f))
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxWidth()) {
                items.forEachIndexed { index, item ->
                    if (index > 0) HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                        modifier = Modifier.padding(horizontal = 14.dp)
                    )
                    OmniSearchResultRow(item, { onResultClick(item) })
                }
            }
        }
    }
}

@Composable
internal fun OmniSearchResultRow(
    item: OmniSearchResult,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val tint = item.rarityTier?.accent() ?: MaterialTheme.colorScheme.primary
    var artReady by remember(item.id, item.artKey) { mutableStateOf(false) }
    val artState = if (item.visited) InkState.INKED else InkState.GHOST
    val resultTag = "explore-result-${item.id}" + if (artReady) "-art-ready-${artState.name.lowercase()}" else ""
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(resultTag),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (item.unescoKind != null) {
            CollectionArtwork(item.artKey, item.attractionCategory, item.unescoKind, item.visited,
                fallbackCategory = item.unescoKind.emblem(), onPublishedArt = { artReady = it })
        } else if (item.artKey != null) {
            PlaceArt(item.artKey, CollectibleCategory.fromPlaceCode(item.attractionCategory),
                artState, 48.dp,
                onArtReady = { artReady = it },
                missingArt = {
                    item.emblem?.let { emblem ->
                        CollectibleEmblem(category = emblem, tint = tint, modifier = Modifier.size(20.dp))
                    }
                })
        } else item.emblem?.let { emblem ->
            CollectibleEmblem(category = emblem, tint = tint, modifier = Modifier.size(20.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            item.unescoKind?.let { UnescoKindLabel(it) }
            // The official classification already identifies heritage; don't repeat the search filter.
            // Full taxonomy and cross-listed sets remain available in the entity detail.
            val meta = listOfNotNull(
                strings.text(item.category.labelKey()).takeIf { item.unescoKind == null },
                item.subtitle
            ).joinToString(" · ")
            if (meta.isNotBlank()) Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        item.rarityTier?.let { tier -> RarityBadge(tier) }
        if (item.rarityEstimated && item.rarityTier != null) AirportEstimateLabel()
        if (item.visited) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = strings.text(UiText.VISITED),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
