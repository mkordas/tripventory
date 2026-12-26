package io.tripventory.aviation.infrastructure.aerodatabox

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.aviation.application.FlightSearchProvider
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalogService
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.util.Base64

/**
 * AeroDataBox FIDS integration. Search times are local to the origin airport as required by the
 * provider contract. Every local/UTC pair is checked against the airport's IANA zone before it
 * enters the domain model. API tokens are opaque and carry no passenger data.
 */
class AeroDataBoxFlightSearchProvider(
    private val client: AeroDataBoxClient,
    private val airports: AirportCatalogService,
    private val metrics: MeterRegistry,
    private val routeWindowHours: Int = 12
) : FlightSearchProvider {
    override val providerCode: String = "AERODATABOX"

    init {
        require(routeWindowHours == 12 || routeWindowHours == 24) { "AeroDataBox route window must be 12 or 24 hours" }
    }

    override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> =
        searchRoutes(listOf(criteria), AeroDataBoxClient.Operation.SEARCH)

    // One airport response covers every destination. Fail rather than report a silently incomplete batch.
    override fun searchBatch(criteria: List<FlightSearchCriteria>): List<FlightCandidate> =
        criteria.groupBy { it.originIata to it.departureDate }.values.flatMap {
            searchRoutes(it, AeroDataBoxClient.Operation.BATCH)
        }

    private fun searchRoutes(
        routes: List<FlightSearchCriteria>,
        operation: AeroDataBoxClient.Operation,
        departureInstant: Instant? = null
    ): List<FlightCandidate> {
        val criteria = routes.first()
        val origin = airports.requireByIataCode(criteria.originIata)
        val originZone = origin.timeZoneId?.let(ZoneId::of)
            ?: throw ServiceUnavailableException("Origin airport ${criteria.originIata} has no IANA timezone in the reference catalogue")
        val destinations = routes.associateBy { it.destinationIata }
        val zones = destinations.mapValues { (code, _) ->
            airports.requireByIataCode(code).timeZoneId?.let(ZoneId::of)
                ?: throw ServiceUnavailableException("Destination airport $code has no IANA timezone in the reference catalogue")
        }
        val startOfDay = criteria.departureDate.atStartOfDay()
        val departureLocal = departureInstant?.atZone(originZone)?.toLocalDateTime()
        if (departureLocal != null && departureLocal.toLocalDate() != criteria.departureDate) return emptyList()
        val windows = if (departureLocal == null) {
            (0 until 24 step routeWindowHours).map { startOfDay.plusHours(it.toLong()) }
        } else {
            listOf(startOfDay.plusHours((departureLocal.hour / routeWindowHours * routeWindowHours).toLong()))
        }
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
        val started = System.nanoTime()
        return try {
            val mapped = windows.flatMapIndexed { index, fromLocal ->
                val response = client.get(
                    operation,
                    validate = { it == null || it.path("departures").isArray || it.path("items").isArray },
                    waitForPacing = index > 0 || operation == AeroDataBoxClient.Operation.BATCH ||
                        operation == AeroDataBoxClient.Operation.SELECTION
                ) { builder ->
                    builder.path("/flights/airports/iata/{code}/{fromLocal}/{toLocal}")
                        .queryParam("direction", "Departure")
                        .queryParam("withLeg", true)
                        .queryParam("withCancelled", false)
                        .queryParam("withCodeshared", true)
                        .queryParam("withCargo", false)
                        .queryParam("withPrivate", false)
                        .build(criteria.originIata, fromLocal.format(formatter), fromLocal.plusHours(routeWindowHours.toLong()).format(formatter))
                }
                val items = response?.path("departures")?.takeIf(JsonNode::isArray)
                    ?: response?.path("items")?.takeIf(JsonNode::isArray)
                items?.mapNotNull { item ->
                    val code = text(item.path("arrival").path("airport"), "iata")
                        ?: text(item.path("arrival"), "iata") ?: return@mapNotNull null
                    val route = destinations[code] ?: return@mapNotNull null
                    mapFlight(item, route, originZone, zones.getValue(code))
                }.orEmpty()
            }.distinctBy { it.candidateId }
            metrics.counter("tripventory.flight.provider.results", "provider", providerCode).increment(mapped.size.toDouble())
            mapped
        } catch (error: ServiceUnavailableException) {
            throw error
        } catch (_: Exception) {
            throw ServiceUnavailableException("Flight schedule provider is temporarily unavailable")
        } finally {
            metrics.timer("tripventory.flight.provider.search", "provider", providerCode)
                .record(Duration.ofNanos(System.nanoTime() - started))
        }
    }

    /** `GET /flights/number/{number}/{date}`: every leg of the flight number whose local departure date is [date]. */
    override fun searchByNumber(flightNumber: String, date: java.time.LocalDate): List<FlightCandidate> {
        val started = System.nanoTime()
        return try {
            val response = client.get(AeroDataBoxClient.Operation.NUMBER, validate = {
                it == null || it.isArray || it.path("items").isArray
            }) { builder ->
                builder.path("/flights/number/{number}/{date}")
                    .queryParam("dateLocalRole", "Departure")
                    .queryParam("withAircraftImage", false)
                    .queryParam("withLocation", false)
                    .build(flightNumber, date.toString())
            }
            val items = response?.takeIf(JsonNode::isArray) ?: response?.path("items")?.takeIf(JsonNode::isArray)
            val mapped = items?.mapNotNull { item ->
                val originCode = text(item.path("departure").path("airport"), "iata") ?: return@mapNotNull null
                val destinationCode = text(item.path("arrival").path("airport"), "iata") ?: return@mapNotNull null
                val originZone = runCatching { airports.requireByIataCode(originCode) }.getOrNull()?.timeZoneId?.let(ZoneId::of) ?: return@mapNotNull null
                val destinationZone = runCatching { airports.requireByIataCode(destinationCode) }.getOrNull()?.timeZoneId?.let(ZoneId::of) ?: return@mapNotNull null
                mapFlight(item, FlightSearchCriteria(originCode, destinationCode, date), originZone, destinationZone)
            }.orEmpty()
            metrics.counter("tripventory.flight.provider.results", "provider", providerCode).increment(mapped.size.toDouble())
            mapped
        } catch (error: ServiceUnavailableException) {
            throw error
        } catch (_: Exception) {
            throw ServiceUnavailableException("Flight schedule provider is temporarily unavailable")
        } finally {
            metrics.timer("tripventory.flight.provider.search", "provider", providerCode)
                .record(Duration.ofNanos(System.nanoTime() - started))
        }
    }

    override fun resolve(candidateId: String): FlightCandidate? {
        val decoded = runCatching { String(Base64.getUrlDecoder().decode(candidateId)) }.getOrNull() ?: return null
        val parts = decoded.split('|')
        if (parts.size != 5) return null
        val (number, origin, destination, dateText, departureUtc) = parts
        val date = runCatching { java.time.LocalDate.parse(dateText) }.getOrNull() ?: return null
        val instant = runCatching { Instant.parse(departureUtc) }.getOrNull() ?: return null
        return searchRoutes(listOf(FlightSearchCriteria(origin, destination, date)), AeroDataBoxClient.Operation.SELECTION, instant)
            .firstOrNull { it.flightNumber == number && it.scheduledDeparture.instant == instant }
    }

    private fun mapFlight(
        item: JsonNode,
        criteria: FlightSearchCriteria,
        originZone: ZoneId,
        destinationZone: ZoneId
    ): FlightCandidate? {
        val number = text(item, "number")?.filterNot(Char::isWhitespace) ?: return null
        val departure = item.path("departure")
        val arrival = item.path("arrival")
        val destinationCode = text(arrival.path("airport"), "iata") ?: text(item.path("arrival"), "iata") ?: return null
        val departureTimeNode = departure.path("scheduledTime")
        val arrivalTimeNode = arrival.path("scheduledTime")
        val departureTime = checkedTime(departureTimeNode, originZone) ?: return null
        val arrivalTime = checkedTime(arrivalTimeNode, destinationZone) ?: return null
        if (!departureTime.instant.isBefore(arrivalTime.instant)) return null
        val airline = item.path("airline")
        val aircraft = item.path("aircraft")
        val candidatePayload = listOf(number, criteria.originIata, destinationCode, criteria.departureDate, departureTime.instant.toString()).joinToString("|")
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(candidatePayload.toByteArray())
        val quality = text(departureTimeNode, "quality") ?: text(arrivalTimeNode, "quality") ?: "SCHEDULED"
        return FlightCandidate(
            providerCode = providerCode,
            candidateId = token,
            flightNumber = number,
            marketingCarrierCode = text(airline, "iata"),
            operatingCarrierCode = text(item.path("codeshareStatus"), "operatingCarrier")
                ?: if (item.path("codeshareStatus").isString && text(item, "codeshareStatus") == "IsOperator") text(airline, "iata") else null,
            originIata = criteria.originIata,
            destinationIata = destinationCode,
            scheduledDeparture = departureTime,
            scheduledArrival = arrivalTime,
            aircraftTypeCode = text(aircraft, "modelCode") ?: text(aircraft, "iataCode"),
            dataQualityLabel = "AERODATABOX_$quality"
        )
    }

    private fun checkedTime(node: JsonNode, zone: ZoneId): FlightTime? {
        val localText = text(node, "local") ?: return null
        val utcText = text(node, "utc") ?: return null
        val normalizedLocal = localText.replace(' ', 'T')
        val explicitLocal = runCatching { OffsetDateTime.parse(normalizedLocal) }.getOrNull()
        val local = explicitLocal?.toLocalDateTime()
            ?: runCatching { LocalDateTime.parse(normalizedLocal) }.getOrNull() ?: return null
        val utc = runCatching { OffsetDateTime.parse(utcText.replace(' ', 'T')).toInstant() }.getOrNull() ?: return null
        val offset = zone.rules.getValidOffsets(local).firstOrNull { local.toInstant(it) == utc } ?: return null
        if (explicitLocal != null && explicitLocal.offset != offset) return null
        return runCatching { FlightTime(local, zone, offset, utc) }.getOrNull()
    }

    private fun text(node: JsonNode, field: String): String? =
        node.path(field).takeIf { !it.isMissingNode && !it.isNull }?.asString()?.takeIf(String::isNotBlank)
}
