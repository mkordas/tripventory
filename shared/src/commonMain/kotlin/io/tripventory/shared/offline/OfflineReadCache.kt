package io.tripventory.shared.offline

import com.russhwolf.settings.Settings
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json

interface OfflineCacheStorage {
    fun getStringOrNull(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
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
    private val storage: OfflineCacheStorage = SettingsCacheStorage(),
    private val namespace: String = "local"
) {
    constructor(settings: Settings, namespace: String = "local") : this(SettingsCacheStorage(settings), namespace)

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private fun storageKey(key: String): String = "tripventory.cache.$namespace.$key"

    fun <T> save(key: String, serializer: KSerializer<T>, value: T) {
        runCatching {
            storage.putString(storageKey(key), json.encodeToString(serializer, value))
        }
    }

    fun <T> load(key: String, serializer: KSerializer<T>): T? {
        val raw = runCatching { storage.getStringOrNull(storageKey(key)) }.getOrNull() ?: return null
        return runCatching { json.decodeFromString(serializer, raw) }.getOrNull()
    }

    fun remove(key: String) {
        runCatching { storage.remove(storageKey(key)) }
    }

    companion object {
        const val KEY_DASHBOARD_SUMMARY = "dashboard_summary"
        const val KEY_FLIGHT_STATISTICS = "flight_statistics"
        const val KEY_FLIGHTS = "flights"
        const val KEY_DATE_ONLY_FLIGHTS = "flights_date_only"
        const val KEY_COUNTRIES_PROGRESS = "countries_progress"
        const val KEY_TOP_SIGHTS = "top_sights"
        const val KEY_VISITS = "visits"
        const val KEY_VISIT_TIMELINE = "visit_timeline"
        const val KEY_COLLECTIONS = "collections"
        const val KEY_ROAD_TRIPS = "road_trips"
        const val KEY_CSV_IMPORT_BATCH_ID = "csv_import_active_batch_id"
    }
}
