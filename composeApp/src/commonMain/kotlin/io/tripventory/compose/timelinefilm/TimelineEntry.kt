package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.FlightApi
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.PlatformBackHandler
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiStrings
import io.tripventory.compose.invalidateRegionalAfterWrites
import io.tripventory.compose.platformRouteHash
import io.tripventory.compose.platformSetRouteHash
import io.tripventory.compose.platformWebBaseUrl
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.compose.story.StoryApi
import io.tripventory.compose.wrapped.sharedSnapshotOrigin
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.offline.OfflineReadCache

/** Opens the Timeline page from anywhere in the app. The address says only which part is shown first. */
internal fun openTimeline(places: Boolean = false, file: TimelineSource? = null, handoffCurrent: () -> Boolean = { file == null }) {
    handed = file?.let { TimelineHandoff(it, handoffCurrent) }
    platformSetRouteHash(AppRoutes.toHash(AppRoute.Timeline(places)))
}
/** A file already chosen elsewhere in the app, kept only until the page takes it. */
private data class TimelineHandoff(val file: TimelineSource, val current: () -> Boolean)
private var handed: TimelineHandoff? = null

/** A guest can sign in without losing the open film; an authenticated history never crosses logins. */
internal class TimelineSessionFence {
    private var owner: String? = null
    private var generation: GoogleLoginGeneration? = null
    fun bind(next: String?, nextGeneration: GoogleLoginGeneration?): Boolean {
        val mustClear = owner != null && (owner != next || generation !== nextGeneration)
        owner = next; generation = nextGeneration
        return mustClear
    }
    fun reset() { owner = null; generation = null }
}

/** The page above every sign-in branch, so an opened file outlives a sign-in on the same screen. */
internal class TimelineVisit(val desk: TimelineDesk) {
    var route by mutableStateOf(AppRoutes.parse(platformRouteHash()) as? AppRoute.Timeline); private set
    private var before = "#/overview"
    private val session = TimelineSessionFence()
    fun syncOwner(owner: String?, generation: GoogleLoginGeneration?) {
        if (session.bind(owner, generation)) desk.clear()
    }
    private fun closeHistory() { desk.clear(); session.reset(); handed = null }
    fun follow(hash: String) {
        val next = AppRoutes.parse(hash) as? AppRoute.Timeline
        if (next == null && hash.isNotBlank()) before = hash
        if (next == null && route != null) closeHistory()
        else if (next == null) handed = null
        if (next != route) route = next
        if (next != null) handed?.let { handed = null; if (it.current()) desk.open(it.file) }
    }
    fun leave() { closeHistory(); platformSetRouteHash(before); route = null }
}

@Composable
internal fun rememberTimelineVisit(): TimelineVisit {
    val scope = rememberCoroutineScope()
    return remember(scope) { TimelineVisit(TimelineDesk(scope)) }
}

/**
 * Draws the page when its address is open and says so. [accountId] is null for a guest and for the demo, which cannot import.
 * A sign-in on this page keeps the film. Any other change of the account ends it, so nobody sees the history of another person.
 */
@Composable
internal fun timelineGate(
    visit: TimelineVisit, strings: UiStrings, accountId: String?, generation: GoogleLoginGeneration?,
    account: TimelineAccount?, sessionCurrent: () -> Boolean, notice: String?, onSignIn: (() -> Unit)?,
): Boolean {
    val route = visit.route ?: return false
    // Clear synchronously before drawing or binding any operation for a different login.
    visit.syncOwner(accountId, generation)
    CompositionLocalProvider(LocalUiStrings provides strings) {
        TripventoryTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                PlatformBackHandler(true) { visit.leave() }
                key(accountId, generation) {
                    TimelineScreen(visit.desk, account?.takeIf { sessionCurrent() }, route.places, visit::leave, onSignIn, notice,
                        sharedSnapshotOrigin(platformWebBaseUrl())?.let { "$it/timeline" }, rememberSaveBinaryFile(), sessionCurrent = sessionCurrent)
                }
            }
        }
    }
    return true
}
