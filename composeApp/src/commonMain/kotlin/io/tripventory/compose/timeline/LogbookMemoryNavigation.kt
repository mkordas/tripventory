package io.tripventory.compose.timeline

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.domain.AppRoute

/** Account-scoped session state; never persisted across accounts. */
internal class LogbookMemoryNavigation {
    var returnTarget: AppRoute? = null
        private set
    var logbookState by mutableStateOf(LogbookState())
    var memories by mutableStateOf(OnThisDayState())
    var memoryDate: String? = null
    var memoryStamp: io.tripventory.shared.offline.PrivateReadRevocations? = null
    var logbookScroll = LazyListState()
        private set
    var memoriesScroll = LazyListState()
        private set

    fun navigating(from: AppRoute, to: AppRoute) {
        val fromDetail = from == returnTarget && (from is AppRoute.FlightDetail || from is AppRoute.RoadTripDetail)
        if ((from == AppRoute.Logbook && (to is AppRoute.FlightDetail || to is AppRoute.RoadTripDetail || to is AppRoute.EntityCard)) ||
            (fromDetail && to is AppRoute.EntityCard)
        ) {
            // A place opened from a Logbook-opened detail page still returns to the Logbook item.
            returnTarget = to
        } else if (to == AppRoute.Logbook) {
            if (returnTarget == from) logbookState = logbookState.copy(loaded = false)
            returnTarget = null
        } else if (!(returnTarget is AppRoute.EntityCard && from is AppRoute.EntityCard && to is AppRoute.EntityCard)) {
            returnTarget = null
            if (from == AppRoute.Logbook) reset()
        }
    }

    fun backFrom(current: AppRoute, fallback: AppRoute): AppRoute = if (current == returnTarget) AppRoute.Logbook else fallback

    fun backLabel(current: AppRoute, strings: UiStrings): String? =
        if (current == returnTarget) strings.text(UiTextWorld.LOGBOOK_RETURN) else null

    private fun reset() {
        logbookState = LogbookState()
        memories = OnThisDayState()
        memoryDate = null
        memoryStamp = null
        logbookScroll = LazyListState()
        memoriesScroll = LazyListState()
    }
}
