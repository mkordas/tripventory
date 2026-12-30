package io.tripventory.compose.aircraft

import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.ResolvedFlightCarrier
import io.tripventory.compose.airlineDepartureDate
import io.tripventory.compose.routeOperator
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.wrapped.TravelFilmAircraft
import io.tripventory.shared.domain.wrapped.TravelFilmCraft
import io.tripventory.shared.domain.wrapped.TravelFilmData
import kotlinx.datetime.LocalDate

/** Reads saved flights for the aircraft system. This is the only place that knows both. */
internal object AircraftFlights {
    /**
     * Whose colours an aircraft wears: the airline that operates the flight, and the one that sells it only when the operator is unknown or has no livery of its own,
     * as with most regional partners. Call after [AircraftStudio.open], which loads the airline names.
     */
    fun carrier(studio: AircraftStudio, operator: String?, seller: String?, flightNumber: String, date: LocalDate?): ResolvedFlightCarrier? {
        val operating = operator?.takeIf(String::isNotBlank)?.let { FlightReferenceNames.airlineIdentity(it, flightNumber, date) }
        if (operating != null && studio.resolver.slug(operating, date) != null) return operating
        return FlightReferenceNames.airlineIdentity(seller, flightNumber, date) ?: operating
    }

    fun appearance(studio: AircraftStudio, flight: SavedFlightOption): AircraftAppearance? {
        val date = airlineDepartureDate(flight.actualDepartureLocal ?: flight.scheduledDepartureLocal ?: flight.departureSpanStart)
        return studio.resolver.flight(flight.aircraftTypeCode, flight.actualAircraftRegistration,
            carrier(studio, flight.routeOperatorCode, flight.carrierCode, flight.flightNumber, date), date)
    }

    /** What the choice of card pictures needs to know about the flights that were flown. */
    fun flown(studio: AircraftStudio, flights: List<FlightActivityDto>): List<AircraftFlight> = flights.mapNotNull { item ->
        if (item.status != "COMPLETED" && item.status != "DIVERTED") return@mapNotNull null
        val day = item.actualDeparture?.localDateTime ?: item.flight.scheduledDeparture.localDateTime
        val date = airlineDepartureDate(day)
        val carrier = carrier(studio, item.flight.routeOperator(), item.flight.marketingCarrierCode, item.flight.flightNumber, date)
        AircraftFlight(studio.resolver.type(item.flight.aircraftTypeCode), studio.resolver.slug(carrier, date), day, carrier?.name)
    }

    /** The class of a type, which chooses the plain silhouette of a film. Null for a type that is not known. */
    fun craft(studio: AircraftStudio, typeCode: String?): TravelFilmCraft? {
        val airframe = studio.catalogue.airframes[studio.resolver.type(typeCode)?.airframe ?: return null] ?: return null
        return when {
            airframe.engines.any { it.blades > 0 } -> if (airframe.length < 17.5f && airframe.width < 2.4f) TravelFilmCraft.LIGHT_AIRCRAFT else TravelFilmCraft.TURBOPROP
            airframe.width > 4.8f -> TravelFilmCraft.WIDE_BODY
            else -> TravelFilmCraft.JET
        }
    }

    /** What a film may know about the aircraft of a flight: its type and its airline, never the registration. */
    fun film(studio: AircraftStudio, item: FlightActivityDto): TravelFilmAircraft? {
        val type = studio.resolver.type(item.flight.aircraftTypeCode) ?: return null
        val date = airlineDepartureDate(item.actualDeparture?.localDateTime ?: item.flight.scheduledDeparture.localDateTime)
        return TravelFilmAircraft(type.icao, studio.resolver.slug(carrier(studio, item.flight.routeOperator(), item.flight.marketingCarrierCode, item.flight.flightNumber, date), date))
    }

    /** Everything that [film] shows, ready to be drawn. */
    suspend fun cast(studio: AircraftStudio, film: TravelFilmData): AircraftCast {
        // A film knows only its year. Its middle decides between two liveries.
        val date = LocalDate(film.year, 7, 1)
        val looks = LinkedHashMap<String, AircraftAppearance>()
        for (aircraft in film.legs.mapNotNull { it.aircraft }.distinct()) {
            val type = studio.resolver.type(aircraft.type) ?: continue
            looks[key(aircraft)] = studio.resolver.of(type, aircraft.airline, date) ?: continue
        }
        return AircraftCast.prepare(studio, looks)
    }

    fun key(aircraft: TravelFilmAircraft): String = "${aircraft.type}|${aircraft.airline.orEmpty()}"
}
