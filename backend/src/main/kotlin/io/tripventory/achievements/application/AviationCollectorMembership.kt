package io.tripventory.achievements.application

import io.tripventory.aviation.application.AircraftTypeEntry
import io.tripventory.aviation.application.AirlineCatalog
import io.tripventory.aviation.application.AirlineEntry
import java.util.Locale

/** Additional named sets for the existing declarative evaluator; no independent TP or stored unlocks. */
internal class AviationCollectorMembership(
    aircraft: List<AircraftTypeEntry>,
    airlines: List<AirlineEntry>,
) {
    private val types = aircraft.associateBy { it.icao }
    private val byCode = airlines.flatMap { airline ->
        listOfNotNull(airline.icao, airline.iata).distinct().map { it to airline }
    }.groupBy({ it.first }, { it.second })

    fun resolve(inputs: AchievementInputs): Map<String, Set<String>> = resolveWithCalendar(inputs).collected

    fun resolveWithCalendar(inputs: AchievementInputs): ResolvedMembership {
        val events = inputs.completedFlightFacts?.let(::uniqueFlightEvents)
        val counts = events?.mapNotNull { it.departureMonth?.takeIf { month -> month in 1..12 } }
            ?.groupingBy { it }?.eachCount()
        return ResolvedMembership(
            collected = collect(inputs, events, counts.orEmpty().keys),
            tpEntities = emptyList(),
            monthlyFlights = counts?.let { byMonth -> (1..12).map { byMonth[it] ?: 0 } },
        )
    }

    private fun collect(
        inputs: AchievementInputs,
        uniqueEvents: List<CompletedFlightFact>?,
        months: Set<Int>,
    ): Map<String, Set<String>> = buildMap {
        val knownTypes = inputs.aircraftTypeIds.mapNotNull { types[it.trim().uppercase(Locale.ROOT)] }.distinct()
        put("KNOWN_AIRCRAFT_TYPES", knownTypes.mapTo(linkedSetOf()) { it.icao })
        put("AIRCRAFT_FAMILIES", knownTypes.mapTo(linkedSetOf()) { "${it.manufacturer}:${it.family}" })
        put("AIRCRAFT_MANUFACTURERS", knownTypes.mapTo(linkedSetOf()) { it.manufacturer })
        put("PROPELLER_FAMILIES", knownTypes.filter { it.propulsion in setOf("PISTON", "TURBOPROP") }
            .mapTo(linkedSetOf()) { "${it.manufacturer}:${it.family}" })
        put("CLASSIC_AIRCRAFT", knownTypes.filter { it.classic }.mapTo(linkedSetOf()) { it.icao })
        val endpoints = inputs.completedFlightFacts?.flatMapTo(linkedSetOf()) { fact ->
            if (fact.actualEndpointKnown) listOf(fact.originAirportId, fact.destinationAirportId) else listOf(fact.originAirportId)
        } ?: inputs.airportIds
        put("FLOWN_AIRPORTS", endpoints.intersect(inputs.airportIds).mapTo(linkedSetOf()) { it.toString() })

        // ID-only consumers cannot manufacture event counts. Real history and event-aware reveals pass the same facts.
        val events = inputs.completedFlightFacts ?: return@buildMap
        requireNotNull(uniqueEvents)
        // One deterministic segment per maker, even across several models and repeated imports.
        val makerWitnesses = mutableMapOf<String, String>()
        for (flight in uniqueEvents) {
            val type = types[flight.aircraftTypeCode?.trim()?.uppercase(Locale.ROOT)] ?: continue
            val setId = makerSets[type.manufacturer] ?: continue
            makerWitnesses.merge(setId, requireNotNull(flight.segmentId), ::minOf)
        }
        makerSets.values.forEach { id -> put(id, setOfNotNull(makerWitnesses[id])) }
        put("COMPLETED_FLIGHTS", uniqueEvents.mapNotNullTo(linkedSetOf()) { it.segmentId })
        val distanceWitnesses = measuredFlights(events)
        if (events.isEmpty() || distanceWitnesses.isNotEmpty()) {
            put(DISTANCE_SET, distanceWitnesses.mapNotNullTo(linkedSetOf()) { it.segmentId })
        }
        val routes = uniqueEvents.filter { it.actualEndpointKnown && it.originAirportId != it.destinationAirportId }
        fun route(fact: CompletedFlightFact) =
            listOf(fact.originAirportId.toString(), fact.destinationAirportId.toString()).sorted().joinToString(":")
        put("FLOWN_ROUTES", routes.mapTo(linkedSetOf(), ::route))
        val carrierFacts = uniqueEvents.mapNotNull { fact -> resolveCarrier(fact)?.let { fact to it } }
        fun key(airline: AirlineEntry) = "${airline.icao}:${airline.activeFrom}"
        put("RECORDED_CARRIERS", carrierFacts.mapTo(linkedSetOf()) { key(it.second) })
        put("CARRIER_COUNTRIES", carrierFacts.mapTo(linkedSetOf()) { it.second.country })
        put("HISTORICAL_CARRIERS", carrierFacts.filter { it.second.activeTo != null }.mapTo(linkedSetOf()) { key(it.second) })
        // A comparison requires an explicit operating carrier; ticketed fallback cannot prove the aircraft operator.
        val operatorsByRoute = carrierFacts.filter { (fact, _) ->
            !fact.operatingCarrierCode.isNullOrBlank() && fact.actualEndpointKnown && fact.originAirportId != fact.destinationAirportId
        }.groupBy({ route(it.first) }, { key(it.second) })
        put("MULTI_CARRIER_ROUTES", operatorsByRoute.filterValues { it.toSet().size >= 2 }.keys)
        put("FLIGHT_MONTHS", months.mapTo(linkedSetOf()) { it.toString() })
        put("FLIGHT_YEARS", uniqueEvents.mapNotNullTo(linkedSetOf()) { it.departureYear?.toString() })
    }

    /** OD-54: code reuse requires the recorded year; overlapping/ambiguous code eras never qualify. */
    private fun resolveCarrier(fact: CompletedFlightFact): AirlineEntry? {
        val year = fact.departureYear ?: return null
        val code = (fact.operatingCarrierCode?.takeIf { it.isNotBlank() } ?: fact.marketingCarrierCode)
            ?.trim()?.uppercase(Locale.ROOT) ?: return null
        return byCode[code].orEmpty().filter {
            year >= it.activeFrom && (it.activeTo == null || year <= it.activeTo)
        }.distinct().singleOrNull()
    }

    fun measuredCounts(inputs: AchievementInputs): Map<String, Int> {
        val events = inputs.completedFlightFacts ?: return emptyMap()
        val witnesses = measuredFlights(events)
        if (events.isNotEmpty() && witnesses.isEmpty()) return emptyMap()
        val kilometres = witnesses.sumOf { it.distanceKm!! }
        return mapOf(DISTANCE_SET to kilometres.coerceAtMost(Int.MAX_VALUE.toDouble()).toInt())
    }

    private fun measuredFlights(events: List<CompletedFlightFact>) = uniqueFlightEvents(events).filter { fact ->
        fact.actualEndpointKnown && fact.distanceKm?.let { it.isFinite() && it >= 0.0 } == true
    }

    companion object {
        const val DISTANCE_SET = "FLOWN_DISTANCE_KM"

        private val makerSets = mapOf(
            "Airbus" to "FLOWN_MAKER_AIRBUS",
            "Boeing" to "FLOWN_MAKER_BOEING",
            "Embraer" to "FLOWN_MAKER_EMBRAER",
            "de Havilland Canada" to "FLOWN_MAKER_DHC",
            "ATR" to "FLOWN_MAKER_ATR",
            "Bombardier" to "FLOWN_MAKER_BOMBARDIER",
            "McDonnell Douglas" to "FLOWN_MAKER_MCDONNELL_DOUGLAS",
            "Cessna" to "FLOWN_MAKER_CESSNA",
            "Fokker" to "FLOWN_MAKER_FOKKER",
            "Saab" to "FLOWN_MAKER_SAAB",
            "Beechcraft" to "FLOWN_MAKER_BEECHCRAFT",
            "BAE Systems" to "FLOWN_MAKER_BAE_SYSTEMS",
        )

        val SET_IDS = setOf(
            "KNOWN_AIRCRAFT_TYPES", "AIRCRAFT_FAMILIES", "AIRCRAFT_MANUFACTURERS", "PROPELLER_FAMILIES",
            "CLASSIC_AIRCRAFT", "FLOWN_AIRPORTS", "COMPLETED_FLIGHTS", "FLOWN_ROUTES", "RECORDED_CARRIERS",
            "CARRIER_COUNTRIES", "HISTORICAL_CARRIERS", "MULTI_CARRIER_ROUTES", "FLIGHT_MONTHS", "FLIGHT_YEARS", DISTANCE_SET,
        ) + makerSets.values

        fun fromCatalogue(aircraft: List<AircraftTypeEntry>): AviationCollectorMembership {
            val text = checkNotNull(AviationCollectorMembership::class.java.classLoader.getResourceAsStream("catalogue/airlines.tsv"))
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            return AviationCollectorMembership(aircraft, AirlineCatalog.parse(text))
        }
    }
}
