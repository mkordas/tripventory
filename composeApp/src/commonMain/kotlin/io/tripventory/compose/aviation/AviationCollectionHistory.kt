package io.tripventory.compose.aviation

import io.tripventory.compose.FlightHistoryAvailability
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.compose.privateFlightProjectionKeys
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.serialization.builtins.ListSerializer

internal val aviationHistoryScopes = privateFlightProjectionKeys + OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE

internal enum class AviationHistoryGate { DENIED, LOADING, INCOMPLETE, ALLOWED }

internal fun aviationHistoryGate(availability: FlightHistoryAvailability, allowed: Boolean, denied: Boolean): AviationHistoryGate = when {
    denied -> AviationHistoryGate.DENIED
    availability == FlightHistoryAvailability.LOADING -> AviationHistoryGate.LOADING
    !availability.hasKnownTotal -> AviationHistoryGate.INCOMPLETE
    !allowed -> AviationHistoryGate.LOADING
    else -> AviationHistoryGate.ALLOWED
}

private fun aviationHistoryAuthorized(cache: OfflineReadCache, stamp: PrivateReadRevocations, ownerCurrent: () -> Boolean): Boolean =
    ownerCurrent() && cache.privateFlightHistoryStorageAvailable && !briefingHistoryWasDenied(cache) &&
        aviationHistoryScopes.all { stamp.currentFor(cache.privateReadRevocations.value, it) }

internal class AuthorizedAviationFlightHistory(
    private val cacheOwner: OfflineReadCache,
    val stamp: PrivateReadRevocations,
    val timed: List<FlightActivityDto>,
    val dated: List<DateOnlyFlightDto>,
) {
    /** A catalogue await may span a denial/regrant, different login or newer row publication. */
    fun currentFor(cache: OfflineReadCache, ownerCurrent: () -> Boolean): Boolean =
        cache === cacheOwner && aviationHistoryAuthorized(cache, stamp, ownerCurrent) &&
            cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())) == timed &&
            cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())) == dated &&
            aviationHistoryAuthorized(cache, stamp, ownerCurrent)
}

/** Null denotes unknown, incomplete or unauthorized history; two actual empty lanes are evidence of an empty history. */
internal fun loadAviationFlightHistory(cache: OfflineReadCache, ownerCurrent: () -> Boolean): AuthorizedAviationFlightHistory? {
    val stamp = cache.privateReadRevocations.value
    if (!aviationHistoryAuthorized(cache, stamp, ownerCurrent)) return null
    val timed = cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())) ?: return null
    val dated = cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())) ?: return null
    if (!aviationHistoryAuthorized(cache, stamp, ownerCurrent)) return null
    return AuthorizedAviationFlightHistory(cache, stamp, timed, dated)
}

internal data class AviationRowIdentity(val version: Long, val dateOnly: Boolean, val timePrecision: String, val status: String,
    val type: String?, val registration: String?) {
    fun matches(flight: SavedFlightOption): Boolean = version == flight.rowVersion &&
        dateOnly == flight.dateOnly && timePrecision == flight.timePrecision && status == flight.status && type == flight.aircraftTypeCode &&
        registration == flight.actualAircraftRegistration
}

internal data class AviationHistoryRows(val timed: List<FlightActivityDto>, val dated: List<DateOnlyFlightDto>) {
    fun identities(): Map<String, AviationRowIdentity> =
        timed.associate { it.id to AviationRowIdentity(it.rowVersion, false, "EXACT_INSTANT", it.status,
            it.flight.aircraftTypeCode, it.actualAircraftRegistration) } +
            dated.associate { it.id to AviationRowIdentity(it.rowVersion, true, it.timePrecision, it.status, null, null) }
}

/**
 * The backend rowVersion is Long and changes for a precision correction. Pick
 * the authoritative version before filtering by status or deriving equipment.
 * Equal-version contradictory evidence cannot prove ownership (including when
 * one representation would expose a tail that the other lacks).
 */
internal fun authoritativeAviationRows(timed: List<FlightActivityDto>, dated: List<DateOnlyFlightDto>): AviationHistoryRows? {
    val timedById = timed.groupBy { it.id }
    val datedById = dated.groupBy { it.id }
    val currentTimed = mutableListOf<FlightActivityDto>()
    val currentDated = mutableListOf<DateOnlyFlightDto>()
    for (id in timedById.keys + datedById.keys) {
        val t = timedById[id].orEmpty()
        val d = datedById[id].orEmpty()
        val version = maxOf(t.maxOfOrNull { it.rowVersion } ?: Long.MIN_VALUE, d.maxOfOrNull { it.rowVersion } ?: Long.MIN_VALUE)
        val latestTimed = t.filter { it.rowVersion == version }.distinct()
        val latestDated = d.filter { it.rowVersion == version }.distinct()
        if (latestTimed.size + latestDated.size != 1) return null
        latestTimed.singleOrNull()?.let(currentTimed::add)
        latestDated.singleOrNull()?.let(currentDated::add)
    }
    return AviationHistoryRows(currentTimed, currentDated)
}
