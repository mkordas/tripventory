package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

data class FlightTimelineQuery(
    val userId: UUID,
    val page: Int = 0,
    val size: Int = 20,
    val year: Int? = null,
    val timeZoneId: String = "UTC",
    val airline: String? = null,
    val airport: String? = null,
    val status: FlightStatus? = null
)

data class FlightTimelineProvenance(
    val scheduleSource: String,
    val dataQualityLabel: String,
    val actualDepartureSource: String?,
    val actualArrivalSource: String?,
    val aircraftSource: String?,
    val actualDestinationSource: String?,
    val manualCorrectionAt: Instant?
)

data class FlightTimelineRecord(
    val id: UUID,
    val userId: UUID,
    val status: FlightStatus,
    val flightNumber: String,
    val marketingCarrierCode: String?,
    val operatingCarrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val actualDestinationIata: String?,
    val scheduledDeparture: FlightTime,
    val scheduledArrival: FlightTime,
    val actualDeparture: FlightTime?,
    val actualArrival: FlightTime?,
    val aircraftTypeCode: String?,
    val actualAircraftRegistration: String?,
    val provenance: FlightTimelineProvenance,
    val createdAt: Instant,
    val rowVersion: Long
) {
    fun effectiveDepartureDateLocal(): String =
        (actualDeparture ?: scheduledDeparture).localDateTime.toLocalDate().toString()
}

data class FlightTimelineFacets(
    val years: List<Int>,
    val airlines: List<String>,
    val airports: List<String>
)

data class FlightTimelinePage(
    val items: List<FlightTimelineRecord>,
    val page: Int,
    val pageSize: Int,
    val totalCount: Long,
    val hasNext: Boolean,
    val timeZoneId: String,
    val facets: FlightTimelineFacets
)

interface FlightTimelineRepository {
    fun findTimelinePage(query: FlightTimelineQuery): List<FlightTimelineRecord>
    fun countTimeline(query: FlightTimelineQuery): Long
    fun findTimelineFacets(userId: UUID, timeZoneId: String): FlightTimelineFacets
}

@Service
class FlightTimelineService(
    private val repository: FlightTimelineRepository
) {
    @Transactional(readOnly = true)
    fun timeline(
        userId: UUID,
        page: Int = 0,
        size: Int = 20,
        year: Int? = null,
        requestedTimeZone: String? = null,
        airline: String? = null,
        airport: String? = null,
        status: String? = null
    ): FlightTimelinePage {
        require(page >= 0) { "Page index must be zero or positive" }
        require(size in 1..100) { "Page size must be between 1 and 100" }
        if (year != null) {
            require(year in 1900..2200) { "Year must be between 1900 and 2200" }
        }
        val zone = resolveTimeZone(requestedTimeZone)
        val normalizedZoneId = if (zone == ZoneOffset.UTC || zone.id == "Z") "UTC" else zone.id

        val normalizedAirline = airline?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.also {
            require(it.length <= 16) { "Airline filter is too long" }
        }
        val normalizedAirport = airport?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.also {
            require(it.matches(Regex("[A-Z0-9]{3}"))) { "Airport filter must be a three-character IATA code" }
        }
        val parsedStatus = status?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { raw ->
            FlightStatus.entries.firstOrNull { it.name == raw }
                ?: throw IllegalArgumentException("Unsupported flight status: $raw")
        }

        val query = FlightTimelineQuery(
            userId = userId,
            page = page,
            size = size,
            year = year,
            timeZoneId = normalizedZoneId,
            airline = normalizedAirline,
            airport = normalizedAirport,
            status = parsedStatus
        )
        val totalCount = repository.countTimeline(query)
        val items = if (totalCount == 0L || page.toLong() * size >= totalCount) {
            emptyList()
        } else {
            repository.findTimelinePage(query)
        }
        val facets = repository.findTimelineFacets(userId, normalizedZoneId)
        val hasNext = ((page.toLong() + 1L) * size) < totalCount

        return FlightTimelinePage(
            items = items,
            page = page,
            pageSize = size,
            totalCount = totalCount,
            hasNext = hasNext,
            timeZoneId = normalizedZoneId,
            facets = facets
        )
    }

    private fun resolveTimeZone(requestedTimeZone: String?): ZoneId {
        val trimmed = requestedTimeZone?.trim()
        if (trimmed.isNullOrEmpty()) return ZoneOffset.UTC
        require(trimmed.length <= 80) { "Time zone identifier is too long" }
        return try {
            ZoneId.of(trimmed)
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("Unsupported IANA time zone: $trimmed")
        }
    }
}
