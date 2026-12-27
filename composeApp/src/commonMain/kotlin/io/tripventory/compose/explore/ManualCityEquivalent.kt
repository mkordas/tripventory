package io.tripventory.compose.explore

import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.readManualVisitTransport
import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.CheckInDates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Lookup alone never creates a visit; the selected canonical target is submitted once by the caller. */
internal sealed interface ManualCityEquivalent {
    data object Loading : ManualCityEquivalent
    data object None : ManualCityEquivalent
    data object Unavailable : ManualCityEquivalent
    data class Mapped(val equivalent: CityEquivalentDto, val attraction: EntityDetailDto) : ManualCityEquivalent
}

internal suspend fun resolveManualCityEquivalent(
    api: TravelDataApi,
    entityId: String,
    entityType: String,
    allowOfflineCity: Boolean = false,
    disconnected: () -> Boolean = { OfflineMode.disconnected.value },
): ManualCityEquivalent {
    if (entityType != "CITY") return ManualCityEquivalent.None
    currentCoroutineContext().ensureActive()
    if (disconnected()) return offlineCityResolution(allowOfflineCity)
    return try {
        val matches = readManualVisitTransport { api.lookupCityEquivalents(listOf(entityId)) }
        currentCoroutineContext().ensureActive()
        if (disconnected()) return offlineCityResolution(allowOfflineCity)
        if (matches.isEmpty()) return ManualCityEquivalent.None
        val equivalent = matches.singleOrNull()?.takeIf {
            it.cityGeoEntityId == entityId && it.attractionGeoEntityId != entityId
        } ?: return ManualCityEquivalent.Unavailable
        val attraction = readManualVisitTransport { api.entityDetail(equivalent.attractionGeoEntityId) }?.takeIf {
            it.id == equivalent.attractionGeoEntityId && it.entityType == "ATTRACTION" && it.lifecycleStatus == "ACTIVE"
        } ?: return ManualCityEquivalent.Unavailable
        currentCoroutineContext().ensureActive()
        if (disconnected()) return offlineCityResolution(allowOfflineCity)
        ManualCityEquivalent.Mapped(equivalent.copy(attractionName = attraction.name), attraction)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        cityLookupFailure(error, allowOfflineCity)
    }
}

internal fun offlineCityResolution(allowOfflineCity: Boolean): ManualCityEquivalent =
    if (allowOfflineCity) ManualCityEquivalent.None else ManualCityEquivalent.Unavailable

internal fun cityLookupFailure(error: Exception, allowOfflineCity: Boolean): ManualCityEquivalent =
    if (allowOfflineCity && io.tripventory.compose.isOfflineFallbackError(error)) ManualCityEquivalent.None
    else ManualCityEquivalent.Unavailable

internal fun ManualCityEquivalent.canConfirm(justTheTown: Boolean): Boolean =
    justTheTown || this is ManualCityEquivalent.None || this is ManualCityEquivalent.Mapped

internal fun ManualCityEquivalent.selectedAttraction(
    justTheTown: Boolean,
    dates: CheckInDates?,
): EntityDetailDto? {
    if (justTheTown || dates == null || this !is ManualCityEquivalent.Mapped) return null
    val visitYear = dates.startsOn?.take(4)?.toIntOrNull()
    val fromYear = equivalent.historicalFromYear
    return attraction.takeUnless { visitYear != null && fromYear != null && visitYear < fromYear }
}
