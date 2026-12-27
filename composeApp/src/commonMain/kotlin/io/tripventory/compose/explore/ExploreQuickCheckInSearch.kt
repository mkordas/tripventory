package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextQuickCapture
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.loadVisitedAirportIds
import io.tripventory.compose.searchPlaceDtos
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer

/**
 * Dedicated Quick Check-in search across cities, attractions, countries, and airports (`TV-808`).
 * Keeps the Explore map search attraction-only while preserving broad check-in lookup.
 */
@Composable
internal fun ExploreQuickCheckInSearch(
    api: TravelDataApi,
    airportCatalogue: AirportOfflineCatalogue,
    placeCatalogue: PlaceOfflineCatalogue?,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    requestFocus: Boolean,
    onFocusHandled: () -> Unit,
    onSelectEntity: (String) -> Unit,
    onClose: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val searchFocus = remember { FocusRequester() }
    var searchFocused by remember(accountNamespace) { mutableStateOf(false) }

    var query by remember(accountNamespace) { mutableStateOf("") }
    var selectedCategory by remember(accountNamespace) { mutableStateOf(OmniSearchCategory.ALL) }
    var selectedUnescoKinds by remember(accountNamespace) { mutableStateOf<Set<UnescoKind>>(emptySet()) }
    var remotePlaces by remember(accountNamespace) { mutableStateOf(emptyList<PlaceDto>()) }
    var searchingRemote by remember(accountNamespace) { mutableStateOf(false) }
    var countryProgress by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()))
    }
    val sightsKey = OfflineReadCache.KEY_TOP_SIGHTS
    val sightsFrame = privateHistoryFrame(readCache, listOf(sightsKey))
    var sights by remember(accountNamespace, readCache, sightsFrame.key) {
        mutableStateOf(
            readCache.load(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer())).orEmpty()
        )
    }
    val unescoLanguage = strings.language.code
    var unescoCache by remember(accountNamespace, unescoLanguage) {
        mutableStateOf(
            readCache.load(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer())
                ?.takeIf { it.isUsableFor(unescoLanguage) }
        )
    }
    var airports by remember(accountNamespace) { mutableStateOf(emptyList<AirportSnapshotEntryDto>()) }
    var visitedAirportIds by remember(accountNamespace) { mutableStateOf(emptySet<String>()) }
    val exploreStore = remember(accountNamespace, api, readCache, offlineOutbox) {
        ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    val exploreSnapshot by exploreStore.snapshot.collectAsState()

    LaunchedEffect(requestFocus) {
        if (!requestFocus) return@LaunchedEffect
        // The map search and the dismissed capture sheet may still be releasing
        // focus. Confirm the dedicated field owns focus before consuming the handoff.
        repeat(12) {
            withFrameNanos { }
            if (!searchFocused) searchFocus.requestFocus()
            withFrameNanos { }
            if (searchFocused) {
                withFrameNanos { }
                if (searchFocused) {
                    onFocusHandled()
                    return@LaunchedEffect
                }
            }
        }
        // Do not keep requesting focus after a user has had time to interact.
        onFocusHandled()
    }

    LaunchedEffect(exploreStore, countryPrefsVersion) {
        exploreStore.loadCached()
        exploreStore.refresh()
    }

    LaunchedEffect(api, airportCatalogue, accountNamespace, countryPrefsVersion) {
        val loadedAirports = cancellableRunCatching { airportCatalogue.all() }.getOrDefault(emptyList())
        airports = loadedAirports
        visitedAirportIds = cancellableRunCatching { loadVisitedAirportIds(loadedAirports, readCache, offlineOutbox) }.getOrDefault(emptySet())
        cancellableRunCatching { api.countriesProgress() }.onSuccess { progress ->
            countryProgress = progress
            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), progress)
        }
        if (!OfflineMode.disconnected.value) {
            val attempt = readCache.beginPrivateRead(sightsKey)
            val stamp = readCache.privateReadRevocations.value
            val result = cancellableRunCatching { api.listTopSights() }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            fun current() = readCache.currentPrivateRead(sightsKey, attempt) &&
                stamp.currentFor(readCache.privateReadRevocations.value, sightsKey)
            if (current()) {
                result.getOrNull()?.let { list ->
                    val sorted = list.sortedBy(SightCatalogItemDto::rank)
                    if (readCache.grantTopSights(attempt, sorted) && current()) sights = sorted
                }
                if (isAuthoritativeDenial(result.exceptionOrNull())) {
                    sights = emptyList()
                    readCache.resolvePrivateRead(sightsKey, attempt, false, listOf(sightsKey))
                }
            }
        }
    }

    LaunchedEffect(api, accountNamespace, unescoLanguage) {
        cancellableRunCatching {
            val rows = api.listUnescoSights()
            check(UnescoProgressCache.isCompleteRoster(rows)) { "Incomplete UNESCO collection response" }
            UnescoProgressCache(unescoLanguage, kotlin.time.Clock.System.now().toString(), rows)
        }.onSuccess { fresh ->
            unescoCache = fresh
            readCache.save(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer(), fresh)
        }
    }

    LaunchedEffect(query, selectedCategory, selectedUnescoKinds, api, placeCatalogue, accountNamespace) {
        val trimmed = query.trim()
        remotePlaces = emptyList()
        if (trimmed.length < OmniSearchEngine.MIN_QUERY_LENGTH || selectedUnescoKinds.isNotEmpty()) {
            searchingRemote = false
            return@LaunchedEffect
        }
        val remoteType = when (selectedCategory) {
            OmniSearchCategory.ALL -> null
            OmniSearchCategory.CITIES -> "CITY"
            OmniSearchCategory.UNESCO_NATURE -> "ATTRACTION"
            OmniSearchCategory.COUNTRIES -> "TERRITORIAL_UNIT"
            OmniSearchCategory.AIRPORTS -> "AIRPORT"
        }
        searchingRemote = true
        delay(250)
        cancellableRunCatching { api.searchPlaces(trimmed, remoteType) }
            .onSuccess { remotePlaces = it }
            .onFailure {
                remotePlaces = placeCatalogue?.searchPlaceDtos(trimmed, remoteType, limit = 25).orEmpty()
            }
        searchingRemote = false
    }

    val activeCountries = remember(countryProgress) {
        val progress = countryProgress ?: return@remember emptyList()
        val included = progress.categoryProgress.filter { it.included }.map { it.code }.toSet()
        if (included.isEmpty()) progress.countries else progress.countries.filter { it.counts(included) }
    }
    val allSights = remember(unescoCache, sights, exploreSnapshot) {
        val unescoSights = unescoCache?.items.orEmpty()
        val curated = sights.associateBy { it.geoEntityId }
        (unescoSights + sights).distinctBy { it.geoEntityId }.map { sight ->
            val other = curated[sight.geoEntityId]
            val merged = if (other == null || other === sight) sight else sight.copy(
                illustrationAssetKey = sight.illustrationAssetKey ?: other.illustrationAssetKey,
                latitude = sight.latitude ?: other.latitude,
                longitude = sight.longitude ?: other.longitude,
            )
            if (exploreSnapshot.serverRevision == null) merged else merged.copy(
                visited = when (exploreSnapshot.state.inkStateOf(merged.geoEntityId)) {
                    io.tripventory.shared.explore.InkState.INKED, io.tripventory.shared.explore.InkState.GO_AGAIN -> true
                    else -> false
                },
            )
        }
    }
    val sightMetadata = remember(allSights) { allSights.associateBy { it.geoEntityId } }
    val unescoCounts = remember(unescoCache, query) {
        val items = unescoCache?.items.orEmpty()
        if (items.none { unescoKind(it.unescoKind) != null }) emptyMap()
        else {
            val counts = OmniSearchEngine.matchingSights(query, items, emptySet(), emptySet())
                .mapNotNull { unescoKind(it.unescoKind) }.groupingBy { it }.eachCount()
            UnescoKind.entries.associateWith { counts[it] ?: 0 }
        }
    }
    var unescoLimit by remember(accountNamespace, query, selectedUnescoKinds) {
        mutableStateOf(OmniSearchEngine.MAX_LOCAL_PER_CATEGORY)
    }
    val matchingUnescoCount = remember(query, selectedUnescoKinds, allSights) {
        if (selectedUnescoKinds.isEmpty()) 0
        else OmniSearchEngine.matchingSights(query, allSights, selectedUnescoKinds, emptySet()).size
    }
    val results = remember(
        query,
        selectedCategory,
        selectedUnescoKinds,
        unescoLimit,
        activeCountries,
        allSights,
        airports,
        visitedAirportIds,
        remotePlaces,
    ) {
        val local = OmniSearchEngine.searchLocal(
            query = query,
            countries = activeCountries,
            sights = allSights,
            airports = airports,
            visitedAirportIds = visitedAirportIds,
            selectedUnescoKinds = selectedUnescoKinds,
            selectedRarities = emptySet<RarityTier>(),
            sightLimit = unescoLimit,
        )
        val merged = if (selectedUnescoKinds.isEmpty()) {
            OmniSearchEngine.mergeRemotePlaces(local, remotePlaces, sightMetadata)
        } else {
            local
        }
        OmniSearchEngine.filterResults(merged, selectedCategory, emptySet())
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("explore-quick-checkin"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp).then(
                if (searchFocused && !requestFocus) Modifier.testTag("explore-quick-checkin-focus-ready") else Modifier
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = strings.text(UiTextQuickCapture.CHECK_IN),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        onClose()
                    },
                    modifier = Modifier.size(48.dp).testTag("explore-quick-checkin-close"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = strings.text(UiText.DISMISS),
                    )
                }
            }
            OmniSearchBar(
                query = query,
                onQueryChange = { query = it },
                selectedCategory = selectedCategory,
                onCategorySelected = {
                    selectedCategory = it
                    if (it != OmniSearchCategory.UNESCO_NATURE) selectedUnescoKinds = emptySet()
                },
                results = results,
                searching = searchingRemote,
                onResultClick = { item ->
                    focusManager.clearFocus(force = true)
                    if (item.id.length == 36 && item.id.count { it == '-' } == 4) {
                        onSelectEntity(item.id)
                    } else {
                        onClose()
                    }
                },
                unescoCounts = unescoCounts,
                selectedUnescoKinds = selectedUnescoKinds,
                onUnescoKindsSelected = { selectedUnescoKinds = it },
                remainingUnescoResults = (matchingUnescoCount - unescoLimit).coerceAtLeast(0),
                onShowMoreUnesco = { unescoLimit += OmniSearchEngine.MAX_LOCAL_PER_CATEGORY },
                searchFocus = searchFocus,
                onSearchFocusChanged = { searchFocused = it },
            )
        }
    }
}
