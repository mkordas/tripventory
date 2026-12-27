package io.tripventory.countries.infrastructure.jdbc

import io.tripventory.countries.application.AirportContactRead
import io.tripventory.countries.application.AirportContactRole
import io.tripventory.countries.application.CountryFlightOverview
import io.tripventory.countries.application.FlightAirportRead
import io.tripventory.countries.application.FlightLanding
import io.tripventory.countries.application.OverviewFlightRead
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.LandingClassifier
import io.tripventory.shared.domain.footprint.LandingOverride
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.ResultSet
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal data class CountryDeparture(val id: UUID, val airportId: UUID, val at: Instant?, val date: LocalDate)

internal data class CountryArrival(val id: UUID, val at: Instant?, val date: LocalDate)

internal class JdbcCountryFlightLandings(private val jdbc: JdbcTemplate) {
    private data class Flight(
        val departure: CountryDeparture,
        val arrival: CountryArrival,
        val status: String,
        val destinationId: UUID,
        // The fallback UUID is classifier context only when the actual diversion endpoint is absent.
        val destinationKnown: Boolean,
        val carrier: String?,
        val scheduledDepartureDate: LocalDate,
        val flightNumber: String,
        val overrideMode: String?,
        val timePrecision: String = "EXACT_INSTANT",
        val departureSpanStart: LocalDate? = null,
        val departureSpanEnd: LocalDate? = null,
        val coherentDuration: Boolean,
        val actualDeparture: Boolean,
        val actualArrival: Boolean,
        val actualDepartureHasLocal: Boolean,
        val actualArrivalHasLocal: Boolean,
    )

    private enum class StayClock { ACTUAL, SCHEDULED }
    private data class StayDeparture(val date: LocalDate, val clock: StayClock)

    // Both stay endpoints must use the same authority. A completed schedule-only
    // pair remains a legitimate recorded estimate, but a mixed or diverted schedule
    // must not stand in for observed local presence.
    private fun Flight.stayClock(actual: Boolean, actualHasLocal: Boolean): StayClock? = when {
        timePrecision != "EXACT_INSTANT" -> null
        // A legacy instant without its recorded local endpoint must not borrow a planned day.
        actual -> if (actualHasLocal) StayClock.ACTUAL else null
        status == "COMPLETED" && coherentDuration && !actualDepartureHasLocal && !actualArrivalHasLocal &&
            departure.at != null && arrival.at != null -> StayClock.SCHEDULED
        else -> null
    }

    private data class Airport(
        val read: FlightAirportRead,
        val countryId: UUID?,
        val countryName: String?,
        val iso: String?,
        val constituentId: UUID?,
        val constituentName: String?,
        val constituentIso: String?,
        val mapKey: String? = null,
    )

    fun find(
        userId: UUID,
        thresholdMinutes: Int,
        includeIata: Boolean,
        includeOverview: Boolean = false,
        includeContacts: Boolean = false,
        selectedFlightId: UUID? = null,
        includeMeasuredStays: Boolean = includeOverview,
    ): CountryFlightOverview {
        require(selectedFlightId == null || (!includeOverview && !includeContacts))
        val arrivalOrder = if (includeOverview) "" else
            """ORDER BY COALESCE(f.actual_arrival_at, f.scheduled_arrival_at,
                                  COALESCE(f.scheduled_arrival_date, f.departure_span_end)::timestamp AT TIME ZONE 'UTC'), f.activity_id"""
        val flights = jdbc.query(
            """SELECT f.activity_id, f.flight_status, f.flight_number, f.origin_airport_id,
                      CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id)
                           ELSE f.destination_airport_id END AS destination_id,
                      (f.flight_status <> 'DIVERTED' OR f.actual_destination_airport_id IS NOT NULL) AS destination_known,
                      ((f.actual_departure_at IS NULL) = (f.actual_arrival_at IS NULL)) AS coherent_duration,
                      (f.actual_departure_at IS NOT NULL) AS departure_actual,
                      (f.actual_arrival_at IS NOT NULL) AS arrival_actual,
                      (f.actual_departure_local IS NOT NULL) AS departure_actual_local_known,
                      (f.actual_arrival_local IS NOT NULL) AS arrival_actual_local_known,
                      UPPER(COALESCE(NULLIF(f.operating_carrier_code, ''), NULLIF(f.marketing_carrier_code, ''),
                                     SUBSTRING(f.flight_number FROM 1 FOR 2))) AS carrier,
                      COALESCE(f.scheduled_departure_local::date, f.scheduled_departure_date, f.departure_span_start) - DATE '1970-01-01' AS scheduled_dep_day,
                      ((EXTRACT(EPOCH FROM CASE WHEN f.flight_status = 'DIVERTED' AND f.actual_destination_airport_id IS NULL
                           THEN f.actual_departure_at ELSE COALESCE(f.actual_departure_at, f.scheduled_departure_at) END) - $POSTGRES_EPOCH_SECONDS) * 1000000)::bigint AS dep_micros,
                      COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date, f.departure_span_start) - DATE '1970-01-01' AS dep_day,
                      ((EXTRACT(EPOCH FROM CASE WHEN f.flight_status = 'DIVERTED' AND f.actual_destination_airport_id IS NULL
                           THEN f.actual_arrival_at ELSE COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) END) - $POSTGRES_EPOCH_SECONDS) * 1000000)::bigint AS arr_micros,
                      COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date, f.departure_span_end) - DATE '1970-01-01' AS arr_day,
                      f.time_precision, f.departure_span_start, f.departure_span_end,
                      stay_override.mode
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                 LEFT JOIN flight_country_stay_override stay_override ON stay_override.activity_id = f.activity_id
                WHERE f.user_id = ?
                  AND f.flight_status IN ('COMPLETED', 'DIVERTED', 'PLANNED')
                $arrivalOrder""".trimIndent(),
            { rs, _ ->
                val id = rs.getObject("activity_id", UUID::class.java)
                Flight(
                    CountryDeparture(id, rs.getObject("origin_airport_id", UUID::class.java),
                        rs.flightInstant("dep_micros"), rs.flightDate("dep_day")),
                    CountryArrival(id, rs.flightInstant("arr_micros"), rs.flightDate("arr_day")),
                    rs.getString("flight_status"),
                    rs.getObject("destination_id", UUID::class.java),
                    rs.getBoolean("destination_known"),
                    rs.getString("carrier")?.takeIf(String::isNotBlank),
                    rs.flightDate("scheduled_dep_day"),
                    rs.getString("flight_number").orEmpty(),
                    rs.getString("mode"),
                    rs.getString("time_precision") ?: "EXACT_INSTANT",
                    rs.getObject("departure_span_start", LocalDate::class.java),
                    rs.getObject("departure_span_end", LocalDate::class.java),
                    rs.getBoolean("coherent_duration"),
                    rs.getBoolean("departure_actual"),
                    rs.getBoolean("arrival_actual"),
                    rs.getBoolean("departure_actual_local_known"),
                    rs.getBoolean("arrival_actual_local_known"),
                )
            }, userId
        )
        // A selected landing enriches only its own endpoints. Keep every owned flight below
        // for classification: a different (even planned) onward departure can change transit.
        val projectedIndices = if (selectedFlightId == null) flights.indices else {
            val index = flights.indexOfFirst { it.arrival.id == selectedFlightId }
            if (index < 0) return CountryFlightOverview(emptyList(), emptyList(), emptySet())
            index..index
        }
        val landed = projectedIndices.mapNotNull { index ->
            flights[index].takeIf { it.status == "COMPLETED" || it.status == "DIVERTED" }
        }
        // Footprint graph roots: the eligible (landed) flights' endpoints, exactly as the footprint reads them.
        val footprintAirportIds = if (includeOverview) buildSet {
            // Convert each distinct airport UUID only once, not twice per flight.
            val ids = buildSet {
                landed.forEach { add(it.departure.airportId); if (it.destinationKnown) add(it.destinationId) }
            }
            ids.forEach { add(it.toString()) }
        } else emptySet()
        if (landed.isEmpty()) return CountryFlightOverview(emptyList(), emptyList(), footprintAirportIds)
        val airportIds = buildSet {
            landed.forEach {
                if (it.destinationKnown) add(it.destinationId)
                if (includeIata || includeOverview || includeContacts) add(it.departure.airportId)
            }
        }.toTypedArray()
        val airports = airports(airportIds)
        val lineage = if (includeIata) iataLineage(airportIds) else emptyMap()
        // SQL already limits candidates to COMPLETED, DIVERTED and PLANNED. Build each
        // immutable classifier fact once, including its override; onward ordering ignores overrides.
        // Keep facts aligned with their source row so no second conversion or ID lookup is needed.
        // Repeated endpoints dominate long passenger histories. Intern their text
        // representation within this read only; do not retain user data across calls.
        val airportKeys = HashMap<UUID, String>()
        val facts = flights.map { it.toFact(destinationAirportId = it.destinationId, override = it.overrideMode, airportKeys = airportKeys) }
        val classifier = LandingClassifier(facts, thresholdMinutes)
        // Only a completed onward leg can close a measured stay. Planned context can classify a
        // landing but cannot prove a duration. Keep the actual local date across DST boundaries.
        val departures by lazy(LazyThreadSafetyMode.NONE) {
            buildMap {
                for (index in projectedIndices) {
                    val flight = flights[index]
                    if (flight.status != "COMPLETED" && flight.status != "DIVERTED") continue
                    val departure = flight.departure
                    if (departure.at == null) continue
                    val clock = flight.stayClock(flight.actualDeparture, flight.actualDepartureHasLocal) ?: continue
                    // Use the canonical classifier ID already allocated once per flight.
                    put(facts[index].id, StayDeparture(departure.date, clock))
                }
            }
        }
        val knownStayEnds = mutableMapOf<UUID, LocalDate>()
        val landings = projectedIndices.mapNotNull { index ->
            val flight = flights[index]
            if ((flight.status != "COMPLETED" && flight.status != "DIVERTED") || !flight.destinationKnown) return@mapNotNull null
            val destination = airports[flight.destinationId] ?: return@mapNotNull null
            val countryId = destination.countryId ?: return@mapNotNull null
            val countryName = destination.countryName ?: return@mapNotNull null
            val arrival = flight.arrival
            val override = flight.overrideMode
            val decision = classifier.decide(facts[index])
            val counted = decision.landingClass == LandingClass.STAY
            val stay = decision.stayMillis?.let { Duration.ofMillis(it) }
            if (includeMeasuredStays && counted && stay != null) {
                // A planned onward can classify a stay, but never borrow the duration
                // of a different completed flight with the same airport and timestamp.
                val arrivalClock = flight.stayClock(flight.actualArrival, flight.actualArrivalHasLocal)
                if (arrivalClock != null && arrival.at != null) {
                    decision.onwardFlightId?.let { departures[it] }?.takeIf {
                        it.clock == arrivalClock && it.date >= arrival.date
                    }?.let { knownStayEnds[arrival.id] = it.date }
                }
            }
            FlightLanding(
                flightId = arrival.id,
                flightNumber = flight.flightNumber,
                originIata = if (includeIata && !includeOverview) iataOn(airports[flight.departure.airportId], lineage, flight.scheduledDepartureDate) else "",
                destinationIata = if (includeIata) iataOn(destination, lineage, arrival.date) else "",
                countryId = countryId,
                countryName = countryName,
                countryIsoAlpha2 = destination.iso,
                countryMapKey = destination.mapKey,
                arrivedOn = when (flight.timePrecision) {
                    "MONTH" -> (flight.departureSpanStart ?: arrival.date).toString().take(7)
                    "YEAR" -> (flight.departureSpanStart ?: arrival.date).year.toString()
                    else -> arrival.date.toString()
                },
                stayMinutes = stay?.let { (it.seconds + 30) / 60 },
                counted = counted,
                overrideMode = override,
                transitThresholdMinutes = thresholdMinutes,
                constituentId = destination.constituentId,
                constituentName = destination.constituentName,
            )
        }
        val overviewFlights = if (includeOverview) landed.map { flight ->
            OverviewFlightRead(
                departure = flight.departure.at,
                arrival = flight.arrival.at,
                departureDate = flight.departure.date,
                origin = airports[flight.departure.airportId]?.read,
                destination = if (flight.destinationKnown) airports[flight.destinationId]?.read else null,
                carrier = flight.carrier,
                scheduledDepartureDate = flight.scheduledDepartureDate,
                timePrecision = flight.timePrecision,
                departureSpanStart = flight.departureSpanStart,
                departureSpanEnd = flight.departureSpanEnd,
                flightId = flight.arrival.id,
                flightNumber = flight.flightNumber.takeIf(String::isNotBlank),
                diverted = flight.status == "DIVERTED",
                originAirportId = flight.departure.airportId,
                destinationAirportId = flight.destinationId.takeIf { flight.destinationKnown },
                arrivalDate = flight.arrival.date.takeIf { flight.destinationKnown },
                coherentDuration = flight.coherentDuration,
            )
        } else emptyList()
        val contacts = if (includeContacts) endpointContacts(landed, airports, classifier) else emptyList()
        return CountryFlightOverview(landings, overviewFlights, footprintAirportIds, contacts, knownStayEnds)
    }

    /**
     * Eligible endpoint contacts of landed flights only (`TV-340`): the take-off airport as DEPARTURE and the actual landing airport as
     * TRANSIT_LANDING or STAY_LANDING by the shared classifier. Planned, cancelled and deleted flights never reach here.
     */
    private fun endpointContacts(
        landed: List<Flight>,
        airports: Map<UUID, Airport>,
        classifier: LandingClassifier,
    ): List<AirportContactRead> = landed.flatMap { flight ->
        val segmentId = flight.arrival.id
        val departure = contactOf(segmentId, flight.flightNumber, AirportContactRole.DEPARTURE,
            airports[flight.departure.airportId], flight.departure.date)
        if (!flight.destinationKnown) return@flatMap listOf(departure)
        val landingClass = classifier.decide(
            flight.toFact(destinationAirportId = flight.destinationId, override = flight.overrideMode)
        ).landingClass
        val landingRole = if (landingClass == LandingClass.STAY) AirportContactRole.STAY_LANDING else AirportContactRole.TRANSIT_LANDING
        listOf(departure,contactOf(segmentId, flight.flightNumber, landingRole, airports[flight.destinationId], flight.arrival.date))
    }

    private fun contactOf(segmentId: UUID, flightNumber: String, role: AirportContactRole, airport: Airport?, date: LocalDate) =
        AirportContactRead(
            segmentId = segmentId,
            flightNumber = flightNumber,
            role = role,
            airportIata = airport?.read?.iata.orEmpty(),
            unitId = airport?.let { it.constituentId ?: it.countryId },
            unitName = airport?.let { if (it.constituentId != null) it.constituentName else it.countryName },
            unitIso = airport?.let { if (it.constituentId != null) it.constituentIso else it.iso },
            localDate = date,
        )

    private fun Flight.toFact(
        destinationAirportId: UUID, override: String? = null, airportKeys: MutableMap<UUID, String>? = null,
    ): FlightSegmentFact {
        val precision = when (timePrecision) {
            "MONTH" -> FlightPrecision.MONTH
            "YEAR" -> FlightPrecision.YEAR
            "DATE_ONLY" -> FlightPrecision.DATE_ONLY
            else -> if (departure.at != null && arrival.at != null) FlightPrecision.TIMED else FlightPrecision.DATE_ONLY
        }
        return FlightSegmentFact(
            id = departure.id.toString(),
            departureAirportId = airportKeys?.getOrPut(departure.airportId) { departure.airportId.toString() } ?: departure.airportId.toString(),
            arrivalAirportId = airportKeys?.getOrPut(destinationAirportId) { destinationAirportId.toString() } ?: destinationAirportId.toString(),
            precision = precision,
            departLocalDate = departure.date.toKotlinLocalDate(),
            arriveLocalDate = arrival.date.toKotlinLocalDate(),
            departUtcMs = departure.at?.toEpochMilli(),
            arriveUtcMs = arrival.at?.toEpochMilli(),
            landingOverride = override?.let { runCatching { LandingOverride.valueOf(it) }.getOrNull() },
            // The departure remains genuine onward context even if the actual landing is unknown.
            contextOnly = !destinationKnown || status == "PLANNED",
        )
    }

    private fun ResultSet.flightDate(column: String): LocalDate = LocalDate.ofEpochDay(getLong(column))

    private fun ResultSet.flightInstant(column: String): Instant? {
        val micros = getLong(column)
        if (wasNull()) return null
        return Instant.ofEpochSecond(POSTGRES_EPOCH_SECONDS + micros / 1_000_000, micros % 1_000_000 * 1_000)
    }

    private fun airports(ids: Array<UUID>): Map<UUID, Airport> = jdbc.query(
        """SELECT airport.geo_entity_id, country.id AS country_id, country.canonical_name,
                  btrim(airport.current_iata_code) AS current_iata, airport.latitude, airport.longitude,
                  unit.iso_3166_1_alpha2, unit.map_key, constituent.constituent_id, constituent_entity.canonical_name AS constituent_name,
                  constituent_unit.iso_3166_1_alpha2 AS constituent_iso
             FROM airport_detail airport
             LEFT JOIN geo_entity country ON country.id = airport.country_geo_entity_id
             $AIRPORT_CONSTITUENT_LATERAL
             LEFT JOIN geo_entity constituent_entity ON constituent_entity.id = constituent.constituent_id
             LEFT JOIN territorial_unit_detail unit ON unit.geo_entity_id = country.id
             LEFT JOIN territorial_unit_detail constituent_unit ON constituent_unit.geo_entity_id = constituent.constituent_id
            WHERE airport.geo_entity_id = ANY(?)""".trimIndent(),
        { rs, _ ->
            Airport(
                FlightAirportRead(
                    rs.getObject("geo_entity_id", UUID::class.java), rs.getString("current_iata").orEmpty(),
                    (rs.getObject("latitude") as? Number)?.toDouble(), (rs.getObject("longitude") as? Number)?.toDouble()
                ),
                rs.getObject("country_id", UUID::class.java), rs.getString("canonical_name"),
                rs.getString("iso_3166_1_alpha2"), rs.getObject("constituent_id", UUID::class.java), rs.getString("constituent_name"),
                rs.getString("constituent_iso"), rs.getString("map_key")
            )
        }, ids
    ).associateBy { it.read.id }

    // Fetch lineage once per touched airport. Most airports use their current code for every date.
    private fun iataLineage(airportIds: Array<UUID>): Map<UUID, List<IataValidity>> = jdbc.query(
        """SELECT geo_entity_id, upper(identifier_value), valid_from, valid_to
             FROM geo_entity_identifier
            WHERE geo_entity_id = ANY(?) AND identifier_type = 'IATA_LINEAGE'
            ORDER BY valid_from DESC NULLS LAST""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java) to
            IataValidity(rs.getString(2), rs.getObject(3, LocalDate::class.java), rs.getObject(4, LocalDate::class.java)) },
        airportIds
    ).groupBy({ it.first }, { it.second })

    private fun iataOn(airport: Airport?, lineage: Map<UUID, List<IataValidity>>, date: LocalDate): String {
        if (airport == null) return ""
        return lineage[airport.read.id]?.firstOrNull { it.includes(date) }?.code ?: airport.read.iata
    }

    private data class IataValidity(val code: String, val from: LocalDate?, val through: LocalDate?) {
        fun includes(date: LocalDate) = (from == null || from <= date) && (through == null || date <= through)
    }
}

// Measure offsets from PostgreSQL’s timestamp epoch to keep the full finite timestamp range.
private const val POSTGRES_EPOCH_SECONDS = 946_684_800L
