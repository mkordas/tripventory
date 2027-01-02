package io.tripventory.shared.offline

/** Complete, ordered set of cache records retired at account cleanup. Keep the public companion API unchanged. */
internal fun offlineReadCacheKeyInventory(regionalCollectionKey: String): List<String> = listOf(
    OfflineReadCache.KEY_PRIVATE_READ_DENIALS,
    OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS,
    OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED,
    OfflineReadCache.KEY_FLIGHT_BRIEFINGS,
    OfflineReadCache.KEY_FLIGHT_PACKS,
    OfflineReadCache.KEY_CONNECTION_ACCEPTANCES,
    OfflineReadCache.KEY_DASHBOARD_SUMMARY,
    OfflineReadCache.KEY_FLIGHT_STATISTICS,
    OfflineReadCache.KEY_FLIGHTS,
    OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_COUNTRIES_PROGRESS,
    OfflineReadCache.KEY_COUNTRY_DRAFT,
    OfflineReadCache.KEY_COUNTRY_DIRECTORY,
    OfflineReadCache.KEY_FX_HOME_TABLE,
    OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS,
    OfflineReadCache.KEY_COUNTRY_HISTORY_LOCAL_DRAFTS,
    OfflineReadCache.KEY_COUNTRY_HISTORY_SERVER_PROPOSALS,
    OfflineReadCache.KEY_TOP_SIGHTS,
    OfflineReadCache.KEY_UNESCO_SIGHTS,
    OfflineReadCache.KEY_VISITS,
    OfflineReadCache.KEY_VISIT_TIMELINE,
    OfflineReadCache.KEY_ON_THIS_DAY,
    OfflineReadCache.KEY_COLLECTIONS,
    regionalCollectionKey,
    OfflineReadCache.KEY_ROAD_TRIPS,
    OfflineReadCache.KEY_CSV_IMPORT_BATCH_ID,
    OfflineReadCache.KEY_ICS_IMPORT_BATCH_ID,
    OfflineReadCache.KEY_FLIGHT_IMPORT_COMMIT_RECOVERY,
    OfflineReadCache.KEY_OBSERVED_ELEVATIONS,
    OfflineReadCache.KEY_MAPPA_LIFETIME,
    OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS,
    OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS,
    OfflineReadCache.KEY_WRAPPED_AIRCRAFT_TIERS,
    OfflineReadCache.KEY_EXPLORE_STATE,
    OfflineReadCache.KEY_RAREST_FINDS,
    OfflineReadCache.KEY_CANDIDATE_PREVIEW,
    OfflineReadCache.KEY_PRIVATE_SIGHT_SCORE_PILOT,
    OfflineReadCache.KEY_EXPERIENCE_INTERESTS,
    OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS,
)

/** Domain membership for private cache recovery and derived-history invalidation.
 * The inventory is shared with the cache but never grants access by itself. */
internal val FLIGHT_SOURCE_KEYS = setOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS)
internal val FLIGHT_RECOVERY_SCOPES = FLIGHT_SOURCE_KEYS + OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
internal val GUARDED_COUNTRY_PAYLOADS = setOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS, OfflineReadCache.KEY_COUNTRY_HISTORY_SERVER_PROPOSALS)
internal val RECORD_RECOVERY_SCOPES = setOf(OfflineReadCache.KEY_TOP_SIGHTS, OfflineReadCache.KEY_UNESCO_SIGHTS, OfflineReadCache.KEY_ROAD_TRIPS, OfflineReadCache.KEY_OBSERVED_ELEVATIONS, OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, OfflineReadCache.KEY_RAREST_FINDS, OfflineReadCache.KEY_EXPLORE_STATE)
internal val WORLDMARK_EVIDENCE_SCOPES = FLIGHT_RECOVERY_SCOPES + setOf(OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_VISIT_TIMELINE,
    OfflineReadCache.KEY_COUNTRIES_PROGRESS, OfflineReadCache.KEY_TOP_SIGHTS, OfflineReadCache.KEY_ROAD_TRIPS)
internal val TRAVEL_FILM_HISTORY_KEYS = setOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, OfflineReadCache.KEY_ROAD_TRIPS,
    OfflineReadCache.KEY_COUNTRIES_PROGRESS, OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED)
internal val MEMORY_HISTORY_KEYS = setOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_VISIT_TIMELINE, OfflineReadCache.KEY_ROAD_TRIPS)

/** Immutable typed payload for durable flight/record recovery. */
internal data class FlightRecovery(
    val key: String,
    val encoded: String,
    val sourceAttempts: Map<String, Long> = emptyMap(),
    val expectedSources: Map<String, String> = emptyMap(),
)
