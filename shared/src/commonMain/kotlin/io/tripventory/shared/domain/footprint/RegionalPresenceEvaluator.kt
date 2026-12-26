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
    ): List<RegionalPresenceProgress> =
        project(criteria, footprint, flights, independentTerritoryEvidence, bounded = false)

    /**
     * Owner reads keep at most three distinct sources per alternative, then per criterion.
     * With constant-size buckets this is O(user facts + membership edges), even for shared targets.
     * Only the reviewed fixed ISO targets may consume first-unit evidence.
     */
    fun evaluateBounded(
        criteria: List<RegionalPresenceCriterion>,
        footprint: FootprintResult,
        flights: List<FlightSegmentFact>,
        fixedIsoIds: Set<String>,
    ): List<RegionalPresenceProgress> {
        val independent = fixedIsoIds.associateWith { id ->
            footprint.territorialUnits[id].orEmpty().filter { reason ->
                // The policy appends each ancestor. A unit visit starts at the unit itself,
                // while landings and place visits reach their first unit on the second step.
                reason.path.lastOrNull() == id && when (reason.kind) {
                    BecauseKind.DIRECT_VISIT -> reason.path.size == 1
                    BecauseKind.PROPAGATED, BecauseKind.STAY_LANDING -> reason.path.size == 2
                    else -> false
                }
            }
        }
        return project(criteria, footprint, flights, independent, bounded = true)
    }

    private fun project(
        criteria: List<RegionalPresenceCriterion>,
        footprint: FootprintResult,
        flights: List<FlightSegmentFact>,
        independentTerritoryEvidence: Map<String, List<Because>>,
        bounded: Boolean,
    ): List<RegionalPresenceProgress> {
        require(criteria.map { it.id }.toSet().size == criteria.size) { "Duplicate regional criterion ID" }
        val unresolved = footprint.unresolved.mapTo(mutableSetOf()) { it.factId }
        val wanted = criteria.flatMap { it.alternatives }.toSet()
        val byTarget = mutableMapOf<RegionalPresenceTarget, MutableList<RegionalPresenceMatch>>()

        fun add(target: RegionalPresenceTarget, because: Because) {
            if (target !in wanted || because.sourceId in unresolved) return
            val bucket = byTarget.getOrPut(target) { mutableListOf() }
            val match = RegionalPresenceMatch(target, because)
            if (bounded) bucket.keepBest(match) else bucket.add(match)
        }

        for (flight in flights) {
            if (!flight.contextOnly && !flight.cancelled && footprint.landings[flight.id] == LandingClass.STAY) {
                val target = RegionalPresenceTarget(flight.arrivalAirportId, GeoType.AIRPORT)
                add(target, Because(BecauseKind.STAY_LANDING, flight.id, listOf(flight.arrivalAirportId), flight.arriveLocalDate,
                    quarterKnown = flight.precision != FlightPrecision.YEAR))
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
            val evidence = if (bounded) {
                val best = mutableListOf<RegionalPresenceMatch>()
                criterion.alternatives.forEach { target -> byTarget[target]?.forEach { best.keepBest(it) } }
                best.toList()
            } else {
                criterion.alternatives.flatMap { byTarget[it].orEmpty() }.distinct().sortedWith(order)
            }
            RegionalPresenceProgress(criterion.id, evidence)
        }
    }

    private val order = compareBy<RegionalPresenceMatch> { it.target.type.name }
        .thenBy { it.target.entityId }
        .thenBy { it.because.sourceId }
        .thenBy { it.because.kind.name }
        .thenBy { it.because.path.joinToString("/") }
        .thenBy { it.because.occurredOn?.toString().orEmpty() }
        .thenBy { it.because.sourceKind.name }

    private fun MutableList<RegionalPresenceMatch>.keepBest(match: RegionalPresenceMatch) {
        val duplicate = indexOfFirst {
            it.because.sourceId == match.because.sourceId && it.because.sourceKind == match.because.sourceKind
        }
        if (duplicate >= 0) {
            if (order.compare(this[duplicate], match) <= 0) return
            removeAt(duplicate)
        }
        val position = indexOfFirst { order.compare(match, it) < 0 }
        if (position < 0) {
            if (size < MAX_SOURCES) add(match)
        } else {
            add(position, match)
            if (size > MAX_SOURCES) removeAt(lastIndex)
        }
    }

    private const val MAX_SOURCES = 3
}
