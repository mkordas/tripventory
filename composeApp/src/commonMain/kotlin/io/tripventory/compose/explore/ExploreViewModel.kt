package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.explore.Counts
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreResult
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceRefreshResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max
import kotlin.time.Clock

/** Three draggable / selectable vertical stops for the phone Explore sheet (`EXPLORE_LIVING_ATLAS.md#explore-layout`). */
enum class ExploreSheetStop { PEEK, HALF, FULL }

/** Result of tapping a [MapNode] on the Explore map. */
internal sealed interface ExploreNodeTapOutcome {
    data class OpenEntity(val id: String) : ExploreNodeTapOutcome
    data class ShowOverlap(val cluster: MapNode.Cluster) : ExploreNodeTapOutcome
    data object ZoomedCluster : ExploreNodeTapOutcome
}

/** UI state owned by [ExploreViewModel], keeping map nodes, list items, and counters synchronized. */
internal data class ExploreUiState(
    val catalogue: ExploreCatalogue? = null,
    val catalogueLoading: Boolean = true,
    val catalogueFresh: Boolean = false,
    val catalogueOffline: Boolean = false,
    val catalogueError: Throwable? = null,
    val catalogueLoadedDate: String? = null,
    val query: ExploreQuery = ExploreQuery(),
    val zoom: Int = 1,
    val viewportResult: ExploreResult = ExploreResult(emptyList(), Counts(0, 0, 0)),
    val displayedIds: List<String> = emptyList(),
    val nodes: List<MapNode> = emptyList(),
    val selectedPlaceId: String? = null,
    val overlapCluster: MapNode.Cluster? = null,
    val sheetStop: ExploreSheetStop = ExploreSheetStop.HALF,
    val mapHidden: Boolean = false,
    val showUnmapped: Boolean = false,
    val unescoBarVisible: Boolean = false,
    val cityLayerVisible: Boolean = false,
    val cityLayerPoints: List<ExploreCityPoint> = emptyList(),
    val systemSetScope: String? = null,
    val systemSetMemberFilter: SetMemberFilter = SetMemberFilter.ALL,
    val stateSnapshot: ExploreStoreSnapshot = ExploreStoreSnapshot(accountNamespace = "local"),
    val visitedCountryKeys: Set<String> = emptySet(),
    val territoryOptions: AtlasTerritoryOptions = AtlasTerritoryOptions(),
) {
    val isGlobalListScope: Boolean get() = mapHidden
    val stateKnown: Boolean get() = stateSnapshot.serverRevision != null
    val activeUnmappedIds: List<String> get() = viewportResult.unmappedIds
    val hasActiveFilters: Boolean
        get() = query.filter.status != ExploreStatusFilter.ALL ||
            query.filter.unescoKinds.isNotEmpty() ||
            query.filter.categories.isNotEmpty() ||
            query.filter.rarities.isNotEmpty() ||
            query.filter.setCodes.isNotEmpty() ||
            query.filter.countryIso3.isNotEmpty() ||
            query.filter.continentCodes.isNotEmpty() ||
            !query.filter.queryText.isNullOrBlank()
}

/**
 * Single state owner for Explore (`TV-808`): holds map [camera], [ExploreQuery], selection,
 * validated [ExploreCatalogue], and synchronized [ExploreResult] / [MapNode] projections.
 */
internal class ExploreViewModel(val accountNamespace: String) {
    val camera: MapCameraState = MapCameraState(
        center = GeoPoint(15.0, 0.0),
        zoom = 1.0,
        preventRepeatedWorld = true,
    )

    private val catalogueMutex = Mutex()
    private val _uiState = MutableStateFlow(
        ExploreUiState(stateSnapshot = ExploreStoreSnapshot(accountNamespace = accountNamespace))
    )
    val uiState: StateFlow<ExploreUiState> = _uiState.asStateFlow()

    private var refreshAttempted: Boolean = false
    private var loadedLocale: String? = null
    private var hasUserCameraPosition: Boolean = false
    private var lastOverviewWidthDp: Float = 0f
    private var lastViewportSize: IntSize = IntSize.Zero
    private var preFilterCamera: Pair<GeoPoint, Double>? = null
    private var preFilterWasOverview: Boolean = false
    private var pendingFilterFit: Boolean = false

    /**
     * Loads ONLY validated [ExploreCatalogue] editions via [PlaceOfflineCatalogue.exploreCatalogue].
     * Retains any previously valid copy if a network refresh fails or delivers an invalid edition.
     */
    suspend fun loadCatalogue(
        placeCatalogue: PlaceOfflineCatalogue?,
        locale: String,
        forceRefresh: Boolean = false,
    ) {
        if (placeCatalogue == null || (forceRefresh && catalogueMutex.isLocked)) {
            if (placeCatalogue == null) {
                _uiState.value = _uiState.value.copy(
                    catalogueLoading = false,
                    catalogueOffline = false,
                )
            }
            return
        }
        catalogueMutex.withLock {
            val previous = _uiState.value.catalogue
            val localeChanged = loadedLocale != null && loadedLocale != locale
            val cached = cancellableRunCatching { placeCatalogue.exploreCatalogue(locale) }.getOrNull()
            if (cached != null) {
                loadedLocale = locale
                val today = Clock.System.now().toString().substringBefore('T')
                updateState {
                    copy(
                        catalogue = cached,
                        catalogueLoading = false,
                        catalogueError = null,
                        catalogueLoadedDate = catalogueLoadedDate ?: today,
                    )
                }
                applyInitialFilterFramingIfNeeded(cached)
            } else if (previous == null) {
                updateState { copy(catalogueLoading = true, catalogueOffline = false, catalogueError = null) }
            }

            if (!forceRefresh && !localeChanged && refreshAttempted && (_uiState.value.catalogue != null)) {
                return
            }

            val refreshResult = cancellableRunCatching { placeCatalogue.refresh() }
            refreshResult.onSuccess { outcome ->
                when (outcome) {
                    is PlaceRefreshResult.Updated -> {
                        val validated = cancellableRunCatching { placeCatalogue.exploreCatalogue(locale) }.getOrNull()
                        if (validated != null) {
                            refreshAttempted = true
                            loadedLocale = locale
                            val today = Clock.System.now().toString().substringBefore('T')
                            updateState {
                                copy(
                                    catalogue = validated,
                                    catalogueLoading = false,
                                    catalogueFresh = true,
                                    catalogueOffline = false,
                                    catalogueError = null,
                                    catalogueLoadedDate = today,
                                )
                            }
                            applyInitialFilterFramingIfNeeded(validated)
                        } else {
                            // Never replace a verified offline edition with an unvalidated copy.
                            updateState {
                                copy(
                                    catalogue = previous ?: cached,
                                    catalogueLoading = false,
                                    catalogueFresh = false,
                                    catalogueOffline = false,
                                    catalogueError = IllegalStateException("Incomplete Explore map edition"),
                                )
                            }
                        }
                    }
                    is PlaceRefreshResult.Unchanged -> {
                        val current = cancellableRunCatching { placeCatalogue.exploreCatalogue(locale) }.getOrNull() ?: cached
                        if (current != null) {
                            refreshAttempted = true
                            loadedLocale = locale
                            val today = Clock.System.now().toString().substringBefore('T')
                            updateState {
                                copy(
                                    catalogue = current,
                                    catalogueLoading = false,
                                    catalogueFresh = true,
                                    catalogueOffline = false,
                                    catalogueError = null,
                                    catalogueLoadedDate = catalogueLoadedDate ?: today,
                                )
                            }
                            applyInitialFilterFramingIfNeeded(current)
                        } else {
                            updateState {
                                copy(
                                    catalogue = previous,
                                    catalogueLoading = false,
                                    catalogueFresh = false,
                                    catalogueOffline = false,
                                    catalogueError = IllegalStateException("Incomplete Explore map edition"),
                                )
                            }
                        }
                    }
                    PlaceRefreshResult.QuotaExceeded -> {
                        updateState {
                            copy(
                                catalogue = cached ?: previous,
                                catalogueLoading = false,
                                catalogueFresh = false,
                                catalogueOffline = false,
                                catalogueError = IllegalStateException("Offline storage quota exceeded"),
                            )
                        }
                    }
                    is PlaceRefreshResult.Failed -> {
                        updateState {
                            copy(
                                catalogue = cached ?: previous,
                                catalogueLoading = false,
                                catalogueFresh = false,
                                catalogueOffline = true,
                                catalogueError = IllegalStateException(outcome.reason),
                            )
                        }
                    }
                }
            }.onFailure { err ->
                updateState {
                    copy(
                        catalogue = cached ?: previous,
                        catalogueLoading = false,
                        catalogueFresh = false,
                        catalogueOffline = true,
                        catalogueError = err,
                    )
                }
            }
        }
    }

    /** Updates the private Explore state snapshot (Been/Want/Go again/freshness) and recomputes counts. */
    fun updateExploreSnapshot(snapshot: ExploreStoreSnapshot) {
        val current = _uiState.value.stateSnapshot
        val emptyProjection = snapshot.state.footprintBeenIds.isEmpty() &&
            snapshot.state.evidencesByPlace.isEmpty() &&
            snapshot.state.wantEpisodesByPlace.isEmpty() &&
            snapshot.appliedPendingCount == 0 &&
            snapshot.heldBackCount == 0 &&
            snapshot.conflicts.isEmpty()
        if (current.accountNamespace == snapshot.accountNamespace &&
            current.serverRevision != null &&
            snapshot.serverRevision == null &&
            snapshot.freshness == ExploreFreshness.STALE_OFFLINE &&
            emptyProjection
        ) {
            return
        }
        updateState { copy(stateSnapshot = snapshot) }
    }

    /** Updates visited countries and territory overlay rules for the `ATLAS` basemap. */
    fun updateCountryProgress(progress: CountryProgressDto?) {
        if (progress == null) return
        val selection = CountryCategorySelection.fromProgress(progress)
        val visited = progress.countries
            .filter { it.visited && selection.isCounted(it) }
            .mapNotNullTo(HashSet()) { it.mapKey.takeIf(String::isNotBlank) }
        val options = AtlasTerritoryOptions(
            includeUkConstituents = selection.includeUkConstituents,
            isoExpandedGroups = selection.isoExpandedGroups,
            includeDisputedOverlays = selection.includeDisputedOverlays,
        )
        _uiState.value = _uiState.value.copy(
            visitedCountryKeys = visited,
            territoryOptions = options,
        )
    }

    /**
     * Initializes the viewport when the map measures for the first time or resizes while
     * still at overview zoom, preserving any user pan/zoom across detail navigation.
     */
    fun onViewportMeasured(widthDp: Float) {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        if (!hasUserCameraPosition) {
            resetSightOverview(camera)
            lastOverviewWidthDp = widthDp
            lastViewportSize = camera.viewportSize
            hasUserCameraPosition = true
            syncBoundsFromCamera()
            _uiState.value.catalogue?.let { applyInitialFilterFramingIfNeeded(it) }
        } else if (lastOverviewWidthDp > 0f && widthDp != lastOverviewWidthDp &&
            kotlin.math.abs(camera.zoom - camera.minimumZoom) < 1e-6
        ) {
            resetSightOverview(camera)
            lastOverviewWidthDp = widthDp
            lastViewportSize = camera.viewportSize
            syncBoundsFromCamera()
        } else if (camera.viewportSize != lastViewportSize || _uiState.value.query.bounds == null) {
            lastViewportSize = camera.viewportSize
            syncBoundsFromCamera()
        }
    }

    /** Recomputes synchronized list + map nodes when the map settles on a new viewport/zoom. */
    fun onMapSettled(bounds: GeoBounds, zoom: Int) {
        hasUserCameraPosition = true
        pendingFilterFit = false
        preFilterCamera = null
        preFilterWasOverview = false
        updateState {
            copy(
                query = query.copy(bounds = bounds),
                zoom = zoom,
            )
        }
    }

    /** Updates the text search query and fits the map to matching places when non-blank, restoring prior camera when cleared. */
    fun setQueryText(rawText: String) {
        val normalized = rawText.trim().ifEmpty { null }
        val previous = _uiState.value.query.filter.queryText
        if (normalized == previous) return
        if (previous == null && normalized != null) {
            preFilterCamera = camera.center to camera.zoom
            preFilterWasOverview = kotlin.math.abs(camera.zoom - camera.minimumZoom) < 1e-6
        }
        val nextFilter = _uiState.value.query.filter.copy(queryText = normalized)
        updateState {
            copy(
                query = query.copy(filter = nextFilter),
                overlapCluster = null,
                showUnmapped = false,
                sheetStop = if (normalized != null && sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else sheetStop,
            )
        }
        val index = _uiState.value.catalogue?.index
        if (normalized != null) {
            if (!_uiState.value.mapHidden && index != null && camera.viewportSize.width > 0 && camera.viewportSize.height > 0) {
                pendingFilterFit = false
                fitCameraToMatchingPlaces(index, nextFilter, _uiState.value.stateSnapshot.state)
            } else {
                pendingFilterFit = true
            }
        } else {
            pendingFilterFit = false
            if (previous != null) {
                val saved = preFilterCamera
                preFilterCamera = null
                val wasOverview = preFilterWasOverview
                preFilterWasOverview = false
                if (saved != null && !_uiState.value.mapHidden) {
                    if (wasOverview) {
                        resetSightOverview(camera)
                    } else {
                        camera.moveTo(saved.first, saved.second)
                    }
                    syncBoundsFromCamera()
                }
            }
        }
    }

    /**
     * Carries the Collections `Browse in Explore` UNESCO facet into the map/list view
     * without resetting any other active filter criteria.
     */
    fun applyUnescoBrowse(kind: UnescoKind?) {
        val selected = kind?.let { setOf(it) } ?: UnescoKind.entries.toSet()
        applyFilter({ copy(unescoKinds = selected) }) {
            copy(unescoBarVisible = true, sheetStop = if (sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else sheetStop)
        }
    }

    /** Toggles or clears the UNESCO facet bar filter without disturbing other filter criteria. */
    fun setUnescoKinds(kinds: Set<UnescoKind>) {
        applyFilter({ copy(unescoKinds = kinds) })
    }

    /** Selects one status facet without changing any other criteria. */
    fun setStatus(status: ExploreStatusFilter) {
        applyFilter({ copy(status = status) })
    }

    /** Toggles one physical category facet; multiple categories form a union. */
    fun toggleCategory(code: String) {
        toggleFacet(code.uppercase(), { categories }, { copy(categories = it) })
    }

    /** Toggles one rarity facet; multiple rarities form a union. */
    fun toggleRarity(tier: io.tripventory.shared.domain.RarityTier) {
        toggleFacet(tier, { rarities }, { copy(rarities = it) })
    }

    /** Toggles one curated set; multiple sets form a union and never duplicate a place. */
    fun toggleSet(code: String) {
        toggleFacet(code.uppercase(), { setCodes }, { copy(setCodes = it) })
    }

    /** Toggles one country facet; transboundary places can match more than one country. */
    fun toggleCountry(iso3: String) {
        toggleFacet(iso3.uppercase(), { countryIso3 }, { copy(countryIso3 = it) })
    }

    /** Toggles one backend-resolved continent facet. */
    fun toggleContinent(code: String) {
        toggleFacet(code.uppercase(), { continentCodes }, { copy(continentCodes = it) })
    }

    /** Changes the stable result order; distance uses the current map centre unless a richer origin is supplied. */
    fun setSort(sort: ExploreSort) {
        val origin = if (sort == ExploreSort.DISTANCE) {
            _uiState.value.query.origin ?: camera.center
        } else {
            _uiState.value.query.origin
        }
        updateState {
            copy(query = query.copy(sort = sort, origin = origin), overlapCluster = null)
        }
    }

    /**
     * Accepts a canonical system-set handoff from Collection Passport/TV-336 without accepting personal collection IDs.
     * The member filter is public and read-time; private visit state remains only in the account-scoped snapshot.
     */
    fun applySystemSetScope(setCode: String, memberFilter: SetMemberFilter = SetMemberFilter.ALL) {
        val code = setCode.trim().uppercase().takeIf(String::isNotEmpty) ?: return
        val status = when (memberFilter) {
            SetMemberFilter.ALL -> ExploreStatusFilter.ALL
            SetMemberFilter.COLLECTED -> ExploreStatusFilter.BEEN
            SetMemberFilter.MISSING -> ExploreStatusFilter.NOT_BEEN
        }
        applyFilter({ copy(setCodes = setOf(code), status = status) }) {
            copy(systemSetScope = code, systemSetMemberFilter = memberFilter)
        }
    }

    /** Clears every public filter and restores the camera saved before the first active filter. */
    fun clearFilters() {
        val saved = preFilterCamera
        val wasOverview = preFilterWasOverview
        preFilterCamera = null
        preFilterWasOverview = false
        pendingFilterFit = false
        updateState {
            copy(
                query = query.copy(filter = ExploreFilter()),
                systemSetScope = null,
                systemSetMemberFilter = SetMemberFilter.ALL,
                unescoBarVisible = false,
                overlapCluster = null,
                showUnmapped = false,
            )
        }
        if (saved != null && !_uiState.value.mapHidden) {
            if (wasOverview) resetSightOverview(camera) else camera.moveTo(saved.first, saved.second)
            syncBoundsFromCamera()
        }
    }

    /** Keeps the active filters and searches the full curated catalogue, including unmapped places. */
    fun searchEverywhere() {
        setMapHidden(true)
    }

    /** Loads only visible curated cities (capitals and Top Cities 250), independently of the attraction index. */
    suspend fun loadCityLayer(placeCatalogue: PlaceOfflineCatalogue?) {
        val rows = cancellableRunCatching { placeCatalogue?.all().orEmpty() }.getOrDefault(emptyList())
        val cities = rows.mapNotNull(::cityPoint).sortedWith(compareBy({ it.name }, { it.id }))
        updateState { copy(cityLayerPoints = cities) }
    }

    fun setCityLayerVisible(visible: Boolean) {
        updateState { copy(cityLayerVisible = visible) }
    }

    private fun <T> toggleFacet(
        value: T,
        current: ExploreFilter.() -> Set<T>,
        replace: ExploreFilter.(Set<T>) -> ExploreFilter,
    ) {
        val active = current(_uiState.value.query.filter)
        val next = if (value in active) active - value else active + value
        applyFilter(filterTransform = { replace(next) })
    }

    private fun applyFilter(
        filterTransform: ExploreFilter.() -> ExploreFilter,
        stateTransform: ExploreUiState.() -> ExploreUiState = { this },
    ) {
        val previousFilter = _uiState.value.query.filter
        val previousHadFilters = _uiState.value.hasActiveFilters
        if (!previousHadFilters) {
            preFilterCamera = camera.center to camera.zoom
            preFilterWasOverview = kotlin.math.abs(camera.zoom - camera.minimumZoom) < 1e-6
        }
        val nextFilter = previousFilter.filterTransform()
        updateState {
            stateTransform().copy(
                query = query.copy(filter = nextFilter),
                overlapCluster = null,
                showUnmapped = false,
                sheetStop = if (sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else sheetStop,
            )
        }
        val current = _uiState.value
        val catalogue = current.catalogue ?: return
        if (current.mapHidden) {
            pendingFilterFit = true
            return
        }
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) {
            pendingFilterFit = true
            return
        }
        pendingFilterFit = false
        if (current.viewportResult.mappedIds.isEmpty()) {
            fitCameraToMatchingPlaces(catalogue.index, nextFilter, current.stateSnapshot.state)
        }
    }

    private fun cityPoint(row: PlaceSnapshotEntryDto): ExploreCityPoint? {
        if (!row.isCuratedCity) return null
        val lat = row.latitude ?: return null
        val lon = row.longitude ?: return null
        val point = GeoPoint(lat, lon).takeIf { it.isValid } ?: return null
        return ExploreCityPoint(row.geoEntityId, row.name, point)
    }

    fun toggleUnescoBarVisible() {
        _uiState.value = _uiState.value.copy(unescoBarVisible = !_uiState.value.unescoBarVisible)
    }

    /** Computes per-kind UNESCO counts matching the current viewport/global scope and other active filters. */
    fun unescoKindCounts(): Map<UnescoKind, Int> {
        val current = _uiState.value
        val index = current.catalogue?.index ?: return emptyMap()
        val scopeBounds = if (current.isGlobalListScope) null else current.query.bounds
        val baseQuery = current.query.copy(
            bounds = scopeBounds,
            filter = current.query.filter.copy(unescoKinds = emptySet()),
        )
        val matches = index.query(baseQuery, current.stateSnapshot.state).ids
        val counts = HashMap<UnescoKind, Int>(3)
        for (id in matches) {
            val kind = index.findById(id)?.unescoKind ?: continue
            counts[kind] = (counts[kind] ?: 0) + 1
        }
        return UnescoKind.entries.associateWith { counts[it] ?: 0 }
    }

    /** Records [placeId] as selected without changing camera bounds, preserving selection on return. */
    fun selectPlace(placeId: String) {
        _uiState.value = _uiState.value.copy(selectedPlaceId = placeId, overlapCluster = null)
    }

    /** Selects a row in the synchronized list and centres the map on its visible anchor. */
    fun selectPlaceAndCenter(placeId: String) {
        val current = _uiState.value
        val index = current.catalogue?.index
        val anchor = index?.let { it.anchorFor(placeId, current.query.bounds) ?: it.anchorFor(placeId, null) }
        if (anchor != null && !current.mapHidden) {
            hasUserCameraPosition = true
            pendingFilterFit = false
            camera.moveTo(anchor, max(camera.zoom, 5.0))
            val bounds = camera.visibleBounds
            val zoom = camera.integerZoom
            updateState {
                copy(
                    selectedPlaceId = placeId,
                    overlapCluster = null,
                    sheetStop = if (sheetStop == ExploreSheetStop.FULL) ExploreSheetStop.HALF else sheetStop,
                    query = query.copy(bounds = bounds),
                    zoom = zoom,
                )
            }
        } else {
            _uiState.value = current.copy(selectedPlaceId = placeId, overlapCluster = null)
        }
    }

    /** Handles tapping a [MapNode] (selects a place, zooms a cluster, or opens an overlap spider list). */
    fun onMapNodeTapped(node: MapNode): ExploreNodeTapOutcome = when (node) {
        is MapNode.Place -> {
            _uiState.value = _uiState.value.copy(selectedPlaceId = node.id, overlapCluster = null)
            ExploreNodeTapOutcome.OpenEntity(node.id)
        }
        is MapNode.Cluster -> {
            if (node.isOverlap || camera.integerZoom >= MapCameraState.MAX_ZOOM.toInt()) {
                _uiState.value = _uiState.value.copy(
                    overlapCluster = node,
                    selectedPlaceId = node.topPlaceId,
                    sheetStop = if (_uiState.value.sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else _uiState.value.sheetStop,
                )
                ExploreNodeTapOutcome.ShowOverlap(node)
            } else {
                hasUserCameraPosition = true
                pendingFilterFit = false
                val previousZoom = camera.zoom
                camera.fit(node.bounds)
                if (camera.zoom <= previousZoom) {
                    camera.moveTo(GeoPoint(node.lat, node.lon), previousZoom + 1.0)
                }
                val bounds = camera.visibleBounds
                val zoom = camera.integerZoom
                updateState {
                    copy(
                        query = query.copy(bounds = bounds),
                        zoom = zoom,
                        overlapCluster = null,
                    )
                }
                ExploreNodeTapOutcome.ZoomedCluster
            }
        }
    }

    fun dismissOverlap() {
        _uiState.value = _uiState.value.copy(overlapCluster = null)
    }

    fun zoomIn() {
        hasUserCameraPosition = true
        pendingFilterFit = false
        preFilterCamera = null
        preFilterWasOverview = false
        camera.moveTo(camera.center, camera.zoom + 1.0)
        syncBoundsFromCamera()
    }

    fun zoomOut() {
        hasUserCameraPosition = true
        pendingFilterFit = false
        preFilterCamera = null
        preFilterWasOverview = false
        camera.moveTo(camera.center, camera.zoom - 1.0)
        syncBoundsFromCamera()
    }

    fun resetCamera() {
        hasUserCameraPosition = true
        pendingFilterFit = false
        preFilterCamera = null
        preFilterWasOverview = false
        val index = _uiState.value.catalogue?.index
        val filter = _uiState.value.query.filter
        val hasQuery = !filter.queryText.isNullOrBlank() || filter.unescoKinds.isNotEmpty()
        if (hasQuery && index != null) {
            fitCameraToMatchingPlaces(index, filter, _uiState.value.stateSnapshot.state)
        } else {
            resetSightOverview(camera)
            syncBoundsFromCamera()
        }
    }

    fun setSheetStop(stop: ExploreSheetStop) {
        updateState {
            copy(
                sheetStop = stop,
                overlapCluster = null,
            )
        }
    }

    fun setMapHidden(hidden: Boolean) {
        val returningToMap = _uiState.value.mapHidden && !hidden
        updateState {
            copy(
                mapHidden = hidden,
                sheetStop = if (!hidden && sheetStop == ExploreSheetStop.FULL) ExploreSheetStop.HALF else sheetStop,
                showUnmapped = if (hidden) false else showUnmapped,
                overlapCluster = null,
            )
        }
        if (returningToMap) {
            val current = _uiState.value
            val cat = current.catalogue
            if (cat != null) {
                val filter = current.query.filter
                if (!filter.queryText.isNullOrBlank() && current.viewportResult.mappedIds.isEmpty()) {
                    pendingFilterFit = true
                }
                applyInitialFilterFramingIfNeeded(cat)
            }
        }
    }

    fun setShowUnmapped(show: Boolean) {
        updateState {
            copy(
                showUnmapped = show,
                overlapCluster = null,
                sheetStop = if (show && sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else sheetStop,
            )
        }
    }

    fun anchorFor(placeId: String): GeoPoint? {
        val current = _uiState.value
        val index = current.catalogue?.index ?: return null
        return index.anchorFor(placeId, current.query.bounds) ?: index.anchorFor(placeId, null)
    }

    private fun syncBoundsFromCamera() {
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        val bounds = camera.visibleBounds
        val zoom = camera.integerZoom
        updateState {
            copy(
                query = query.copy(bounds = bounds),
                zoom = zoom,
                overlapCluster = null,
            )
        }
    }

    private fun applyInitialFilterFramingIfNeeded(catalogue: ExploreCatalogue) {
        val current = _uiState.value
        if (!pendingFilterFit || current.mapHidden || camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        val filter = current.query.filter
        if (!filter.queryText.isNullOrBlank()) {
            fitCameraToMatchingPlaces(catalogue.index, filter, current.stateSnapshot.state)
        } else if (filter.unescoKinds.isNotEmpty() && current.viewportResult.mappedIds.isEmpty()) {
            fitCameraToMatchingPlaces(catalogue.index, filter, current.stateSnapshot.state)
        }
        pendingFilterFit = false
    }

    private fun fitCameraToMatchingPlaces(index: ExploreIndex, filter: ExploreFilter, state: ExploreState) {
        val globalMatches = index.query(ExploreQuery(bounds = null, filter = filter, sort = _uiState.value.query.sort), state)
        val anchors = globalMatches.mappedIds.mapNotNull { id -> index.anchorFor(id, null) }
        if (anchors.isEmpty()) return
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        hasUserCameraPosition = true
        fitSightSearch(camera, anchors)
        syncBoundsFromCamera()
    }

    private inline fun updateState(transform: ExploreUiState.() -> ExploreUiState) {
        val next = _uiState.value.transform()
        _uiState.value = recompute(next)
    }

    private fun recompute(base: ExploreUiState): ExploreUiState {
        val index = base.catalogue?.index ?: return base
        val exploreState = base.stateSnapshot.state
        val scopeBounds = if (base.isGlobalListScope) null else base.query.bounds
        val scopedQuery = base.query.copy(bounds = scopeBounds)
        val viewportResult = index.query(scopedQuery, exploreState)
        val displayedIds = if (base.showUnmapped && !base.isGlobalListScope) {
            viewportResult.unmappedIds
        } else {
            viewportResult.ids
        }
        val nodes = if (!base.mapHidden) {
            index.nodes(base.query.copy(bounds = base.query.bounds), exploreState, base.zoom)
        } else {
            emptyList()
        }
        val validOverlap = base.overlapCluster?.let { existing ->
            nodes.filterIsInstance<MapNode.Cluster>().firstOrNull { it.key == existing.key }
        }
        return base.copy(
            viewportResult = viewportResult,
            displayedIds = displayedIds,
            nodes = nodes,
            overlapCluster = validOverlap,
        )
    }
}

/**
 * Account-scoped in-memory holder preserving [ExploreViewModel] camera, query, and selection
 * across navigation between `#/explore` and `#/explore/<entityId>` while wiping on account switch.
 */
internal object ExploreViewModelStore {
    private var active: ExploreViewModel? = null

    fun getOrCreate(accountNamespace: String): ExploreViewModel {
        val current = active
        if (current != null && current.accountNamespace == accountNamespace) {
            return current
        }
        return ExploreViewModel(accountNamespace).also { active = it }
    }

    fun clear() {
        active = null
    }
}
