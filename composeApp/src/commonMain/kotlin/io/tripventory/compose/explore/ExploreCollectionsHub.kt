package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.CollectionsCard
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.WorldCountriesCard
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.loadAirportFactSnapshot
import io.tripventory.compose.PrivateHistoryProjection
import io.tripventory.compose.privateAirportHistoryKeys
import io.tripventory.compose.crownCatalogueNotice
import io.tripventory.shared.offline.airports.VisitedAirports
import io.tripventory.compose.loadAirportCrownJewels
import io.tripventory.compose.rarity.RarityFilterBar
import io.tripventory.compose.rarity.toggled
import io.tripventory.compose.searchPlaceDtos
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.compose.platformIsDevEnvironment
import io.tripventory.compose.platformRecordOverviewDisclosureLayout
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.offline.airports.AirportWorldSets
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock

/** Only the user's disclosure choices, not private catalogue data, survive lazy-item disposal. */
internal class OverviewDiscoveryDisclosures(
    val sets: androidx.compose.runtime.MutableState<Boolean>,
    val countries: androidx.compose.runtime.MutableState<Boolean>,
)

/** Call outside the lazy list so even a pruned offscreen item cannot lose its choices. */
@Composable
internal fun rememberOverviewDiscoveryDisclosures(accountNamespace: String): OverviewDiscoveryDisclosures =
    key(accountNamespace) {
        val sets = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        val countries = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        remember(sets, countries) { OverviewDiscoveryDisclosures(sets, countries) }
    }

/**
 * Overview discovery widgets with legacy deep links,
 * preserving World Collections, Personal Collections, Rarity browse, Airport contacts, and Countries.
 */
@Composable
internal fun OverviewDiscovery(
    api: TravelDataApi,
    airportCatalogue: AirportOfflineCatalogue,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue?,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String,
    countryPrefsVersion: Int,
    active: Boolean,
    /** Legacy route segment: `countries` / `collections` scroll the matching section into view. */
    focusSegment: String?,
    onOpenVisits: () -> Unit,
    onCountryMemories: () -> Unit,
    onOpenRoadTrips: (() -> Unit)?,
    onOpenFlights: (() -> Unit)?,
    onOpenFlight: ((String) -> Unit)?,
    onOpenEntity: ((String) -> Unit)? = null,
    onSearchEntity: ((String) -> Unit)? = onOpenEntity,
    onBrowseUnesco: (UnescoKind?) -> Unit,
    canBrowseSystemSet: (String) -> Boolean,
    onBrowseSystemSet: (String, SetMemberFilter) -> Unit,
    onShowHuntOnMap: (Set<String>) -> Unit,
    refreshOfflineQueue: suspend () -> Unit,
    evidenceReturnMemory: EvidenceReturnMemory? = null,
    overviewDisclosures: OverviewDiscoveryDisclosures? = null,
    onOpenEvidenceTarget: ((io.tripventory.shared.api.EvidenceTargetDto, EvidenceReturnContext) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val countriesInView = remember { BringIntoViewRequester() }
    var systemIds by remember(accountNamespace) { mutableStateOf(emptyMap<String, String>()) }
    val restoringEvidence = remember(focusSegment, active) { evidenceReturnMemory?.peekRestore()?.memberEntityId != null }
    val defaultSets = androidx.compose.runtime.saveable.rememberSaveable(accountNamespace, focusSegment) {
        mutableStateOf(focusSegment == "collections" || restoringEvidence)
    }
    val defaultCountries = androidx.compose.runtime.saveable.rememberSaveable(accountNamespace, focusSegment) {
        mutableStateOf(focusSegment == "countries")
    }
    var showSets by (overviewDisclosures?.sets ?: defaultSets)
    var showCountries by (overviewDisclosures?.countries ?: defaultCountries)
    LaunchedEffect(overviewDisclosures, restoringEvidence) {
        // An explicit evidence return must still reopen the collections surface.
        if (restoringEvidence && overviewDisclosures != null) showSets = true
    }
    // Disclosure belongs to the account's collection surface, not a transient card
    // instance that may be replaced as cached and fresh catalogue rows arrive.
    var expandedWorldSets by remember(accountNamespace, readCache) { mutableStateOf(emptySet<String>()) }
    fun setWorldSetExpanded(id: String, expanded: Boolean) {
        expandedWorldSets = if (expanded) expandedWorldSets + id else expandedWorldSets - id
    }
    val detailsOpen = showSets || showCountries
    val collectionsInView = remember { BringIntoViewRequester() }
    var personalCollectionsReady by remember(accountNamespace, active, showSets) { mutableStateOf(false) }
    var anchorInterrupted by remember(accountNamespace, focusSegment, active) { mutableStateOf(false) }
    var anchorSettled by remember(accountNamespace, focusSegment, active, showSets, showCountries) { mutableStateOf(false) }
    var query by remember(accountNamespace) { mutableStateOf("") }
    var selectedCategory by remember(accountNamespace) { mutableStateOf(OmniSearchCategory.ALL) }
    var selectedRarities by remember(accountNamespace) { mutableStateOf<Set<RarityTier>>(emptySet()) }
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
    val unescoSights = unescoCache?.items.orEmpty()
    var unescoLoading by remember(accountNamespace, unescoLanguage) { mutableStateOf(false) }
    var unescoFresh by remember(accountNamespace, unescoLanguage) { mutableStateOf(false) }
    var unescoError by remember(accountNamespace, unescoLanguage) { mutableStateOf<Throwable?>(null) }
    val airportRevision by airportCatalogue.revision.collectAsState()
    val airportFrame = privateHistoryFrame(readCache, privateAirportHistoryKeys)
    var loadedAirportRows by remember(accountNamespace, airportCatalogue, airportRevision) {
        mutableStateOf(emptyList<AirportSnapshotEntryDto>())
    }
    var airportSetsReadSettled by remember(accountNamespace, airportCatalogue, airportRevision, readCache, airportFrame.key) {
        mutableStateOf(false)
    }
    val airports = loadedAirportRows.takeIf { airportCatalogue.revision.value == airportRevision }.orEmpty()
    var airportVisitProjection by remember(accountNamespace, readCache, offlineOutbox, airportCatalogue, airportRevision, airportFrame.key) {
        mutableStateOf<PrivateHistoryProjection<Pair<Set<String>, Boolean>>?>(null)
    }
    val airportVisitFacts = airportVisitProjection?.takeIf { airportCatalogue.revision.value == airportRevision }
        ?.visible(readCache, privateAirportHistoryKeys)
    val visitedAirportIds = airportVisitFacts?.first.orEmpty()
    val airportHistoryKnown = airportVisitFacts?.second == true
    var setsSettled by remember(accountNamespace) { mutableStateOf(false) }
    var setsError by remember(accountNamespace) { mutableStateOf<Throwable?>(null) }
    var setsReload by remember(accountNamespace) { mutableStateOf(0) }
    var lastMembers by remember(accountNamespace, active) { mutableStateOf<List<LastMemberDto>?>(null) }
    val exploreStore = remember(accountNamespace, api, readCache, offlineOutbox) {
        ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    var personalInterests by remember(accountNamespace, exploreStore) {
        mutableStateOf(exploreStore.experienceInterests())
    }
    var preferredCurrency by remember(accountNamespace, exploreStore) {
        mutableStateOf(exploreStore.experienceFitConstraints().admissionCurrency)
    }
    val exploreSnapshot by exploreStore.snapshot.collectAsState()
    LaunchedEffect(exploreStore, active, detailsOpen, setsReload, countryPrefsVersion) {
        if (active && detailsOpen) {
            personalInterests = exploreStore.experienceInterests()
            preferredCurrency = exploreStore.experienceFitConstraints().admissionCurrency
            exploreStore.loadCached()
            exploreStore.refresh()
        }
    }

    LaunchedEffect(airportCatalogue, airportRevision, accountNamespace, readCache, offlineOutbox, airportFrame.key,
        countryPrefsVersion, active, detailsOpen, setsReload) {
        if (!active || !detailsOpen) return@LaunchedEffect
        val requestedRevision = airportRevision
        val stamp = readCache.privateReadRevocations.value
        val loadedAirports = cancellableRunCatching { airportCatalogue.all() }.getOrDefault(emptyList())
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (airportCatalogue.revision.value != requestedRevision) return@LaunchedEffect
        loadedAirportRows = loadedAirports
        if (airportFrame.denied) {
            airportSetsReadSettled = true
            return@LaunchedEffect
        }
        val facts = cancellableRunCatching { loadAirportFactSnapshot(readCache, offlineOutbox) }.getOrNull()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        if (airportCatalogue.revision.value != requestedRevision) return@LaunchedEffect
        val next = facts?.let {
            PrivateHistoryProjection(readCache, stamp, VisitedAirports.ids(loadedAirports, it.flights, it.visits) to it.complete)
        }
        airportVisitProjection = next?.takeIf { it.visible(readCache, privateAirportHistoryKeys) != null }
        airportSetsReadSettled = true
    }

    LaunchedEffect(api, airportCatalogue, accountNamespace, countryPrefsVersion, active, detailsOpen, setsReload) {
        if (!active || !detailsOpen) return@LaunchedEffect
        setsSettled = false
        setsError = null
        cancellableRunCatching { api.countriesProgress() }.onSuccess { progress ->
            countryProgress = progress
            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), progress)
        }.onFailure { setsError = it }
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
                result.exceptionOrNull()?.let { setsError = it }
            }
        }
        setsSettled = true
    }

    LaunchedEffect(api, accountNamespace, active, setsReload, countryPrefsVersion) {
        if (!active) return@LaunchedEffect
        lastMembers = null
        cancellableRunCatching { api.lastMembers() }.onSuccess { lastMembers = it }.onFailure { lastMembers = emptyList() }
    }

    LaunchedEffect(api, accountNamespace, unescoLanguage, active, detailsOpen, setsReload) {
        if (!active || !detailsOpen) return@LaunchedEffect
        unescoLoading = true
        unescoFresh = false
        unescoError = null
        cancellableRunCatching {
            val rows = api.listUnescoSights()
            check(UnescoProgressCache.isCompleteRoster(rows)) { "Incomplete UNESCO collection response" }
            UnescoProgressCache(unescoLanguage, Clock.System.now().toString(), rows)
        }.onSuccess { fresh ->
            unescoCache = fresh
            unescoFresh = true
            readCache.save(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer(), fresh)
        }.onFailure { unescoError = it }
        unescoLoading = false
    }

    // A late One Away shelf or catalogue inserts rows above the deep-link target.
    // Wait for the first settled layout, including failed/empty responses. Reloads
    // must not pull the user back to the heading after they have scrolled away.
    val sectionsReady by rememberUpdatedState(setsSettled && !unescoLoading && lastMembers != null &&
        (focusSegment != "countries" || !showSets || personalCollectionsReady))
    LaunchedEffect(focusSegment, active, accountNamespace, showCountries, showSets) {
        if (!active || restoringEvidence) return@LaunchedEffect
        val target = when (focusSegment) {
            "countries" -> if (showCountries) countriesInView else return@LaunchedEffect
            "collections" -> if (showSets) collectionsInView else return@LaunchedEffect
            else -> return@LaunchedEffect
        }
        snapshotFlow { sectionsReady || anchorInterrupted }.first { it }
        if (!anchorInterrupted) {
            withFrameNanos { }
            withFrameNanos { }
            if (!anchorInterrupted) settleExploreAnchor(
                interrupted = snapshotFlow { anchorInterrupted },
                relocate = { if (!anchorInterrupted) target.bringIntoView() },
            )
        }
        // Expose completion, not just a heading that happened to be visible while
        // the cached/fresh layout was still racing the pending relocation.
        anchorSettled = true
    }

    LaunchedEffect(query, selectedCategory, selectedUnescoKinds, api, placeCatalogue, accountNamespace, active, showSets) {
        if (!active || !showSets) return@LaunchedEffect
        val trimmed = query.trim()
        remotePlaces = emptyList()
        if (trimmed.length < OmniSearchEngine.MIN_QUERY_LENGTH || selectedUnescoKinds.isNotEmpty()) {
            remotePlaces = emptyList()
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

    val allSights = remember(unescoSights, sights, exploreSnapshot) {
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
    val projectedSights = remember(sights, sightMetadata) {
        sights.map { sight ->
            sightMetadata[sight.geoEntityId]?.let { projected ->
                sight.copy(visited = projected.visited, illustrationAssetKey = projected.illustrationAssetKey)
            } ?: sight
        }
    }
    val projectedUnescoSights = remember(unescoSights, sightMetadata) {
        unescoSights.map { sight ->
            sightMetadata[sight.geoEntityId]?.let { projected ->
                sight.copy(visited = projected.visited, illustrationAssetKey = projected.illustrationAssetKey)
            } ?: sight
        }
    }

    val unescoCounts = remember(unescoSights, query, selectedRarities) {
        if (unescoSights.none { unescoKind(it.unescoKind) != null }) emptyMap()
        else {
            val counts = OmniSearchEngine.matchingSights(query, unescoSights, emptySet(), selectedRarities)
                .mapNotNull { unescoKind(it.unescoKind) }.groupingBy { it }.eachCount()
            UnescoKind.entries.associateWith { counts[it] ?: 0 }
        }
    }
    var unescoLimit by remember(accountNamespace, query, selectedUnescoKinds, selectedRarities) {
        mutableStateOf(OmniSearchEngine.MAX_LOCAL_PER_CATEGORY)
    }
    val matchingUnescoCount = remember(query, selectedUnescoKinds, selectedRarities, allSights) {
        if (selectedUnescoKinds.isEmpty()) 0
        else OmniSearchEngine.matchingSights(query, allSights, selectedUnescoKinds, selectedRarities).size
    }
    val searchResults = remember(query, selectedCategory, selectedUnescoKinds, selectedRarities, unescoLimit, activeCountries, allSights, airports, visitedAirportIds, remotePlaces) {
        val local = OmniSearchEngine.searchLocal(query, activeCountries, allSights, airports, visitedAirportIds,
            selectedUnescoKinds, selectedRarities, unescoLimit)
        val merged = if (selectedUnescoKinds.isEmpty()) OmniSearchEngine.mergeRemotePlaces(local, remotePlaces, sightMetadata) else local
        OmniSearchEngine.filterResults(merged, selectedCategory, selectedRarities)
    }

    val rarityTallies = remember(activeCountries, airports, visitedAirportIds, selectedCategory, selectedUnescoKinds, allSights) {
        val scopedSights = OmniSearchEngine.matchingSights("", allSights, selectedUnescoKinds, emptySet())
        OmniSearchEngine.computeRarityTallies(activeCountries, airports, visitedAirportIds, selectedCategory, scopedSights)
    }
    val rarityBrowseItems = remember(selectedRarities, selectedCategory, activeCountries, airports, visitedAirportIds, allSights) {
        OmniSearchEngine.browseByRarity(selectedRarities, selectedCategory, activeCountries, airports, visitedAirportIds, sights = allSights)
    }

    val crownJewelIatas = remember { loadAirportCrownJewels().mapTo(mutableSetOf()) { it.iata } }
    val crownCatalogueSettled = airportSetsReadSettled && airportCatalogue.revision.value == airportRevision
    val airportSets = remember(airports, visitedAirportIds, crownJewelIatas, airportHistoryKnown, crownCatalogueSettled) {
        if (!crownCatalogueSettled) emptyList()
        else AirportWorldSets.progress(airports, visitedAirportIds, crownJewelIatas, crownHistoryKnown = airportHistoryKnown)
            .filter { it.total > 0 }
    }

    fun handleResultClick(item: OmniSearchResult) {
        if (onSearchEntity != null && item.id.length == 36 && item.id.count { it == '-' } == 4) {
            focusManager.clearFocus(force = true)
            onSearchEntity(item.id)
            return
        }
        when (item.category) {
            OmniSearchCategory.COUNTRIES -> {
                showCountries = true
                scope.launch {
                    androidx.compose.runtime.withFrameNanos { }
                    countriesInView.bringIntoView()
                }
            }
            OmniSearchCategory.CITIES, OmniSearchCategory.UNESCO_NATURE -> onOpenVisits()
            OmniSearchCategory.AIRPORTS -> onOpenFlights?.invoke()
            OmniSearchCategory.ALL -> Unit
        }
    }

    val countriesByName = remember(countryProgress) { collectionCountriesByName(countryProgress?.countries.orEmpty()) }
    var collectionScores by remember(accountNamespace, placeCatalogue) {
        mutableStateOf<Map<String, io.tripventory.shared.api.SightScore>>(emptyMap())
    }
    // Collection scores must also hydrate after direct navigation to a cold catalogue.
    // The existing serialized on-demand loader reuses an available snapshot and
    // publishes only verified replacements, without depending on the Map tab.
    LaunchedEffect(accountNamespace, placeCatalogue, active, detailsOpen) {
        if (active && detailsOpen && placeCatalogue != null) {
            withTimeoutOrNull(8_000L) { placeCatalogue.ensureAvailable() }
        }
    }
    val scoreSnapshotUpdates = placeCatalogue?.snapshotUpdates?.collectAsState()?.value
    LaunchedEffect(accountNamespace, placeCatalogue, active, detailsOpen, scoreSnapshotUpdates) {
        if (active && detailsOpen) cancellableRunCatching {
            collectionSightScores(placeCatalogue?.all().orEmpty())
        }.onSuccess { collectionScores = it }
    }
    val worldSetEntries = remember(countryProgress, activeCountries, projectedSights, projectedUnescoSights, airportSets, strings, collectionScores) {
        buildList<Pair<WorldSetSummary, (() -> Unit)?>> {
            countryProgress?.let { progress ->
                add(
                    WorldSetSummary(
                        id = "countries",
                        title = strings.text(UiTextWorld.EXPLORE_SET_COUNTRIES_TITLE),
                        subtitle = strings.text(UiTextWorld.EXPLORE_SET_COUNTRIES_SUBTITLE),
                        collected = progress.visitedCount,
                        total = activeCountries.size,
                        category = CollectibleCategory.LANDMARK,
                    ) to null
                )
            }
            if (projectedSights.isNotEmpty()) {
                val visitedSights = projectedSights.count(SightCatalogItemDto::visited)
                add(
                    WorldSetSummary(
                        id = "unesco-sights",
                        title = strings.text(UiTextEntity.SET_WORLD_ICONS),
                        subtitle = strings.text(UiTextWorld.EXPLORE_SET_SIGHTS_SUBTITLE),
                        collected = visitedSights,
                        total = projectedSights.size,
                        category = CollectibleCategory.LANDMARK,
                        accentTier = RarityTier.EPIC,
                        members = projectedSights.map { sight ->
                            WorldSetMemberPreview(
                                label = sight.name,
                                rank = sight.rank,
                                detail = sight.countryName,
                                countryName = sight.countryName,
                                visited = sight.visited,
                                entityId = sight.geoEntityId,
                                unescoKind = unescoKind(sight.unescoKind),
                                artKey = sight.illustrationAssetKey,
                                categoryCode = sight.categoryCode,
                                worldSetCodes = sight.worldSetCodes,
                                thumbnailCategoryCode = sight.thumbnailCategoryCode,
                                relatedUnescoKind = unescoKind(sight.relatedUnescoKind),
                                relatedUnescoRefs = sight.relatedUnescoRefs,
                                relatedUnescoLabels = sight.relatedUnescoLabels,
                                score = collectionScores[sight.geoEntityId],
                            )
                        },
                    ) to null
                )
            }
            if (projectedUnescoSights.isNotEmpty()) {
                add(
                    UnescoSetSummary.summary(
                        items = projectedUnescoSights,
                        title = strings.text(UiTextWorld.EXPLORE_SET_UNESCO_TITLE),
                        subtitle = strings.text(UiTextWorld.EXPLORE_SET_UNESCO_SUBTITLE),
                        countries = { strings.text(UiTextWorld.EXPLORE_SET_UNESCO_COUNTRIES, it) },
                        components = { strings.text(UiTextWorld.EXPLORE_SET_UNESCO_COMPONENTS, it) },
                        scores = collectionScores,
                    ) to null
                )
            }
            airportSets.forEach { setProgress ->
                val (titleKey, tier) = when (setProgress.set) {
                    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS to RarityTier.COMMON
                    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME to RarityTier.EPIC
                    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR to RarityTier.LEGENDARY
                    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED to RarityTier.MYTHIC
                    AirportWorldSet.CROWN_JEWELS -> UiTextAviation.SET_CROWN_JEWELS to RarityTier.EPIC
                }
                val visitedIds = setProgress.visited.mapTo(HashSet()) { it.geoEntityId }
                add(
                    WorldSetSummary(
                        id = "airports-${setProgress.set.name.lowercase()}",
                        title = strings.text(titleKey),
                        subtitle = listOfNotNull(crownCatalogueNotice(setProgress, strings),
                            strings.text(UiTextWorld.OVERVIEW_AIRPORT_HISTORY_INCOMPLETE)
                                .takeIf { setProgress.crownCoverage != null && !setProgress.historyKnown })
                            .joinToString(" ").ifBlank { null },
                        collected = setProgress.done,
                        total = setProgress.total,
                        progressPartial = setProgress.crownProgressPartial,
                        category = CollectibleCategory.TRANSPORT_HUB,
                        accentTier = tier,
                        members = setProgress.members.map { airport ->
                            WorldSetMemberPreview(
                                label = "${airport.iataCode} · ${airport.name}",
                                detail = listOfNotNull(airport.cityName, airport.countryName).joinToString(", ").ifBlank { null },
                                visited = airport.geoEntityId in visitedIds,
                                entityId = airport.geoEntityId,
                                entityType = "AIRPORT",
                            )
                        },
                    ) to null
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("explore-hub")
            .pointerInput(accountNamespace, focusSegment, active) {
                if (!active || focusSegment !in setOf("countries", "collections")) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        // A user's scroll or press owns their position. Observe, never consume.
                        if (event.type == PointerEventType.Scroll || event.type == PointerEventType.Press) {
                            anchorInterrupted = true
                        }
                    }
                }
            },
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        val countryNames = remember(sights, unescoSights) {
            (sights + unescoSights).mapNotNull { item -> item.countryName?.let { item.geoEntityId to it } }.toMap()
        }
        LastMemberShelf(
            rows = lastMembers.orEmpty(),
            onOpen = onOpenEntity,
            countryNames = countryNames,
            onShowOnMap = onShowHuntOnMap,
        )
        if (active && onOpenEntity != null) {
            // An empty/failed completed One Away read is just as settled as a populated one.
            Box(Modifier.fillMaxWidth().then(
                if (lastMembers != null) Modifier.testTag("overview-disclosure-shelf-ready") else Modifier
            )) {
                ExperienceWowCalendar(api, accountNamespace, allSights, collectionScores, onOpenEntity)
            }
        }

        OverviewDisclosureButton(
            label = strings.text(UiTextWorld.OVERVIEW_PLACES_AND_SETS),
            expanded = showSets,
            tag = "overview-sets",
            onClick = { focusManager.clearFocus(force = true); showSets = !showSets },
        )
        if (showSets) {
            if (active) {
                OmniSearchBar(
                    query = query,
                    onQueryChange = { query = it },
                    selectedCategory = selectedCategory,
                    onCategorySelected = {
                        selectedCategory = it
                        if (it != OmniSearchCategory.UNESCO_NATURE) selectedUnescoKinds = emptySet()
                    },
                    results = searchResults,
                    searching = searchingRemote,
                    onResultClick = ::handleResultClick,
                    unescoCounts = unescoCounts,
                    selectedUnescoKinds = selectedUnescoKinds,
                    onUnescoKindsSelected = { selectedUnescoKinds = it },
                    remainingUnescoResults = (matchingUnescoCount - unescoLimit).coerceAtLeast(0),
                    onShowMoreUnesco = { unescoLimit += OmniSearchEngine.MAX_LOCAL_PER_CATEGORY },
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_WORLD_SETS_TITLE),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("explore-world-collections-title"),
                )

                val setsFailure = setsError
                val setsOffline = setsFailure != null && setsFailure !is ApiCallException
                val setsUserError = remember(setsFailure, strings) {
                    setsFailure?.let { userFacingError(it, strings.text(UiText.GENERIC_ERROR)) }
                }
                val setsState = resolveScreenState(
                    count = worldSetEntries.size.takeIf { setsSettled || it > 0 },
                    loading = !setsSettled,
                    error = setsUserError.takeUnless { setsOffline },
                    offline = setsOffline,
                )
                when (setsState) {
                    ScreenStateKind.CONTENT -> {
                        if (setsOffline) OfflineOrStaleNotice(offline = true, lastUpdated = null)
                        else setsUserError?.let { RetryState(error = it, onRetry = { setsReload++ }) }
                    }
                    ScreenStateKind.LOADING -> LoadingState(tag = "explore-sets-loading")
                    ScreenStateKind.ERROR -> setsUserError?.let { RetryState(error = it, onRetry = { setsReload++ }) }
                    ScreenStateKind.OFFLINE -> {
                        OfflineOrStaleNotice(offline = true, lastUpdated = null)
                        EmptyState(unknown = true)
                        setsUserError?.let { RetryState(error = it, onRetry = { setsReload++ }) }
                    }
                    ScreenStateKind.EMPTY, ScreenStateKind.UNKNOWN ->
                        EmptyState(unknown = setsState == ScreenStateKind.UNKNOWN)
                }

                if (!unescoFresh) {
                    val lastUpdated = unescoCache?.fetchedAt?.substringBefore('T')
                    if (unescoCache != null && lastUpdated != null) {
                        OfflineOrStaleNotice(offline = unescoError != null && unescoError !is ApiCallException, lastUpdated = lastUpdated)
                    }
                    if (unescoLoading && unescoCache == null) LoadingState(tag = "explore-unesco-loading")
                    unescoError?.let { error ->
                        RetryState(
                            error = userFacingError(error, strings.text(UiTextWorld.EXPLORE_SET_UNESCO_TITLE) + ": " + strings.text(UiText.GENERIC_ERROR)),
                            onRetry = { setsReload++ },
                            modifier = Modifier.testTag("explore-unesco-retry"),
                        )
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth >= 640.dp) 2 else 1
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        val featured = worldSetEntries.filter { it.first.id == "unesco-heritage" || it.first.id == "unesco-sights" }
                        featured.forEach { (summary, action) ->
                            key(summary.id) {
                                val code = featuredSetCode(summary.id)
                                WorldSetCard(
                                    summary = summary,
                                    expanded = summary.id in expandedWorldSets,
                                    onExpandedChange = { setWorldSetExpanded(summary.id, it) },
                                    collectionId = code?.let { systemIds[it] },
                                    onAction = action,
                                    onOpenMember = onOpenEntity,
                                    countriesByName = countriesByName,
                                    onBrowseSystemSet = code?.let { setCode -> { filter -> onBrowseSystemSet(setCode, filter) } },
                                    onBrowseUnesco = if (summary.id == "unesco-heritage") {
                                        { kind ->
                                            focusManager.clearFocus(force = true)
                                            onBrowseUnesco(kind)
                                        }
                                    } else null,
                                    personalInterests = if (summary.id == "unesco-sights") personalInterests else emptySet(),
                                    preferredCurrency = if (summary.id == "unesco-sights") preferredCurrency else null,
                                    onTogglePersonalInterest = if (summary.id == "unesco-sights") { preset ->
                                        personalInterests = toggleExperienceInterest(personalInterests, preset, null, exploreStore)
                                    } else null,
                                    api = api,
                                    evidenceReloadKey = setsReload + countryPrefsVersion,
                                    evidenceReturnMemory = evidenceReturnMemory,
                                    onOpenEvidenceTarget = onOpenEvidenceTarget,
                                    returnRoute = io.tripventory.shared.domain.AppRoute.Explore("collections"),
                                )
                            }
                        }
                        worldSetEntries.filterNot { it in featured }.chunked(columns).forEach { pair ->
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                pair.forEach { (summary, action) ->
                                    key(summary.id) {
                                        WorldSetCard(
                                            summary = summary,
                                            expanded = summary.id in expandedWorldSets,
                                            onExpandedChange = { setWorldSetExpanded(summary.id, it) },
                                            onAction = action,
                                            onOpenMember = onOpenEntity,
                                            countriesByName = countriesByName,
                                            modifier = Modifier.weight(1f),
                                            api = api,
                                            evidenceReloadKey = setsReload + countryPrefsVersion,
                                            evidenceReturnMemory = evidenceReturnMemory,
                                            onOpenEvidenceTarget = onOpenEvidenceTarget,
                                            returnRoute = io.tripventory.shared.domain.AppRoute.Explore("collections"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_RARITY_TITLE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (selectedRarities.isNotEmpty()) {
                        TextButton(
                            onClick = { selectedRarities = emptySet() },
                            modifier = Modifier.testTag("explore-rarity-clear"),
                        ) {
                            Text(strings.text(UiTextWorld.EXPLORE_RARITY_CLEAR), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                RarityFilterBar(
                    tallies = rarityTallies,
                    selected = selectedRarities,
                    onToggle = { tier -> selectedRarities = selectedRarities.toggled(tier) },
                    testTagPrefix = "explore-rarity-filter",
                )
                if (selectedRarities.isNotEmpty()) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_RARITY_RESULTS, rarityBrowseItems.size),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp).testTag("explore-rarity-results-count"),
                    )
                    if (rarityBrowseItems.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OmniSearchResultList(rarityBrowseItems, ::handleResultClick)
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth().then(
                if (active && focusSegment == "collections" && anchorSettled) Modifier.testTag("explore-collections-anchor-settled") else Modifier
            )) {
                ExploreSectionHeader(strings.text(UiText.COLLECTIONS), "explore-section-collections", collectionsInView)
            }
            CollectionsCard(
                api = api,
                accountNamespace = accountNamespace,
                active = active,
                placeCatalogue = placeCatalogue,
                onOpenEntity = onOpenEntity,
                showHeading = false,
                countriesByName = countriesByName,
                sightScores = collectionScores,
                canBrowseSystemSet = canBrowseSystemSet,
                onBrowseSystemSet = onBrowseSystemSet,
                onSystemCollections = { systemIds = it },
                onLayoutSettled = { personalCollectionsReady = it },
                representedSystemCodes = buildSet {
                    if (sights.isNotEmpty()) add("WORLD_ICONS_250")
                    if (unescoSights.isNotEmpty()) add("WORLD_UNESCO")
                },
                evidenceReturnMemory = evidenceReturnMemory,
                onOpenEvidenceTarget = onOpenEvidenceTarget,
            )

        }
        OverviewDisclosureButton(
            label = strings.text(UiTextWorld.OVERVIEW_COUNTRY_LOG_DISCLOSURE),
            expanded = showCountries,
            tag = "overview-countries",
            onClick = { focusManager.clearFocus(force = true); showCountries = !showCountries },
        )
        if (showCountries) {
            ExploreSectionHeader(strings.text(UiTextWorld.COUNTRY_LOG), "explore-section-countries", countriesInView)
            androidx.compose.material3.OutlinedButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    onCountryMemories()
                },
                modifier = Modifier.fillMaxWidth().testTag("country-memories-open")
            ) { Text(strings.text(io.tripventory.compose.UiTextCountryHistory.TAB)) }
            var airportLayerOn by remember(accountNamespace) { mutableStateOf(false) }
            var airportMarkedKeys by remember(accountNamespace) { mutableStateOf(emptySet<String>()) }
            AirportContactsShelf(
                api = api,
                accountNamespace = accountNamespace,
                active = active,
                countryPrefsVersion = countryPrefsVersion,
                countries = countryProgress?.countries.orEmpty(),
                layerOn = airportLayerOn,
                onLayerChange = { airportLayerOn = it },
                onMarkedKeys = { airportMarkedKeys = it },
                onOpenFlight = onOpenFlight,
            )
            WorldCountriesCard(
                api = api,
                offlineOutbox = offlineOutbox,
                accountNamespace = accountNamespace,
                countryPrefsVersion = countryPrefsVersion,
                onOpenRoadTrips = onOpenRoadTrips,
                onOpenFlights = onOpenFlights,
                onOpenFlight = onOpenFlight,
                active = active,
                airportContactKeys = airportMarkedKeys,
            ) { refreshOfflineQueue() }
        }
    }
}

@Composable
private fun OverviewDisclosureButton(
    label: String,
    expanded: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current.density
    val development = platformIsDevEnvironment()
    val layoutEvidence = if (development) {
        DisposableEffect(tag) {
            onDispose { platformRecordOverviewDisclosureLayout(tag, 0.0, 0.0, 0.0, 0.0) }
        }
        Modifier.onGloballyPositioned { coordinates ->
            if (coordinates.isAttached) {
                val point = coordinates.positionInWindow()
                platformRecordOverviewDisclosureLayout(tag,
                    (point.x / density).toDouble(), (point.y / density).toDouble(),
                    (coordinates.size.width / density).toDouble(), (coordinates.size.height / density).toDouble())
            }
        }
    } else Modifier
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag(tag).then(layoutEvidence),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Icon(
                imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = null,
            )
        }
    }
}

@Composable
private fun ExploreSectionHeader(title: String, tag: String, inView: BringIntoViewRequester) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(inView).testTag(tag),
    )
}

internal fun featuredSetCode(id: String): String? = when (id) {
    "unesco-sights" -> "WORLD_ICONS_250"
    "unesco-heritage" -> "WORLD_UNESCO"
    else -> null
}
