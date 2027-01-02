package io.tripventory.compose.explore

import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.VisitEpisodeDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class QuickVisitResult { SAVED, ALREADY_VISITED, CHOICE_REQUIRED }

/** Check current identity and country choices before writing. Retrying never creates a repeat visit. */
internal suspend fun markFirstExploreVisit(
    api: TravelDataApi,
    id: String,
    chooseTarget: (String) -> Unit,
    saved: (VisitEpisodeDto) -> Unit,
): QuickVisitResult {
    suspend fun checkCurrent() {
        currentCoroutineContext().ensureActive()
        if (!api.isExploreQuickVisitCurrent()) throw CancellationException("Explore visit owner changed")
    }
    checkCurrent()
    val target = requireNotNull(api.entityDetail(id))
    checkCurrent()
    require(target.id == id && target.entityType == "ATTRACTION")
    if (target.visited) return QuickVisitResult.ALREADY_VISITED
    if (target.countrySides.size > 1 || target.sightParts.isNotEmpty()) {
        chooseTarget(id)
        return QuickVisitResult.CHOICE_REQUIRED
    }
    val visit = api.createVisit(CreateVisitRequestDto(id, precision = "UNKNOWN", firstVisitOnly = true))
    checkCurrent()
    check(visit.geoEntityId == id)
    saved(visit)
    return QuickVisitResult.SAVED
}
