package io.tripventory.shared.offline

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.TripStopFact
import kotlinx.datetime.LocalDate

/** What this device already holds offline; every part is optional because any cache may be empty or never synced. */
data class LocalFootprintSources(
    val places: List<PlaceSnapshotEntryDto> = emptyList(),
    val visits: List<VisitTimelineEntryDto> = emptyList(),
    val roadTrips: List<RoadTripDto> = emptyList(),
    /** `geoEntityId` of every country the server already counts (flights included), taken from the cached Overview stats. */
    val serverCountryIds: Collection<String> = emptyList(),
)

/** The offline Footprint/`TP` shown on Overview: the server-confirmed totals plus what pending edits would add (Tier B, read-time). */
data class OfflineFootprintDelta(val newCountries: Int, val tpGain: Int?, val pendingEdits: Int, val heldBackEdits: Int) {
    val isEmpty: Boolean get() = newCountries == 0 && (tpGain ?: 0) == 0 && pendingEdits == 0 && heldBackEdits == 0
}

/**
 * Builds [LocalFootprintBase] from the offline caches (only the user's touched entities plus the places they link to,
 * `O(U)`; never the whole geo graph). Flights are not in this store, so the server's own country list seeds the base:
 * the projection is therefore shown as a delta over that known state and can never claim a country twice.
 */
object LocalFootprintBaseBuilder {
    fun build(sources: LocalFootprintSources): LocalFootprintBase {
        val nodes = linkedMapOf<String, GeoNode>()
        val tiers = linkedMapOf<String, RarityTier>()
        for (p in sources.places) {
            val type = runCatching { GeoType.valueOf(p.entityType) }.getOrNull() ?: continue
            if (type != GeoType.CITY && type != GeoType.ATTRACTION) continue
            nodes[p.geoEntityId] = GeoNode(
                id = p.geoEntityId,
                type = type,
                withinCityId = p.withinCityBoundaryParentId.takeIf { type == GeoType.ATTRACTION },
                territorialUnitIds = p.parentCountryIds,
            )
            p.rarityTier?.let { name -> RarityTier.entries.firstOrNull { it.name == name.uppercase() } }?.let { tiers[p.geoEntityId] = it }
            // Parents are only known by id here; they are the countable sovereign/territorial parents the snapshot lists.
            p.parentCountryIds.forEach { id -> if (id !in nodes) nodes[id] = GeoNode(id, GeoType.TERRITORIAL_UNIT, countsAsCountry = true) }
        }
        val serverIds = sources.serverCountryIds.toSet()
        serverIds.forEach { id -> if (id !in nodes) nodes[id] = GeoNode(id, GeoType.TERRITORIAL_UNIT, countsAsCountry = true) }

        // Derived rows are never inputs (`RV-01`): only visits the user recorded or confirmed.
        val recorded = sources.visits.filter { it.eventType == "VISIT" && it.source != "DERIVED_PROPAGATION" }.map { v ->
            val visitId = v.id.removePrefix("visit:")
            LocalVisit(visitId, v.activityId, DirectVisitFact(visitId, v.geoEntityId, occurredOn = exactDate(v.precision, v.startsOn)))
        }
        val seeded = serverIds.map { id -> LocalVisit("server:$id", "server:$id", DirectVisitFact("server:$id", id)) }
        val trips = sources.roadTrips.map { t ->
            LocalTrip(t.id, t.activityId, t.cityStops.filterNot { it.transit }.map { s ->
                TripStopFact(s.id, s.geoEntityId, occurredOn = date(s.arrivalOn ?: s.departureOn ?: t.startsOn), visitEntityId = s.visitTargetId, roadTripId = t.id)
            })
        }
        return LocalFootprintBase(trips = trips, visits = recorded + seeded, nodes = nodes, tiers = tiers)
    }

    /** Mutation types the projection reads; other queued edits (flights, toggles, prefs) change no projected number. */
    private val PROJECTED_TYPES = setOf("VISIT_CREATE", "VISIT_UPDATE", "ACTIVITY_SOFT_DELETE", "TRIP_HISTORICAL_UPSERT")

    /**
     * What the outbox adds to [base] (a delta, never an absolute number, so missing offline facts cannot understate it).
     * [tpKnown] is false when a source cache was never filled: the `TP` gain is then unknown (Tier E), not zero.
     */
    fun delta(base: LocalFootprintBase, outbox: List<PendingMutation>, tpKnown: Boolean = true): OfflineFootprintDelta {
        val relevant = outbox.filter { it.mutationType in PROJECTED_TYPES }
        val before = LocalFootprintProjection.project(base, emptyList())
        val after = LocalFootprintProjection.project(base, relevant)
        return OfflineFootprintDelta(
            newCountries = (after.footprint.countedCountries - before.footprint.countedCountries).size,
            tpGain = if (tpKnown) after.tp.total - before.tp.total else null,
            pendingEdits = after.appliedPending,
            heldBackEdits = after.heldBack,
        )
    }

    private fun exactDate(precision: String?, raw: String?): LocalDate? =
        if (precision == null || precision == "EXACT_DAY" || precision == "DATE_RANGE") date(raw) else null

    private fun date(raw: String?): LocalDate? = raw?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
}
