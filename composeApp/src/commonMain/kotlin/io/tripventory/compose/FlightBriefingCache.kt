package io.tripventory.compose

import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightPotentialBriefingDto
import io.tripventory.shared.api.FlightPotentialDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** Only the bounded briefing is retained locally; hypothetical scenario variants are never cached. */
@Serializable
internal data class CachedFlightBriefing(
    val flightId: String,
    val rowVersion: Long,
    val briefing: FlightPotentialBriefingDto,
)

private val briefingSerializer = ListSerializer(CachedFlightBriefing.serializer())
private const val MAX_BRIEFINGS = 20

private fun OfflineReadCache.briefings() = load(OfflineReadCache.KEY_FLIGHT_BRIEFINGS, briefingSerializer).orEmpty()

internal fun cachedFlightBriefing(cache: OfflineReadCache?, flight: SavedFlightOption): FlightPotentialBriefingDto? =
    cache?.takeUnless(::briefingHistoryWasDenied)?.briefings()?.firstOrNull {
        flight.status == "PLANNED" && !flight.dateOnly && it.flightId == flight.id && it.rowVersion == flight.rowVersion
    }?.briefing

internal fun storeFlightBriefing(
    cache: OfflineReadCache?, flight: SavedFlightOption, response: FlightPotentialDto,
): List<CachedFlightBriefing>? {
    if (cache == null || briefingHistoryWasDenied(cache) || flight.status != "PLANNED" || flight.dateOnly ||
        !isCurrentFlightPotential(response, flight.id, flight.rowVersion)) return null
    val briefing = response.briefing ?: run {
        forgetFlightBriefing(cache, flight.id)
        return null
    }
    val next = (listOf(CachedFlightBriefing(flight.id, flight.rowVersion, briefing)) +
        cache.briefings().filterNot { it.flightId == flight.id }).take(MAX_BRIEFINGS)
    return next.takeIf { cache.save(OfflineReadCache.KEY_FLIGHT_BRIEFINGS, briefingSerializer, it) == LocalWriteResult.Stored }
}

/** On Web, wait for the real IndexedDB write before presenting the refreshed briefing. */
internal suspend fun persistFlightBriefing(cache: OfflineReadCache?, flight: SavedFlightOption, response: FlightPotentialDto) {
    val stored = storeFlightBriefing(cache, flight, response) ?: return
    cache?.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_BRIEFINGS, briefingSerializer, stored)
}

internal fun forgetFlightBriefing(cache: OfflineReadCache, flightId: String) {
    val old = cache.briefings()
    val next = old.filterNot { it.flightId == flightId }
    if (next != old) cache.save(OfflineReadCache.KEY_FLIGHT_BRIEFINGS, briefingSerializer, next)
}

/** Only an authoritative successful timed-flight response can prune deleted or changed records. */
internal fun pruneFlightBriefings(cache: OfflineReadCache, flights: List<FlightActivityDto>) {
    val planned = flights.filter { it.status == "PLANNED" }.associate { it.id to it.rowVersion }
    val old = cache.briefings()
    val next = old.filter { planned[it.flightId] == it.rowVersion }
    if (next != old) cache.save(OfflineReadCache.KEY_FLIGHT_BRIEFINGS, briefingSerializer, next)
}


/** A malformed pending correction has an unknown target, so do not display a possibly stale prediction. */
internal fun hasPendingBriefingCorrection(pending: List<PendingMutation>, flightId: String): Boolean =
    pending.any { mutation ->
        if (mutation.mutationType != "FLIGHT_MANUAL_CORRECTION") false
        else runCatching { Json.decodeFromString<FlightCorrectionSyncPayload>(mutation.payloadJson).flightId }
            .getOrNull().let { it == null || it == flightId }
    }


internal const val FLIGHT_BRIEFING_HISTORY_SCOPE = OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE

internal fun briefingPrivateHistoryDenied(cache: OfflineReadCache): Boolean =
    cache.privateReadDenied(FLIGHT_BRIEFING_HISTORY_SCOPE) ||
        cache.privateReadDenied(OfflineReadCache.KEY_FLIGHTS) || cache.privateReadDenied(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS)

internal fun briefingHistoryWasDenied(cache: OfflineReadCache): Boolean =
    briefingPrivateHistoryDenied(cache) ||
        cache.load(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer()) == true

internal fun setBriefingHistoryDenied(cache: OfflineReadCache, denied: Boolean) {
    if (denied) {
        cache.save(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer(), true)
        cache.remove(OfflineReadCache.KEY_FLIGHT_BRIEFINGS)
    } else cache.remove(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED)
}


/** Best-effort durable revocation; current-session access is already closed by the controller. */
internal suspend fun persistBriefingHistoryDenial(cache: OfflineReadCache) {
    setBriefingHistoryDenied(cache, true)
    cache.confirmsPersisted(OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED, Boolean.serializer(), true)
}
