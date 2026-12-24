package io.tripventory.roadtrips.application

import io.tripventory.shared.api.CityEquivalentDto
import java.time.LocalDate
import java.util.UUID

/** Consumer-owned read-only port; the story catalogue is one adapter. */
fun interface RoadTripCityEquivalentLookup {
    fun lookupCityEquivalents(cityIds: Collection<UUID>): List<CityEquivalentDto>
}

/**
 * Route and visit are distinct identities. Clients send an explicit city ID for
 * "just the town"; absent targets mean old clients or an unreviewed new stop.
 * A reviewed attraction is selected only from the server's canonical catalogue,
 * never from a client-supplied mapping.
 */
internal object RoadTripVisitTargetPolicy {
    /**
     * Legacy clients may omit occurrence IDs. Preserve a mapped target only when
     * the previous occurrence can be matched uniquely; otherwise require an
     * explicit choice for each ambiguous remaining occurrence.
     */
    fun preserveOccurrences(
        requested: List<HistoricalCityStopInput>,
        previous: List<RoadTripCityStop>,
    ): List<HistoricalCityStopInput> {
        val oldById = previous.associateBy { it.id }
        val explicitIds = requested.mapNotNull { it.stopId }
        require(explicitIds.distinct().size == explicitIds.size) { "A stop cannot be used twice" }
        requested.forEach { stop ->
            stop.stopId?.let { id ->
                require(oldById[id]?.geoEntityId == stop.geoEntityId) { "Stop does not belong to this trip and city" }
            }
        }
        val unmatchedOld = previous.filterNot { it.id in explicitIds }.groupBy { it.geoEntityId }
        val unmatchedNew = requested.filter { it.stopId == null }.groupBy { it.geoEntityId }
        return requested.map { stop ->
            val old = stop.stopId?.let(oldById::get) ?: unmatchedOld[stop.geoEntityId]
                ?.singleOrNull()?.takeIf { unmatchedNew[stop.geoEntityId]?.size == 1 }
            val candidates = unmatchedOld[stop.geoEntityId].orEmpty()
            require(stop.stopId != null || old != null || stop.visitTargetId != null || stop.transit ||
                candidates.none { it.visitTargetId != null }) {
                "Repeated city stops with a reviewed visit require explicit occurrence IDs or visit choices"
            }
            stop.copy(
                stopId = old?.id,
                visitTargetId = stop.visitTargetId ?: old?.visitTargetId?.takeUnless { stop.transit },
            )
        }
    }

    fun resolve(
        routeCityId: UUID,
        targetId: UUID?,
        isTransit: Boolean,
        arrivalOn: LocalDate?,
        departureOn: LocalDate?,
        tripStartsOn: LocalDate?,
        reviewed: List<CityEquivalentDto>,
    ): UUID? {
        if (targetId == null || targetId == routeCityId) return null
        require(!isTransit) { "A transit stop cannot claim a visit to an attraction" }
        val mapping = reviewed.filter { it.cityGeoEntityId == routeCityId.toString() }.singleOrNull()
        require(mapping?.attractionGeoEntityId == targetId.toString()) { "Visit target is not the reviewed equivalent of this city" }
        val year = (arrivalOn ?: departureOn ?: tripStartsOn)?.year
        val fromYear = requireNotNull(mapping).historicalFromYear
        require(year == null || fromYear == null || year >= fromYear) {
            "The reviewed attraction did not exist on the recorded stop date"
        }
        return targetId
    }
}
