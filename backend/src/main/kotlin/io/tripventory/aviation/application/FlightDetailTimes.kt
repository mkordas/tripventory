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

data class DetailLeg(val number: String, val date: LocalDate, val origin: String, val destination: String)

fun interface FlightDetailTimesProvider {
    fun lookup(leg: DetailLeg): FlightDetailTimesDto?
}

@Service
class FlightDetailTimes(
    private val flights: FlightActivityRepository,
    private val providers: List<FlightDetailTimesProvider>,
) {
    private val cache = DetailTimesCache()

    fun refresh(userId: UUID, flightId: UUID): FlightDetailTimesDto {
        // Check ownership on every open, even on a cache hit. No transaction spans the HTTP call.
        val timed = flights.findByIdForUser(userId, flightId)
        val leg = if (timed != null) {
            if (timed.status !in eligible) return FlightDetailTimesDto()
            with(timed.candidate) { DetailLeg(flightNumber, localDepartureDate(), originIata, destinationIata) }
        } else {
            val saved = flights.findDateOnlyByIdForUser(userId, flightId)
                ?: throw NotFoundException("Flight was not found")
            if (saved.status !in eligible) return FlightDetailTimesDto()
            DetailLeg(saved.flightNumber.orEmpty(), saved.departureDate ?: return FlightDetailTimesDto(),
                saved.originIata, saved.destinationIata)
        }
        val number = leg.number.filterNot(Char::isWhitespace).uppercase()
        if (!number.matches(Regex("[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?"))) return FlightDetailTimesDto()
        val provider = providers.singleOrNull() ?: return FlightDetailTimesDto()
        return cache.get(leg.copy(number = number), provider)
    }

    private val eligible = setOf(FlightStatus.PLANNED, FlightStatus.COMPLETED)
}

/** Only public timetable facts are shared. Concurrent opens of one leg use one paid lookup. */
internal class DetailTimesCache(private val now: () -> Instant = { Instant.now() }) {
    private data class Entry(val times: FlightDetailTimesDto, val expires: Instant)
    private val entries = ConcurrentHashMap<DetailLeg, Entry>()

    fun get(leg: DetailLeg, provider: FlightDetailTimesProvider): FlightDetailTimesDto {
        if (entries.size >= 512) {
            val cutoff = now()
            entries.entries.removeIf { it.value.expires <= cutoff }
            if (entries.size >= 512 && !entries.containsKey(leg)) return FlightDetailTimesDto()
        }
        return entries.compute(leg) { _, previous ->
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
