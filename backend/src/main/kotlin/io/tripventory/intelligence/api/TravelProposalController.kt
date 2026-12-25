package io.tripventory.intelligence.api

import io.tripventory.aviation.api.FlightCandidateResponse
import io.tripventory.aviation.api.toResponse
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.intelligence.application.FlightProposal
import io.tripventory.intelligence.application.PassengerNameConfirmation
import io.tripventory.intelligence.application.ProposalConfirmationService
import io.tripventory.intelligence.application.ProposalEdit
import io.tripventory.intelligence.application.ProposalFlightLookupService
import io.tripventory.intelligence.application.ProposalReview
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.ProposalVerificationService
import io.tripventory.intelligence.application.TravelTextParsingService
import io.tripventory.intelligence.application.TripProposal
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.intelligence.application.VisitProposal
import io.tripventory.shared.api.ConfirmProposalRequestDto
import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.roadtrips.application.RoadTripCityEquivalentLookup
import org.springframework.beans.factory.ObjectProvider
import io.tripventory.shared.api.ParseTravelTextRequestDto
import io.tripventory.shared.api.ParseTravelTextResponseDto
import io.tripventory.shared.api.ProposalConfirmedDto
import io.tripventory.shared.api.StagedProposalDto
import io.tripventory.shared.api.TravelParserStatusDto
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

/** Discovery Inbox proposals staged from pasted text (TV-264). Nothing becomes an activity until `confirm`. */
@RestController
@RequestMapping("/api/v1/proposals")
class TravelProposalController(
    private val parsing: TravelTextParsingService,
    private val proposals: ProposalVerificationService,
    private val confirmation: ProposalConfirmationService,
    private val flightLookup: ProposalFlightLookupService,
    private val catalogue: JdbcStagedProposalRepository,
    private val currentUser: CurrentUserProvider,
    private val cityEquivalents: ObjectProvider<RoadTripCityEquivalentLookup>? = null
) {
    @GetMapping("/travel-text/status")
    fun status() = TravelParserStatusDto(
        parsing.isAvailable() && !parsing.quotaLimited(),
        flightLookup.isAvailable()
    )

    @PostMapping("/travel-text")
    @ResponseStatus(HttpStatus.CREATED)
    fun parse(@Valid @RequestBody request: ParseTravelTextRequestDto): ParseTravelTextResponseDto {
        require(request.optedIn) { "Parsing pasted text needs your explicit opt-in" }
        val audio = request.audioBase64?.takeIf { it.isNotBlank() }?.let {
            io.tripventory.intelligence.application.AudioClip(request.audioMimeType.orEmpty().substringBefore(';').trim().lowercase(), it)
        }
        val source = if (request.booking && audio == null) ProposalSource.BOOKING else ProposalSource.TRAVEL_NOTE
        val outcome = parsing.parse(currentUser.requireUserId(), request.text, source, audio)
        return ParseTravelTextResponseDto(toDtos(outcome.proposals), outcome.skipped, outcome.skippedItems, outcome.transcript)
    }

    @GetMapping
    fun list() = toDtos(proposals.listForReview(currentUser.requireUserId()).filter { it.proposal.source != ProposalSource.COUNTRY_HISTORY })

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun dismiss(@PathVariable id: UUID) = proposals.dismiss(currentUser.requireUserId(), id)

    /** Real flights for the proposal's route and day (TV-298), to pick one. Reads only; the proposal is not changed. */
    @GetMapping("/{id}/flights")
    fun flights(
        @PathVariable id: UUID,
        @RequestParam(required = false) originAirportId: String?,
        @RequestParam(required = false) destinationAirportId: String?,
        @RequestParam(required = false) date: String?,
        @RequestParam(defaultValue = "false") wholeCity: Boolean
    ): List<FlightCandidateResponse> {
        val day = date?.let { try { LocalDate.parse(it) } catch (error: java.time.DateTimeException) { throw IllegalArgumentException("Use the date format YYYY-MM-DD") } }
        return flightLookup.lookup(currentUser.requireUserId(), id, originAirportId?.let(::uuid), destinationAirportId?.let(::uuid), day, wholeCity)
            .map { it.toResponse() }
    }

    @PostMapping("/{id}/confirm")
    fun confirm(@PathVariable id: UUID, @Valid @RequestBody request: ConfirmProposalRequestDto): ProposalConfirmedDto {
        val passenger = when (request.passengerNameMatches) {
            true -> PassengerNameConfirmation.MATCHES
            false -> PassengerNameConfirmation.DOES_NOT_MATCH
            null -> null
        }
        val edit = ProposalEdit(
            originAirportId = request.originAirportId?.let(::uuid),
            destinationAirportId = request.destinationAirportId?.let(::uuid),
            departureTime = request.departureTime, arrivalTime = request.arrivalTime, flightNumber = request.flightNumber, year = request.year,
            arrivalDate = request.arrivalDate?.let { try { LocalDate.parse(it) } catch (error: java.time.DateTimeException) { throw IllegalArgumentException("Use the date format YYYY-MM-DD") } },
            date = request.date?.let { try { LocalDate.parse(it) } catch (error: java.time.DateTimeException) { throw IllegalArgumentException("Use the date format YYYY-MM-DD") } },
            visitTargetId = request.visitTargetId?.let(::uuid),
            tripStopVisitTargets = request.tripStopVisitTargets.mapValues { uuid(it.value) }
        )
        return ProposalConfirmedDto(confirmation.confirm(currentUser.requireUserId(), id, passenger, edit).toString())
    }

    private fun uuid(value: String): UUID = try {
        UUID.fromString(value)
    } catch (error: IllegalArgumentException) {
        throw IllegalArgumentException("Choose one of the offered airports")
    }

    private fun toDtos(reviews: List<ProposalReview>): List<StagedProposalDto> {
        val labels = catalogue.placeLabels(reviews.flatMap { placeIds(it.proposal.details) })
        val candidates = reviews.flatMap { review ->
            when (val details = review.proposal.details) {
                is FlightProposal -> emptyList()
                is VisitProposal -> listOf(details.geoEntityId)
                is TripProposal -> details.cityIds
            }
        }.distinct()
        val cityTypes = catalogue.canonicalEntityTypes(candidates.toSet())
        val cities = candidates.filter { cityTypes[it] == "CITY" }
        val mapped = if (cities.isEmpty()) emptyMap() else
            cityEquivalents?.getIfAvailable()?.lookupCityEquivalents(cities).orEmpty()
                .groupBy { it.cityGeoEntityId }.mapNotNull { (id, entries) -> entries.singleOrNull()?.let { id to it } }.toMap()
        return reviews.map { toDto(it, labels, mapped) }
    }

    private fun options(airportId: UUID?, countryId: UUID?) =
        if (airportId == null && countryId == null) emptyList() else catalogue.airportOptions(airportId, countryId).map { io.tripventory.shared.api.AirportOptionDto(it.id.toString(), it.code, it.name, it.cityId?.toString()) }

    private fun placeIds(d: io.tripventory.intelligence.application.ProposalDetails) = when (d) {
        is FlightProposal -> d.placeIds()
        is VisitProposal -> listOf(d.geoEntityId)
        is TripProposal -> d.cityIds
    }

    private fun toDto(review: ProposalReview, labels: Map<UUID, String>, mapped: Map<String, CityEquivalentDto>): StagedProposalDto {
        val proposal = review.proposal
        val (type, places) = when (val d = proposal.details) {
            is FlightProposal -> "FLIGHT_PROPOSAL" to d.placeIds()
            is VisitProposal -> "VISIT_PROPOSAL" to listOf(d.geoEntityId)
            is TripProposal -> "TRIP_PROPOSAL" to d.cityIds
        }
        val details = proposal.details
        return StagedProposalDto(
            id = proposal.id.toString(), type = type, source = proposal.source.name, confidence = proposal.confidence,
            placeIds = places.map(UUID::toString),
            placeLabels = places.map { labels[it].orEmpty() },
            startsOn = when (details) { is FlightProposal -> details.departureDate; is VisitProposal -> details.startsOn; is TripProposal -> details.startsOn }?.toString(),
            endsOn = when (details) { is FlightProposal -> details.arrivalDate; is VisitProposal -> details.endsOn; is TripProposal -> details.endsOn }?.toString(),
            travelMode = (details as? TripProposal)?.travelMode?.name,
            flightNumber = (details as? FlightProposal)?.flightNumber,
            originOptions = (details as? FlightProposal)?.let { options(it.originAirportId, it.originCountryId) }.orEmpty(),
            destinationOptions = (details as? FlightProposal)?.let { options(it.destinationAirportId, it.destinationCountryId) }.orEmpty(),
            chooseOrigin = details is FlightProposal && details.originAirportId == null,
            searchOrigin = details is FlightProposal && details.originAirportId == null && details.originCountryId == null,
            chooseDestination = details is FlightProposal && details.destinationAirportId == null,
            searchDestination = details is FlightProposal && details.destinationAirportId == null && details.destinationCountryId == null,
            hasClockTimes = (details as? FlightProposal)?.departure != null,
            yearUnknown = (details as? FlightProposal)?.yearUnknown == true,
            datePrecision = (details as? VisitProposal)?.precision?.name,
            dayUnknown = (details as? FlightProposal)?.dayUnknown == true,
            dateUnknown = (details as? FlightProposal)?.dateUnknown == true,
            knownYear = (details as? FlightProposal)?.knownYear,
            departureClock = (details as? FlightProposal)?.departureClock,
            arrivalClock = (details as? FlightProposal)?.arrivalClock,
            needsTimes = (details as? FlightProposal)?.let {
                !it.yearUnknown && !it.dayUnknown && !it.dateUnknown && it.departure == null && it.arrivalDate.isAfter(LocalDate.now(java.time.ZoneOffset.UTC))
            } == true,
            needsPassengerNameConfirmation = proposal.needsPassengerNameConfirmation,
            passengerNameVerdict = proposal.bookingPassengerNameVerdict?.name,
            overlappingActivityIds = review.overlappingActivityIds.map(UUID::toString),
            cityEquivalents = if (details is FlightProposal) emptyMap() else places.mapIndexedNotNull { index, id ->
                mapped[id.toString()]?.let { index to it }
            }.toMap()
        )
    }
}
