package io.tripventory.intelligence.application

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.application.RoadTripCityEquivalentLookup
import io.tripventory.roadtrips.application.RoadTripVisitTargetPolicy
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.UUID

/** What the user filled in on top of the proposal; the creators validate every value again. */
data class ProposalEdit(
    val originAirportId: UUID? = null,
    val destinationAirportId: UUID? = null,
    val departureTime: String? = null,
    val arrivalTime: String? = null,
    val flightNumber: String? = null,
    val year: Int? = null,
    val date: LocalDate? = null,
    /** Exact local arrival date of a flight the user picked from the schedule; wins over the clock heuristic. */
    val arrivalDate: LocalDate? = null,
    val visitTargetId: UUID? = null,
    val tripStopVisitTargets: Map<Int, UUID> = emptyMap()
)

/** Turns one staged proposal into a real activity, only on the user's explicit confirmation (TV-264). */
@Service
class ProposalConfirmationService(
    private val proposals: ProposalVerificationService,
    private val flights: ManualFlightService,
    private val visits: VisitEpisodeService,
    private val catalogue: JdbcStagedProposalRepository,
    private val roadTrips: ObjectProvider<RoadTripService>? = null,
    private val cityEquivalents: ObjectProvider<RoadTripCityEquivalentLookup>? = null
) {
    private val clock: Clock = Clock.systemUTC()

    @Transactional
    fun confirm(userId: UUID, id: UUID, passenger: PassengerNameConfirmation?, edit: ProposalEdit? = null): UUID {
        val proposal = proposals.takeForConfirmation(userId, id, passenger)
        return when (val details = proposal.details) {
            is FlightProposal -> {
                require(edit?.visitTargetId == null && edit?.tripStopVisitTargets.orEmpty().isEmpty()) { "Visit choices do not apply to a flight" }
                confirmFlight(userId, id, details, edit)
            }
            is VisitProposal -> {
                require(edit?.tripStopVisitTargets.orEmpty().isEmpty()) { "Trip stop choices do not apply to a visit" }
                confirmVisit(userId, details, edit?.visitTargetId)
            }
            is TripProposal -> {
                require(edit?.visitTargetId == null) { "Choose trip visits by stop" }
                confirmTrip(userId, details, edit?.tripStopVisitTargets.orEmpty())
            }
        }
    }

    private fun confirmTrip(userId: UUID, trip: TripProposal, targets: Map<Int, UUID>): UUID {
        require(targets.keys.all { it in trip.cityIds.indices }) { "Visit target ordinal is not a proposed stop" }
        val service = roadTrips?.getIfAvailable()
            ?: throw IllegalStateException("Road trip service is not available")
        val created = service.createHistorical(
            userId = userId,
            title = null,
            startsOn = trip.startsOn,
            endsOn = trip.endsOn,
            cityStops = trip.cityIds.mapIndexed { index, city -> HistoricalCityStopInput(city, visitTargetId = targets[index]) },
            notes = null,
            travelMode = trip.travelMode,
            startTime = trip.startTime,
            endTime = trip.endTime,
            timeZoneId = trip.timeZone?.id
        )
        return created.id
    }

    private fun confirmFlight(userId: UUID, id: UUID, flight: FlightProposal, edit: ProposalEdit?): UUID {
        val originId = catalogue.selectedAirport(flight.originAirportId, flight.originCountryId, edit?.originAirportId)
        val destinationId = catalogue.selectedAirport(flight.destinationAirportId, flight.destinationCountryId, edit?.destinationAirportId)
        require(originId != destinationId) { "Origin and destination must be different airports" }
        val types = catalogue.canonicalEntityTypes(setOf(originId, destinationId))
        require(types.size == 2 && types.values.all { it == "AIRPORT" }) { "Choose one of the offered airports" }
        val originCode = catalogue.airportCode(originId) ?: throw IllegalArgumentException("Origin airport has no code")
        val destinationCode = catalogue.airportCode(destinationId) ?: throw IllegalArgumentException("Destination airport has no code")

        val departureTime = parseClock(edit?.departureTime)
        val arrivalTime = parseClock(edit?.arrivalTime)
        require((departureTime == null) == (arrivalTime == null)) { "Add both the departure and the arrival time, or neither" }
        var departureDate = flight.departureDate
        var arrivalDate = flight.arrivalDate
        if (flight.yearUnknown) {
            val year = requireNotNull(edit?.year) { "Tell us which year this flight was in" }
            require(year in 1950..LocalDate.now(java.time.ZoneOffset.UTC).year + 5) { "Choose a realistic year" }
            val span = java.time.temporal.ChronoUnit.DAYS.between(departureDate, arrivalDate)
            departureDate = try { departureDate.withYear(year) } catch (error: java.time.DateTimeException) { throw IllegalArgumentException("That date does not exist in $year") }
            arrivalDate = departureDate.plusDays(span)
        }
        if (flight.dayUnknown || flight.dateUnknown) {
            val date = requireNotNull(edit?.date) { "Tell us the date of this flight" }
            require(date.year in 1950..LocalDate.now(java.time.ZoneOffset.UTC).year + 5) { "Choose a realistic date" }
            require(!flight.dayUnknown || java.time.YearMonth.from(date) == java.time.YearMonth.from(departureDate)) { "Choose a day in the month you described" }
            departureDate = date
            arrivalDate = date
        }
        // Times typed by the user replace any proposed ones; an arrival clock earlier than the departure clock means the next day.
        val pickedArrival = edit?.arrivalDate
        if (pickedArrival != null && departureTime != null && arrivalTime != null) {
            require(!pickedArrival.isBefore(departureDate) && pickedArrival <= departureDate.plusDays(2)) { "The arrival date does not fit the departure date" }
            arrivalDate = pickedArrival
        } else if (departureTime != null && arrivalTime != null && arrivalDate == departureDate && arrivalTime < departureTime) arrivalDate = arrivalDate.plusDays(1)
        val today = LocalDate.ofInstant(clock.instant(), java.time.ZoneOffset.UTC)
        val proposedTimes = flight.departure != null && flight.arrival != null
        val timed = departureTime != null || proposedTimes
        val completed = when {
            departureTime != null -> arrivalDate.isBefore(today)
            proposedTimes -> !flight.arrival!!.instant.isAfter(clock.instant())
            else -> !arrivalDate.isAfter(today)
        }
        val departure = if (departureTime != null) ManualFlightMoment(LocalDateTime.of(departureDate, departureTime).toString())
        else if (proposedTimes) ManualFlightMoment(flight.departure!!.localDateTime.toString(), flight.departure.offset.id)
        else ManualFlightMoment(departureDate.toString())
        val arrival = if (arrivalTime != null) ManualFlightMoment(LocalDateTime.of(arrivalDate, arrivalTime).toString())
        else if (proposedTimes) ManualFlightMoment(flight.arrival!!.localDateTime.toString(), flight.arrival.offset.id)
        else ManualFlightMoment(arrivalDate.toString())
        require(timed || completed) { "A flight with only dates must already have happened. Add the times to plan it." }
        val command = ManualFlightCommand(
            clientMutationId = id,
            flightNumber = (edit?.flightNumber ?: flight.flightNumber)?.takeIf { it.isNotBlank() },
            originIata = originCode,
            destinationIata = destinationCode,
            departure = departure,
            arrival = arrival,
            status = if (completed) FlightStatus.COMPLETED else FlightStatus.PLANNED,
            timePrecision = if (timed) FlightTimePrecision.EXACT_INSTANT else FlightTimePrecision.DATE_ONLY
        )
        return flights.create(userId, command).id
    }

    private fun parseClock(value: String?): LocalTime? {
        val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        require(Regex("\\d{1,2}:\\d{2}").matches(text)) { "Use the time format HH:mm" }
        return try {
            LocalTime.parse(text.padStart(5, '0'))
        } catch (error: java.time.DateTimeException) {
            throw IllegalArgumentException("Use the time format HH:mm")
        }
    }

    private fun confirmVisit(userId: UUID, visit: VisitProposal, selected: UUID?): UUID {
        val target = if (selected == null || selected == visit.geoEntityId) visit.geoEntityId else {
            val types = catalogue.canonicalEntityTypes(setOf(visit.geoEntityId, selected))
            require(types[visit.geoEntityId] == "CITY" && types[selected] == "ATTRACTION") { "Choose the reviewed equivalent of this city" }
            val reviewed = requireNotNull(cityEquivalents?.getIfAvailable()) { "City equivalent service is not available" }
                .lookupCityEquivalents(listOf(visit.geoEntityId))
            requireNotNull(RoadTripVisitTargetPolicy.resolve(visit.geoEntityId, selected, false,
                visit.startsOn, visit.endsOn, null, reviewed))
        }
        return visits.create(userId, CreateVisitCommand(target, visit.precision, visit.startsOn, visit.endsOn)).id
    }
}
