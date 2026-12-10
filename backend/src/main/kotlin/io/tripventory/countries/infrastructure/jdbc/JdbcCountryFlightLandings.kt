package io.tripventory.countries.infrastructure.jdbc

import io.tripventory.countries.application.FlightLanding
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

internal class JdbcCountryFlightLandings(private val jdbc: JdbcTemplate) {
    private data class Flight(
        val departure: CountryDeparture,
        val arrival: CountryArrival,
        val landed: Boolean,
        val destinationId: UUID,
        val scheduledDepartureDate: LocalDate,
        val flightNumber: String,
        val overrideMode: String?,
    )

    private data class Destination(
        val airportId: UUID,
        val countryId: UUID,
        val countryName: String,
        val iso: String?,
        val constituentId: UUID?,
        val constituentName: String?,
    )

    fun find(userId: UUID, thresholdMinutes: Int, includeIata: Boolean): List<FlightLanding> {
        val flights = jdbc.query(
            """SELECT f.activity_id, f.flight_status, f.flight_number, f.origin_airport_id,
                      CASE WHEN f.flight_status = 'DIVERTED'
                           THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id)
                           ELSE f.destination_airport_id END AS destination_id,
                      COALESCE(f.scheduled_departure_local::date, f.scheduled_departure_date) AS scheduled_dep_date,
                      COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep_at,
                      COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date) AS dep_date,
                      COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arr_at,
                      COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) AS arr_date,
                      stay_override.mode
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                 LEFT JOIN flight_country_stay_override stay_override ON stay_override.activity_id = f.activity_id
                WHERE f.user_id = ? AND f.flight_status IN ('COMPLETED', 'DIVERTED', 'PLANNED')
                ORDER BY COALESCE(f.actual_arrival_at, f.scheduled_arrival_at,
                                  f.scheduled_arrival_date::timestamp AT TIME ZONE 'UTC'), f.activity_id""".trimIndent(),
            { rs, _ ->
                val id = rs.getObject("activity_id", UUID::class.java)
                Flight(
                    CountryDeparture(id, rs.getObject("origin_airport_id", UUID::class.java),
                        rs.getTimestamp("dep_at")?.toInstant(), rs.getObject("dep_date", LocalDate::class.java)),
                    CountryArrival(id, rs.getTimestamp("arr_at")?.toInstant(), rs.getObject("arr_date", LocalDate::class.java)),
                    rs.getString("flight_status") != "PLANNED",
                    rs.getObject("destination_id", UUID::class.java),
                    rs.getObject("scheduled_dep_date", LocalDate::class.java),
                    rs.getString("flight_number").orEmpty(),
                    rs.getString("mode"),
                )
            }, userId
        )
        val landed = flights.filter { it.landed }
        if (landed.isEmpty()) return emptyList()
        val destinations = destinations(landed.map { it.destinationId }.distinct().toTypedArray())
        val codes = if (includeIata) iataCodes(landed) else null
        val onward = CountryOnwardFlights(flights.map { it.departure }, landed.map { it.arrival })
        val threshold = Duration.ofMinutes(thresholdMinutes.toLong())
        return landed.mapNotNull { flight ->
            val destination = destinations[flight.destinationId] ?: return@mapNotNull null
            val arrival = flight.arrival
            val next = onward.next(arrival)?.takeIf { it.airportId == destination.airportId }
            val stay = if (arrival.at != null && next?.at != null) Duration.between(arrival.at, next.at) else null
            val override = flight.overrideMode
            val counted = when (override) {
                "COUNT" -> true
                "TRANSIT" -> false
                else -> next == null || (stay?.let { it >= threshold } ?: (next.date != arrival.date))
            }
            FlightLanding(
                flightId = arrival.id,
                flightNumber = flight.flightNumber,
                originIata = codes?.on(flight.departure.airportId, flight.scheduledDepartureDate).orEmpty(),
                destinationIata = codes?.on(flight.destinationId, arrival.date).orEmpty(),
                countryId = destination.countryId,
                countryName = destination.countryName,
                countryIsoAlpha2 = destination.iso,
                arrivedOn = arrival.date.toString(),
                stayMinutes = stay?.let { (it.seconds + 30) / 60 },
                counted = counted,
                overrideMode = override,
                transitThresholdMinutes = thresholdMinutes,
                constituentId = destination.constituentId,
                constituentName = destination.constituentName,
            )
        }
    }

    private fun destinations(ids: Array<UUID>): Map<UUID, Destination> = jdbc.query(
        """SELECT airport.geo_entity_id, country.id AS country_id, country.canonical_name,
                  unit.iso_3166_1_alpha2, constituent.constituent_id, constituent_entity.canonical_name AS constituent_name
             FROM airport_detail airport
             JOIN geo_entity country ON country.id = airport.country_geo_entity_id
             $AIRPORT_CONSTITUENT_LATERAL
             LEFT JOIN geo_entity constituent_entity ON constituent_entity.id = constituent.constituent_id
             LEFT JOIN territorial_unit_detail unit ON unit.geo_entity_id = country.id
            WHERE airport.geo_entity_id = ANY(?)""".trimIndent(),
        { rs, _ ->
            Destination(rs.getObject("geo_entity_id", UUID::class.java), rs.getObject("country_id", UUID::class.java),
                rs.getString("canonical_name"), rs.getString("iso_3166_1_alpha2"),
                rs.getObject("constituent_id", UUID::class.java), rs.getString("constituent_name"))
        }, ids
    ).associateBy { it.airportId }

    // Fetch lineage once per touched airport. Most airports use their current code for every date.
    private fun iataCodes(flights: List<Flight>): IataCodes {
        val airportIds = buildSet {
            flights.forEach {
                add(it.departure.airportId)
                add(it.destinationId)
            }
        }.toTypedArray()
        val current = jdbc.query(
            "SELECT geo_entity_id, btrim(current_iata_code) FROM airport_detail WHERE geo_entity_id = ANY(?)",
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) }, airportIds
        ).toMap()
        val lineage = jdbc.query(
            """SELECT geo_entity_id, upper(identifier_value), valid_from, valid_to
                 FROM geo_entity_identifier
                WHERE geo_entity_id = ANY(?) AND identifier_type = 'IATA_LINEAGE'
                ORDER BY valid_from DESC NULLS LAST""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) to
                IataValidity(rs.getString(2), rs.getObject(3, LocalDate::class.java), rs.getObject(4, LocalDate::class.java)) },
            airportIds
        ).groupBy({ it.first }, { it.second })
        return IataCodes(current, lineage)
    }

    private data class IataCodes(val current: Map<UUID, String?>, val lineage: Map<UUID, List<IataValidity>>) {
        fun on(airport: UUID, date: LocalDate): String? =
            lineage[airport]?.firstOrNull { it.includes(date) }?.code ?: current[airport]
    }

    private data class IataValidity(val code: String, val from: LocalDate?, val through: LocalDate?) {
        fun includes(date: LocalDate) = (from == null || from <= date) && (through == null || date <= through)
    }
}
