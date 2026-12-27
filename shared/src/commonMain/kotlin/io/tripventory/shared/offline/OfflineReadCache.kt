package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.RegionalCollectionDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

interface OfflineCacheStorage {
    fun getStringOrNull(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
    /** Wait until previously accepted writes are persisted (IndexedDB queues them asynchronously). */
    suspend fun awaitPersistence() = Unit
}

class SettingsCacheStorage(private val settings: Settings = Settings()) : OfflineCacheStorage {
    override fun getStringOrNull(key: String): String? = settings.getStringOrNull(key)
    override fun putString(key: String, value: String) {
        settings.putString(key, value)
    }
    override fun remove(key: String) {
        settings.remove(key)
    }
}

/**
 * Account-partitioned local read cache backed by multiplatform [Settings].
 *
 * Keeps the user's last synced travel history, dashboard summary, flight statistics,
 * countries progress, curated sights, visits, collections, and transport activities
 * browsable offline across Android, iOS, JVM, and Web without leaking data across accounts.
 */
class OfflineReadCache(
    private val storage: OfflineCacheStorage = OfflineStorageProvider.cacheStorage(),
    private val namespace: String = "local",
    private val onSave: ((String, LocalWriteResult) -> Unit)? = null
) {
    constructor(
        settings: Settings,
        namespace: String = "local",
        onSave: ((String, LocalWriteResult) -> Unit)? = null
    ) : this(SettingsCacheStorage(settings), namespace, onSave)

    init {
        // A save the platform store rejected after it returned (Wasm IndexedDB) is reported against its own cache key.
        if (onSave != null) {
            OfflineStorageProvider.addDeferredFailureListener { storageKey, result ->
                val rest = storageKey.removePrefix("tripventory.store.cache.$namespace.")
                if (rest != storageKey) {
                    onSave.invoke(rest.removeSuffix(".manifest").replace(CHUNK_SUFFIX, ""), result)
                }
            }
        }
    }

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** Chunked store for one payload; keys include the account namespace, so accounts never share a copy. */
    private fun store(key: String) = ChunkedLocalStore(storage, "tripventory.store.cache.$namespace.$key")

    /** The pre-chunking single-entry key, read once for migration and then deleted. */
    private fun legacyStorageKey(key: String): String = "tripventory.cache.$namespace.$key"

    // A single, account-scoped last-read edition. Superseded requests cannot repopulate
    // the copy after a history change, a preference change, or account cleanup.
    suspend fun refreshRegionalCollection(
        code: String,
        fetch: suspend () -> RegionalCollectionDto,
    ): RegionalCollectionDto? {
        val request = Any()
        regionalReads.update { it + (namespace to request) }
        try {
            val result = fetch()
            currentCoroutineContext().ensureActive()
            return regionalPublication.withLock {
                if (regionalReads.value[namespace] !== request) return@withLock null
                require(result.code == code)
                if (result.state == "UNAVAILABLE" || result.edition == null) {
                    clearRegionalSnapshot()
                } else {
                    // Never persist owner-only navigation links.
                    val snapshot = result.copy(members = result.members.map { it.copy(evidence = emptyList()) })
                    save(KEY_REGIONAL_COLLECTION, RegionalCollectionDto.serializer(), snapshot)
                }
                // A synchronous history write or account cleanup can invalidate this request
                // even during manifest publication. Undo it before allowing another publisher.
                if (regionalReads.value[namespace] !== request) {
                    clearRegionalSnapshot()
                    return@withLock null
                }
                result
            }
        } finally {
            regionalReads.update { if (it[namespace] === request) it - namespace else it }
        }
    }

    fun invalidateRegionalCollection() {
        regionalReads.update { if (namespace in it) it - namespace else it }
        if (store(KEY_REGIONAL_COLLECTION).storedLabel() != null) clearRegionalSnapshot()
    }

    private fun clearRegionalSnapshot() {
        store(KEY_REGIONAL_COLLECTION).clear()
        bestEffort { storage.remove(legacyStorageKey(KEY_REGIONAL_COLLECTION)) }
    }

    fun cachedRegionalCollection(code: String, edition: String): RegionalCollectionDto? {
        if (!regionalPublication.tryLock()) return null
        return try {
            load(KEY_REGIONAL_COLLECTION, RegionalCollectionDto.serializer())
                ?.takeIf { it.code == code && it.edition == edition }
        } finally {
            regionalPublication.unlock()
        }
    }

    /**
     * Saves [value]. A [LocalWriteResult.QuotaExceeded] or [LocalWriteResult.Failed] result is returned, not dropped,
     * so the caller can tell the user the offline copy is not up to date; the previous copy stays readable.
     */
    fun <T> save(key: String, serializer: KSerializer<T>, value: T): LocalWriteResult {
        // Encoding can fail (for example on a NaN Double); that must not escape into the caller's UI code.
        val result = runCatching { json.encodeToString(serializer, value) }.fold(
            onSuccess = { encoded ->
                // History refreshes are common; invalidate memories only when the stored evidence changes.
                if (key in MEMORY_HISTORY_KEYS && store(key).read() != encoded) {
                    remove(KEY_ON_THIS_DAY)
                    invalidateRegionalCollection()
                }
                if (key == KEY_COUNTRIES_PROGRESS) invalidateRegionalCollection()
                store(key).write(encoded)
            },
            onFailure = { LocalWriteResult.Failed("encode") }
        )
        if (result == LocalWriteResult.Stored) bestEffort { storage.remove(legacyStorageKey(key)) }
        onSave?.invoke(key, result)
        return result
    }

    /** A successful synchronous save is insufficient on Wasm until the IndexedDB queue drains. */
    suspend fun <T> confirmsPersisted(key: String, serializer: KSerializer<T>, value: T): Boolean {
        storage.awaitPersistence()
        val expected = json.encodeToString(serializer, value)
        return store(key).read() == expected
    }

    fun <T> load(key: String, serializer: KSerializer<T>): T? {
        val raw = store(key).read() ?: return migrateLegacy(key, serializer)
        return decode(serializer, raw)
    }

    fun remove(key: String) {
        if (key in MEMORY_HISTORY_KEYS) remove(KEY_ON_THIS_DAY)
        if (key in MEMORY_HISTORY_KEYS || key == KEY_COUNTRIES_PROGRESS) invalidateRegionalCollection()
        if (key == KEY_REGIONAL_COLLECTION) regionalReads.update { it - namespace }
        store(key).clear()
        bestEffort { storage.remove(legacyStorageKey(key)) }
    }

    /**
     * Copies a legacy single-entry value into the chunked store, then deletes the legacy entry. A legacy value that does
     * not decode is deleted without being copied, which matches the old behaviour of returning null for it.
     */
    private fun <T> migrateLegacy(key: String, serializer: KSerializer<T>): T? {
        val legacyKey = legacyStorageKey(key)
        val raw = runCatching { storage.getStringOrNull(legacyKey) }.getOrNull() ?: return null
        val value = decode(serializer, raw)
        if (value == null) {
            bestEffort { storage.remove(legacyKey) }
            return null
        }
        if (store(key).write(raw) == LocalWriteResult.Stored) bestEffort { storage.remove(legacyKey) }
        return value
    }

    private fun <T> decode(serializer: KSerializer<T>, raw: String): T? =
        runCatching { json.decodeFromString(serializer, raw) }.getOrNull()

    fun clearAll() {
        ALL_KEYS.forEach(::remove)
    }

    companion object {
        private val CHUNK_SUFFIX = Regex("""\.g\d+\.c\d+$""")
        const val KEY_DASHBOARD_SUMMARY = "dashboard_summary"
        const val KEY_FLIGHT_STATISTICS = "flight_statistics"
        const val KEY_FLIGHT_BRIEFINGS = "flight_briefings"
        const val KEY_FLIGHT_BRIEFING_DENIED = "flight_briefing_denied"
        const val KEY_FLIGHT_PACKS = "flight_journey_packs"
        const val KEY_CONNECTION_ACCEPTANCES = "connection_acceptances"
        const val KEY_FLIGHTS = "flights"
        const val KEY_DATE_ONLY_FLIGHTS = "flights_date_only"
        const val KEY_COUNTRIES_PROGRESS = "countries_progress"
        const val KEY_COUNTRY_DRAFT = "country_memory_draft"
        const val KEY_COUNTRY_DIRECTORY = "country_directory"
        const val KEY_COUNTRY_HISTORY_PROPOSALS = "country_history_proposals"
        const val KEY_TOP_SIGHTS = "top_sights"
        const val KEY_UNESCO_SIGHTS = "unesco_sights"
        const val KEY_VISITS = "visits"
        const val KEY_VISIT_TIMELINE = "visit_timeline"
        const val KEY_VISIT_TIMELINE_DENIED = "visit_timeline_denied"
        const val KEY_ON_THIS_DAY = "on_this_day"
        // The same account can have multiple cache handles. Keep only active request identities.
        private val regionalPublication = Mutex()
        private val regionalReads = MutableStateFlow<Map<String, Any>>(emptyMap())
        private const val KEY_REGIONAL_COLLECTION = "regional_collection"
        const val KEY_COLLECTIONS = "collections"
        const val KEY_ROAD_TRIPS = "road_trips"
        const val KEY_CSV_IMPORT_BATCH_ID = "csv_import_active_batch_id"
        const val KEY_ICS_IMPORT_BATCH_ID = "ics_import_active_batch_id"
        const val KEY_FLIGHT_IMPORT_COMMIT_RECOVERY = "flight_import_commit_recovery"
        const val KEY_ACHIEVEMENTS_SEEN_UNLOCKS = "achievements.seen-unlocks"
        const val KEY_WRAPPED_ACHIEVEMENTS = "wrapped.achievements"
        const val KEY_WRAPPED_AIRCRAFT_TIERS = "wrapped.aircraft-tiers"
        const val KEY_EXPLORE_STATE = "explore_state"
        const val KEY_CANDIDATE_PREVIEW = "candidate_preview"
        const val KEY_PRIVATE_SIGHT_SCORE_PILOT = "private_sight_score_pilot"
        const val KEY_EXPERIENCE_INTERESTS = "experience.interests"
        const val KEY_EXPERIENCE_FIT_CONSTRAINTS = "experience.fit_constraints"
        const val KEY_RAREST_FINDS = "overview.rarest-finds"

        const val KEY_OBSERVED_ELEVATIONS = "records.observed-elevations"

        private val MEMORY_HISTORY_KEYS = setOf(KEY_FLIGHTS, KEY_DATE_ONLY_FLIGHTS, KEY_VISITS, KEY_VISIT_TIMELINE, KEY_ROAD_TRIPS)

        val ALL_KEYS = listOf(
            KEY_FLIGHT_BRIEFING_DENIED, KEY_FLIGHT_BRIEFINGS, KEY_FLIGHT_PACKS, KEY_CONNECTION_ACCEPTANCES, KEY_DASHBOARD_SUMMARY, KEY_FLIGHT_STATISTICS, KEY_FLIGHTS, KEY_DATE_ONLY_FLIGHTS,
            KEY_COUNTRIES_PROGRESS, KEY_COUNTRY_DRAFT, KEY_COUNTRY_DIRECTORY, KEY_COUNTRY_HISTORY_PROPOSALS,
            KEY_TOP_SIGHTS, KEY_UNESCO_SIGHTS, KEY_VISITS, KEY_VISIT_TIMELINE, KEY_VISIT_TIMELINE_DENIED, KEY_ON_THIS_DAY,
            KEY_COLLECTIONS, KEY_REGIONAL_COLLECTION, KEY_ROAD_TRIPS, KEY_CSV_IMPORT_BATCH_ID, KEY_ICS_IMPORT_BATCH_ID, KEY_FLIGHT_IMPORT_COMMIT_RECOVERY,
            KEY_OBSERVED_ELEVATIONS,
            KEY_ACHIEVEMENTS_SEEN_UNLOCKS, KEY_WRAPPED_ACHIEVEMENTS, KEY_WRAPPED_AIRCRAFT_TIERS,
            KEY_EXPLORE_STATE, KEY_RAREST_FINDS, KEY_CANDIDATE_PREVIEW, KEY_PRIVATE_SIGHT_SCORE_PILOT, KEY_EXPERIENCE_INTERESTS,
            KEY_EXPERIENCE_FIT_CONSTRAINTS
        )
    }
}
