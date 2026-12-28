package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import io.tripventory.shared.domain.AppRoute

/** A film belongs to the account and page that opened it. Leaving either stops playback and saving. */
@Composable
internal fun rememberFilmOwner(
    accountNamespace: String,
    provider: GoogleAuthProvider?,
    accountState: State<GoogleAccount?>,
    routeState: State<AppRoute>,
): () -> Boolean {
    val filmRoute = routeState.value
    return remember(accountNamespace, provider, accountState.value, filmRoute) {
        val owner = captureAirportHistoryOwnerFence(accountNamespace.takeIf { provider != null }) {
            provider?.currentAccountOrNull()?.takeIf { accountState.value?.subject == it.subject }
        }
        val current: () -> Boolean = { routeState.value == filmRoute && owner() }
        current
    }
}
