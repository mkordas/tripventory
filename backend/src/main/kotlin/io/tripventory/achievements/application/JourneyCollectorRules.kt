package io.tripventory.achievements.application

import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.LandingClass

/** Completed transport and effective, explicitly confirmed experience facts only. */
internal object JourneyCollectorRules {
    const val MANY_DOORS = "ISO_TERRITORIES_ENTERED_THREE_MODES"
    const val ISLANDS = "ISLANDS_ARRIVED_BY_SEA"
    const val SKY = "CONFIRMED_NATURAL_PHENOMENA"
    const val TRAILS = "CONFIRMED_NAMED_TRAILS"
    const val ROADS = "CONFIRMED_NAMED_ROADS"
    val EXPERIENCE_SETS = setOf(ISLANDS, SKY, TRAILS, ROADS)
    val SET_IDS = EXPERIENCE_SETS + MANY_DOORS

    private enum class Mode { AIR, ROAD, RAIL, SEA, HUMAN }

    /** Per destination, not three modes anywhere in the world. Flight segments require an international stay landing. Helicopters use confirmed transport arrivals. */
    fun manyDoors(footprint: FootprintResult, flights: List<CompletedFlightFact>, isoCountries: Set<String>): Set<String> {
        val modes = linkedMapOf<String, MutableSet<Mode>>()
        fun add(country: String, mode: Mode) { modes.getOrPut(country) { linkedSetOf() }.add(mode) }
        val territoryBySource = linkedMapOf<String, MutableSet<String>>()
        for ((country, evidence) in footprint.territorialUnits) {
            if (country in isoCountries) evidence.forEach { territoryBySource.getOrPut(it.sourceId) { linkedSetOf() }.add(country) }
        }
        for (flight in uniqueFlightEvents(flights)) {
            val segmentId = flight.segmentId ?: continue
            val from = flight.originTerritoryId?.toString() ?: continue
            val to = flight.destinationTerritoryId?.toString() ?: continue
            if (flight.actualEndpointKnown && flight.originAirportId != flight.destinationAirportId && from != to &&
                flight.originTerritoryIso3 != null && flight.destinationTerritoryIso3 != null &&
                flight.originTerritoryIso3 != flight.destinationTerritoryIso3 &&
                footprint.landings[segmentId] == LandingClass.STAY && to in isoCountries &&
                territoryBySource[segmentId]?.singleOrNull() == to) add(to, Mode.AIR)
        }
        for (arrival in footprint.transportArrivals) {
            val from = territoryBySource[arrival.previousStopId]?.singleOrNull() ?: continue
            val to = territoryBySource[arrival.stopId]?.singleOrNull() ?: continue
            if (from == to) continue
            val mode = when (arrival.mode) {
                TravelMode.CAR, TravelMode.BUS, TravelMode.CAMPER, TravelMode.MOTORCYCLE -> Mode.ROAD
                TravelMode.TRAIN -> Mode.RAIL
                TravelMode.FERRY -> Mode.SEA
                TravelMode.HELICOPTER -> Mode.AIR
                TravelMode.BICYCLE, TravelMode.WALKING, TravelMode.HIKING -> Mode.HUMAN
                TravelMode.OTHER, TravelMode.UNKNOWN -> continue
            }
            add(to, mode)
        }
        return modes.filterValues { it.size >= 3 }.keys
    }

    /** One member has one or more sufficient alternatives, each requiring ALL exact criterion keys. */
    data class ExperienceMember(val setId: String, val memberId: String, val alternatives: List<Set<String>>)

    fun experiences(footprint: FootprintResult, roster: List<ExperienceMember>): Map<String, Set<String>> {
        val confirmed = footprint.confirmedExperiences.mapNotNullTo(hashSetOf()) { fact ->
            fact.criterionSlug?.let { "${fact.parentAttractionId}/$it" }
        }
        return EXPERIENCE_SETS.associateWith { set ->
            roster.filter { it.setId == set && it.alternatives.any(confirmed::containsAll) }.mapTo(linkedSetOf()) { it.memberId }
        }
    }

    data class FerryPair(val originGeoname: Long, val destinationGeoname: Long, val islandId: String)

    /** Only reviewed directed port pairs; a ferry ticket, transit stop or island-looking name cannot establish island presence. */
    fun ferryIslands(footprint: FootprintResult, identities: Map<String, Set<Long>>, pairs: List<FerryPair>): Set<String> {
        val roster = pairs.associateBy { it.originGeoname to it.destinationGeoname }
        return footprint.transportArrivals.filter { it.mode == TravelMode.FERRY }.mapNotNullTo(linkedSetOf()) { arrival ->
            val from = identities[arrival.fromCityId]?.singleOrNull() ?: return@mapNotNullTo null
            val to = identities[arrival.toCityId]?.singleOrNull() ?: return@mapNotNullTo null
            roster[from to to]?.islandId
        }
    }
}
