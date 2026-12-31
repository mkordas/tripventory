package io.tripventory.compose.explore

import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.deals.Deal
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import kotlin.math.roundToInt

internal fun Deal.localSuggestion(
    airports: Map<String, AirportSnapshotEntryDto>, catalogue: ExploreCatalogue?,
    countries: Map<String, CountryItemDto>, snapshot: ExploreStoreSnapshot?, hidden: List<String>,
): Deal {
    val airport = airports[destination] ?: return this
    val index = catalogue?.index ?: return this
    val center = GeoPoint(airport.latitude ?: return this, airport.longitude ?: return this)
    val stay = inbound.firstOrNull()?.let { (it.start - outbound.last().end).inWholeHours }
    if (!center.isValid || stay != null && stay < 5) return this
    val radius = when {
        stay == null -> 30000.0
        stay < 10 -> 15000.0
        stay < 48 -> 40000.0
        else -> 90000.0
    }
    val iso3 = countries[country]?.isoAlpha3 ?: return this
    val best = index.within(center,radius).mapNotNull { hit ->
        val place = index.findById(hit.placeId) ?: return@mapNotNull null
        if (place.id in hidden || iso3 !in place.countryIso3 || !place.canRecordVisit) return@mapNotNull null
        val preference = when (snapshot?.state?.inkStateOf(place.id)) {
            InkState.WANT -> 100
            InkState.GO_AGAIN -> 60
            InkState.INKED -> -40
            else -> 0
        }
        val rank = place.publishedScore?.rank
        val score = preference + (if (rank == null) 0 else 30 - rank.coerceAtMost(300) / 10) -
            (hit.distanceMeters / 3000).toInt()
        Triple(place,hit.distanceMeters,score)
    }.maxByOrNull { it.third } ?: return this
    return copy(placeId = best.first.id, placeName = best.first.name,
        countryId = countries[country]?.geoEntityId, onwardKm = (best.second / 1000).roundToInt(),
        continent = best.first.continentCodes.singleOrNull() ?: continent)
}
