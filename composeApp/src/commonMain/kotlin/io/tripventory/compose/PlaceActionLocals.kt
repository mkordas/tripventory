package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.shared.domain.AppRoute

/** Shared navigation and quick-create actions reachable from clickable places, countries, airports and badges. */
internal data class PlaceQuickActions(
    val onOpenCountryProfile: (String) -> Unit,
    val onOpenEntityCard: (entityId: String, openCheckIn: Boolean) -> Unit,
    val onAddFlight: () -> Unit,
    val onAddTrip: () -> Unit,
    val onCountryHistoryChanged: () -> Unit,
)

internal val LocalPlaceQuickActions = staticCompositionLocalOf<PlaceQuickActions?> { null }

/**
 * Session-only return memory so opening a Country Profile or Entity Card from Achievements, Overview,
 * or another screen returns cleanly to the caller on Back without leaking across unrelated navigation.
 */
internal class ProfileReturnMemory {
    var countryReturnRoute: AppRoute? = null
        private set
    var entityReturnRoute: AppRoute? = null
        private set

    fun rememberCountryOrigin(origin: AppRoute) {
        if (origin !is AppRoute.CountryProfile) {
            countryReturnRoute = origin
        }
    }

    fun rememberEntityOrigin(origin: AppRoute) {
        if (origin !is AppRoute.EntityCard) {
            entityReturnRoute = origin
        }
    }

    fun consumeCountryBack(): AppRoute? = countryReturnRoute.also { countryReturnRoute = null }

    fun consumeEntityBack(): AppRoute? = entityReturnRoute.also { entityReturnRoute = null }

    fun onRouteChanged(route: AppRoute) {
        if (route !is AppRoute.CountryProfile && route !is AppRoute.EntityCard) {
            countryReturnRoute = null
            entityReturnRoute = null
        }
    }

    fun clear() {
        countryReturnRoute = null
        entityReturnRoute = null
    }
}

@Composable
internal fun rememberProfileReturnMemory(accountNamespace: String, route: AppRoute): ProfileReturnMemory {
    val memory = remember(accountNamespace) { ProfileReturnMemory() }
    SideEffect { memory.onRouteChanged(route) }
    return memory
}

@Composable
internal fun rememberPlaceQuickActions(
    accountNamespace: String,
    route: AppRoute,
    returnMemory: ProfileReturnMemory,
    navigate: (AppRoute) -> Unit,
    openCapture: (QuickCaptureTarget) -> Unit,
    onRequestEntityCheckIn: (String) -> Unit,
    onCountryHistoryChanged: () -> Unit,
): PlaceQuickActions = remember(accountNamespace, route, returnMemory, navigate, openCapture, onRequestEntityCheckIn, onCountryHistoryChanged) {
    PlaceQuickActions(
        onOpenCountryProfile = { key ->
            returnMemory.rememberCountryOrigin(route)
            navigate(AppRoute.CountryProfile(key))
        },
        onOpenEntityCard = { entityId, openCheckIn ->
            returnMemory.rememberEntityOrigin(route)
            if (openCheckIn) onRequestEntityCheckIn(entityId)
            navigate(AppRoute.EntityCard(entityId))
        },
        onAddFlight = { openCapture(QuickCaptureTarget.FLIGHT) },
        onAddTrip = { openCapture(QuickCaptureTarget.TRIP) },
        onCountryHistoryChanged = onCountryHistoryChanged,
    )
}
