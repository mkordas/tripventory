package io.tripventory.shared.domain.journey

import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import kotlinx.datetime.LocalDate

/**
 * Fixture builder for every [JourneyFacts] consumer (Curiosities, Traits, Marginalia, Briefing): small defaulted factories, so a
 * test states only the fact it is about. Pure data; it never touches storage.
 */
object JourneyFactsFixture {
    fun airport(
        id: String,
        iata: String? = id,
        lat: Double? = 0.0,
        lon: Double? = 0.0,
        elevationMeters: Int? = null,
        traits: Set<String> = emptySet(),
        annualPassengers: Long? = null,
        closedOn: LocalDate? = null,
        iataOnDate: String? = iata,
        ident: String? = null,
        holderId: String? = id,
    ) = JourneyAirport(id, ident, iata, iataOnDate, holderId, lat, lon, elevationMeters, traits, annualPassengers, closedOn)

    fun endpoint(
        airport: JourneyAirport,
        date: LocalDate,
        zone: String? = "UTC",
        offset: String? = "+00:00",
        utcMs: Long? = null,
    ) = JourneyEndpoint(airport, date, zone, offset, utcMs)

    fun flight(
        id: String,
        from: JourneyAirport,
        to: JourneyAirport,
        departDate: LocalDate,
        arriveDate: LocalDate = departDate,
        departUtcMs: Long? = null,
        arriveUtcMs: Long? = null,
        landing: LandingClass = LandingClass.STAY,
        aircraft: JourneyAircraft? = null,
        dateOnly: Boolean = false,
        diverted: Boolean = false,
    ) = JourneyFlight(
        segmentId = id,
        precision = if (dateOnly) FlightPrecision.DATE_ONLY else FlightPrecision.TIMED,
        departure = if (dateOnly) JourneyEndpoint(from, departDate) else endpoint(from, departDate, utcMs = departUtcMs),
        arrival = if (dateOnly) JourneyEndpoint(to, arriveDate) else endpoint(to, arriveDate, utcMs = arriveUtcMs),
        landing = landing,
        aircraft = aircraft,
        diverted = diverted,
    )

    fun presence(
        sourceId: String,
        countryId: String,
        date: LocalDate? = null,
        source: PresenceSource = PresenceSource.VISIT,
        entityId: String = sourceId,
        entityType: GeoType? = GeoType.CITY,
        lat: Double? = 0.0,
        lon: Double? = 0.0,
        elevationMeters: Int? = null,
    ) = JourneyPresence(sourceId, source, entityId, entityType, countryId, lat, lon, elevationMeters, date)

    fun roadTrip(id: String, countryIds: List<String>, startsOn: LocalDate? = null, endsOn: LocalDate? = startsOn, stopIds: List<String> = emptyList()) =
        JourneyRoadTrip(id, startsOn, endsOn, stopIds.sorted(), countryIds.distinct().sorted())

    fun facts(
        flights: List<JourneyFlight> = emptyList(),
        presence: List<JourneyPresence> = emptyList(),
        roadTrips: List<JourneyRoadTrip> = emptyList(),
    ) = JourneyFacts(flights, presence, roadTrips)
}
