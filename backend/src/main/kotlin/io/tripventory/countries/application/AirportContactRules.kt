package io.tripventory.countries.application

import java.time.LocalDate
import java.util.UUID

/** Which endpoint of a landed flight produced an airport contact (`TV-340`, `AW-01/02/04/10`). */
enum class AirportContactRole {
    /** The user took off from an airport in this unit. Never counts a country by itself. */
    DEPARTURE,

    /** The user landed at an airport in this unit and the stay stayed under the transit limit. */
    TRANSIT_LANDING,

    /**
     * The user landed at an airport in this unit with a stay that reached the transit limit, but the unit is not collected under
     * the current counting options (otherwise the unit would be removed from the read).
     */
    STAY_LANDING,
}

/**
 * One eligible endpoint contact of a landed flight. [unitId] is the collection unit the airport sits in (the constituent when the
 * ISO country is split, otherwise the country); null when the airport has no resolvable unit, which is the unresolved group.
 */
data class AirportContactRead(
    val segmentId: UUID,
    val flightNumber: String,
    val role: AirportContactRole,
    val airportIata: String,
    val unitId: UUID?,
    val unitName: String?,
    val unitIso: String?,
    val localDate: LocalDate,
)

data class AirportContactLink(val flightId: UUID, val flightNumber: String, val onDate: String)

data class AirportContactAirport(
    val iata: String,
    val departures: Int,
    val transitLandings: Int,
    val stayLandings: Int,
)

/** A collection unit reached only through airports: the user has contacts there but has not collected it. */
data class AirportContactCountry(
    val unitId: UUID,
    val name: String,
    val isoAlpha2: String?,
    val departures: Int,
    val transitLandings: Int,
    val stayLandings: Int,
    val earliestOn: String,
    val latestOn: String,
    val airports: List<AirportContactAirport>,
    val links: List<AirportContactLink>,
)

data class AirportContactUnresolved(val contacts: Int, val links: List<AirportContactLink>)

data class AirportContactPage(
    val items: List<AirportContactCountry>,
    val page: Int,
    val size: Int,
    val totalCount: Int,
    val unresolved: AirportContactUnresolved,
)

/** Pure grouping of endpoint contacts; the SQL read and the paging live elsewhere. */
object AirportContactRules {
    const val MAX_LINKS = 3

    data class Grouped(val units: List<AirportContactCountry>, val unresolved: AirportContactUnresolved)

    /**
     * Removes contacts whose (segment, role) pair repeats, drops units already in [collectedUnitIds], groups the rest per unit
     * and per airport, and sorts units by name. Never infers a stop, visit or layover: each contact is only counted by its role.
     */
    fun group(contacts: List<AirportContactRead>, collectedUnitIds: Set<UUID>): Grouped {
        val distinct = contacts.distinctBy { it.segmentId to it.role }
        val unresolved = distinct.filter { it.unitId == null }
        val byUnit = distinct.filter { it.unitId != null && it.unitId !in collectedUnitIds }
            .groupBy { it.unitId!! }
        val units = byUnit.map { (unitId, unitContacts) ->
            val first = unitContacts.first()
            val airports = unitContacts.groupBy { it.airportIata }.map { (iata, airportContacts) ->
                AirportContactAirport(
                    iata = iata,
                    departures = airportContacts.count { it.role == AirportContactRole.DEPARTURE },
                    transitLandings = airportContacts.count { it.role == AirportContactRole.TRANSIT_LANDING },
                    stayLandings = airportContacts.count { it.role == AirportContactRole.STAY_LANDING },
                )
            }.sortedWith(compareByDescending<AirportContactAirport> { it.departures + it.transitLandings + it.stayLandings }.thenBy { it.iata })
            AirportContactCountry(
                unitId = unitId,
                name = first.unitName.orEmpty(),
                isoAlpha2 = first.unitIso,
                departures = unitContacts.count { it.role == AirportContactRole.DEPARTURE },
                transitLandings = unitContacts.count { it.role == AirportContactRole.TRANSIT_LANDING },
                stayLandings = unitContacts.count { it.role == AirportContactRole.STAY_LANDING },
                earliestOn = unitContacts.minOf { it.localDate }.toString(),
                latestOn = unitContacts.maxOf { it.localDate }.toString(),
                airports = airports,
                links = links(unitContacts),
            )
        }.sortedWith(compareBy({ it.name }, { it.unitId }))
        return Grouped(units, AirportContactUnresolved(unresolved.size, links(unresolved)))
    }

    /** Up to [MAX_LINKS] flight links, earliest first, one per flight. */
    private fun links(contacts: List<AirportContactRead>): List<AirportContactLink> = contacts
        .sortedWith(compareBy({ it.localDate }, { it.flightNumber }, { it.segmentId }))
        .distinctBy { it.segmentId }
        .take(MAX_LINKS)
        .map { AirportContactLink(it.segmentId, it.flightNumber, it.localDate.toString()) }
}
