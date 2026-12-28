package io.tripventory.compose.records

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import io.tripventory.compose.AppSessionController
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.OfflineCopyStatus
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.story.LocalStoryScope
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineReadCache

/** Bind this shelf and its events to the same login-pinned transport as story review. */
@Composable
internal fun rememberMarginaliaRouteShelf(
    api: TravelDataApi, account: String, cache: OfflineReadCache, controller: AppSessionController,
    offlineStatus: OfflineCopyStatus, provider: GoogleAuthProvider?, googleAccount: MutableState<GoogleAccount?>,
    route: MutableState<AppRoute>, tools: MutableState<Boolean>, visitRevision: MutableState<Int>,
    prefsRevision: MutableState<Int>, noAirport: () -> Boolean, enabled: Boolean, strings: UiStrings,
): MarginaliaShelfState {
    val login = LocalStoryScope.current
    val scoped = remember(api, account, provider, login) {
        if (provider == null) api.forSharingAccount(account)
        else login?.reviewApi(api)?.forSharingAccount(account)
    }
    fun ownerCurrent() = provider == null ||
        (login?.current() == true && provider.currentAccountOrNull()?.subject == account &&
            googleAccount.value?.subject == account)
    fun key() = listOf(controller.state.value.savedFlights, controller.pendingMutations.value,
        visitRevision.value, prefsRevision.value, offlineStatus.journeyRevision, controller.briefingAccessAllowed.value)
    val sourceKey = key()
    return rememberMarginaliaShelf(scoped, account, cache, sourceKey,
        liveSource = {
            route.value == AppRoute.Flights && tools.value && noAirport() &&
                controller.briefingAccessAllowed.value && sourceKey == key()
        },
        ownerCurrent = ::ownerCurrent, enabled = enabled, strings = strings, ownerKey = login,
    )
}
