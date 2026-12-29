package io.tripventory.aviation.application

import io.tripventory.common.ServiceUnavailableException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.BoardRadarDto
import io.tripventory.shared.api.FlightJourneyAirportDto
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset

fun interface BoardRadarProvider {
    fun lookup(key: LiveFlightKey, date: LocalDate): BoardRadarDto?
    val automaticRefreshAllowed: Boolean get() = false
}

@Service
class BoardRadarService(
    private val airports: AirportCatalogService,
    private val providers: ObjectProvider<BoardRadarProvider>
) {
    fun lookup(origin: String, destination: String, number: String, departure: String?, automatic: Boolean = false,
        includeLiveData: Boolean = true): BoardRadarDto {
        require(number.matches(Regex("[A-Z0-9]{2,9}")))
        val from = airports.requireByIataCode(origin)
        val to = airports.requireByIataCode(destination)
        val schedule = departure?.let { runCatching { OffsetDateTime.parse(it.trim().replace(' ', 'T')).toInstant() }.getOrNull() }
        val zone = from.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() }
        val now = Instant.now()
        // The FIDS window includes inbound flights that departed the previous day.
        val snapshot = if (includeLiveData && schedule != null && zone != null && schedule >= now.minusSeconds(36 * 3600L) &&
            schedule <= now.plusSeconds(12 * 3600L) && from.iataCode == origin && to.iataCode == destination &&
            from.lifecycleStatus == "ACTIVE" && to.lifecycleStatus == "ACTIVE"
        ) {
            val key = LiveFlightKey(number, schedule.atZone(ZoneOffset.UTC).toLocalDate(), origin, destination, schedule)
            try {
                providers.getIfAvailable()?.takeIf { !automatic || it.automaticRefreshAllowed }
                    ?.lookup(key, schedule.atZone(zone).toLocalDate())
            } catch (_: ServiceUnavailableException) {
                null
            }
        } else null
        val reportedDiversion = snapshot?.diversion?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) }
        val diverted = reportedDiversion?.let {
            try {
                airports.requireByIataCode(it).takeIf { airport -> airport.lifecycleStatus == "ACTIVE" && airport.iataCode == it }?.endpoint()
            } catch (_: NotFoundException) {
                null
            }
        }
        return (snapshot ?: BoardRadarDto()).copy(
            origin = from.endpoint(), destination = to.endpoint(), diversion = reportedDiversion, actualDestination = diverted
        )
    }

    private fun Airport.endpoint(): FlightJourneyAirportDto? {
        return FlightJourneyAirportDto(
            iataCode ?: return null, name, cityName, latitude ?: return null, longitude ?: return null, timeZoneId
        )
    }
}
