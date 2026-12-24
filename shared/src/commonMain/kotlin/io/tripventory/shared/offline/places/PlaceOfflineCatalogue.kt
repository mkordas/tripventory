package io.tripventory.shared.offline.places

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.explore.ExploreCatalogue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A validated edition with the reviewed profile bundle version that receipts must name. */
class AutoVisitCatalogue(val profileBundleVersion: String, val catalogue: ExploreCatalogue)

/**
 * Offline World Sets and core cities catalogue (TV-261).
 *
 * Nothing is read or parsed until the first query, so app startup is unaffected; loading from [PlaceLocalStore]
 * and building the prefix index run on [dispatcher], never on the main thread.
 *
 * City search ([searchCities]) is strictly for offline city picking (Trip stops and Check-Ins); non-curated
 * cities never carry a rarity tier or World Set membership (OD-11).
 */
class PlaceOfflineCatalogue(
    private val store: PlaceLocalStore,
    private val sync: PlaceCatalogSync,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val lock = Mutex()
    private var index: PlaceSearchIndex? = null
    private val _snapshotUpdates = MutableStateFlow(0)
    /** Invalidate visible projections only after a verified snapshot is replaced. */
    val snapshotUpdates = _snapshotUpdates.asStateFlow()


    /** Diacritic-insensitive prefix search across offline World Sets and core cities; empty without a verified copy. */
    suspend fun search(query: String, entityType: String? = null, limit: Int = 12): List<PlaceSnapshotEntryDto> =
        withContext(dispatcher) { index().search(query, entityType, limit) }

    /** Offline city search/pick only (Trip stops and Check-Ins); never a city stat (OD-11). */
    suspend fun searchCities(query: String, limit: Int = 12): List<PlaceSnapshotEntryDto> =
        search(query, entityType = "CITY", limit = limit)

    /** O(1) lookup by canonical `geoEntityId` (used for offline propagation parent lookups). */
    suspend fun findById(geoEntityId: String): PlaceSnapshotEntryDto? =
        withContext(dispatcher) { index().findById(geoEntityId) }

    /** Resolve canonical IDs against a single verified snapshot. */
    suspend fun findByIds(geoEntityIds: Set<String>): List<PlaceSnapshotEntryDto> =
        if (geoEntityIds.isEmpty()) emptyList()
        else withContext(dispatcher) {
            val snapshotIndex = index()
            geoEntityIds.mapNotNull(snapshotIndex::findById)
        }

    /** Map-ready edition, independently validated from legacy search rows. */
    suspend fun exploreCatalogue(locale: String, profileVersion: String? = null): ExploreCatalogue? =
        withContext(dispatcher) { store.load()?.let { ExploreCatalogue.from(it, locale, profileVersion = profileVersion) } }

    /**
     * The edition for on-device visit detection, qualified against the profile bundle named by the same snapshot.
     * Null without a verified copy or when the snapshot names no bundle, so nothing can be detected.
     */
    suspend fun autoVisitCatalogue(): AutoVisitCatalogue? = withContext(dispatcher) {
        val snapshot = store.load() ?: return@withContext null
        val bundle = snapshot.exploreEdition?.visitProfileVersion?.takeIf { it.isNotBlank() } ?: return@withContext null
        ExploreCatalogue.from(snapshot, locale = "en", profileVersion = bundle)?.let { AutoVisitCatalogue(bundle, it) }
    }

    /** Cheap version check after refresh; the label is not a substitute for snapshot validation. */
    suspend fun storedVersion(): String? = withContext(dispatcher) { store.storedVersion() }

    /** Curated city rows from the same verified snapshot as the map, without building the search index. */
    suspend fun curatedCities(expectedVersion: String): List<PlaceSnapshotEntryDto>? =
        withContext(dispatcher) {
            store.load()?.takeIf { it.version == expectedVersion }?.places?.filter { it.isCuratedCity }
        }

    /** Every place in the verified local copy (empty without one). */
    suspend fun all(): List<PlaceSnapshotEntryDto> =
        withContext(dispatcher) { index().all() }

    /** Curated World Set entities only (never includes non-curated search/pick cities, OD-11). */
    suspend fun worldSetEntities(setCode: String? = null): List<PlaceSnapshotEntryDto> =
        withContext(dispatcher) {
            index().all().filter { entry ->
                entry.worldSetCodes.isNotEmpty() && (setCode == null || setCode in entry.worldSetCodes)
            }
        }

    /** True when a verified local copy with at least one place exists. */
    suspend fun isAvailable(): Boolean =
        withContext(dispatcher) { index().size > 0 }

    /** Refreshes from the server; an updated copy invalidates the existing in-memory index. */
    suspend fun refresh(): PlaceRefreshResult = applyRefresh { sync.refresh() }

    /** On-demand readers need not wait for the startup background refresh on a cold cache. */
    suspend fun ensureAvailable(): PlaceRefreshResult = applyRefresh { sync.ensureAvailable() }

    private suspend fun applyRefresh(action: suspend () -> PlaceRefreshResult): PlaceRefreshResult = withContext(dispatcher) {
        action().also {
            if (it is PlaceRefreshResult.Updated) lock.withLock {
                index = null
                _snapshotUpdates.value++
            }
        }
    }

    private suspend fun index(): PlaceSearchIndex = lock.withLock {
        index ?: PlaceSearchIndex(store.load()?.places.orEmpty()).also { index = it }
    }
}
