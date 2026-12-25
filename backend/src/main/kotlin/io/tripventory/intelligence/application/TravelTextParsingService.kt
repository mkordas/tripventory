package io.tripventory.intelligence.application

import io.tripventory.aviation.domain.FlightTime
import io.tripventory.geography.application.HistoricalAirportResolver
import io.tripventory.backend.abuse.AiParseQuotaService
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.identity.application.UserProfileService
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.shared.domain.NameMatchPolicy
import io.tripventory.shared.domain.TravelMode
import io.tripventory.visits.domain.VisitDatePrecision
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

data class TravelTextOutcome(val proposals: List<ProposalReview>, val skipped: Int, val skippedItems: List<String> = emptyList(), val transcript: String? = null)

/**
 * Opt-in, stateless travel-text parsing (TV-264). The pasted text lives only in this call: it is handed to the extractor,
 * never persisted, and only verified structured details (canonical catalogue ids, real dates) are staged as Tier C proposals.
 * Anything the gatekeeper cannot verify is skipped, never guessed.
 */
@Service
class TravelTextParsingService(
    private val extractor: ObjectProvider<TravelTextExtractor>,
    private val airports: HistoricalAirportResolver,
    private val staging: ProposalVerificationService,
    private val catalogue: JdbcStagedProposalRepository,
    private val profiles: UserProfileService,
    private val aiParseQuota: AiParseQuotaService,
) {
    private val log = org.slf4j.LoggerFactory.getLogger(TravelTextParsingService::class.java)

    fun isAvailable(): Boolean = extractor.getIfAvailable() != null

    fun parse(userId: UUID, text: String, source: ProposalSource, audio: AudioClip? = null): TravelTextOutcome {
        require(text.length <= MAX_TEXT) { "Pasted text is too long; paste up to $MAX_TEXT characters at a time" }
        aiParseQuota.reserve(userId)
        require(text.isNotBlank() || audio != null) { "Paste some text or record a short description first" }
        val parser = extractor.getIfAvailable() ?: throw ServiceUnavailableException("The travel text parser is not enabled")
        val bookingText = source == ProposalSource.BOOKING && audio == null
        val extracted = try {
            if (bookingText) parser.extractBooking(text) else parser.extract(text, audio)
        } catch (error: TravelTextExtractionException) {
            val detail = error.message.takeUnless { bookingText }
            throw ServiceUnavailableException(detail ?: "The travel text parser is unavailable")
        }
        var skipped = 0
        val skippedLabels = mutableListOf<String>()
        val staged = mutableListOf<ProposalReview>()
        val profileFirstName = if (bookingText && extracted.flights.isNotEmpty()) profiles.get(userId).firstName else null
        // The pasted text stays in the form, so pressing the button again must not stage the same occurrence twice,
        // while two distinct mentions of the same place in one story (e.g. undated Assisi twice) stay separate occurrences.
        val existingByDetails = staging.listForReview(userId).groupingBy { it.proposal.details }.eachCount().toMutableMap()
        val seenThisRun = mutableMapOf<ProposalDetails, Int>()
        fun stage(details: ProposalDetails?, confidence: Double?, label: String, passengerNames: List<String> = emptyList()) {
            if (details == null) {
                // A booking extractor's free-text fields may contain traveller names.
                if (!bookingText) skippedLabels += label
                log.debug("Proposal skipped: its place or date could not be verified")
                skipped++
                return
            }
            val occurrenceIndex = seenThisRun.merge(details, 1, Int::plus)!!
            val alreadyCount = existingByDetails.getOrDefault(details, 0)
            if (occurrenceIndex <= alreadyCount) return
            try {
                val verdict = if (bookingText && details is FlightProposal) {
                    NameMatchPolicy.verdict(profileFirstName, passengerNames)
                } else null
                staged += staging.stage(userId, details, source, confidence?.takeIf { it in 0.0..1.0 }, verdict)
                existingByDetails[details] = occurrenceIndex
            } catch (error: IllegalArgumentException) {
                if (bookingText) {
                    log.debug("Booking proposal skipped: verification rejected the details")
                } else {
                    log.debug("Proposal skipped: {}", error.message)
                    skippedLabels += label
                }
                skipped++
            }
        }
        val tripStops = mutableSetOf<UUID>()
        fun route(mode: TravelMode?, stops: List<ExtractedStop>, start: String?, end: String?, confidence: Double?) {
            val label = stops.joinToString(" → ") { it.city?.take(40) ?: "?" }.take(160)
            val trip = mode?.let { tripDetails(it, stops, start, end) }
            stage(trip, confidence, label)
            if (trip != null) tripStops.addAll(trip.cityIds)
        }
        extracted.sailings.forEach { sailing ->
            route(TravelMode.FERRY, listOf(
                ExtractedStop(sailing.origin, sailing.originCountry), ExtractedStop(sailing.destination, sailing.destinationCountry)
            ), sailing.departureDate, sailing.arrivalDate, sailing.confidence)
        }
        extracted.groundTrips.forEach { trip ->
            val mode = TravelMode.fromApi(trip.mode).takeUnless { it in setOf(TravelMode.OTHER, TravelMode.UNKNOWN, TravelMode.FERRY) }
            route(mode, trip.stops, trip.departureDate, trip.arrivalDate, trip.confidence)
        }
        val flights = extracted.flights.map { it to flightDetails(it) }
        flights.forEach { (flight, details) -> stage(details, flight.confidence, routeLabel(flight), flight.passengerNames) }
        // A flight's own origin and destination cities are not separate visits, whatever the model lists.
        val routes = flights.mapNotNull { it.second }
        val flightAirports = routes.flatMap { listOfNotNull(it.originAirportId, it.destinationAirportId) }
        val countries = routes.flatMap { listOfNotNull(it.originCountryId, it.destinationCountryId) }
        val flightCities = (countries + flightAirports.mapNotNull(catalogue::cityOfAirport) + flightAirports.mapNotNull(catalogue::countryOfAirport)).toSet()
        extracted.visits.forEach { visit ->
            val details = visitDetails(visit)
            val repeatedStop = details != null && visit.date.isNullOrBlank() && details.geoEntityId in tripStops
            if (details == null || (details.geoEntityId !in flightCities && !repeatedStop)) {
                stage(details, visit.confidence, visit.placeName.orEmpty().take(60))
            }
        }
        val transcript = extracted.transcript.takeIf { audio != null && source != ProposalSource.BOOKING }
        return TravelTextOutcome(staged, skipped, skippedLabels.distinct().take(10), transcript)
    }

    private fun tripDetails(mode: TravelMode, stops: List<ExtractedStop>, start: String?, end: String?): TripProposal? {
        // Reject an unresolved intermediate stop instead of silently joining the cities on either side.
        if (stops.size !in 2..20) return null
        val ids = stops.map { stop ->
            val name = stop.city?.trim()?.takeIf { it.length in 1..120 } ?: return null
            catalogue.uniquePlaceByName(name, stop.country?.takeIf { it.length <= 80 }) ?: return null
        }
        if (ids.zipWithNext().any { (a, b) -> a == b }) return null
        val types = catalogue.canonicalEntityTypes(ids.toSet())
        if (!ids.all { types[it] == "CITY" }) return null
        return try {
            val first = start?.let(LocalDate::parse)
            val last = end?.let(LocalDate::parse)
            if (first != null && last != null && last < first) return null
            TripProposal(ids, mode, first, last)
        } catch (_: java.time.DateTimeException) {
            null
        }
    }

    private fun flightDetails(flight: ExtractedFlight): FlightProposal? = try {
        val rawDeparture = flight.departureDate?.trim()?.takeIf { it.isNotEmpty() }
        val yearUnknown = rawDeparture != null && MONTH_DAY.matches(rawDeparture)
        val dayUnknown = rawDeparture != null && MONTH_ONLY.matches(rawDeparture) && runCatching { YearMonth.parse(rawDeparture) }.isSuccess
        // Anything that is not a full date, a month or a day-and-month (a bare year, "05", free text) is an unknown date; a stated year is kept.
        val knownYear = rawDeparture?.takeIf { YEAR_ONLY.matches(it) }?.toInt()
        val dateUnknown = !yearUnknown && !dayUnknown && (rawDeparture == null || !FULL_DATE.matches(rawDeparture))
        val placeholder = yearUnknown || dayUnknown || dateUnknown
        // A missing year, day or date is never guessed: a placeholder keeps airports and the timeline checkable, and the user supplies the real value.
        val departureDate = when {
            knownYear != null -> LocalDate.of(knownYear, 1, 1)
            dateUnknown -> LocalDate.now(java.time.ZoneOffset.UTC)
            yearUnknown -> nextOccurrence(rawDeparture)
            dayUnknown -> YearMonth.parse(rawDeparture).atDay(1)
            else -> LocalDate.parse(rawDeparture)
        }
        // A flight lasts at most a day, so an unstated arrival date means the same day as departure.
        // An arrival date more than a day from the departure is a misreading (a return leg, a typo), not a flight length.
        val stated = if (placeholder) null else flight.arrivalDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val arrivalDate = stated?.takeIf { java.time.temporal.ChronoUnit.DAYS.between(departureDate, it) in 0..1 } ?: departureDate
        val origin = if (flight.missingOrigin && flight.originIata == null && flight.originPlace == null) Endpoint(null, null)
            else resolveAirport(flight.originIata, flight.originPlace, departureDate, "Origin") ?: return null
        val destination = if (flight.missingDestination && flight.destinationIata == null && flight.destinationPlace == null) Endpoint(null, null)
            else resolveAirport(flight.destinationIata, flight.destinationPlace, arrivalDate, "Destination") ?: return null
        val number = flight.flightNumber?.uppercase()?.replace(" ", "")?.takeIf { FLIGHT_NUMBER.matches(it) }
        val departure = localTime(departureDate, flight.departureTime, origin.zone)
        val arrival = localTime(arrivalDate, flight.arrivalTime, destination.zone)
        // Times are kept only as a complete, verifiable pair (never with a placeholder year); an unreadable time never becomes a made-up one.
        val timed = departure != null && arrival != null && !placeholder
        val needsClocks = placeholder || origin.airportId == null || destination.airportId == null
        FlightProposal(
            origin.airportId, destination.airportId, departureDate, arrivalDate,
            departure.takeIf { timed }, arrival.takeIf { timed }, number, yearUnknown, dayUnknown, dateUnknown, knownYear,
            // Stated clock times survive a missing date or airport, so the user only has to add the date.
            departureClock = flight.departureTime?.takeIf { needsClocks && CLOCK.matches(it) },
            arrivalClock = flight.arrivalTime?.takeIf { needsClocks && CLOCK.matches(it) },
            originCountryId = origin.countryId, destinationCountryId = destination.countryId
        )
    } catch (error: java.time.DateTimeException) {
        null
    } catch (error: IllegalArgumentException) {
        null
    } catch (error: io.tripventory.common.NotFoundException) {
        null
    }

    private fun routeLabel(flight: ExtractedFlight): String {
        fun end(code: String?, place: String?) = (place ?: code).orEmpty().take(40).ifBlank { "?" }
        return end(flight.originIata, flight.originPlace) + " → " + end(flight.destinationIata, flight.destinationPlace)
    }

    private fun nextOccurrence(monthDay: String): LocalDate {
        val today = LocalDate.now(java.time.ZoneOffset.UTC)
        val month = monthDay.substring(0, 2).toInt()
        val day = monthDay.substring(3, 5).toInt()
        // A leap day is only valid in a leap year, so search forward for the next year in which it exists.
        return generateSequence(today.year) { it + 1 }.take(9).map { runCatching { LocalDate.of(it, month, day) }.getOrNull() }
            .filterNotNull().first { !it.isBefore(today) }
    }

    private data class Endpoint(val airportId: UUID?, val zone: String?, val countryId: UUID? = null)

    /** A stated code wins; a city name falls back to its busiest airport, which the user can switch before confirming. */
    private fun resolveAirport(code: String?, place: String?, date: LocalDate, label: String): Endpoint? {
        fun resolve(iata: String): Endpoint {
            val airport = airports.resolve(iata, date, label).airport
            return Endpoint(airport.geoEntityId, airport.timeZoneId)
        }
        // The AI names a specific airport by its code (Stansted -> STN); the catalogue verifies it, and an unknown code falls back to the place name.
        if (code != null) runCatching { resolve(code) }.getOrNull()?.let { return it }
        val name = place?.trim()?.takeIf { it.length in 1..120 } ?: return null
        catalogue.airportsForPlace(name).firstOrNull()?.let { return resolve(it.code) }
        val country = catalogue.uniquePlaceByName(name) ?: return null
        if (catalogue.airportOptions(null, country).isEmpty()) return null
        return Endpoint(null, null, country)
    }

    private fun localTime(date: LocalDate, time: String?, zone: String?): FlightTime? = try {
        if (time == null || zone == null) null
        else FlightTime.resolve(LocalDateTime.of(date, LocalTime.parse(time)), ZoneId.of(zone))
    } catch (error: RuntimeException) {
        null
    }

    private fun visitDetails(visit: ExtractedVisit): VisitProposal? {
        val name = visit.placeName?.takeIf { it.length <= 120 } ?: return null
        val date = visit.date?.trim()?.takeIf { it.isNotEmpty() }
        val place = catalogue.uniquePlaceByName(name, visit.country?.takeIf { it.length <= 80 }) ?: return null
        return try {
            when (date?.length) {
                null -> VisitProposal(place, VisitDatePrecision.UNKNOWN)
                10 -> LocalDate.parse(date).let { VisitProposal(place, VisitDatePrecision.EXACT_DAY, it, it) }
                7 -> YearMonth.parse(date).let { VisitProposal(place, VisitDatePrecision.MONTH, it.atDay(1), it.atEndOfMonth()) }
                4 -> date.toInt().let { VisitProposal(place, VisitDatePrecision.YEAR, LocalDate.of(it, 1, 1), LocalDate.of(it, 12, 31)) }
                else -> VisitProposal(place, VisitDatePrecision.UNKNOWN)
            }
        } catch (error: RuntimeException) {
            null
        }
    }

    fun quotaLimited(): Boolean = aiParseQuota.globalLimitReached()

    companion object {
        const val MAX_TEXT = 20_000
        private val MONTH_DAY = Regex("\\d{2}-\\d{2}")
        private val CLOCK = Regex("([01]\\d|2[0-3]):[0-5]\\d")
        private val YEAR_ONLY = Regex("\\d{4}")
        private val FULL_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
        private val MONTH_ONLY = Regex("\\d{4}-\\d{2}")
        private val FLIGHT_NUMBER = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    }
}
