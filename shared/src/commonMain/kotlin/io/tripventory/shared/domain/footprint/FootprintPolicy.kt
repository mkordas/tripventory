package io.tripventory.shared.domain.footprint

import kotlinx.datetime.LocalDate

/**
 * Pure read-time footprint derivation over a user's touched facts (`O(U)`), never persisted (`RV-01`).
 * Take-off never counts a country; only stay landings do. `AIRPORT -> CITY` is never inferred (`OD-01`).
 */
object FootprintPolicy {
    const val DEFAULT_TRANSIT_THRESHOLD_MINUTES = 360

    fun evaluate(
        flights: List<FlightSegmentFact>,
        stops: List<TripStopFact>,
        visits: List<DirectVisitFact>,
        nodes: Map<String, GeoNode>,
        transitThresholdMinutes: Int = DEFAULT_TRANSIT_THRESHOLD_MINUTES,
        achievements: List<AchievementVisitFact> = emptyList(),
    ): FootprintResult {
        val active = flights.filter { !it.cancelled }
        val classifier = LandingClassifier(active, transitThresholdMinutes)
        // Context-only flights (plans) inform the classifier but never become landings or evidence.
        val eligible = active.filter { !it.contextOnly }
        val landings = eligible.associate { it.id to classifier.classify(it) }

        val takeoffs = mutableMapOf<String, Int>()
        val stay = mutableMapOf<String, Int>()
        val transit = mutableMapOf<String, Int>()
        val ground = mutableMapOf<String, Int>()
        val airportEvidence = linkedMapOf<String, MutableList<AirportEndpointEvidence>>()
        eligible.forEach { f ->
            takeoffs[f.departureAirportId] = (takeoffs[f.departureAirportId] ?: 0) + 1
            airportEvidence.getOrPut(f.departureAirportId) { mutableListOf() } +=
                AirportEndpointEvidence(EvidenceSourceKind.FLIGHT, f.id, AirportEvidenceRole.DEPARTURE, f.departLocalDate)
            val isStay = landings.getValue(f.id) == LandingClass.STAY
            val map = if (isStay) stay else transit
            map[f.arrivalAirportId] = (map[f.arrivalAirportId] ?: 0) + 1
            airportEvidence.getOrPut(f.arrivalAirportId) { mutableListOf() } +=
                AirportEndpointEvidence(
                    EvidenceSourceKind.FLIGHT,
                    f.id,
                    if (isStay) AirportEvidenceRole.ARRIVAL_STAY else AirportEvidenceRole.ARRIVAL_TRANSIT,
                    f.arriveLocalDate,
                )
        }

        val cities = linkedMapOf<String, MutableList<Because>>()
        val units = linkedMapOf<String, MutableList<Because>>()
        val unresolved = mutableListOf<UnresolvedFact>()
        val places = linkedMapOf<String, MutableList<Because>>()

        fun addUnit(unitId: String, because: Because) { units.getOrPut(unitId) { mutableListOf() } += because }

        // Repeated facts at the same geography share immutable path templates, never fact IDs or dates.
        // Resolve each distinct path once per evaluation, retaining the original DFS order and cycle guard.
        val unitPaths = mutableMapOf<List<String>, List<List<String>>>()
        fun propagateUnit(
            unitId: String,
            kind: BecauseKind,
            source: String,
            path: List<String>,
            on: LocalDate?,
            quarterKnown: Boolean = on != null,
            sourceKind: EvidenceSourceKind = kind.defaultSourceKind(),
        ) {
            val paths = unitPaths.getOrPut(path) {
                val seen = mutableSetOf<String>()
                buildList {
                    fun walk(id: String, p: List<String>) {
                        if (!seen.add(id)) return
                        add(p)
                        nodes[id]?.territorialUnitIds?.forEach { walk(it, p + it) }
                    }
                    walk(unitId, path)
                }
            }
            paths.forEach { p -> addUnit(p.last(), Because(kind, source, p, on, quarterKnown, sourceKind)) }
        }

        // Every explicitly selected country side of a transboundary entity (one visit can span several); none selected stays unresolved.
        fun containingUnits(node: GeoNode, selected: List<String>, factId: String): List<String> {
            if (node.territorialUnitIds.size <= 1) return listOfNotNull(node.territorialUnitIds.firstOrNull())
            val chosen = selected.distinct().filter { it in node.territorialUnitIds }
            if (chosen.isEmpty()) unresolved += UnresolvedFact(factId, node.id, "transboundary entity needs an explicit country-side selection")
            return chosen
        }

        fun containingUnit(node: GeoNode, selected: String?, factId: String): String? =
            containingUnits(node, listOfNotNull(selected), factId).firstOrNull()

        fun touch(factId: String, entityId: String, selectedUnits: List<String>, kind: BecauseKind, on: LocalDate?,
                  quarterKnown: Boolean = on != null) {
            val node = nodes[entityId] ?: run {
                unresolved += UnresolvedFact(factId, entityId, "entity not loaded"); return
            }
            val originKind = kind.defaultSourceKind()
            when (node.type) {
                GeoType.AIRPORT -> {
                    ground[entityId] = (ground[entityId] ?: 0) + 1 // airport only; no city, no country
                    airportEvidence.getOrPut(entityId) { mutableListOf() } +=
                        AirportEndpointEvidence(originKind, factId, AirportEvidenceRole.GROUND_VISIT, on)
                }
                GeoType.TRANSPORT_HUB -> places.getOrPut(entityId) { mutableListOf() } += Because(kind, factId, listOf(entityId), on, quarterKnown, originKind)
                GeoType.TERRITORIAL_UNIT -> if (node.replacedBy.isNotEmpty()) {
                    unresolved += UnresolvedFact(factId, entityId, "replaced unit needs a constituent selection")
                } else propagateUnit(entityId, kind, factId, listOf(entityId), on, quarterKnown, originKind)
                GeoType.CITY -> {
                    cities.getOrPut(entityId) { mutableListOf() } += Because(kind, factId, listOf(entityId), on, quarterKnown, originKind)
                    containingUnits(node, selectedUnits, factId).forEach { propagateUnit(it, BecauseKind.PROPAGATED, factId, listOf(entityId, it), on, quarterKnown, originKind) }
                }
                GeoType.ATTRACTION -> {
                    places.getOrPut(entityId) { mutableListOf() } += Because(kind, factId, listOf(entityId), on, quarterKnown, originKind)
                    val city = node.withinCityId
                    if (city != null) cities.getOrPut(city) { mutableListOf() } += Because(BecauseKind.PROPAGATED, factId, listOf(entityId, city), on, quarterKnown, originKind)
                    // Direct territorial link wins; otherwise inherit through the city (still one explicit hop).
                    val viaCity = city?.let { nodes[it] }
                    val unitIds = if (node.territorialUnitIds.isNotEmpty()) containingUnits(node, selectedUnits, factId)
                    else viaCity?.let { containingUnits(it, selectedUnits, factId) }.orEmpty()
                    unitIds.forEach { propagateUnit(it, BecauseKind.PROPAGATED, factId, listOf(entityId, it), on, quarterKnown, originKind) }
                }
            }
        }

        stops.forEach { stop ->
            // A reviewed city-equivalent is one visit, not an additional direct-visit episode.
            // If identity data is missing or stale, keep the genuine city stop visible and never credit a wrong attraction.
            val target = stop.visitEntityId?.let(nodes::get)
                ?.takeIf { it.type == GeoType.ATTRACTION && it.withinCityId == stop.entityId && nodes[stop.entityId]?.type == GeoType.CITY }
            touch(stop.id, target?.id ?: stop.entityId, listOfNotNull(stop.selectedTerritorialUnitId), BecauseKind.TRIP_STOP, stop.occurredOn)
        }
        visits.forEach { touch(it.id, it.entityId, it.allSelectedTerritorialUnitIds, BecauseKind.DIRECT_VISIT, it.occurredOn, it.quarterKnown) }

        // A confirmation supplies parent credit. Observation geography is independent of the parent's geography.
        achievements.forEach { fact ->
            places.getOrPut(fact.parentAttractionId) { mutableListOf() } +=
                Because(BecauseKind.ATTRACTION_ACHIEVEMENT, fact.id, listOf(fact.parentAttractionId), fact.occurredOn)
        }

        // Only qualifying stay landings derive a country; the airport's own unit edge is used, never a city.
        eligible.filter { landings.getValue(it.id) == LandingClass.STAY }.forEach { f ->
            val airport = nodes[f.arrivalAirportId]
            if (airport == null) {
                unresolved += UnresolvedFact(f.id, f.arrivalAirportId, "airport not loaded")
            } else {
                containingUnit(airport, null, f.id)?.let {
                    propagateUnit(it, BecauseKind.STAY_LANDING, f.id, listOf(f.arrivalAirportId, it), f.arriveLocalDate, f.precision != FlightPrecision.YEAR)
                }
            }
        }

        val airportIds = (takeoffs.keys + stay.keys + transit.keys + ground.keys).toSet().sorted()
        val airports = airportIds.associateWith {
            AirportFootprint(it, takeoffs[it] ?: 0, stay[it] ?: 0, transit[it] ?: 0, ground[it] ?: 0)
        }
        val counted = units.keys.filter { id ->
            nodes[id]?.let { it.countsAsCountry && it.replacedBy.isEmpty() } == true
        }.toSet()
        val stopsById = stops.groupBy { it.id }.mapNotNull { (id, rows) ->
            rows.distinct().singleOrNull()?.let { id to it }
        }.toMap()
        val arrivals = stopsById.values.mapNotNull { stop ->
            val previous = stop.previousStopId?.let(stopsById::get) ?: return@mapNotNull null
            val mode = stop.travelMode ?: return@mapNotNull null
            if (previous.travelMode != mode || previous.entityId == stop.entityId ||
                nodes[previous.entityId]?.type != GeoType.CITY || nodes[stop.entityId]?.type != GeoType.CITY) return@mapNotNull null
            TransportArrivalFact(previous.id, stop.id, previous.entityId, stop.entityId, mode)
        }
        return FootprintResult(airports, landings, cities, units, counted, unresolved, places, arrivals, achievements, airportEvidence)
    }
}
