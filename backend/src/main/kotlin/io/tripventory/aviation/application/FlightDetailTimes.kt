package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.NotFoundException
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.shared.api.FlightDetailTimesDto
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class DetailLeg(val number: String, val date: LocalDate, val origin: String, val destination: String, val airportIds: Pair<UUID, UUID>, val delays: Boolean = false, val expectedArrival: Instant? = null, val expectedDeparture: Instant? = null)

/** When leg.delays is true, lookup returns only public flight-number cohorts, independent of the saved date or route. */
fun interface FlightDetailTimesProvider {
    fun lookup(leg: DetailLeg): FlightDetailTimesDto?
}

@Service
class FlightDetailTimes(
    private val flights: FlightActivityRepository,
    private val providers: List<FlightDetailTimesProvider>,
) {
    private val cache = DetailTimesCache()

    fun refresh(userId: UUID, flightId: UUID, delays: Boolean = false): FlightDetailTimesDto {
        // Check ownership on every open, even on a cache hit. No transaction spans the HTTP call.
        fun resolve(number: String, date: LocalDate, origin: String, destination: String, arrival: Instant? = null, departure: Instant? = null): FlightDetailTimesDto {
            val provider = providers.singleOrNull() ?: return FlightDetailTimesDto()
            val normalized = number.filterNot(Char::isWhitespace)
            if (!designator.matches(normalized)) return FlightDetailTimesDto()
            val airports = flights.scheduledAirportIds(userId, flightId) ?: return FlightDetailTimesDto()
            return cache.get(DetailLeg(normalized.uppercase(), date, origin, destination, airports, delays, arrival, departure), provider)
        }

        val timed = flights.findByIdForUser(userId, flightId)
        if (timed != null) {
            if (timed.status !in eligible) return FlightDetailTimesDto()
            val response = with(timed.candidate) { resolve(flightNumber, localDepartureDate(), originIata, destinationIata, scheduledArrival.instant, scheduledDeparture.instant) }
            val current = flights.findByIdForUser(userId, flightId) ?: throw NotFoundException("Flight was not found")
            if (current.rowVersion != timed.rowVersion || current.status != timed.status || current.candidate != timed.candidate) {
                return FlightDetailTimesDto()
            }
            return response.forSegment(timed.rowVersion)
        }
        val saved = flights.findDateOnlyByIdForUser(userId, flightId)
            ?: throw NotFoundException("Flight was not found")
        if (saved.status !in eligible) return FlightDetailTimesDto()
        val response = resolve(saved.flightNumber.orEmpty(), saved.departureDate ?: return FlightDetailTimesDto(),
            saved.originIata, saved.destinationIata)
        val current = flights.findDateOnlyByIdForUser(userId, flightId) ?: throw NotFoundException("Flight was not found")
        if (current != saved) return FlightDetailTimesDto()
        return response.forSegment(saved.rowVersion)
    }

    private fun FlightDetailTimesDto.forSegment(version: Long) =
        if (scheduledDeparture == null) this else copy(segmentVersion = version)

    // IATA designators have two characters and at least one letter. ICAO designators have three letters.
    private val designator = Regex("(?:[A-Za-z][A-Za-z0-9]|[0-9][A-Za-z]|[A-Za-z]{3})[0-9]{1,4}[A-Za-z]?")
    private val eligible = setOf(FlightStatus.PLANNED, FlightStatus.COMPLETED)
}

/** Only public timetable facts are shared. Concurrent opens of one leg use one paid lookup. */
internal class DetailTimesCache(private val now: () -> Instant = { Instant.now() }) {
    private data class Entry(val times: FlightDetailTimesDto, val expires: Instant)
    // Punctuality is a public flight-number cohort; different saved dates
    // must not spend quota again. Actual leg detail retains the complete key.
    private data class CacheKey(val number: String, val detail: DetailLeg?)
    private val entries = ConcurrentHashMap<CacheKey, Entry>()

    fun get(leg: DetailLeg, provider: FlightDetailTimesProvider): FlightDetailTimesDto {
        val key = CacheKey(leg.number, leg.takeUnless { it.delays })
        if (entries.size >= 512) {
            val cutoff = now()
            entries.entries.removeIf { it.value.expires <= cutoff }
            if (entries.size >= 512 && !entries.containsKey(key)) return FlightDetailTimesDto()
        }
        return entries.compute(key) { _, previous ->
            if (previous != null && previous.expires > now()) return@compute previous
            val result = try {
                provider.lookup(leg)
            } catch (_: ServiceUnavailableException) {
                null
            }
            Entry(result ?: FlightDetailTimesDto(), now().plusSeconds(if (result == null) 30L else 300L))
        }!!.times
    }
}
