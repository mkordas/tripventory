package io.tripventory.shared.offline

/** Unsaved Founder Studio text of this account on this device (TV-1300). */
const val FOUNDER_DRAFTS_CACHE_KEY = "founder.drafts"

/** Copies of a published journey that were sent and not yet confirmed, so a retry after a restart is the same request (TV-1300). */
const val FOUNDER_COPIES_CACHE_KEY = "founder.copies"

/** Short Studio recordings on this device; erased with the account's local data (TV-1300). */
const val FOUNDER_VOICE_CACHE_KEY = "founder.voice"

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
    FOUNDER_DRAFTS_CACHE_KEY,
    FOUNDER_COPIES_CACHE_KEY,
    FOUNDER_VOICE_CACHE_KEY,
)
