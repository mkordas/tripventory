package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.domain.FlightFieldProvenance
import java.sql.ResultSet

/** The single place that reads the per-field source columns of flight_activity (used by the flight and timeline repositories). */
internal fun ResultSet.readFlightFieldProvenance() = FlightFieldProvenance(
    actualDeparture = getString("actual_departure_source"),
    actualArrival = getString("actual_arrival_source"),
    aircraftRegistration = getString("aircraft_source"),
    actualDestination = getString("actual_destination_source")
)
