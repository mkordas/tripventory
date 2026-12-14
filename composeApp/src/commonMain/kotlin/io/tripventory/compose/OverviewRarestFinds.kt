package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.collectibleCategoryFor
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.displayRarity

/** Individual collected entities, not trophy families. No new rarity or collection rules. */
internal sealed interface RarestFind {
    val id: String
    val tier: RarityTier
    val vaulted: Boolean get() = false

    data class Country(val item: CountryItemDto, override val tier: RarityTier) : RarestFind {
        override val id get() = item.geoEntityId
    }

    data class Airport(val item: AirportSnapshotEntryDto, override val tier: RarityTier, override val vaulted: Boolean) : RarestFind {
        override val id get() = item.geoEntityId
    }

    data class Sight(val item: SightCatalogItemDto, override val tier: RarityTier) : RarestFind {
        override val id get() = item.geoEntityId
    }
}

/** Rank only known, collected Epic+ entities (or explicitly vaulted airports).
 * Compare tiers across domains, never raw visitor and passenger counts against each other.
 * Within each tier and domain, use its existing measure; interleave equally rare domains.
 */
internal fun rarestFinds(
    countries: List<CountryItemDto>,
    airports: List<AirportSnapshotEntryDto>,
    visitedAirportIds: Set<String>,
    sights: List<SightCatalogItemDto>
): List<RarestFind> {
    val countryFinds = countries.filter { it.visited }.mapNotNull { item ->
        CountryRarity.of(item.annualVisitors)?.tier?.let { RarestFind.Country(item, it) }
    }.sortedWith(compareBy<RarestFind.Country> { it.item.annualVisitors }.thenBy { it.id })
    val airportFinds = airports.filter { it.geoEntityId in visitedAirportIds }.mapNotNull { item ->
        val rarity = item.displayRarity()
        rarity.tier?.let { RarestFind.Airport(item, it, rarity.isVaulted) }
    }.sortedWith(compareBy<RarestFind.Airport> { it.item.annualPassengers ?: Long.MAX_VALUE }.thenBy { it.id })
    val sightFinds = sights.filter { it.visited }.mapNotNull { item ->
        RarityTier.entries.firstOrNull { it.name == item.rarityTier }?.let { RarestFind.Sight(item, it) }
    }.sortedWith(compareByDescending<RarestFind.Sight> { it.tier.ordinal }.thenBy { it.id })
    val domains = listOf(countryFinds, airportFinds, sightFinds)
    return RarityTier.entries.asReversed().flatMap { tier ->
        val byDomain = domains.map { domain -> domain.filter { it.tier == tier && (tier >= RarityTier.EPIC || it.vaulted) }.distinctBy { it.id } }
        val vaulted = byDomain.flatten().filter { it.vaulted }
        val remaining = byDomain.map { domain -> domain.filterNot { it.vaulted } }
        vaulted + (0 until (remaining.maxOfOrNull { it.size } ?: 0)).flatMap { index ->
            remaining.mapNotNull { it.getOrNull(index) }
        }
    }.distinctBy { it.id }.take(3)
}

@Composable
internal fun OverviewRarestFindsHost(
    api: TravelDataApi,
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    accountNamespace: String,
    refreshKey: Any?,
    onOpen: (String) -> Unit
) {
    var finds by remember(accountNamespace, api, refreshKey) { mutableStateOf<List<RarestFind>>(emptyList()) }
    LaunchedEffect(api, catalogue, readCache, outbox, accountNamespace, refreshKey) {
        val progress = cancellableRunCatching { api.countriesProgress() }.getOrNull()
            ?: readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
        val selection = CountryCategorySelection.fromProgress(progress)
        val countries = progress?.countries.orEmpty().filter {
            selection.isCounted(it) &&
                WorldMapData.isVisibleKey(it.mapKey, selection.includeUkConstituents, false, selection.includeDisputedOverlays, selection.isoExpandedGroups)
        }
        val airports = cancellableRunCatching { catalogue.all() }.getOrDefault(emptyList())
        val visited = cancellableRunCatching { loadVisitedAirportIds(airports, readCache, outbox) }.getOrDefault(emptySet())
        // Both existing curated feeds can refer to the same entity. The projection deduplicates by canonical ID.
        val sights = cancellableRunCatching { api.listTopSights() }.getOrDefault(emptyList()) +
            cancellableRunCatching { api.listUnescoSights() }.getOrDefault(emptyList())
        finds = rarestFinds(countries, airports, visited, sights)
    }
    if (finds.isEmpty()) return
    OverviewRarestFindsBand(finds, onOpen)
}

@Composable
internal fun OverviewRarestFindsBand(finds: List<RarestFind>, onOpen: (String) -> Unit) {
    if (finds.isEmpty()) return
    val strings = LocalUiStrings.current
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(OverviewSection.RARITY_VAULT_PREVIEW.bandTestTag),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_INTRO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            finds.forEach { find ->
                Surface(
                    onClick = { onOpen(find.id) },
                    modifier = Modifier.fillMaxWidth().testTag("overview-rarest-find-${find.id}"),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, find.tier.accent().copy(alpha = 0.35f))
                ) {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                            when (find) {
                                is RarestFind.Country -> CountryFlag(find.item, Modifier.size(44.dp, 30.dp))
                                is RarestFind.Airport -> Icon(StatIcons.FlightTakeoff, contentDescription = null, tint = find.tier.accent(), modifier = Modifier.size(32.dp))
                                is RarestFind.Sight -> PlaceArt(
                                    artKey = find.item.illustrationAssetKey,
                                    category = collectibleCategoryFor(find.item.categoryCode, find.item.categoryCode),
                                    state = InkState.INKED,
                                    size = 52.dp
                                )
                            }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            val title = when (find) {
                                is RarestFind.Country -> find.item.name
                                is RarestFind.Airport -> "${find.item.iataCode} · ${find.item.name}"
                                is RarestFind.Sight -> find.item.name
                            }
                            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            when (find) {
                                is RarestFind.Airport -> AirportRarityBadge(find.item)
                                else -> RarityBadge(find.tier)
                            }
                            val detail = when (find) {
                                is RarestFind.Country -> strings.visitorsLine(find.item.annualVisitors)
                                is RarestFind.Airport -> find.item.displayRarity().explanation?.let {
                                    strings.text(UiTextAviation.AIRPORT_RARITY_EXPLAIN_PREFIX + it.name)
                                } ?: find.item.annualPassengers?.let { strings.passengersLine(it, find.item.passengersYear) }
                                is RarestFind.Sight -> find.item.countryName
                            }
                            detail?.takeIf { it.isNotBlank() }?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}
