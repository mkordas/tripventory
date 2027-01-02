package io.tripventory.compose

import androidx.compose.runtime.Composable
import io.tripventory.compose.common.EmptyState
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.resolveScreenState

/**
 * The state of a saved-trip list region when it has no rows to show (TV-403).
 * A known positive [count] renders nothing here: the rows themselves are the content.
 */
@Composable
internal fun RoadTripListStates(loaded: Boolean, count: Int, error: UserFacingError?, onRetry: () -> Unit) {
    when (resolveScreenState(count = if (loaded) count else null, loading = !loaded, error = error)) {
        ScreenStateKind.LOADING -> LoadingState()
        ScreenStateKind.ERROR -> error?.let { RetryState(recoverableRead = true, error = it, onRetry = onRetry) }
        ScreenStateKind.EMPTY -> {
            TripLandscape()
            EmptyState()
        }
        ScreenStateKind.UNKNOWN -> EmptyState(unknown = true)
        ScreenStateKind.OFFLINE, ScreenStateKind.CONTENT -> Unit
    }
}
