package io.tripventory.compose.story

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.CancellationException

/**
 * Full-screen focused host for `AppRoute.TravelStory` and `AppRoute.JourneyDetail`,
 * rendered outside the shell `LazyColumn` so sticky bottom bars pin to the viewport bottom.
 */
@Composable
internal fun StoryFocusedHost(
    route: AppRoute,
    storyApi: StoryApi,
    travelDataApi: TravelDataApi,
    maxContentWidth: Dp = 1040.dp,
    accountNamespace: String = "",
    onNavigate: (AppRoute) -> Unit,
    onSavedRefresh: () -> Unit,
    airportCatalogue: AirportOfflineCatalogue? = null,
    modifier: Modifier = Modifier
) {
    if (route is AppRoute.Founder) {
        io.tripventory.compose.founder.FounderHost(route, travelDataApi, maxContentWidth, modifier)
        return
    }
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxContentWidth)
                .fillMaxSize()
        ) {
            CompositionLocalProvider(LocalStoryAirports provides airportCatalogue) {
                StoryRouteEntry(
                    route = route,
                    storyApi = storyApi,
                    travelDataApi = travelDataApi,
                    accountNamespace = accountNamespace,
                    onNavigate = onNavigate,
                    onSavedRefresh = onSavedRefresh
                )
            }
        }
    }
}

/**
 * Fetches the active Travel Story draft ID for `QuickCaptureSheet`'s "Resume unfinished draft" action.
 * Refreshes whenever the sheet opens or the account namespace changes.
 */
@Composable
internal fun rememberActiveStoryDraftId(
    storyApi: StoryApi,
    accountNamespace: String,
    refreshKey: Boolean
): String? {
    var activeDraftId by remember(storyApi, accountNamespace) { mutableStateOf<String?>(null) }
    LaunchedEffect(storyApi, accountNamespace, refreshKey) {
        if (!refreshKey) return@LaunchedEffect
        activeDraftId = try {
            storyApi.getActiveDraft()?.id
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    return activeDraftId
}
