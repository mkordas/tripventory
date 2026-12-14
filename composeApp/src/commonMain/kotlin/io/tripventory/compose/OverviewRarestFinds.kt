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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.explore.UnescoProgressCache
import io.tripventory.compose.explore.entityKindLabel
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.collectibleCategoryFor
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.displayRarity
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock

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
    val domains: List<List<RarestFind>> = listOf(countryFinds, airportFinds, sightFinds)
    return RarityTier.entries.asReversed().flatMap { tier ->
        val byDomain = domains.map { domain -> domain.filter { it.tier == tier && (tier >= RarityTier.EPIC || it.vaulted) }.distinctBy { it.id } }
        val vaulted = byDomain.flatten().filter { it.vaulted }
        val remaining = byDomain.map { domain -> domain.filterNot { it.vaulted } }
        vaulted + (0 until (remaining.maxOfOrNull { it.size } ?: 0)).flatMap { index ->
            remaining.mapNotNull { it.getOrNull(index) }
        }
    }.distinctBy { it.id }.take(3)
}

/** Sources may be temporarily unavailable; never describe partial or cached data as a definitive ranking. */
internal data class RarestFindsData(
    val finds: List<RarestFind>,
    val sightDetails: Map<String, EntityDetailDto> = emptyMap(),
    val incomplete: Boolean = false
)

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
    val language = LocalUiStrings.current.language.code
    var data by remember(accountNamespace, api, refreshKey, language) { mutableStateOf<RarestFindsData?>(null) }
    LaunchedEffect(api, catalogue, readCache, outbox, accountNamespace, refreshKey, language) {
        data = coroutineScope {
            val countryRequest = async { cancellableRunCatching { api.countriesProgress() } }
            val topRequest = async { cancellableRunCatching { api.listTopSights() } }
            val unescoRequest = async {
                cancellableRunCatching {
                    val rows = api.listUnescoSights()
                    check(UnescoProgressCache.isCompleteRoster(rows)) { "Incomplete UNESCO collection response" }
                    UnescoProgressCache(language, Clock.System.now().toString(), rows)
                }
            }
            val airportRead = cancellableRunCatching {
                val airports = catalogue.all()
                airports to loadVisitedAirportIds(airports, readCache, outbox)
            }
            val countryRead = countryRequest.await()
            val topRead = topRequest.await()
            val unescoRead = unescoRequest.await()
            val progress = countryRead.getOrNull()
                ?: readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer())
            val selection = CountryCategorySelection.fromProgress(progress)
            val countries = progress?.countries.orEmpty().filter {
                selection.isCounted(it) &&
                    WorldMapData.isVisibleKey(it.mapKey, selection.includeUkConstituents, false, selection.includeDisputedOverlays, selection.isoExpandedGroups)
            }
            val topSerializer = ListSerializer(SightCatalogItemDto.serializer())
            val top = topRead.getOrNull()?.also { readCache.save(OfflineReadCache.KEY_TOP_SIGHTS, topSerializer, it) }
                ?: readCache.load(OfflineReadCache.KEY_TOP_SIGHTS, topSerializer).orEmpty()
            val unesco = unescoRead.getOrNull()?.also {
                readCache.save(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer(), it)
            } ?: readCache.load(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer())?.takeIf { it.isUsableFor(language) }
            // Prefer a fresh roster over any cached one, including when a fresh row says a visit was removed.
            val sights = (if (topRead.isSuccess && unescoRead.isFailure) top + unesco?.items.orEmpty()
            else unesco?.items.orEmpty() + top).distinctBy { it.geoEntityId }
            val (airports, visited) = airportRead.getOrNull() ?: (emptyList<AirportSnapshotEntryDto>() to emptySet())
            val finds = rarestFinds(countries, airports, visited, sights)
            // Only the at-most-three visible finds can request detail, never a request per collected sight.
            val details = finds.filterIsInstance<RarestFind.Sight>().map { find ->
                async {
                    val detail = cancellableRunCatching { api.entityDetail(find.id) }.getOrNull()
                    detail?.takeIf { it.visited && it.rarityTier == find.tier.name }?.let { find.id to it }
                }
            }.mapNotNull { it.await() }.toMap()
            RarestFindsData(finds, details, countryRead.isFailure || topRead.isFailure || unescoRead.isFailure || airportRead.isFailure)
        }
    }
    val current = data ?: return
    if (current.finds.isEmpty()) return
    OverviewRarestFindsBand(current, onOpen)
}

@Composable
internal fun OverviewRarestFindsBand(data: RarestFindsData, onOpen: (String) -> Unit) {
    if (data.finds.isEmpty()) return
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(OverviewSection.RARITY_VAULT_PREVIEW.bandTestTag),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextWorld.OVERVIEW_SECTION_RARITY_VAULT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_INTRO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (data.incomplete) {
                Text(strings.text(UiTextWorld.OVERVIEW_RAREST_FINDS_INCOMPLETE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            data.finds.forEach { find ->
                val sightDetail = data.sightDetails[find.id]
                Surface(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onOpen(find.id)
                    },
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
                                    artKey = sightDetail?.artKey ?: find.item.illustrationAssetKey,
                                    category = collectibleCategoryFor(find.item.categoryCode, sightDetail?.categoryCode ?: find.item.categoryCode),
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
                            val type = when (find) {
                                is RarestFind.Country -> strings.text(UiTextEntity.TYPE_TERRITORIAL_UNIT)
                                is RarestFind.Airport -> strings.text(UiTextEntity.TYPE_AIRPORT)
                                is RarestFind.Sight -> {
                                    val kind = sightDetail?.let { entityKindLabel(it, strings) } ?: strings.text(UiTextEntity.TYPE_ATTRACTION)
                                    listOfNotNull(kind, "UNESCO".takeIf { find.item.unescoRef != null || sightDetail?.unescoKind != null }, find.item.countryName)
                                        .distinct().joinToString(" · ")
                                }
                            }
                            Text(type, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            RarityBadge(find.tier)
                            if (find.vaulted) GoldenCrest()
                            val detail = when (find) {
                                is RarestFind.Country -> strings.visitorsLine(find.item.annualVisitors)
                                is RarestFind.Airport -> find.item.displayRarity().explanation?.let {
                                    strings.text(UiTextAviation.AIRPORT_RARITY_EXPLAIN_PREFIX + it.name)
                                } ?: find.item.annualPassengers?.let { strings.passengersLine(it, find.item.passengersYear) }
                                is RarestFind.Sight -> sightDetail?.rarityBecause?.let { strings.text(UiTextEntity.BECAUSE, it) }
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
