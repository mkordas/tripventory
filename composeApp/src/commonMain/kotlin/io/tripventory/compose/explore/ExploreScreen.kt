package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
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
import io.tripventory.compose.VisitHistoryCard
import io.tripventory.compose.WorldCountriesCard
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.OfflineOrStaleNotice
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.resolveScreenState
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.searchPlaceDtos
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.loadVisitedAirportIds
import io.tripventory.compose.rarity.RarityFilterBar
import io.tripventory.compose.rarity.toggled
import io.tripventory.shared.api.LastMemberDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportWorldSet
import io.tripventory.shared.offline.airports.AirportWorldSets
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlin.time.Clock
import io.tripventory.shared.explore.UnescoKind

internal enum class ExploreSection(val routeSegment: String?) {
    DISCOVER(null),
    VISITS("visits");

    companion object {
        /** `countries` and `collections` are now hub sections, so those legacy links open the hub. */
        fun fromSegment(segment: String?): ExploreSection =
            entries.firstOrNull { it.routeSegment == segment } ?: DISCOVER
    }
}

@Composable
internal fun ExploreScreen(
    api: TravelDataApi,
    airportCatalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    offlineOutbox: OfflineOutbox,
    accountNamespace: String = "local",
    countryPrefsVersion: Int = 0,
    onOpenRoadTrips: (() -> Unit)? = null,
    onOpenFlights: (() -> Unit)? = null,
    onOpenFlight: ((String) -> Unit)? = null,
    /** Route segment: `visits` opens the Visits tab; `countries`, `collections` and null open the Explore hub. */
    section: String? = null,
    onSectionChanged: ((String?) -> Unit)? = null,
    /** Opens the Collectible Entity Card (`#/explore/<id>`) for a search result; null keeps the older per-category jumps. */
    onOpenEntity: ((String) -> Unit)? = null,
    onSearchEntity: ((String) -> Unit)? = onOpenEntity,
    quickCapture: Boolean = false,
    onQuickCaptureHandled: () -> Unit = {},
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue? = null,
    refreshOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val routedSection = ExploreSection.fromSegment(section)
    var selectedSection by remember(accountNamespace) { mutableStateOf(routedSection) }
    var openedSections by remember(accountNamespace) { mutableStateOf(setOf(ExploreSection.DISCOVER, routedSection)) }
    LaunchedEffect(routedSection) {
        if (selectedSection != routedSection) {
            openedSections = openedSections + routedSection
            selectedSection = routedSection
        }
    }

    fun selectSection(target: ExploreSection) {
        openedSections = openedSections + target
        selectedSection = target
        onSectionChanged?.invoke(target.routeSegment)
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        PrimaryScrollableTabRow(
            selectedTabIndex = selectedSection.ordinal,
            containerColor = MaterialTheme.colorScheme.background,
            edgePadding = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            ExploreSection.entries.forEach { tab ->
                Tab(
                    selected = selectedSection == tab,
                    onClick = { selectSection(tab) },
                    modifier = Modifier.testTag("explore-tab-${tab.name.lowercase()}"),
                    text = {
                        Text(
                            when (tab) {
                                ExploreSection.DISCOVER -> strings.text(UiText.NAV_EXPLORE)
                                ExploreSection.VISITS -> strings.text(UiTextWorld.VISIT_HISTORY)
                            },
                            maxLines = 1
                        )
                    }
                )
            }
        }

        val sections = ExploreSection.entries.filter { it in openedSections }
        // Keep opened tabs composed so drafts and in-flight work survive switching; place only the active tab.
        Layout(content = {
            sections.forEach { tab ->
                key(accountNamespace, tab) {
                    Box {
                        when (tab) {
                            ExploreSection.DISCOVER -> ExploreHubContent(
                                api = api,
                                airportCatalogue = airportCatalogue,
                                placeCatalogue = placeCatalogue,
                                readCache = readCache,
                                offlineOutbox = offlineOutbox,
                                accountNamespace = accountNamespace,
                                countryPrefsVersion = countryPrefsVersion,
                                active = tab == selectedSection,
                                focusSegment = section,
                                onOpenVisits = { selectSection(ExploreSection.VISITS) },
                                onOpenRoadTrips = onOpenRoadTrips,
                                onOpenFlights = onOpenFlights,
                                onOpenFlight = onOpenFlight,
                                onOpenEntity = onOpenEntity,
                                onSearchEntity = onSearchEntity,
                                quickCapture = quickCapture && tab == selectedSection,
                                onQuickCaptureHandled = onQuickCaptureHandled,
                                refreshOfflineQueue = refreshOfflineQueue
                            )
                            ExploreSection.VISITS -> VisitHistoryCard(
                                api = api,
                                offlineOutbox = offlineOutbox,
                                accountNamespace = accountNamespace,
                                active = tab == selectedSection,
                                placeCatalogue = placeCatalogue,
                                refreshOfflineQueue = refreshOfflineQueue
                            )
                        }
                    }
                }
            }
        }) { measurables, constraints ->
            val placeable = measurables[sections.indexOf(selectedSection)].measure(constraints)
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
    }
}

@Composable
private fun ExploreHubContent(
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
    onOpenRoadTrips: (() -> Unit)?,
    onOpenFlights: (() -> Unit)?,
    onOpenFlight: ((String) -> Unit)?,
    onOpenEntity: ((String) -> Unit)? = null,
    onSearchEntity: ((String) -> Unit)? = onOpenEntity,
    quickCapture: Boolean = false,
    onQuickCaptureHandled: () -> Unit = {},
    refreshOfflineQueue: suspend () -> Unit
) {
    val strings = LocalUiStrings.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val countriesInView = remember { BringIntoViewRequester() }
    val collectionsInView = remember { BringIntoViewRequester() }
    val searchInView = remember { BringIntoViewRequester() }
    val captureSearchFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(focusSegment, active) {
        if (!active) return@LaunchedEffect
        delay(300) // let the sections below compose before scrolling to them
        when (focusSegment) {
            "countries" -> countriesInView.bringIntoView()
            "collections" -> collectionsInView.bringIntoView()
        }
    }
    var query by remember(accountNamespace) { mutableStateOf("") }
    var selectedCategory by remember(accountNamespace) { mutableStateOf(OmniSearchCategory.ALL) }
    var selectedRarities by remember(accountNamespace) { mutableStateOf<Set<RarityTier>>(emptySet()) }
    var selectedUnescoKinds by remember(accountNamespace) { mutableStateOf<Set<io.tripventory.shared.explore.UnescoKind>>(emptySet()) }
    var remotePlaces by remember(accountNamespace) { mutableStateOf(emptyList<PlaceDto>()) }
    var searchingRemote by remember(accountNamespace) { mutableStateOf(false) }
    LaunchedEffect(quickCapture, active) {
        if (quickCapture && active) {
            query = ""
            selectedCategory = OmniSearchCategory.ALL
            selectedRarities = emptySet()
            selectedUnescoKinds = emptySet()
            androidx.compose.runtime.withFrameNanos { }
            searchInView.bringIntoView()
            captureSearchFocus.requestFocus()
            onQuickCaptureHandled()
        }
    }

    var countryProgress by remember(accountNamespace) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()))
    }
    var sights by remember(accountNamespace) {
        mutableStateOf(
            readCache.load(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer())).orEmpty()
        )
    }
    val unescoLanguage = strings.language.code
    var unescoCache by remember(accountNamespace, unescoLanguage) {
        mutableStateOf(readCache.load(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer())
            ?.takeIf { it.isUsableFor(unescoLanguage) })
    }
    val unescoSights = unescoCache?.items.orEmpty()
    var unescoLoading by remember(accountNamespace, unescoLanguage) { mutableStateOf(true) }
    var unescoFresh by remember(accountNamespace, unescoLanguage) { mutableStateOf(false) }
    var unescoError by remember(accountNamespace, unescoLanguage) { mutableStateOf<Throwable?>(null) }
    var airports by remember(accountNamespace) { mutableStateOf(emptyList<AirportSnapshotEntryDto>()) }
    var visitedAirportIds by remember(accountNamespace) { mutableStateOf(emptySet<String>()) }
    // World-set load state (TV-401): settled once both requests finished; the last failure is kept for the shared state UI.
    var setsSettled by remember(accountNamespace) { mutableStateOf(false) }
    var setsError by remember(accountNamespace) { mutableStateOf<Throwable?>(null) }
    var setsReload by remember(accountNamespace) { mutableStateOf(0) }
    var lastMembers by remember(accountNamespace) { mutableStateOf(emptyList<LastMemberDto>()) }
    val exploreStore = remember(accountNamespace, api, readCache, offlineOutbox) {
        ExploreStateStore(accountNamespace, api, readCache, offlineOutbox)
    }
    val exploreSnapshot by exploreStore.snapshot.collectAsState()
    LaunchedEffect(exploreStore, active, setsReload, countryPrefsVersion) {
        if (active) {
            exploreStore.loadCached()
            exploreStore.refresh()
        }
    }

    LaunchedEffect(api, airportCatalogue, accountNamespace, countryPrefsVersion, active, setsReload) {
        if (!active) return@LaunchedEffect
        setsSettled = false
        setsError = null
        val loadedAirports = runCatching { airportCatalogue.all() }.getOrDefault(emptyList())
        airports = loadedAirports
        visitedAirportIds = runCatching { loadVisitedAirportIds(loadedAirports, readCache, offlineOutbox) }.getOrDefault(emptySet())

        cancellableRunCatching { api.countriesProgress() }.onSuccess { progress ->
            countryProgress = progress
            readCache.save(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer(), progress)
        }.onFailure { setsError = it }
        cancellableRunCatching { api.listTopSights() }.onSuccess { list ->
            val sorted = list.sortedBy(SightCatalogItemDto::rank)
            sights = sorted
            readCache.save(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(SightCatalogItemDto.serializer()), sorted)
        }.onFailure { setsError = it }
        setsSettled = true
    }

    // Separate effect: the "one away" shelf is optional and never blocks or fails the world sets (TV-335).
    LaunchedEffect(api, accountNamespace, active, setsReload, countryPrefsVersion) {
        if (!active) return@LaunchedEffect
        // Never present a stale recommendation as current while evidence is refreshed.
        lastMembers = emptyList()
        cancellableRunCatching { api.lastMembers() }.onSuccess { lastMembers = it }.onFailure { lastMembers = emptyList() }
    }

    // Separate effect: the large UNESCO list must never delay the other sets.
    LaunchedEffect(api, accountNamespace, unescoLanguage, active, setsReload) {
        if (!active) return@LaunchedEffect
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

    LaunchedEffect(query, selectedCategory, selectedUnescoKinds, api, placeCatalogue, accountNamespace) {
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
    val mapSights = remember(query, selectedCategory, selectedRarities, selectedUnescoKinds, allSights) {
        if (selectedCategory == OmniSearchCategory.ALL || selectedCategory == OmniSearchCategory.UNESCO_NATURE) {
            OmniSearchEngine.matchingSights(query, allSights, selectedUnescoKinds, selectedRarities)
        } else emptyList()
    }
    val unescoCounts = remember(unescoSights, query, selectedRarities) {
        if (unescoSights.none { unescoKind(it.unescoKind) != null }) emptyMap()
        else {
            val counts = OmniSearchEngine.matchingSights(query, unescoSights, emptySet(), selectedRarities)
                .mapNotNull { unescoKind(it.unescoKind) }.groupingBy { it }.eachCount()
            io.tripventory.shared.explore.UnescoKind.entries.associateWith { counts[it] ?: 0 }
        }
    }
    var unescoLimit by remember(accountNamespace, query, selectedUnescoKinds, selectedRarities) {
        mutableStateOf(OmniSearchEngine.MAX_LOCAL_PER_CATEGORY)
    }
    val matchingUnescoCount = remember(query, selectedUnescoKinds, selectedRarities, allSights) {
        if (selectedUnescoKinds.isEmpty()) 0
        else OmniSearchEngine.matchingSights(query, allSights, selectedUnescoKinds, selectedRarities).size
    }
    val searchResults = remember(query, selectedCategory, selectedRarities, selectedUnescoKinds, unescoLimit, activeCountries, allSights, airports, visitedAirportIds, remotePlaces) {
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

    val airportSets = remember(airports, visitedAirportIds) {
        AirportWorldSets.progress(airports, visitedAirportIds).filter { it.total > 0 }
    }

    fun handleResultClick(item: OmniSearchResult) {
        if (onSearchEntity != null && item.id.length == 36 && item.id.count { it == '-' } == 4) {
            // Drop focus first: removing a focused search field mid-navigation makes Compose throw 'layouts are not part of the same hierarchy'.
            focusManager.clearFocus(force = true)
            onSearchEntity(item.id)
            return
        }
        when (item.category) {
            OmniSearchCategory.COUNTRIES -> scope.launch { countriesInView.bringIntoView() }
            OmniSearchCategory.CITIES, OmniSearchCategory.UNESCO_NATURE -> onOpenVisits()
            OmniSearchCategory.AIRPORTS -> onOpenFlights?.invoke()
            OmniSearchCategory.ALL -> Unit
        }
    }

    fun browseUnesco(kind: UnescoKind?) {
        focusManager.clearFocus(force = true)
        query = ""
        selectedCategory = OmniSearchCategory.UNESCO_NATURE
        selectedRarities = emptySet()
        selectedUnescoKinds = kind?.let { setOf(it) } ?: UnescoKind.entries.toSet()
        scope.launch { searchInView.bringIntoView() }
    }

    val countriesByName = remember(countryProgress) { collectionCountriesByName(countryProgress?.countries.orEmpty()) }
    val worldSetEntries = remember(countryProgress, activeCountries, projectedSights, projectedUnescoSights, airportSets, strings) {
        buildList<Pair<WorldSetSummary, (() -> Unit)?>> {
            countryProgress?.let { progress ->
                add(
                    WorldSetSummary(
                        id = "countries",
                        title = strings.text(UiTextWorld.EXPLORE_SET_COUNTRIES_TITLE),
                        subtitle = strings.text(UiTextWorld.EXPLORE_SET_COUNTRIES_SUBTITLE),
                        collected = progress.visitedCount,
                        total = activeCountries.size,
                        category = CollectibleCategory.LANDMARK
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
                                relatedUnescoLabels = sight.relatedUnescoLabels
                            )
                        }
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
                        components = { strings.text(UiTextWorld.EXPLORE_SET_UNESCO_COMPONENTS, it) }
                    ) to null
                )
            }
            airportSets.forEach { setProgress ->
                val (titleKey, tier) = when (setProgress.set) {
                    AirportWorldSet.MEGA_HUBS -> UiTextAviation.SET_MEGA_HUBS to RarityTier.COMMON
                    AirportWorldSet.EXTREME_APPROACHES_STOL -> UiTextAviation.SET_EXTREME to RarityTier.EPIC
                    AirportWorldSet.POLAR_RUNWAYS -> UiTextAviation.SET_POLAR to RarityTier.LEGENDARY
                    AirportWorldSet.VAULTED_LEGENDS -> UiTextAviation.SET_VAULTED to RarityTier.MYTHIC
                }
                val visitedIds = setProgress.visited.mapTo(HashSet()) { it.geoEntityId }
                add(
                    WorldSetSummary(
                        id = "airports-${setProgress.set.name.lowercase()}",
                        title = strings.text(titleKey),
                        collected = setProgress.done,
                        total = setProgress.total,
                        category = CollectibleCategory.TRANSPORT_HUB,
                        accentTier = tier,
                        members = setProgress.members.map { airport ->
                            WorldSetMemberPreview(
                                label = "${airport.iataCode} · ${airport.name}",
                                detail = listOfNotNull(airport.cityName, airport.countryName).joinToString(", ").ifBlank { null },
                                visited = airport.geoEntityId in visitedIds,
                                entityId = airport.geoEntityId,
                                entityType = "AIRPORT"
                            )
                        }
                    ) to null
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().testTag("explore-hub"),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        OmniSearchBar(
            modifier = Modifier.bringIntoViewRequester(searchInView),
            searchFocus = captureSearchFocus,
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
            onShowMoreUnesco = { unescoLimit += OmniSearchEngine.MAX_LOCAL_PER_CATEGORY }
        )

        val mapContent: @Composable (Modifier) -> Unit = { modifier ->
            if (onOpenEntity != null) {
                ExploreSightMap(
                    sights = mapSights,
                    snapshot = exploreSnapshot,
                    query = query,
                    title = strings.text(UiTextWorld.COUNTRY_MAP),
                    onOpen = { id ->
                        focusManager.clearFocus(force = true)
                        onOpenEntity(id)
                    },
                    modifier = modifier,
                )
            }
        }
        val rarityContent: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.text(UiTextWorld.EXPLORE_RARITY_TITLE),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    if (selectedRarities.isNotEmpty()) {
                        TextButton(
                            onClick = { selectedRarities = emptySet() },
                            modifier = Modifier.testTag("explore-rarity-clear")
                        ) {
                            Text(strings.text(UiTextWorld.EXPLORE_RARITY_CLEAR), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                RarityFilterBar(
                    tallies = rarityTallies,
                    selected = selectedRarities,
                    onToggle = { tier -> selectedRarities = selectedRarities.toggled(tier) },
                    testTagPrefix = "explore-rarity-filter"
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 840.dp && onOpenEntity != null && mapSights.any { it.latitude != null && it.longitude != null }) {
                // Preserve the geographic overview aspect ratio without letting the map
                // consume the entire desktop viewport. Filters remain visible alongside it.
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top) {
                    Box(Modifier.weight(1.7f)) { mapContent(Modifier.fillMaxWidth()) }
                    Box(Modifier.weight(1f)) { rarityContent() }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    mapContent(Modifier.fillMaxWidth())
                    rarityContent()
                }
            }
        }
        if (selectedRarities.isNotEmpty() && selectedUnescoKinds.isEmpty() && query.trim().length < OmniSearchEngine.MIN_QUERY_LENGTH) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = strings.text(UiTextWorld.EXPLORE_RARITY_RESULTS, rarityBrowseItems.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp).testTag("explore-rarity-results-count")
                )
                if (rarityBrowseItems.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OmniSearchResultList(rarityBrowseItems, ::handleResultClick)
                    }
                }
            }
        }

        if (query.isBlank() && selectedRarities.isEmpty() && selectedCategory == OmniSearchCategory.ALL) {
            val countryNames = remember(sights, unescoSights) {
                (sights + unescoSights).mapNotNull { item -> item.countryName?.let { item.geoEntityId to it } }.toMap()
            }
            LastMemberShelf(rows = lastMembers, onOpen = onOpenEntity, countryNames = countryNames)
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = strings.text(UiTextWorld.EXPLORE_WORLD_SETS_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.testTag("explore-world-collections-title")
            )

            val setsFailure = setsError
            // Offline means a transport failure (no API answer). A server 5xx/429 is a real error, not "you are offline".
            val setsOffline = setsFailure != null && setsFailure !is ApiCallException
            val setsUserError = remember(setsFailure, strings) {
                setsFailure?.let { userFacingError(it, strings.text(UiText.GENERIC_ERROR)) }
            }
            // A known zero is shown as empty only when loaded and not failed; offline or failed sets never read as zero (TV-391).
            val setsState = resolveScreenState(
                count = worldSetEntries.size.takeIf { setsSettled || it > 0 },
                loading = !setsSettled,
                error = setsUserError.takeUnless { setsOffline },
                offline = setsOffline,
            )
            when (setsState) {
                ScreenStateKind.CONTENT -> {
                    // Saved or partial sets stay visible; a failure or offline state is announced above them with a way to recover.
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
                        modifier = Modifier.testTag("explore-unesco-retry")
                    )
                }
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val columns = if (maxWidth >= 640.dp) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Same composition/order at every width, including when a device rotates.
                    val featured = worldSetEntries.filter { it.first.id == "unesco-heritage" || it.first.id == "unesco-sights" }
                    featured.forEach { (summary, action) ->
                        key(summary.id) {
                            WorldSetCard(summary = summary, onAction = action, onOpenMember = onOpenEntity, countriesByName = countriesByName,
                                onBrowseUnesco = if (summary.id == "unesco-heritage") ::browseUnesco else null)
                        }
                    }
                    worldSetEntries.filterNot { it in featured }.chunked(columns).forEach { pair ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.Top) {
                            pair.forEach { (summary, action) ->
                                key(summary.id) {
                                    WorldSetCard(summary = summary, onAction = action, onOpenMember = onOpenEntity, countriesByName = countriesByName,
                                        modifier = Modifier.weight(1f))
                                }
                            }
                            // A lone card fills the row; never leave an empty half-column.
                        }
                    }
                }
            }
        }

        ExploreSectionHeader(strings.text(UiText.COLLECTIONS), "explore-section-collections", collectionsInView)
        CollectionsCard(api = api, accountNamespace = accountNamespace, active = active, placeCatalogue = placeCatalogue,
            onOpenEntity = onOpenEntity, showHeading = false, countriesByName = countriesByName, representedSystemCodes = buildSet {
                if (sights.isNotEmpty()) add("WORLD_ICONS_250")
                if (unescoSights.isNotEmpty()) add("WORLD_UNESCO")
            })

        ExploreSectionHeader(strings.text(UiTextWorld.COUNTRY_LOG), "explore-section-countries", countriesInView)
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
            onOpenFlight = onOpenFlight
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
            airportContactKeys = airportMarkedKeys
        ) { refreshOfflineQueue() }
    }
}

@Composable
private fun ExploreSectionHeader(title: String, tag: String, inView: BringIntoViewRequester) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(inView).testTag(tag)
    )
}
