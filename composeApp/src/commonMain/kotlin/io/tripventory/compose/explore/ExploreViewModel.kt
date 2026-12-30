package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntSize
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.cancellableRunCatching
import kotlinx.coroutines.withTimeoutOrNull
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.explore.Counts
import io.tripventory.shared.explore.ExploreAreaLink
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExploreLinkCodec
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreResult
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.HistoricalExploreProjection
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.datetime.LocalDate
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceRefreshResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.max
import kotlin.time.Clock
import kotlin.math.floor
import kotlin.math.pow

/** Three draggable / selectable vertical stops for the phone Explore sheet (`EXPLORE_LIVING_ATLAS.md#explore-layout`). */
enum class ExploreSheetStop { PEEK, HALF, FULL }

/** Result of tapping a [MapNode] on the Explore map. */
internal sealed interface ExploreNodeTapOutcome {
    data class ShowPreview(val id: String) : ExploreNodeTapOutcome
    data class ShowOverlap(val cluster: MapNode.Cluster) : ExploreNodeTapOutcome
    data object ZoomedCluster : ExploreNodeTapOutcome
}

internal enum class ExploreScoreShortcut(
    private val status: ExploreStatusFilter,
    private val minimum: Int?,
) {
    UNVISITED(ExploreStatusFilter.NOT_BEEN, 900),
    BEST_VISITED(ExploreStatusFilter.BEEN, null),
    HIDDEN_GEMS(ExploreStatusFilter.NOT_BEEN, null);

    val sort: ExploreSort
        get() = if (this == HIDDEN_GEMS) ExploreSort.RARITY else ExploreSort.SCORE

    fun applyTo(filter: ExploreFilter): ExploreFilter = filter.copy(
        status = status,
        minimumScoreHundredths = minimum,
        minimumScoreDimension = null,
        topScoreCount = null,
        rarities = if (this == HIDDEN_GEMS) {
            io.tripventory.shared.domain.RarityTier.entries.filterTo(mutableSetOf()) {
                it >= io.tripventory.shared.domain.RarityTier.RARE
            }
        } else filter.rarities,
    )
}

/** UI state owned by [ExploreViewModel], keeping map nodes, list items, and counters synchronized. */
internal data class ExploreUiState(
    val catalogue: ExploreCatalogue? = null,
    val catalogueLoading: Boolean = true,
    val catalogueFresh: Boolean = false,
    val catalogueOffline: Boolean = false,
    val catalogueError: Throwable? = null,
    val catalogueLoadedDate: String? = null,
    val dreamMapPreviousStatus: ExploreStatusFilter? = null,
    val query: ExploreQuery = ExploreQuery(),
    val zoom: Int = 1,
    val locationDerivedCenter: Boolean = false,
    val viewportResult: ExploreResult = ExploreResult(emptyList(), Counts(0, 0, 0)),
    val displayedIds: List<String> = emptyList(),
    val nodes: List<MapNode> = emptyList(),
    val selectedPlaceId: String? = null,
    val overlapCluster: MapNode.Cluster? = null,
    val sheetStop: ExploreSheetStop = ExploreSheetStop.HALF,
    val mapHidden: Boolean = false,
    val showAllPins: Boolean = true,
    val showUnmapped: Boolean = false,
    val canUndoFilterClear: Boolean = false,
    val unescoBarVisible: Boolean = false,
    val cityLayerVisible: Boolean = false,
    val cityLayerPoints: List<ExploreCityPoint> = emptyList(),
    val cityLayerVersion: String? = null,
    val densityVisible: Boolean = false,
    val airportLayerVisible: Boolean = false,
    val airportLayerPoints: List<ExploreAirportPoint> = emptyList(),
    val airportLayerVersion: Long? = null,
    val airportLayerLoading: Boolean = false,
    val airportLayerUnavailable: Boolean = false,
    val systemSetScope: String? = null,
    val systemSetMemberFilter: SetMemberFilter = SetMemberFilter.ALL,
    val stateSnapshot: ExploreStoreSnapshot = ExploreStoreSnapshot(accountNamespace = "local"),
    val countryNamesByIso3: Map<String, String> = emptyMap(),
    val territoryOptions: AtlasTerritoryOptions = AtlasTerritoryOptions(),
    val timeMachineActive: Boolean = false,
    val timeMachineYear: Int? = null,
    val historicalProjection: HistoricalExploreProjection? = null,
) {
    val discoveryOrder: Boolean
        get() = stateKnown && !hasActiveFilters && !mapHidden && !showUnmapped && query.sort == ExploreSort.PROMINENCE
    val visitedPinsOnly: Boolean get() = !showAllPins && !hasActiveFilters
    val isGlobalListScope: Boolean get() = mapHidden
    val dreamMapActive: Boolean get() = dreamMapPreviousStatus != null
    val effectiveExploreState: ExploreState
        get() = if (timeMachineActive && historicalProjection != null) historicalProjection.state else stateSnapshot.state
    val stateKnown: Boolean
        get() = stateSnapshot.serverRevision != null && !stateSnapshot.editionMismatch &&
            catalogue?.version?.let { it == stateSnapshot.catalogueEdition } == true
    val statusFilterPending: Boolean get() = query.filter.status != ExploreStatusFilter.ALL && !stateKnown
    val activeUnmappedIds: List<String> get() = viewportResult.unmappedIds
    val huntLensActive: Boolean get() = query.filter.ids.isNotEmpty()
    val hasActiveFilters: Boolean
        get() = query.filter.status != ExploreStatusFilter.ALL ||
            query.filter.unescoKinds.isNotEmpty() ||
            query.filter.categories.isNotEmpty() ||
            query.filter.rarities.isNotEmpty() ||
            query.filter.setCodes.isNotEmpty() ||
            query.filter.countryIso3.isNotEmpty() ||
            query.filter.continentCodes.isNotEmpty() ||
            query.filter.minimumScoreHundredths != null ||
            query.filter.topScoreCount != null ||
            query.filter.ids.isNotEmpty() ||
            !query.filter.queryText.isNullOrBlank() ||
            query.filter.bestInMonth != null ||
            query.filter.detourLevels.isNotEmpty() ||
            query.filter.stepFreeOnly ||
            query.filter.excludeHighCrowdRisk
}

/** Mask retained status-derived geometry until the current stamped projection reaches the view model. */
internal fun ExploreUiState.withVisibleExploreSnapshot(visible: ExploreStoreSnapshot): ExploreUiState {
    val old = stateSnapshot.privateReadStamp
    val current = visible.privateReadStamp
    val changed = old != null && (current == null || !old.currentFor(current, OfflineReadCache.KEY_EXPLORE_STATE))
    if (stateSnapshot == visible || (!changed && visible.freshness != ExploreFreshness.AUTHORIZATION_DENIED)) return this
    return copy(
        stateSnapshot = ExploreStoreSnapshot(accountNamespace = visible.accountNamespace,
            freshness = ExploreFreshness.AUTHORIZATION_DENIED, lastError = visible.lastError),
        displayedIds = emptyList(), nodes = emptyList(), overlapCluster = null, selectedPlaceId = null,
        viewportResult = ExploreResult(emptyList(), Counts(0, 0, 0)), historicalProjection = null,
    )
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
    private var catalogueConfirmationGeneration: Long = 0
    private var loadedLocale: String? = null
    private var hasUserCameraPosition: Boolean = false
    private var lastOverviewWidthDp: Float = 0f
    private var lastViewportSize: IntSize = IntSize.Zero
    private data class CameraBookmark(val center: GeoPoint, val zoom: Double, val wasOverview: Boolean)

    private data class ClearedFilters(
        val filter: ExploreFilter,
        val systemSetScope: String?,
        val unescoBarVisible: Boolean,
        val dreamMapPreviousStatus: ExploreStatusFilter?,
        val showUnmapped: Boolean,
        val camera: CameraBookmark,
        val preFilterCamera: CameraBookmark?,
        val preSearchCamera: CameraBookmark?,
        val pendingFilterFit: Boolean,
        val huntReturn: HuntLensReturn?,
    )

    private data class HuntLensReturn(
        val filter: ExploreFilter,
        val sheetStop: ExploreSheetStop,
        val camera: CameraBookmark,
        val mapHidden: Boolean,
        val showUnmapped: Boolean,
        val systemSetScope: String?,
        val systemSetMemberFilter: SetMemberFilter,
        val unescoBarVisible: Boolean,
        val dreamMapPreviousStatus: ExploreStatusFilter?,
        val preFilterCamera: CameraBookmark?,
        val preSearchCamera: CameraBookmark?,
        val pendingFilterFit: Boolean,
    )

    private var clearedFilters: ClearedFilters? = null
    private var huntLensReturn: HuntLensReturn? = null
    private var preFilterCamera: CameraBookmark? = null
    private var preSearchCamera: CameraBookmark? = null
    private var pendingFilterFit: Boolean = false
    private var canonicalCatalogue: ExploreCatalogue? = null
    private val editorialMutex = Mutex()
    private val _editorial = MutableStateFlow(EditorialSightLoad())
    val editorial = _editorial.asStateFlow()

    suspend fun loadEditorialSights(api: TravelDataApi, forceRefresh: Boolean = false) =
        loadEditorialSights(forceRefresh) { api.editorialSights() }

    internal suspend fun loadEditorialSights(
        forceRefresh: Boolean = false,
        fetch: suspend () -> List<EditorialSightDto>,
    ) {
        editorialMutex.withLock {
            if (!forceRefresh && _editorial.value.loaded) return
            _editorial.value = _editorial.value.copy(loading = true, failed = false)
            try {
                cancellableRunCatching { fetch() }.onSuccess { rows ->
                    val needsFraming = _uiState.value.displayedIds.isEmpty() &&
                        !_uiState.value.query.filter.queryText.isNullOrBlank()
                    _editorial.value = EditorialSightLoad(rows = rows, loaded = true)
                    canonicalCatalogue?.let { base -> updateState { copy(catalogue = base.withEditorialSights(rows)) } }
                    if (needsFraming && _uiState.value.catalogue != null) resetCamera()
                }.onFailure { _editorial.value = _editorial.value.copy(failed = true) }
            } finally {
                _editorial.value = _editorial.value.copy(loading = false)
            }
        }
    }

    private fun displayCatalogue(base: ExploreCatalogue): ExploreCatalogue {
        canonicalCatalogue = base
        return base.withEditorialSights(_editorial.value.rows)
    }
    private val canonicalAttractionSetCodes = setOf(
        "WORLD_ICONS_250", "WORLD_UNESCO", "TOP_1000_SIGHTS", "WORLD_ISLANDS",
        "WORLD_NATIONAL_PARKS", "WORLD_PEAKS_VOLCANOES", "WORLD_WATERFALLS_CAVES_DESERTS",
    )

    /**
     * Loads ONLY validated [ExploreCatalogue] editions via [PlaceOfflineCatalogue.exploreCatalogue].
     * Retains any previously valid copy if a network refresh fails or delivers an invalid edition.
     */
    suspend fun loadCatalogue(
        placeCatalogue: PlaceOfflineCatalogue?,
        locale: String,
        forceRefresh: Boolean = false,
        canRefresh: () -> Boolean = { !OfflineMode.disconnected.value },
    ) {
        if (placeCatalogue == null) {
            _uiState.value = _uiState.value.copy(
                catalogueLoading = false,
                catalogueOffline = false,
            )
            return
        }
        // Coalesce a duplicate forced refresh only after the current holder actually
        // confirms an edition. A cancelled holder must not consume a reconnect retry.
        val generationBeforeLock = catalogueConfirmationGeneration
        catalogueMutex.withLock {
            val previous = _uiState.value.catalogue
            val localeChanged = loadedLocale != null && loadedLocale != locale
            val cached = cancellableRunCatching { placeCatalogue.exploreCatalogue(locale) }.getOrNull()
            val sameEdition = cached != null && cached.version == previous?.version && !localeChanged
            if (!sameEdition) refreshAttempted = false
            if (cached != null) {
                loadedLocale = locale
                val display = displayCatalogue(cached)
                val today = Clock.System.now().toString().substringBefore('T')
                updateState {
                    copy(
                        catalogue = display,
                        catalogueLoading = false,
                        catalogueFresh = sameEdition && catalogueFresh,
                        catalogueError = null,
                        catalogueLoadedDate = catalogueLoadedDate ?: today,
                    )
                }
                applyInitialFilterFramingIfNeeded(display)
            } else if (previous == null) {
                updateState { copy(catalogueLoading = true, catalogueOffline = false, catalogueError = null) }
            }

            // Read the validated local edition even on a cold offline mount, but never start a
            // snapshot request while disconnected. Reconnect may retry the current edition.
            if (!canRefresh()) {
                refreshAttempted = false
                updateState { copy(catalogueLoading = false, catalogueFresh = false,
                    catalogueOffline = true, catalogueError = null) }
                return
            }
            val confirmedWhileWaiting = catalogueConfirmationGeneration != generationBeforeLock
            if ((!forceRefresh || confirmedWhileWaiting) && !localeChanged && refreshAttempted && (_uiState.value.catalogue != null)) {
                return
            }

            refreshAttempted = false
            val refreshResult = cancellableRunCatching { placeCatalogue.refresh() }
            refreshResult.onSuccess { outcome ->
                when (outcome) {
                    is PlaceRefreshResult.Updated -> {
                        val validated = cancellableRunCatching { placeCatalogue.exploreCatalogue(locale) }.getOrNull()
                        if (validated != null) {
                            val confirmed = validated.version == outcome.version
                            refreshAttempted = confirmed
                            if (confirmed) catalogueConfirmationGeneration++
                            loadedLocale = locale
                            val display = displayCatalogue(validated)
                            val today = Clock.System.now().toString().substringBefore('T')
                            updateState {
                                copy(
                                    catalogue = display,
                                    catalogueLoading = false,
                                    catalogueFresh = confirmed,
                                    catalogueOffline = false,
                                    catalogueError = if (confirmed) null else IllegalStateException("Explore edition changed during refresh"),
                                    catalogueLoadedDate = today,
                                )
                            }
                            applyInitialFilterFramingIfNeeded(display)
                        } else {
                            // Never replace a verified offline edition with an unvalidated copy.
                            updateState {
                                copy(
                                    catalogue = previous ?: cached?.withEditorialSights(_editorial.value.rows),
                                    catalogueLoading = false,
                                    catalogueFresh = false,
                                    catalogueOffline = false,
                                    catalogueError = IllegalStateException("Incomplete Explore map edition"),
                                )
                            }
                        }
                    }
                    is PlaceRefreshResult.Unchanged -> {
                        // Reuse only the edition confirmed by sync and still present in storage.
                        val storedVersion = cancellableRunCatching { placeCatalogue.storedVersion() }.getOrNull()
                        val current = cached?.takeIf { it.version == outcome.version && it.version == storedVersion }
                            ?: cancellableRunCatching { placeCatalogue.exploreCatalogue(locale) }.getOrNull()
                        val confirmed = current != null && current.version == outcome.version
                        if (current != null) {
                            val display = displayCatalogue(current)
                            refreshAttempted = confirmed
                            if (confirmed) catalogueConfirmationGeneration++
                            loadedLocale = locale
                            val today = Clock.System.now().toString().substringBefore('T')
                            updateState {
                                copy(
                                    catalogue = display,
                                    catalogueLoading = false,
                                    catalogueFresh = confirmed,
                                    catalogueOffline = false,
                                    catalogueError = if (confirmed) null else IllegalStateException("Explore edition changed during refresh"),
                                    catalogueLoadedDate = catalogueLoadedDate ?: today,
                                )
                            }
                            applyInitialFilterFramingIfNeeded(display)
                        } else {
                            refreshAttempted = false
                            updateState {
                                copy(
                                    catalogue = cached?.withEditorialSights(_editorial.value.rows) ?: previous,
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
                                catalogue = cached?.withEditorialSights(_editorial.value.rows) ?: previous,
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
                                catalogue = cached?.withEditorialSights(_editorial.value.rows) ?: previous,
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
                        catalogue = cached?.withEditorialSights(_editorial.value.rows) ?: previous,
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
        // A ViewModel is immutable-account scoped; a delayed previous account's response cannot hydrate it.
        if (snapshot.accountNamespace != accountNamespace) return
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
        _uiState.value.catalogue?.let { applyInitialFilterFramingIfNeeded(it) }
    }

    /** Updates visited countries and territory overlay rules for the `ATLAS` basemap. */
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
            if (_uiState.value.hasActiveFilters && preFilterCamera == null && pendingFilterFit) {
                preFilterCamera = cameraBookmark()
            }
            if (_uiState.value.query.filter.queryText != null && preSearchCamera == null && pendingFilterFit) {
                preSearchCamera = cameraBookmark()
            }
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
        _uiState.value.catalogue?.let { applyInitialFilterFramingIfNeeded(it) }
    }

    /** Recomputes synchronized list + map nodes when the map settles on a new viewport/zoom. */
    fun onMapSettled(bounds: GeoBounds, zoom: Int) {
        hasUserCameraPosition = true
        if (!_uiState.value.statusFilterPending && !_uiState.value.huntLensActive) pendingFilterFit = false
        updateState {
            copy(
                query = query.copy(bounds = bounds),
                zoom = zoom,
            )
        }
        // A newly re-mounted hunt map can settle at its old overview before the
        // deferred camera fit; its global result list is not viewport evidence.
        if (_uiState.value.huntLensActive && pendingFilterFit) {
            _uiState.value.catalogue?.let { applyInitialFilterFramingIfNeeded(it) }
        }
    }

    /** Updates the text search query and fits the map to matching places when non-blank, restoring prior camera when cleared. */
    fun setQueryText(rawText: String) {
        val normalized = rawText.trim().ifEmpty { null }
        if (normalized == _uiState.value.query.filter.queryText) return
        applyFilter(
            reframeText = normalized != null,
            restoreSearchCamera = normalized == null,
            filterTransform = { copy(queryText = normalized) },
        )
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
        applyFilter({ copy(status = status) }) { copy(dreamMapPreviousStatus = null) }
    }

    /** Opens a distinct lens on the Want projection and restores the previous status on exit. */
    fun toggleDreamMapLens() {
        val current = _uiState.value
        current.dreamMapPreviousStatus?.let { previous ->
            setStatus(previous)
            return
        }
        applyFilter(
            reframeText = true,
            filterTransform = { copy(status = ExploreStatusFilter.WANT) },
        ) {
            copy(
                dreamMapPreviousStatus = current.query.filter.status,
                mapHidden = false,
                showUnmapped = false,
                sheetStop = ExploreSheetStop.HALF,
            )
        }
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

    /** Filters to attractions confirmed at their best in [month] (`1..12`), or clears when `null`. */
    fun setBestInMonth(month: Int?) {
        require(month == null || month in 1..12)
        applyFilter({ copy(bestInMonth = month) })
    }

    /** Toggles the Worth a journey / Major detour filter (`WORLD_JOURNEY` + `MAJOR_DETOUR`). */
    fun toggleTopDetourWorthiness() {
        val target = setOf(
            io.tripventory.shared.api.DetourWorthiness.WORLD_JOURNEY,
            io.tripventory.shared.api.DetourWorthiness.MAJOR_DETOUR,
        )
        applyFilter({
            copy(detourLevels = if (detourLevels == target) emptySet() else target)
        })
    }

    /** Toggles filtering to attractions confirmed step-free (unknown records never match). */
    fun toggleStepFreeOnly() {
        applyFilter({ copy(stepFreeOnly = !stepFreeOnly) })
    }

    /** Toggles dropping attractions with a confirmed high crowd risk. */
    fun toggleExcludeHighCrowdRisk() {
        applyFilter({ copy(excludeHighCrowdRisk = !excludeHighCrowdRisk) })
    }

    /** Changes the stable result order; distance uses the current map centre unless a richer origin is supplied. */
    fun setSort(sort: ExploreSort) {
        if (sort != _uiState.value.query.sort && clearedFilters != null) {
            clearedFilters = null
            updateState { copy(canUndoFilterClear = false) }
        }
        val active = _uiState.value.query.filter
        if (active.minimumScoreHundredths != null && active.minimumScoreDimension != sort.scoreDimension) {
            applyFilter({ copy(minimumScoreDimension = sort.scoreDimension) })
        }
        updateState {
            copy(query = query.copy(sort = sort), overlapCluster = null)
        }
    }

    fun applyScoreShortcut(shortcut: ExploreScoreShortcut) {
        if (!_uiState.value.stateKnown) return
        applyFilter({ shortcut.applyTo(this) }) {
            copy(query = query.copy(sort = shortcut.sort))
        }
    }

    fun setMinimumScore(minimum: Int?) {
        val dimension = _uiState.value.query.sort.scoreDimension
        applyFilter({ copy(minimumScoreHundredths = minimum, minimumScoreDimension = dimension.takeIf { minimum != null }) })
    }

    fun setTopScoreCount(count: Int?) {
        if (count != null) {
            val available = _uiState.value.catalogue?.places?.count { it.publishedScore != null } ?: 0
            if (available < count) return
            setSort(ExploreSort.SCORE)
        }
        applyFilter({ copy(topScoreCount = count) })
    }

    /** The built-in attraction sets are known before the map has loaded its catalogue. */
    fun supportsSystemSetScope(code: String): Boolean =
        code.trim().uppercase() in canonicalAttractionSetCodes ||
            _uiState.value.catalogue?.places?.any { code.trim().uppercase() in it.setCodes } == true

    /**
     * Accepts a canonical system-set handoff from Collection Passport/TV-336 without accepting personal collection IDs.
     * The member filter is public and read-time; private visit state remains only in the account-scoped snapshot.
     */
    fun applySystemSetScope(setCode: String, memberFilter: SetMemberFilter = SetMemberFilter.ALL): Boolean {
        val code = setCode.trim().uppercase()
        if (!supportsSystemSetScope(code)) return false
        val status = when (memberFilter) {
            SetMemberFilter.ALL -> ExploreStatusFilter.ALL
            SetMemberFilter.COLLECTED -> ExploreStatusFilter.BEEN
            SetMemberFilter.MISSING -> ExploreStatusFilter.NOT_BEEN
        }
        applyFilter({ ExploreFilter(setCodes = setOf(code), status = status) }) {
            copy(systemSetScope = code, systemSetMemberFilter = memberFilter, unescoBarVisible = false, mapHidden = false)
        }
        return true
    }

    /** Sticky within this account's camera session, including private camera bookmarks and lens changes. */
    fun markLocationDerivedCenter() {
        _uiState.value = _uiState.value.copy(locationDerivedCenter = true)
    }

    /** Applies a validated public area link (`#/explore?lat=...&lon=...&z=...`), stripping any private state. */
    fun applyAreaLink(link: ExploreAreaLink) {
        val cleanFilter = ExploreLinkCodec.sanitizeFilter(link.filter)
        val cleanSort = ExploreLinkCodec.sanitizeSort(link.sort)
        huntLensReturn = null
        clearedFilters = null
        preFilterCamera = null
        preSearchCamera = null
        pendingFilterFit = false
        hasUserCameraPosition = true
        camera.moveTo(link.center, link.zoom)
        updateState {
            copy(
                query = ExploreQuery(
                    bounds = camera.visibleBounds,
                    filter = cleanFilter,
                    sort = cleanSort,
                ),
                zoom = camera.integerZoom,
                locationDerivedCenter = false,
                dreamMapPreviousStatus = null,
                systemSetScope = null,
                systemSetMemberFilter = SetMemberFilter.ALL,
                unescoBarVisible = cleanFilter.unescoKinds.isNotEmpty(),
                mapHidden = false,
                showUnmapped = false,
                selectedPlaceId = null,
                overlapCluster = null,
                canUndoFilterClear = false,
            )
        }
    }

    /** Applies a Stamp Album country scope to Map mode (TV-828 -> TV-810). */
    fun applyAlbumCountryScope(iso3: String, memberFilter: SetMemberFilter = SetMemberFilter.ALL) {
        val code = iso3.trim().uppercase()
        if (code.isEmpty()) return
        val status = when (memberFilter) {
            SetMemberFilter.ALL -> ExploreStatusFilter.ALL
            SetMemberFilter.COLLECTED -> ExploreStatusFilter.BEEN
            SetMemberFilter.MISSING -> ExploreStatusFilter.NOT_BEEN
        }
        applyFilter({ ExploreFilter(countryIso3 = setOf(code), status = status) }) {
            copy(systemSetScope = null, systemSetMemberFilter = SetMemberFilter.ALL, unescoBarVisible = false, mapHidden = false)
        }
    }

    /** Applies a Stamp Album continent scope to Map mode (TV-828 -> TV-810). */
    fun applyAlbumContinentScope(continentCode: String, memberFilter: SetMemberFilter = SetMemberFilter.ALL) {
        val code = continentCode.trim().uppercase()
        if (code.isEmpty()) return
        val status = when (memberFilter) {
            SetMemberFilter.ALL -> ExploreStatusFilter.ALL
            SetMemberFilter.COLLECTED -> ExploreStatusFilter.BEEN
            SetMemberFilter.MISSING -> ExploreStatusFilter.NOT_BEEN
        }
        applyFilter({ ExploreFilter(continentCodes = setOf(code), status = status) }) {
            copy(systemSetScope = null, systemSetMemberFilter = SetMemberFilter.ALL, unescoBarVisible = false, mapHidden = false)
        }
    }

    /** Opens the exact client-held hunt IDs without putting private IDs in the route or URL. */
    fun openHuntLens(ids: Set<String>) {
        val exactIds = ids.mapNotNull { id -> id.trim().takeIf(String::isNotEmpty) }.toSet()
        if (exactIds.isEmpty()) return
        val current = _uiState.value
        if (!current.huntLensActive || huntLensReturn == null) huntLensReturn = HuntLensReturn(
            filter = current.query.filter,
            sheetStop = current.sheetStop,
            camera = cameraBookmark(),
            mapHidden = current.mapHidden,
            showUnmapped = current.showUnmapped,
            systemSetScope = current.systemSetScope,
            systemSetMemberFilter = current.systemSetMemberFilter,
            unescoBarVisible = current.unescoBarVisible,
            dreamMapPreviousStatus = current.dreamMapPreviousStatus,
            preFilterCamera = preFilterCamera,
            preSearchCamera = preSearchCamera,
            pendingFilterFit = pendingFilterFit,
        )
        applyFilter({ ExploreFilter(ids = exactIds) }, reframeText = true) {
            copy(mapHidden = false, sheetStop = ExploreSheetStop.HALF, showUnmapped = false)
        }
    }

    /** Restores the exact filter, list mode and camera that preceded the hunt lens. */
    fun closeHuntLens(): String? {
        val previous = huntLensReturn ?: return null
        if (!_uiState.value.huntLensActive) return null
        huntLensReturn = null
        clearedFilters = null
        preFilterCamera = previous.preFilterCamera
        preSearchCamera = previous.preSearchCamera
        pendingFilterFit = previous.pendingFilterFit
        restoreCamera(previous.camera)
        updateState {
            copy(
                query = query.copy(filter = previous.filter, bounds = camera.visibleBounds),
                mapHidden = previous.mapHidden,
                sheetStop = previous.sheetStop,
                canUndoFilterClear = false,
                showUnmapped = previous.showUnmapped,
                systemSetScope = previous.systemSetScope,
                systemSetMemberFilter = previous.systemSetMemberFilter,
                unescoBarVisible = previous.unescoBarVisible,
                dreamMapPreviousStatus = previous.dreamMapPreviousStatus,
                overlapCluster = null,
            )
        }
        return previous.filter.queryText.orEmpty()
    }

    /** Clears active filters and remembers one previous filter state for an explicit undo. */
    fun clearFilters() {
        val current = _uiState.value
        if (!current.hasActiveFilters) return
        val cleared = ClearedFilters(
            current.query.filter, current.systemSetScope, current.unescoBarVisible,
            current.dreamMapPreviousStatus, current.showUnmapped, cameraBookmark(),
            preFilterCamera, preSearchCamera, pendingFilterFit,
            huntLensReturn.takeIf { current.huntLensActive },
        )
        huntLensReturn = null
        applyFilter({ ExploreFilter() }) {
            copy(systemSetScope = null, systemSetMemberFilter = SetMemberFilter.ALL, unescoBarVisible = false, canUndoFilterClear = true)
        }
        clearedFilters = cleared
    }

    /** Restores only filter-owned fields on the current catalogue/account; never replays old data. */
    fun undoFilterClear(): String? {
        val cleared = clearedFilters ?: return null
        clearedFilters = null
        // Undo reinstates the original hunt's Back destination along with its exact IDs.
        // A subsequent new filter invalidates ClearedFilters and cannot resurrect this state.
        huntLensReturn = cleared.huntReturn
        preFilterCamera = cleared.preFilterCamera
        preSearchCamera = cleared.preSearchCamera
        pendingFilterFit = cleared.pendingFilterFit
        camera.moveTo(cleared.camera.center, cleared.camera.zoom)
        updateState {
            copy(
                query = query.copy(filter = cleared.filter, bounds = camera.visibleBounds),
                zoom = camera.integerZoom,
                systemSetScope = cleared.systemSetScope,
                systemSetMemberFilter = when {
                    cleared.systemSetScope == null -> SetMemberFilter.ALL
                    cleared.filter.status == ExploreStatusFilter.BEEN -> SetMemberFilter.COLLECTED
                    cleared.filter.status == ExploreStatusFilter.NOT_BEEN -> SetMemberFilter.MISSING
                    else -> SetMemberFilter.ALL
                },
                unescoBarVisible = cleared.unescoBarVisible,
                dreamMapPreviousStatus = cleared.dreamMapPreviousStatus,
                showUnmapped = cleared.showUnmapped,
                overlapCluster = null,
                canUndoFilterClear = false,
            )
        }
        return cleared.filter.queryText.orEmpty()
    }

    /** Keeps the active filters and searches the full curated catalogue, including unmapped places. */
    fun searchEverywhere() {
        setMapHidden(true)
    }

    /** Loads only visible curated cities (capitals and Top Cities 250), independently of the attraction index. */
    suspend fun loadCityLayer(placeCatalogue: PlaceOfflineCatalogue?, forWindow: Boolean = false) {
        val current = _uiState.value
        val version = current.catalogue?.version ?: return
        if ((!current.cityLayerVisible && !forWindow) || current.cityLayerVersion == version) return
        val rows = cancellableRunCatching { placeCatalogue?.curatedCities(version) }.getOrNull() ?: return
        val cities = rows.mapNotNull(::cityPoint).sortedWith(compareBy({ it.name }, { it.id }))
        val latest = _uiState.value
        if (latest.catalogue?.version == version && (latest.cityLayerVisible || forWindow)) {
            _uiState.value = latest.copy(cityLayerPoints = cities, cityLayerVersion = version)
        }
    }

    fun setShowAllPins(show: Boolean) {
        updateState { copy(showAllPins = show, overlapCluster = null) }
    }

    fun setCityLayerVisible(visible: Boolean) {
        _uiState.value = _uiState.value.copy(cityLayerVisible = visible)
    }

    fun setDensityVisible(visible: Boolean) {
        _uiState.value = _uiState.value.copy(densityVisible = visible)
    }

    /** Loads only active IATA airports from the existing public catalogue; the layer never counts attractions. */
    suspend fun loadAirportLayer(catalogue: AirportOfflineCatalogue?) {
        val current = _uiState.value
        if (!current.airportLayerVisible) return
        if (catalogue == null) {
            _uiState.value = current.copy(airportLayerLoading = false, airportLayerUnavailable = true)
            return
        }
        val revision = catalogue.revision.value
        if (current.airportLayerVersion != null && current.airportLayerVersion >= revision) return
        _uiState.value = current.copy(airportLayerLoading = true, airportLayerUnavailable = false)
        // The global refresh deliberately starts in the background. An explicit
        // airport-layer request is a reason to refresh immediately if no copy
        // exists, rather than treating an unhydrated index as zero airports.
        if (cancellableRunCatching { catalogue.all() }.getOrNull().isNullOrEmpty()) {
            withTimeoutOrNull(90_000L) { cancellableRunCatching { catalogue.refresh() } }
        }
        val loadedRevision = catalogue.revision.value
        val rows = cancellableRunCatching { catalogue.all() }.getOrNull()
        val latest = _uiState.value
        if (!latest.airportLayerVisible || catalogue.revision.value != loadedRevision) return
        if (rows.isNullOrEmpty()) {
            _uiState.value = latest.copy(airportLayerLoading = false, airportLayerUnavailable = true)
        } else {
            _uiState.value = latest.copy(
                airportLayerPoints = commercialAirportPoints(rows),
                airportLayerVersion = loadedRevision,
                airportLayerLoading = false,
                airportLayerUnavailable = false,
            )
        }
    }

    fun setAirportLayerVisible(visible: Boolean) {
        val current = _uiState.value
        _uiState.value = current.copy(
            airportLayerVisible = visible,
            airportLayerLoading = visible && current.airportLayerVersion == null,
            airportLayerUnavailable = false,
        )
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
        reframeText: Boolean = false,
        restoreSearchCamera: Boolean = false,
        stateTransform: ExploreUiState.() -> ExploreUiState = { this },
    ) {
        val previous = _uiState.value
        val nextFilter = previous.query.filter.filterTransform()
        val invalidatesUndo = clearedFilters != null && nextFilter != previous.query.filter
        if (invalidatesUndo) clearedFilters = null
        val hasFilters = nextFilter != ExploreFilter()
        if (camera.viewportSize.width > 0 && camera.viewportSize.height > 0) {
            if (!previous.hasActiveFilters && hasFilters) preFilterCamera = cameraBookmark()
            if (previous.query.filter.queryText == null && nextFilter.queryText != null) {
                preSearchCamera = cameraBookmark()
            }
        }
        val searchBookmark = preSearchCamera.takeIf { restoreSearchCamera }
        if (nextFilter.queryText == null) preSearchCamera = null
        updateState {
            val next = stateTransform()
            val scope = next.systemSetScope?.takeIf {
                nextFilter.setCodes == setOf(it) && nextFilter.status in
                    setOf(ExploreStatusFilter.ALL, ExploreStatusFilter.BEEN, ExploreStatusFilter.NOT_BEEN)
            }
            next.copy(
                query = next.query.copy(filter = nextFilter),
                canUndoFilterClear = next.canUndoFilterClear && !invalidatesUndo,
                dreamMapPreviousStatus = next.dreamMapPreviousStatus.takeIf { nextFilter.status == ExploreStatusFilter.WANT },
                systemSetScope = scope,
                systemSetMemberFilter = when {
                    scope == null -> SetMemberFilter.ALL
                    nextFilter.status == ExploreStatusFilter.BEEN -> SetMemberFilter.COLLECTED
                    nextFilter.status == ExploreStatusFilter.NOT_BEEN -> SetMemberFilter.MISSING
                    else -> SetMemberFilter.ALL
                },
                overlapCluster = null,
                showUnmapped = false,
                sheetStop = if (hasFilters && next.sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else next.sheetStop,
            )
        }
        if (!hasFilters) {
            pendingFilterFit = false
            preFilterCamera?.let(::restoreCamera)
            preFilterCamera = null
            return
        }
        if (searchBookmark != null) {
            pendingFilterFit = false
            restoreCamera(searchBookmark)
            return
        }
        val current = _uiState.value
        val catalogue = current.catalogue
        if (catalogue == null || current.mapHidden || current.statusFilterPending || camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) {
            pendingFilterFit = true
            return
        }
        pendingFilterFit = false
        if (reframeText || current.viewportResult.mappedIds.isEmpty()) {
            fitCameraToMatchingPlaces(catalogue.index, nextFilter, current.effectiveExploreState)
        }
    }

    private fun cameraBookmark() = CameraBookmark(
        camera.center,
        camera.zoom,
        wasOverview = kotlin.math.abs(camera.zoom - camera.minimumZoom) < 1e-6,
    )

    private fun restoreCamera(bookmark: CameraBookmark) {
        if (bookmark.wasOverview) resetSightOverview(camera) else camera.moveTo(bookmark.center, bookmark.zoom)
        syncBoundsFromCamera()
    }

    private fun cityPoint(row: PlaceSnapshotEntryDto): ExploreCityPoint? {
        if (!row.isCuratedCity) return null
        val lat = row.latitude ?: return null
        val lon = row.longitude ?: return null
        val point = GeoPoint(lat, lon).takeIf { it.isValid } ?: return null
        return ExploreCityPoint(row.geoEntityId, row.name, point)
    }

    fun toggleUnescoBarVisible() {
        val visible = !_uiState.value.unescoBarVisible
        // A view change after Clear takes precedence without discarding the filter undo.
        clearedFilters = clearedFilters?.copy(unescoBarVisible = visible)
        _uiState.value = _uiState.value.copy(unescoBarVisible = visible)
    }

    /** Computes per-kind UNESCO counts matching the current viewport/global scope and other active filters. */
    fun unescoKindCounts(): Map<UnescoKind, Int> {
        val current = _uiState.value
        if (current.statusFilterPending) return emptyMap()
        val index = current.catalogue?.index ?: return emptyMap()
        val scopeBounds = if (current.isGlobalListScope) null else current.query.bounds
        val baseQuery = current.query.copy(
            bounds = scopeBounds,
            filter = current.query.filter.copy(unescoKinds = emptySet()),
        )
        val matches = index.query(baseQuery, current.effectiveExploreState).ids
        val counts = HashMap<UnescoKind, Int>(3)
        for (id in matches) {
            val kind = index.findById(id)?.unescoKind ?: continue
            counts[kind] = (counts[kind] ?: 0) + 1
        }
        return UnescoKind.entries.associateWith { counts[it] ?: 0 }
    }

    /** Selects or clears a place without moving the camera. */
    fun selectPlace(placeId: String?) {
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
            ExploreNodeTapOutcome.ShowPreview(node.id)
        }
        is MapNode.Cluster -> {
            if (node.isOverlap || camera.integerZoom >= MapCameraState.MAX_ZOOM.toInt()) {
                val nextPlaceId = nextOverlapSelection(node, _uiState.value.selectedPlaceId)
                _uiState.value = _uiState.value.copy(
                    overlapCluster = node,
                    selectedPlaceId = nextPlaceId,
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
        camera.moveTo(camera.center, camera.zoom + 1.0)
        syncBoundsFromCamera()
    }

    fun zoomOut() {
        hasUserCameraPosition = true
        pendingFilterFit = false
        camera.moveTo(camera.center, camera.zoom - 1.0)
        syncBoundsFromCamera()
    }

    fun resetCamera() {
        hasUserCameraPosition = true
        pendingFilterFit = false
        val index = _uiState.value.catalogue?.index
        val filter = _uiState.value.query.filter
        val fitted = _uiState.value.hasActiveFilters && index != null &&
            fitCameraToMatchingPlaces(index, filter, _uiState.value.effectiveExploreState)
        if (!fitted) {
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
                if (current.hasActiveFilters && current.viewportResult.mappedIds.isEmpty()) {
                    pendingFilterFit = true
                }
                applyInitialFilterFramingIfNeeded(cat)
            }
        }
    }

    fun setShowUnmapped(show: Boolean) {
        clearedFilters = clearedFilters?.copy(showUnmapped = show)
        updateState {
            copy(
                showUnmapped = show,
                overlapCluster = null,
                sheetStop = if (show && sheetStop == ExploreSheetStop.PEEK) ExploreSheetStop.HALF else sheetStop,
            )
        }
    }

    fun setTimeMachineActive(active: Boolean) {
        updateState {
            copy(
                timeMachineActive = active,
                timeMachineYear = if (active) timeMachineYear else null,
                overlapCluster = null,
            )
        }
    }

    fun setTimeMachineYear(year: Int?) {
        updateState {
            copy(
                timeMachineActive = if (year != null) true else timeMachineActive,
                timeMachineYear = year,
                overlapCluster = null,
            )
        }
    }

    fun openTimeMachineAt(year: Int?) {
        updateState {
            copy(
                timeMachineActive = true,
                timeMachineYear = year,
                mapHidden = false,
                overlapCluster = null,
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
        if (!pendingFilterFit || current.mapHidden || current.statusFilterPending || camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return
        val filter = current.query.filter
        if (current.huntLensActive || current.dreamMapActive || !filter.queryText.isNullOrBlank()) {
            fitCameraToMatchingPlaces(catalogue.index, filter, current.effectiveExploreState)
        } else if (current.hasActiveFilters && current.viewportResult.mappedIds.isEmpty()) {
            fitCameraToMatchingPlaces(catalogue.index, filter, current.effectiveExploreState)
        }
        pendingFilterFit = false
    }

    private fun fitCameraToMatchingPlaces(index: ExploreIndex, filter: ExploreFilter, state: ExploreState): Boolean {
        if (_uiState.value.statusFilterPending) return false
        val globalMatches = index.query(ExploreQuery(bounds = null, filter = filter), state)
        val anchors = globalMatches.mappedIds.mapNotNull { id -> index.anchorFor(id, null) }
        if (anchors.isEmpty()) return false
        if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) return false
        hasUserCameraPosition = true
        if (_uiState.value.huntLensActive && anchors.size == 1) {
            // The offline map has national contours, not detailed local streets.
            // For a single target keep its surrounding geography visible.
            camera.moveTo(anchors.single(), 3.0)
        } else {
            fitSightSearch(camera, anchors)
        }
        syncBoundsFromCamera()
        return true
    }

    private inline fun updateState(transform: ExploreUiState.() -> ExploreUiState) {
        val transformed = _uiState.value.transform()
        val next = if (transformed.cityLayerVersion != transformed.catalogue?.version) {
            transformed.copy(cityLayerPoints = emptyList(), cityLayerVersion = null)
        } else transformed
        val origin = camera.center.takeIf { next.query.sort == ExploreSort.DISTANCE }
        _uiState.value = recompute(next.copy(query = next.query.copy(origin = origin)))
    }

    private fun recompute(base: ExploreUiState): ExploreUiState {
        val previous = _uiState.value
        val cataloguePlaces = base.catalogue?.places
        val live = base.stateSnapshot.state
        val unchangedHistory = base.catalogue === previous.catalogue && live === previous.stateSnapshot.state
        val currentYear = base.timeMachineYear
        val validYear = when {
            currentYear == null || cataloguePlaces == null -> currentYear
            unchangedHistory && currentYear == previous.timeMachineYear -> currentYear
            else -> currentYear.takeIf { it in io.tripventory.shared.explore.ExploreStats.eraYears(cataloguePlaces, live) }
        }
        // Camera-only updates never invalidate an already validated historical projection.
        val historical = if (base.timeMachineActive && validYear != null) {
            previous.historicalProjection?.takeIf { unchangedHistory && validYear == previous.timeMachineYear }
                ?: live.projectAt(LocalDate(validYear, 12, 31))
        } else null
        val index = base.catalogue?.index ?: return base.copy(timeMachineYear = validYear, historicalProjection = historical)
        if (base.statusFilterPending) return base.copy(
            viewportResult = ExploreResult(emptyList(), Counts(0, 0, 0)),
            displayedIds = emptyList(), nodes = emptyList(), overlapCluster = null,
            timeMachineYear = validYear,
            historicalProjection = historical,
        )
        val exploreState = historical?.state ?: base.stateSnapshot.state
        // A hunt is an exact set rather than a viewport search; map nodes remain viewport-scoped.
        val scopeBounds = if (base.isGlobalListScope || base.huntLensActive) null else base.query.bounds
        val scopedQuery = base.query.copy(bounds = scopeBounds)
        val viewportResult = index.query(scopedQuery, exploreState)
        val displayedIds = when {
            base.huntLensActive && !base.isGlobalListScope -> viewportResult.mappedIds
            base.showUnmapped && !base.isGlobalListScope -> viewportResult.unmappedIds
            base.discoveryOrder -> {
                // Stable partition keeps catalogue rank within both sections, including repeat wishes.
                val (visited, undiscovered) = viewportResult.ids.partition { id ->
                    when (exploreState.inkStateOf(id)) {
                        InkState.INKED, InkState.GO_AGAIN -> true
                        else -> false
                    }
                }
                undiscovered + visited
            }
            else -> viewportResult.ids
        }
        // Quarter steps keep the groups steady through a slight pinch.
        val markerScale = 2.0.pow(floor((camera.zoom - base.zoom) * 4.0) / 4.0)
        // Filter before clustering so even a world-scale badge counts only visible pins.
        // The viewport list and its progress always include undiscovered places.
        val nodes = when {
            base.mapHidden || (base.visitedPinsOnly && !base.stateKnown) -> emptyList()
            base.visitedPinsOnly -> index.discoveryNodes(
                base.query.copy(filter = base.query.filter.copy(status = ExploreStatusFilter.BEEN)),
                exploreState, base.zoom, markerScale,
            )
            else -> index.discoveryNodes(base.query, exploreState, base.zoom, markerScale)
        }
        val validOverlap = base.overlapCluster?.let { existing ->
            nodes.filterIsInstance<MapNode.Cluster>().firstOrNull { it.key == existing.key }
        }
        // A refresh or a Been/Want action can change membership without changing the controls.
        // Panning alone must preserve selection, and must not run a global query.
        val membershipChanged = previous.statusFilterPending || base.query.filter != previous.query.filter ||
            base.catalogue !== previous.catalogue || exploreState != previous.effectiveExploreState ||
            historical != previous.historicalProjection
        val selected = base.selectedPlaceId?.takeIf { id ->
            !membershipChanged || id in viewportResult.ids ||
                id in index.query(scopedQuery.copy(bounds = null), exploreState).ids
        }
        return base.copy(
            selectedPlaceId = selected,
            viewportResult = viewportResult,
            displayedIds = displayedIds,
            nodes = nodes,
            overlapCluster = validOverlap,
            timeMachineYear = validYear,
            historicalProjection = historical,
        )
    }
}

internal fun nextOverlapSelection(cluster: MapNode.Cluster, currentPlaceId: String?): String {
    val members = cluster.memberIds
    if (members.isEmpty()) return cluster.topPlaceId
    val current = members.indexOfFirst { it == currentPlaceId }
    return if (current < 0) members.first() else members[(current + 1) % members.size]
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
