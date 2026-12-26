package io.tripventory.shared.domain.journey

import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan

/** Filter original sources, retaining the global footprint (especially onward-dependent landings). */
data class JourneyPeriod(val facts: JourneyFacts, val eligibleFlights: Int) {
    companion object {
        fun select(input: JourneyFactsInputs, range: WrappedRange?): JourneyPeriod {
            val selected = if (range == null) input else {
                val trips = input.trips.filter { range.contains(it.recordedSpan) }
                val stops = trips.mapNotNullTo(hashSetOf()) { it.stopId }
                input.copy(
                    flights = input.flights.filter { !it.contextOnly && range.contains(it.span()) },
                    trips = trips,
                    stops = input.stops.filter { it.id in stops },
                    visits = input.visits.filter { range.contains(it.recordedSpan) },
                )
            }
            return JourneyPeriod(JourneyFactsAssembler.assemble(selected), selected.flights.count { !it.contextOnly })
        }

        private fun FlightSegmentFact.span(): WrappedSpan? {
            // A west/east date-line crossing may put the arrival on the previous local day.
            val both = WrappedSpan(minOf(departLocalDate, arriveLocalDate), maxOf(departLocalDate, arriveLocalDate))
            return when (precision) {
                FlightPrecision.TIMED, FlightPrecision.DATE_ONLY -> both
                FlightPrecision.MONTH -> both.takeIf { it == WrappedSpan.month(departLocalDate.year, departLocalDate.monthNumber) }
                FlightPrecision.YEAR -> both.takeIf { it == WrappedSpan.year(departLocalDate.year) }
            }
        }
    }
}
