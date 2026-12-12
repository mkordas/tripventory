package io.tripventory.shared.domain.footprint

/**
 * Collection-local alternatives, not geographic entities or new footprint propagation rules.
 * The catalogue resolver must verify the physical scope of each target. In particular,
 * ambiguous/multi-region places cannot be mapped without evidence of the qualifying side.
 */
data class RegionalPresenceTarget(val entityId: String, val type: GeoType) {
    init {
        require(entityId.isNotBlank())
        require(type in setOf(GeoType.AIRPORT, GeoType.CITY, GeoType.ATTRACTION, GeoType.TERRITORIAL_UNIT))
    }
}

data class RegionalPresenceCriterion(val id: String, val alternatives: Set<RegionalPresenceTarget>) {
    init {
        require(id.isNotBlank())
        require(alternatives.isNotEmpty())
    }
}

data class RegionalPresenceMatch(val target: RegionalPresenceTarget, val because: Because)

data class RegionalPresenceProgress(
    val criterionId: String,
    val evidence: List<RegionalPresenceMatch>,
) {
    val collected: Boolean get() = evidence.isNotEmpty()
}

/**
 * Read-only OR within a criterion, AND across the collection's criteria.
 * Uses the existing landing classification, never airport collector states or takeoffs.
 * Call with the same eligible flight facts used to produce [FootprintResult].
 * Whole-territory targets require an independently resolved, fixed-baseline footprint;
 * do not pass generic ancestor-propagated units or personal-lens country counts.
 * No synthetic visits, city credit, points, or persistence.
 */
object RegionalPresenceEvaluator {
    fun evaluate(
        criteria: List<RegionalPresenceCriterion>,
        footprint: FootprintResult,
        flights: List<FlightSegmentFact>,
        independentTerritoryEvidence: Map<String, List<Because>> = emptyMap(),
    ): List<RegionalPresenceProgress> {
        require(criteria.map { it.id }.toSet().size == criteria.size) { "Duplicate regional criterion ID" }

        val unresolved = footprint.unresolved.mapTo(mutableSetOf()) { it.factId }
        val wanted = criteria.flatMap { it.alternatives }.toSet()
        val byTarget = mutableMapOf<RegionalPresenceTarget, MutableList<Because>>()

        fun add(target: RegionalPresenceTarget, because: Because) {
            if (target in wanted && because.sourceId !in unresolved) {
                byTarget.getOrPut(target) { mutableListOf() }.add(because)
            }
        }

        for (flight in flights) {
            if (!flight.cancelled && footprint.landings[flight.id] == LandingClass.STAY) {
                val target = RegionalPresenceTarget(flight.arrivalAirportId, GeoType.AIRPORT)
                add(target, Because(BecauseKind.STAY_LANDING, flight.id, listOf(flight.arrivalAirportId), flight.arriveLocalDate))
            }
        }

        for (target in wanted) {
            val evidence = when (target.type) {
                GeoType.CITY -> footprint.cities[target.entityId].orEmpty().filter {
                    it.kind == BecauseKind.DIRECT_VISIT || it.kind == BecauseKind.TRIP_STOP ||
                        it.kind == BecauseKind.PROPAGATED
                }
                GeoType.ATTRACTION -> footprint.places[target.entityId].orEmpty().filter {
                    it.kind == BecauseKind.DIRECT_VISIT || it.kind == BecauseKind.TRIP_STOP
                }
                GeoType.TERRITORIAL_UNIT -> independentTerritoryEvidence[target.entityId].orEmpty()
                else -> emptyList()
            }
            evidence.forEach { add(target, it) }
        }

        return criteria.map { criterion ->
            val evidence = criterion.alternatives.flatMap { target ->
                byTarget[target].orEmpty().map { RegionalPresenceMatch(target, it) }
            }.distinct().sortedWith(
                compareBy<RegionalPresenceMatch> { it.target.type.name }
                    .thenBy { it.target.entityId }
                    .thenBy { it.because.sourceId }
                    .thenBy { it.because.kind.name }
                    .thenBy { it.because.path.joinToString("/") }
                    .thenBy { it.because.occurredOn?.toString().orEmpty() }
            )
            RegionalPresenceProgress(criterion.id, evidence)
        }
    }
}
