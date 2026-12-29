package io.tripventory.shared.offline

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.shared.domain.achievements.FamilyProgress
import io.tripventory.shared.domain.achievements.TpScore
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.TripStopFact
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** A locally stored direct visit: [activityId] is what a soft-delete targets, [fact] feeds the footprint. */
data class LocalVisit(val visitId: String, val activityId: String, val fact: DirectVisitFact)

/** A locally stored historical road trip with its confirmed stops. */
data class LocalTrip(val tripId: String, val activityId: String, val stops: List<TripStopFact>)

/** The synced local store the optimistic projection starts from (only the user's touched entities, `O(U)`). */
data class LocalFootprintBase(
    val flights: List<FlightSegmentFact> = emptyList(),
    val trips: List<LocalTrip> = emptyList(),
    val visits: List<LocalVisit> = emptyList(),
    val nodes: Map<String, GeoNode> = emptyMap(),
    /** Fixed tier per canonical entity id; entities without a known tier earn no `TP` (Tier E: never guessed). */
    val tiers: Map<String, RarityTier> = emptyMap(),
    val trophyProgress: List<FamilyProgress> = emptyList(),
    val transitThresholdMinutes: Int = FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES,
)

data class OptimisticFootprint(
    val footprint: FootprintResult,
    val tp: TpScore,
    /** Mutations that shaped this projection (still waiting to sync, not conflicted). */
    val appliedPending: Int,
    /** Mutations that are held back by a conflict in their stream and therefore not projected. */
    val heldBack: Int,
)

/**
 * Projects `FootprintPolicy` and `TpScoreCalculator` over `(local store + outbox)` so Footprint and `TP` react at once
 * while offline. It is read-time only (`RV-01`): nothing is written back, and a mutation whose stream holds a
 * conflict is not projected, because the server would not apply it either. Tier C proposals never enter here.
 */
object LocalFootprintProjection {
    private val json = Json { ignoreUnknownKeys = true }

    fun project(base: LocalFootprintBase, outbox: List<PendingMutation>): OptimisticFootprint {
        val conflictedStreams = outbox.filter { it.state == MutationState.CONFLICT }.map(::streamOf).toSet()
        val (active, held) = outbox.partition { streamOf(it) !in conflictedStreams }
        var visits = base.visits
        var trips = base.trips
        val flights = base.flights.toMutableList()
        for (m in active) {
            val payload = runCatching { json.parseToJsonElement(m.payloadJson).jsonObject }.getOrNull() ?: continue
            when (m.mutationType) {
                "VISIT_CREATE" -> {
                    val v = payload["visit"]?.jsonObject ?: continue
                    val entity = v.str("geoEntityId") ?: continue
                    val precision = v.str("precision")
                    val startsOn = v.str("startsOn")
                    val endsOn = v.str("endsOn")
                    visits = visits + LocalVisit(
                        m.clientMutationId, m.clientMutationId,
                        DirectVisitFact(
                            m.clientMutationId, entity,
                            occurredOn = exactDate(precision, startsOn),
                            quarterKnown = quarterKnown(precision, startsOn, endsOn),
                        )
                    )
                }
                "VISIT_UPDATE" -> {
                    val u = runCatching { json.decodeFromJsonElement(VisitUpdatePayload.serializer(), payload["visitUpdate"]!!) }.getOrNull() ?: continue
                    val occurredOn = exactDate(u.precision, u.startsOn)
                    val knownQuarter = quarterKnown(u.precision, u.startsOn, u.endsOn)
                    visits = visits.map { if (it.visitId == u.visitId) it.copy(fact = it.fact.copy(occurredOn = occurredOn,
                        quarterKnown = knownQuarter)) else it }
                }
                "ACTIVITY_SOFT_DELETE" -> {
                    val id = runCatching { json.decodeFromJsonElement(ActivitySoftDeletePayload.serializer(), payload["activitySoftDelete"]!!).activityId }.getOrNull() ?: continue
                    visits = visits.filterNot { it.activityId == id }
                    trips = trips.filterNot { it.activityId == id }
                }
                "TRIP_HISTORICAL_UPSERT" -> {
                    val t = runCatching { json.decodeFromJsonElement(TripHistoricalUpsertPayload.serializer(), payload["tripHistoricalUpsert"]!!) }.getOrNull() ?: continue
                    val id = t.tripId ?: m.clientMutationId
                    val previous = trips.firstOrNull { it.tripId == id }?.stops.orEmpty()
                    val stops = t.cityStops.filterNot { it.transit }.mapIndexed { i, s ->
                        val existing = s.stopId?.let { stopId -> previous.singleOrNull { it.id == stopId && it.entityId == s.geoEntityId } }
                            ?: previous.singleOrNull { it.entityId == s.geoEntityId }
                                ?.takeIf { t.cityStops.count { candidate -> candidate.geoEntityId == s.geoEntityId } == 1 }
                        val target = (s.visitTargetId ?: existing?.visitEntityId)
                            ?.takeUnless { it == s.geoEntityId }
                            ?.takeIf { it == existing?.visitEntityId } // Only previously server-validated targets count before sync.
                        TripStopFact(s.stopId ?: existing?.id ?: "$id:$i", s.geoEntityId,
                            occurredOn = date(s.arrivalOn ?: s.departureOn ?: t.startsOn), visitEntityId = target, roadTripId = id)
                    }
                    // A replaced trip keeps its activity; a new one is addressed by its mutation id until it syncs.
                    val activityId = trips.firstOrNull { it.tripId == id }?.activityId ?: id
                    trips = trips.filterNot { it.tripId == id } + LocalTrip(id, activityId, stops)
                }
                // FLIGHT_* mutations change flights only through the server's candidate/airport data, which the
                // offline store does not hold; COLLECTION_MEMBER_TOGGLE and prefs never change visited facts.
            }
        }
        val footprint = FootprintPolicy.evaluate(
            flights, trips.flatMap { it.stops }, visits.map { it.fact }, base.nodes, base.transitThresholdMinutes
        )
        val owned = (footprint.countedCountries + footprint.places.keys).mapNotNull { id ->
            base.tiers[id]?.let { CanonicalTpEntity(id, it, base.nodes[id]?.replacedBy.orEmpty()) }
        }
        return OptimisticFootprint(footprint, TpScoreCalculator.score(owned, base.trophyProgress), active.size, held.size)
    }

    private fun kotlinx.serialization.json.JsonObject.str(key: String): String? =
        (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank)

    /** Coarse precisions (month/year/unknown) store a normalised start date that was never typed: never project it as a day. */
    private fun exactDate(precision: String?, raw: String?): LocalDate? =
        if (precision == null || precision == "EXACT_DAY" || precision == "DATE_RANGE") date(raw) else null

    /** A DATE_RANGE proves a quarter only when both endpoints fall in the same calendar year and quarter. */
    private fun quarterKnown(precision: String?, startsRaw: String?, endsRaw: String?): Boolean {
        val starts = date(startsRaw) ?: return false
        return when (precision) {
            null, "EXACT_DAY" -> true
            "DATE_RANGE" -> {
                val ends = date(endsRaw) ?: return false
                starts.year == ends.year && (starts.monthNumber - 1) / 3 == (ends.monthNumber - 1) / 3
            }
            else -> false
        }
    }

    private fun date(raw: String?): LocalDate? = raw?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
