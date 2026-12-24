package io.tripventory.shared.livemoments

/**
 * Server-assigned origin of a candidate live moment event (`docs/architecture/LIVE_MOMENTS.md`).
 *
 * Clients never assert their own origin. Only the four live capture origins have [isLive] = true;
 * all historical, edit, import, recalculation, migration, restore, backfill, and sync-replay
 * origins are unconditionally suppressed with [SuppressionReason.NOT_LIVE_ORIGIN].
 */
enum class LiveOrigin(val isLive: Boolean) {
    LIVE_HERE_NOW(isLive = true),
    LIVE_FLIGHT_STATE(isLive = true),
    LIVE_LANDING_DETECTED(isLive = true),
    AUTO_VISIT_CONFIRMED(isLive = true),
    IMPORT(isLive = false),
    EDIT(isLive = false),
    RECALCULATION(isLive = false),
    MIGRATION(isLive = false),
    RESTORE(isLive = false),
    BACKFILL(isLive = false),
    SYNC_REPLAY(isLive = false),
}
