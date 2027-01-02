package io.tripventory.compose.telemetry

import io.tripventory.compose.explore.ExploreSection
import io.tripventory.compose.founder.FounderSection
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelTelemetryController

internal fun featureSurface(route: AppRoute): FunnelEvent? = when (route) {
    is AppRoute.Explore -> when (ExploreSection.fromSegment(route.section)) {
        ExploreSection.COLLECTIONS -> FunnelEvent.FEATURE_OPENED_SETS
        ExploreSection.VISITS -> FunnelEvent.FEATURE_OPENED_ROAD_TRIPS
        ExploreSection.ALBUM, ExploreSection.LEDGER -> null
        else -> FunnelEvent.FEATURE_OPENED_EXPLORE
    }
    AppRoute.Flights -> FunnelEvent.FEATURE_OPENED_FLIGHTS
    AppRoute.RoadTrips -> FunnelEvent.FEATURE_OPENED_ROAD_TRIPS
    // Visits to the founder's public pages only. His own work in the Studio is not counted.
    is AppRoute.Founder -> FunnelEvent.FEATURE_OPENED_FOUNDER.takeIf { FounderSection.of(route) != FounderSection.STUDIO }
    else -> null
}

/** Passive routing clears a completed entry when the underlying surface changes, but never emits an event. */
internal fun FunnelTelemetryController.featureRouteChanged(from: AppRoute, to: AppRoute, explicit: Boolean) {
    val previous = featureSurface(from)
    val next = featureSurface(to)
    if (previous == next) return
    onFeatureSurfaceCleared()
    if (explicit && next != null) onFeatureEntered(next)
}
