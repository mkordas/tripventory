package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.RarityBadge
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.accent
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblem
import io.tripventory.compose.rarity.RarityTally
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier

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
    val visited: Boolean = false,
    val emblem: CollectibleCategory? = null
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
        visitedAirportIds: Set<String>
    ): List<OmniSearchResult> {
        val q = query.trim().lowercase()
        if (q.length < MIN_QUERY_LENGTH) return emptyList()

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

        val sightMatches = sights.asSequence()
            .filter { sight ->
                sight.name.lowercase().contains(q) ||
                    sight.countryName?.lowercase()?.contains(q) == true
            }
            .sortedWith(
                compareByDescending<SightCatalogItemDto> { it.name.lowercase().startsWith(q) }
                    .thenBy { it.rank }
            )
            .take(MAX_LOCAL_PER_CATEGORY)
            .map { sight ->
                OmniSearchResult(
                    id = sight.geoEntityId,
                    title = sight.name,
                    subtitle = sight.countryName,
                    category = OmniSearchCategory.UNESCO_NATURE,
                    rarityTier = null,
                    visited = sight.visited,
                    emblem = if (sight.categoryCode == "NATURAL") CollectibleCategory.NATIONAL_PARK else CollectibleCategory.UNESCO
                )
            }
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
                    visited = airport.geoEntityId in visitedAirportIds,
                    emblem = CollectibleCategory.TRANSPORT_HUB
                )
            }
            .toList()

        return countryMatches + sightMatches + airportMatches
    }

    /**
     * Merges server-side `GET /api/v1/places` results (Cities, Attractions, Territories, Airports) with local results.
     * Local results win on matching `geoEntityId` because they already carry rarity tiers and visited status.
     */
    fun mergeRemotePlaces(local: List<OmniSearchResult>, remote: List<PlaceDto>): List<OmniSearchResult> {
        val seenIds = local.mapTo(HashSet()) { it.id }
        val extras = remote.mapNotNull { place ->
            if (place.geoEntityId in seenIds) return@mapNotNull null
            seenIds += place.geoEntityId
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
        limit: Int = 40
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
                        visited = airport.geoEntityId in visitedAirportIds,
                        emblem = CollectibleCategory.TRANSPORT_HUB
                    )
                }
            }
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
        category: OmniSearchCategory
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
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().testTag("explore-omni-search"),
                label = { Text(strings.text(UiTextWorld.EXPLORE_SEARCH_LABEL)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.testTag("explore-omni-search-clear")
                        ) {
                            Icon(Icons.Filled.Clear, contentDescription = strings.text(UiText.DISMISS))
                        }
                    }
                },
                singleLine = true
            )
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmniSearchCategory.entries.forEach { category ->
                    FilterChip(
                        selected = selectedCategory == category,
                        onClick = { onCategorySelected(category) },
                        label = { Text(strings.text(category.labelKey()), maxLines = 1) },
                        modifier = Modifier.testTag("explore-category-${category.name.lowercase()}")
                    )
                }
            }
            if (searching) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            val trimmed = query.trim()
            if (trimmed.length >= OmniSearchEngine.MIN_QUERY_LENGTH) {
                if (results.isEmpty() && !searching) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_SEARCH_EMPTY),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("explore-search-empty")
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        results.forEach { item ->
                            OmniSearchResultRow(item = item, onClick = { onResultClick(item) })
                        }
                    }
                }
            } else if (trimmed.isNotEmpty()) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_SEARCH_HINT),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, tint.copy(alpha = if (item.rarityTier != null) 0.45f else 0.16f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("explore-result-${item.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            item.emblem?.let { emblem ->
                CollectibleEmblem(category = emblem, tint = tint)
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = listOfNotNull(
                    strings.text(item.category.labelKey()),
                    item.subtitle
                ).joinToString(" · ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            item.rarityTier?.let { tier -> RarityBadge(tier) }
            if (item.visited) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = strings.text(UiText.VISITED),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
