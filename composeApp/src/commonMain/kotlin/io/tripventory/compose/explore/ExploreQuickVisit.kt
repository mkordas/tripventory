package io.tripventory.compose.explore

import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.VisitEpisodeDto

/** Check current identity and country choices before writing. Retrying never creates a repeat visit. */
internal suspend fun markFirstExploreVisit(
    api: TravelDataApi,
    id: String,
    chooseTarget: (String) -> Unit,
    saved: (VisitEpisodeDto) -> Unit,
) {
    val target = requireNotNull(api.entityDetail(id))
    require(target.id == id && target.entityType == "ATTRACTION")
    if (target.visited) return
    if (target.countrySides.size > 1 || target.sightParts.isNotEmpty()) {
        chooseTarget(id)
        return
    }
    val visit = api.createVisit(CreateVisitRequestDto(id, precision = "UNKNOWN", firstVisitOnly = true))
    check(visit.geoEntityId == id)
    saved(visit)
}
