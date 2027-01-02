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
internal fun openTimeline(places: Boolean = false, file: TimelineSource? = null) {
    handed = file
    platformSetRouteHash(AppRoutes.toHash(AppRoute.Timeline(places)))
}
/** A file already chosen elsewhere in the app, kept only until the page takes it. */
private var handed: TimelineSource? = null

/** The page above every sign-in branch, so an opened file outlives a sign-in on the same screen. */
internal class TimelineVisit(val desk: TimelineDesk) {
    var route by mutableStateOf(AppRoutes.parse(platformRouteHash()) as? AppRoute.Timeline); private set
    private var before = "#/overview"
    fun follow(hash: String) {
        val next = AppRoutes.parse(hash) as? AppRoute.Timeline
        if (next == null && hash.isNotBlank()) before = hash
        if (next != route) route = next
        if (next != null) handed?.let { handed = null; desk.open(it) }
    }
    fun leave() { platformSetRouteHash(before); route = null }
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
    visit: TimelineVisit, strings: UiStrings, accountId: String?, signedIn: Boolean, stories: StoryApi, travels: TravelDataApi, flights: FlightApi, notice: String?, onSignIn: (() -> Unit)?,
): Boolean {
    var owner by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(accountId) {
        if (owner != null && owner != accountId) visit.desk.clear()
        owner = accountId
    }
    val route = visit.route ?: return false
    CompositionLocalProvider(LocalUiStrings provides strings) {
        TripventoryTheme {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                PlatformBackHandler(true) { visit.leave() }
                val account = key(accountId) {
                    remember(stories, travels, flights, signedIn) {
                        if (!signedIn) null else {
                            // Map, figures and achievements read fresh numbers after a saved import, and only then.
                            val cache = OfflineReadCache(namespace = accountId ?: "local")
                            TimelineAccount(stories.invalidateRegionalAfterWrites(cache), travels.invalidateRegionalAfterWrites(cache), flights, { }, { platformSetRouteHash(AppRoutes.toHash(AppRoute.Flights)) })
                        }
                    }
                }
                TimelineScreen(visit.desk, account, route.places, visit::leave, onSignIn, notice, sharedSnapshotOrigin(platformWebBaseUrl())?.let { "$it/timeline" }, rememberSaveBinaryFile())
            }
        }
    }
    return true
}
