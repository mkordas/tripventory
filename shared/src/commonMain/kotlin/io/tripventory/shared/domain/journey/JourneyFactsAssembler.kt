package io.tripventory.shared.domain.journey

import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate

/** A dated IATA code lineage row (inclusive bounds, `null` = open). */
data class IataSpan(val code: String, val from: LocalDate?, val to: LocalDate?)

/** Static airport columns as read from the catalogue; [traits] are already derived from the physical facets. */
data class JourneyAirportRecord(
    val id: String,
    val ident: String? = null,
    val currentIata: String? = null,
    val lineage: List<IataSpan> = emptyList(),
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
    val traits: Set<String> = emptySet(),
    val annualPassengers: Long? = null,
    val closedOn: LocalDate? = null,
)

/** Zone/offset text and aircraft type of one flight segment; every field is null when unknown (DATE_ONLY). */
data class JourneyFlightDetail(
    val departureZone: String? = null,
    val departureOffset: String? = null,
    val arrivalZone: String? = null,
    val arrivalOffset: String? = null,
    val aircraftIcao: String? = null,
    val diverted: Boolean = false,
)

/** Type and coordinates of a place that carries presence. */
data class JourneyPlace(
    val id: String,
    val type: GeoType?,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
)

/** One row per completed trip stop (`stopId` null for a trip without counted stops). */
data class JourneyTripRow(
    val tripId: String, val startsOn: LocalDate?, val endsOn: LocalDate?, val stopId: String?,
    /** Local bounds only. Display dates may fall back to UTC for live trips. */
    val recordedSpan: WrappedSpan? = null,
)

data class JourneyFactsInputs(
    /** Every flight the footprint sees; `contextOnly` (planned) segments are skipped. */
    val flights: List<FlightSegmentFact>,
    val flightDetails: Map<String, JourneyFlightDetail>,
    val airports: Map<String, JourneyAirportRecord>,
    /** Airport that holds a given IATA code today. */
    val codeHolders: Map<String, String>,
    val aircraft: Map<String, JourneyAircraft>,
    val places: Map<String, JourneyPlace>,
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val footprint: FootprintResult,
    val trips: List<JourneyTripRow>,
)

/**
 * Pure assembly of [JourneyFacts] from already-loaded, bounded inputs. Presence is read off the footprint's counted
 * countries, so the two can never disagree (parity); an unresolved or uncounted place yields no presence row.
 */
object JourneyFactsAssembler {
    fun assemble(input: JourneyFactsInputs): JourneyFacts {
        val flights = input.flights.filter { !it.contextOnly }
            .sortedWith(compareBy({ it.departLocalDate }, { it.departUtcMs ?: Long.MAX_VALUE }, { it.id }))
            .mapNotNull { flight(it, input) }
        val presence = presence(input)
        return JourneyFacts(flights, presence, roadTrips(input, presence))
    }

    private fun flight(f: FlightSegmentFact, input: JourneyFactsInputs): JourneyFlight? {
        val detail = input.flightDetails[f.id] ?: JourneyFlightDetail()
        val from = input.airports[f.departureAirportId] ?: return null
        val to = input.airports[f.arrivalAirportId] ?: return null
        return JourneyFlight(
            segmentId = f.id,
            precision = f.precision,
            departure = JourneyEndpoint(airport(from, f.departLocalDate, f, input), f.departLocalDate, detail.departureZone, detail.departureOffset, f.departUtcMs),
            arrival = JourneyEndpoint(airport(to, f.arriveLocalDate, f, input), f.arriveLocalDate, detail.arrivalZone, detail.arrivalOffset, f.arriveUtcMs),
            landing = input.footprint.landings[f.id] ?: LandingClass.STAY,
            aircraft = detail.aircraftIcao?.let { input.aircraft[it] },
            diverted = detail.diverted,
        )
    }

    /** For coarse records both endpoints must use the whole flight window. A code changing
     * within it, a gap or conflicting assignments cannot establish a dated code. */
    private fun JourneyAirportRecord.codeThroughout(start: LocalDate, end: LocalDate): String? {
        val overlapping = lineage.filter { (it.from == null || it.from <= end) && (it.to == null || it.to >= start) }
        val code = overlapping.firstOrNull {
            (it.from == null || it.from <= start) && (it.to == null || it.to >= end)
        }?.code ?: return null
        return code.takeIf { overlapping.all { span -> span.code.equals(code, ignoreCase = true) } }
    }

    private fun airport(a: JourneyAirportRecord, on: LocalDate, flight: FlightSegmentFact, input: JourneyFactsInputs): JourneyAirport {
        val code = when (flight.precision) {
            FlightPrecision.MONTH, FlightPrecision.YEAR -> a.codeThroughout(flight.departLocalDate, flight.arriveLocalDate)
            FlightPrecision.TIMED, FlightPrecision.DATE_ONLY -> a.lineage
                .filter { (it.from == null || it.from <= on) && (it.to == null || it.to >= on) }
                .maxWithOrNull(compareBy<IataSpan, LocalDate?>(nullsFirst()) { it.from })?.code ?: a.currentIata
        }?.uppercase()
        return JourneyAirport(
            airportId = a.id, ident = a.ident, currentIata = a.currentIata, iataOnDate = code,
            currentCodeHolderId = code?.let { input.codeHolders[it] },
            latitude = a.latitude, longitude = a.longitude, elevationMeters = a.elevationMeters,
            traits = a.traits, annualPassengers = a.annualPassengers, closedOn = a.closedOn,
        )
    }

    private fun presence(input: JourneyFactsInputs): List<JourneyPresence> {
        val stopIds = input.stops.mapTo(HashSet()) { it.id }
        val visitIds = input.visits.mapTo(HashSet()) { it.id }
        val landingIds = input.flights.filter { !it.contextOnly }.mapTo(HashSet()) { it.id }
        val rows = ArrayList<JourneyPresence>()
        for (country in input.footprint.countedCountries) {
            val seen = HashSet<String>()
            for (because in input.footprint.territorialUnits[country].orEmpty()) {
                if (!seen.add(because.sourceId)) continue
                val source = when (because.sourceId) {
                    in stopIds -> PresenceSource.STOP
                    in visitIds -> PresenceSource.VISIT
                    in landingIds -> PresenceSource.LANDING
                    else -> continue
                }
                val entityId = because.path.first()
                val place = input.places[entityId]
                rows += JourneyPresence(
                    sourceId = because.sourceId, source = source, entityId = entityId, entityType = place?.type,
                    countryId = country, latitude = place?.latitude, longitude = place?.longitude,
                    elevationMeters = place?.elevationMeters, localDate = because.occurredOn,
                )
            }
        }
        return rows.sortedWith(
            compareBy<JourneyPresence, LocalDate?>(nullsLast()) { it.localDate }
                .thenBy { it.source }.thenBy { it.sourceId }.thenBy { it.countryId }
        )
    }

    private fun roadTrips(input: JourneyFactsInputs, presence: List<JourneyPresence>): List<JourneyRoadTrip> {
        val countriesByStop = presence.filter { it.source == PresenceSource.STOP }.groupBy({ it.sourceId }, { it.countryId })
        return input.trips.groupBy { it.tripId }.map { (id, rows) ->
            val stopIds = rows.mapNotNull { it.stopId }.distinct().sorted()
            JourneyRoadTrip(
                id = id, startsOn = rows.first().startsOn, endsOn = rows.first().endsOn, stopIds = stopIds,
                countryIds = stopIds.flatMap { countriesByStop[it].orEmpty() }.distinct().sorted(),
            )
        }.sortedWith(compareBy<JourneyRoadTrip, LocalDate?>(nullsLast()) { it.startsOn }.thenBy { it.id })
    }
}
