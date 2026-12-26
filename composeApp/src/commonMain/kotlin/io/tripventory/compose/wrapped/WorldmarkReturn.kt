package io.tripventory.compose.wrapped

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import io.tripventory.shared.domain.AppRoute

/** Kept only in memory while the user moves between Overview and the selected profile. */
internal data class WorldmarkPosition(
    val profile: AppRoute,
    val index: Int,
    val legend: Boolean,
    val scroll: Int,
    val first: Int,
    val offset: Int,
    val motion: WorldmarkMotion
)

internal class WorldmarkReturn {
    var position: WorldmarkPosition? = null

    fun clear() { position = null }

    private fun matches(route: AppRoute): Boolean = when (val profile = position?.profile) {
        is AppRoute.CountryProfile -> route is AppRoute.CountryProfile &&
            route.countryKey.equals(profile.countryKey, ignoreCase = true)
        is AppRoute.EntityCard -> route is AppRoute.EntityCard && route.overviewRoot == profile.entityId
        else -> false
    }

    fun entered(route: AppRoute) {
        if (route != AppRoute.Overview && !matches(route)) clear()
    }

    fun countryBack(route: AppRoute.CountryProfile): AppRoute =
        if (matches(route)) AppRoute.Overview else AppRoute.Explore("countries")
}

@Composable
internal fun rememberWorldmarkReturn(account: String, route: AppRoute): WorldmarkReturn {
    val memory = remember(account) { WorldmarkReturn() }
    SideEffect { memory.entered(route) }
    return memory
}
