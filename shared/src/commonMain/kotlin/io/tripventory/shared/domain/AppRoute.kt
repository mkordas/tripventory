package io.tripventory.shared.domain

/** A place in the app that has its own address, so a refresh or a shared link returns to the same screen. */
sealed interface AppRoute {
    data object Overview : AppRoute
    data object Flights : AppRoute
    data class FlightDetail(val flightId: String) : AppRoute
    data object RoadTrips : AppRoute
    data class RoadTripDetail(val tripId: String) : AppRoute
    /** [section] is countries, visits, collections or import; null opens the first one. */
    data class Places(val section: String? = null) : AppRoute
    /** Deleted activities kept for 30 days, each with *Restore* (TV-217). */
    data object Trash : AppRoute
}

/**
 * Maps routes to URL fragments (`#/overview`, `#/flights`, `#/flights/<id>`, `#/trips`, `#/trips/<id>`, `#/places`, `#/trash`). Fragments work on any
 * static host without a server-side fallback. Unknown or empty input opens the Overview, the default screen.
 */
object AppRoutes {
    val DEFAULT: AppRoute = AppRoute.Overview
    val PLACES_SECTIONS = setOf("countries", "visits", "collections", "import")

    fun toHash(route: AppRoute): String = when (route) {
        AppRoute.Overview -> "#/overview"
        AppRoute.Flights -> "#/flights"
        is AppRoute.FlightDetail -> "#/flights/${route.flightId}"
        AppRoute.RoadTrips -> "#/trips"
        is AppRoute.RoadTripDetail -> "#/trips/${route.tripId}"
        is AppRoute.Places -> "#/places" + (route.section?.let { "/$it" } ?: "")
        AppRoute.Trash -> "#/trash"
    }

    fun parse(hash: String): AppRoute {
        val segments = hash.removePrefix("#").trim('/').split('/').filter(String::isNotEmpty)
        return when (segments.firstOrNull()?.lowercase()) {
            "overview" -> AppRoute.Overview
            "flights" -> segments.getOrNull(1)?.takeIf(::isSafeId)?.let(AppRoute::FlightDetail) ?: AppRoute.Flights
            "trips" -> segments.getOrNull(1)?.takeIf(::isSafeId)?.let(AppRoute::RoadTripDetail) ?: AppRoute.RoadTrips
            "places" -> AppRoute.Places(segments.getOrNull(1)?.lowercase()?.takeIf { it in PLACES_SECTIONS })
            "trash" -> AppRoute.Trash
            else -> DEFAULT
        }
    }

    private fun isSafeId(value: String): Boolean = value.length in 8..64 && value.all { it.isLetterOrDigit() || it == '-' }
}
