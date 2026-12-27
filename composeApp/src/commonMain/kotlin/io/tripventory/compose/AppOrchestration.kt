package io.tripventory.compose

import io.tripventory.shared.offline.SyncSummary

/** The account-scoped server reads the shell keeps fresh. */
internal enum class AppLoad { FLIGHTS, DASHBOARD, STATISTICS }

/** A [UiText] key plus the optional count it is formatted with. */
internal data class SyncMessage(val key: String, val count: Int? = null) {
    fun render(strings: UiStrings): String =
        if (count == null) strings.text(key) else strings.text(key, count)
}

/** Which message an offline sync result shows; the first non-zero of conflicts, applied, remaining wins. */
internal fun syncMessage(summary: SyncSummary): SyncMessage = when {
    summary.conflicts > 0 -> SyncMessage(UiText.SYNC_CONFLICTS, summary.conflicts)
    summary.applied > 0 -> SyncMessage(UiText.SYNC_APPLIED, summary.applied)
    summary.remaining > 0 -> SyncMessage(UiText.SYNC_REMAINING, summary.remaining)
    else -> SyncMessage(UiText.SYNC_DONE)
}

/** Everything a changed flight can alter. Run in this order, one after another. */
private val FLIGHT_CHANGE_RELOADS = listOf(AppLoad.FLIGHTS, AppLoad.DASHBOARD, AppLoad.STATISTICS)

/** After a sync only an applied mutation changes server data; conflicts and leftovers do not. */
internal fun reloadsAfterSync(summary: SyncSummary): List<AppLoad> =
    if (summary.applied > 0) FLIGHT_CHANGE_RELOADS else emptyList()

/** After adding, correcting, cancelling or removing a flight. */
internal fun reloadsAfterFlightChange(): List<AppLoad> = FLIGHT_CHANGE_RELOADS

/** After restoring a soft-deleted activity from Trash (may be a flight or visit). */
internal fun reloadsAfterTrashRestore(): List<AppLoad> = FLIGHT_CHANGE_RELOADS

/**
 * What opening [destination] loads. These are independent, so callers run them side by side;
 * the other screens fetch their own data (commit 52ba2cb: no duplicate Overview requests).
 */
internal fun loadsOnOpen(destination: AppDestination): List<AppLoad> = when (destination) {
    AppDestination.OVERVIEW -> listOf(AppLoad.DASHBOARD, AppLoad.STATISTICS)
    AppDestination.FLIGHTS, AppDestination.ROAD_TRIPS, AppDestination.EXPLORE, AppDestination.ALBUM, AppDestination.ACHIEVEMENTS -> emptyList()
}
