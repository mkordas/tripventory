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
        // Onward-flight candidates per departure airport, pre-sorted by the tie-break order, so each landing is O(log n).
        val departuresByAirport = active.groupBy { it.departureAirportId }.mapValues { it.value.sortedWith(onwardOrder) }
        val landings = active.associate { it.id to classifyAmong(it, departuresByAirport[it.arrivalAirportId].orEmpty(), transitThresholdMinutes) }

        val takeoffs = mutableMapOf<String, Int>()
        val stay = mutableMapOf<String, Int>()
        val transit = mutableMapOf<String, Int>()
        val ground = mutableMapOf<String, Int>()
        active.forEach { f ->
            takeoffs[f.departureAirportId] = (takeoffs[f.departureAirportId] ?: 0) + 1
            val map = if (landings.getValue(f.id) == LandingClass.STAY) stay else transit
            map[f.arrivalAirportId] = (map[f.arrivalAirportId] ?: 0) + 1
        }

        val cities = linkedMapOf<String, MutableList<Because>>()
        val units = linkedMapOf<String, MutableList<Because>>()
        val unresolved = mutableListOf<UnresolvedFact>()
        val places = linkedMapOf<String, MutableList<Because>>()

        fun addUnit(unitId: String, because: Because) { units.getOrPut(unitId) { mutableListOf() } += because }

        // Walks a unit and its ancestors; the visited set stops cycles in bad data.
        fun propagateUnit(unitId: String, kind: BecauseKind, source: String, path: List<String>, on: LocalDate?) {
            val seen = mutableSetOf<String>()
            fun walk(id: String, p: List<String>) {
                if (!seen.add(id)) return
                addUnit(id, Because(kind, source, p, on))
                nodes[id]?.territorialUnitIds?.forEach { walk(it, p + it) }
            }
            walk(unitId, path)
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

        fun touch(factId: String, entityId: String, selectedUnits: List<String>, kind: BecauseKind, on: LocalDate?) {
            val node = nodes[entityId] ?: run {
                unresolved += UnresolvedFact(factId, entityId, "entity not loaded"); return
            }
            when (node.type) {
                GeoType.AIRPORT -> { ground[entityId] = (ground[entityId] ?: 0) + 1 } // airport only; no city, no country
                GeoType.TRANSPORT_HUB -> places.getOrPut(entityId) { mutableListOf() } += Because(kind, factId, listOf(entityId), on)
                GeoType.TERRITORIAL_UNIT -> if (node.replacedBy.isNotEmpty()) {
                    unresolved += UnresolvedFact(factId, entityId, "replaced unit needs a constituent selection")
                } else propagateUnit(entityId, kind, factId, listOf(entityId), on)
                GeoType.CITY -> {
                    cities.getOrPut(entityId) { mutableListOf() } += Because(kind, factId, listOf(entityId), on)
                    containingUnits(node, selectedUnits, factId).forEach { propagateUnit(it, BecauseKind.PROPAGATED, factId, listOf(entityId, it), on) }
                }
                GeoType.ATTRACTION -> {
                    places.getOrPut(entityId) { mutableListOf() } += Because(kind, factId, listOf(entityId), on)
                    val city = node.withinCityId
                    if (city != null) cities.getOrPut(city) { mutableListOf() } += Because(BecauseKind.PROPAGATED, factId, listOf(entityId, city), on)
                    // Direct territorial link wins; otherwise inherit through the city (still one explicit hop).
                    val viaCity = city?.let { nodes[it] }
                    val unitIds = if (node.territorialUnitIds.isNotEmpty()) containingUnits(node, selectedUnits, factId)
                    else viaCity?.let { containingUnits(it, selectedUnits, factId) }.orEmpty()
                    unitIds.forEach { propagateUnit(it, BecauseKind.PROPAGATED, factId, listOf(entityId, it), on) }
                }
            }
        }

        stops.forEach { touch(it.id, it.entityId, listOfNotNull(it.selectedTerritorialUnitId), BecauseKind.TRIP_STOP, it.occurredOn) }
        visits.forEach { touch(it.id, it.entityId, it.allSelectedTerritorialUnitIds, BecauseKind.DIRECT_VISIT, it.occurredOn) }

        // A confirmation supplies parent credit. Observation geography is independent of the parent's geography.
        achievements.forEach { fact ->
            places.getOrPut(fact.parentAttractionId) { mutableListOf() } +=
                Because(BecauseKind.ATTRACTION_ACHIEVEMENT, fact.id, listOf(fact.parentAttractionId), fact.occurredOn)
        }

        // Only qualifying stay landings derive a country; the airport's own unit edge is used, never a city.
        active.filter { landings.getValue(it.id) == LandingClass.STAY }.forEach { f ->
            val airport = nodes[f.arrivalAirportId]
            if (airport == null) {
                unresolved += UnresolvedFact(f.id, f.arrivalAirportId, "airport not loaded")
            } else {
                containingUnit(airport, null, f.id)?.let {
                    propagateUnit(it, BecauseKind.STAY_LANDING, f.id, listOf(f.arrivalAirportId, it), f.arriveLocalDate)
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
        return FootprintResult(airports, landings, cities, units, counted, unresolved, places)
    }

    private val onwardOrder = compareBy<FlightSegmentFact>({ it.departLocalDate }, { it.departUtcMs ?: Long.MAX_VALUE }, { it.id })

    /** Classifies the landing of [f] (`RV-02`, `FP-02`) against every active flight. */
    fun classify(f: FlightSegmentFact, active: List<FlightSegmentFact>, thresholdMinutes: Int): LandingClass =
        classifyAmong(f, active.filter { it.departureAirportId == f.arrivalAirportId }.sortedWith(onwardOrder), thresholdMinutes)

    /** [departures] must be the active flights leaving [f]'s arrival airport, sorted by [onwardOrder]. */
    private fun classifyAmong(f: FlightSegmentFact, departures: List<FlightSegmentFact>, thresholdMinutes: Int): LandingClass {
        when (f.landingOverride) {
            LandingOverride.COUNT -> return LandingClass.STAY
            LandingOverride.TRANSIT -> return LandingClass.TRANSIT
            null -> Unit
        }
        // First candidate on or after the arrival date, in tie-break order, that is not f itself and does not leave before it lands.
        var lo = 0
        var hi = departures.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (departures[mid].departLocalDate < f.arriveLocalDate) lo = mid + 1 else hi = mid
        }
        val onward = (lo until departures.size).asSequence().map { departures[it] }.firstOrNull {
            it.id != f.id && !(it.departUtcMs != null && f.arriveUtcMs != null && it.departUtcMs < f.arriveUtcMs)
        } ?: return LandingClass.STAY
        // Missing UTC instants are treated as DATE_ONLY: nothing is fabricated.
        val arrive = f.arriveUtcMs.takeIf { f.precision == FlightPrecision.TIMED }
        val depart = onward.departUtcMs.takeIf { onward.precision == FlightPrecision.TIMED }
        return if (arrive != null && depart != null) {
            val stayMinutes = (depart - arrive) / 60_000
            if (stayMinutes >= thresholdMinutes) LandingClass.STAY else LandingClass.TRANSIT
        } else {
            if (onward.departLocalDate == f.arriveLocalDate) LandingClass.TRANSIT else LandingClass.STAY
        }
    }
}
