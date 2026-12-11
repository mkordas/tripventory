package io.tripventory.aviation.infrastructure.aerodatabox

import tools.jackson.databind.JsonNode
import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.aviation.application.FlightSearchProvider
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ServiceUnavailableException
import io.tripventory.geography.application.AirportCatalogService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@ConfigurationProperties("tripventory.flight.aerodatabox")
data class AeroDataBoxProperties(
    var enabled: Boolean = false,
    var baseUrl: String = "https://api.aerodatabox.com",
    var apiKey: String = "",
    var connectTimeout: Duration = Duration.ofSeconds(3),
    var readTimeout: Duration = Duration.ofSeconds(8),
    var circuitFailureThreshold: Int = 5,
    var circuitOpenDuration: Duration = Duration.ofSeconds(30)
)

@Configuration
@EnableConfigurationProperties(AeroDataBoxProperties::class)
@Profile("!local & !geonames-import")
class AeroDataBoxConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["enabled"], havingValue = "true")
    fun aeroDataBoxFlightSearchProvider(
        properties: AeroDataBoxProperties,
        airports: AirportCatalogService,
        metrics: MeterRegistry
    ): FlightSearchProvider {
        require(properties.apiKey.isNotBlank()) { "TRIPVENTORY_AERODATABOX_API_KEY is required when the AeroDataBox provider is enabled" }
        val requestFactory = SimpleClientHttpRequestFactory().apply {
            setConnectTimeout(properties.connectTimeout)
            setReadTimeout(properties.readTimeout)
        }
        val client = RestClient.builder()
            .baseUrl(properties.baseUrl.trimEnd('/'))
            .requestFactory(requestFactory)
            .defaultHeader("X-Api-Key", properties.apiKey)
            .defaultHeader("Accept", "application/json")
            .build()
        return AeroDataBoxFlightSearchProvider(client, properties, airports, metrics)
    }
}

/**
 * AeroDataBox FIDS integration. Search times are local to the origin airport as required by the
 * provider contract. Every local/UTC pair is checked against the airport's IANA zone before it
 * enters the domain model. API tokens are opaque and carry no passenger data.
 */
@Profile("!local & !geonames-import")
@ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["enabled"], havingValue = "true")
class AeroDataBoxFlightSearchProvider(
    private val client: RestClient,
    private val properties: AeroDataBoxProperties,
    private val airports: AirportCatalogService,
    private val metrics: MeterRegistry
) : FlightSearchProvider {
    override val providerCode: String = "AERODATABOX"
    private val failures = AtomicInteger(0)
    private val circuitOpenUntilMillis = AtomicLong(0)

    override fun search(criteria: FlightSearchCriteria): List<FlightCandidate> {
        val origin = airports.requireByIataCode(criteria.originIata)
        val originZone = origin.timeZoneId?.let(ZoneId::of)
            ?: throw ServiceUnavailableException("Origin airport ${criteria.originIata} has no IANA timezone in the reference catalogue")
        val destination = airports.requireByIataCode(criteria.destinationIata)
        val destinationZone = destination.timeZoneId?.let(ZoneId::of)
            ?: throw ServiceUnavailableException("Destination airport ${criteria.destinationIata} has no IANA timezone in the reference catalogue")
        val fromLocal = criteria.departureDate.atStartOfDay()
        val toLocal = criteria.departureDate.plusDays(1).atStartOfDay()
        val started = System.nanoTime()
        return try {
            val response = withResilience {
                client.get()
                    .uri { builder ->
                        builder.path("/flights/airports/iata/{code}/{fromLocal}/{toLocal}")
                            .queryParam("direction", "Departure")
                            .queryParam("withLeg", true)
                            .queryParam("withCancelled", false)
                            .queryParam("withCodeshared", true)
                            .queryParam("withCargo", false)
                            .queryParam("withPrivate", false)
                            .build(criteria.originIata, fromLocal.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")), toLocal.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")))
                    }
                    .retrieve()
                    .body(JsonNode::class.java)
            }
            val items = response?.path("departures")?.takeIf(JsonNode::isArray)
                ?: response?.path("items")?.takeIf(JsonNode::isArray)
            val mapped = items?.mapNotNull { item ->
                mapFlight(item, criteria, originZone, destinationZone)
            }.orEmpty().filter { it.destinationIata == criteria.destinationIata }
            metrics.counter("tripventory.flight.provider.results", "provider", providerCode).increment(mapped.size.toDouble())
            mapped
        } catch (error: ServiceUnavailableException) {
            throw error
        } catch (error: Exception) {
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
            val response = withResilience {
                client.get()
                    .uri { builder ->
                        builder.path("/flights/number/{number}/{date}")
                            .queryParam("dateLocalRole", "Departure")
                            .queryParam("withAircraftImage", false)
                            .queryParam("withLocation", false)
                            .build(flightNumber, date.toString())
                    }
                    .retrieve()
                    .body(JsonNode::class.java)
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
        } catch (error: Exception) {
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
        return search(FlightSearchCriteria(origin, destination, date))
            .firstOrNull { it.flightNumber == number && it.scheduledDeparture.instant == Instant.parse(departureUtc) }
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
            operatingCarrierCode = text(item.path("codeshareStatus"), "operatingCarrier"),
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
        val local = runCatching { LocalDateTime.parse(localText) }.getOrNull() ?: return null
        val utc = runCatching { Instant.parse(utcText) }.getOrNull() ?: return null
        val offset = zone.rules.getValidOffsets(local).firstOrNull { local.toInstant(it) == utc } ?: return null
        return runCatching { FlightTime(local, zone, offset, utc) }.getOrNull()
    }

    private fun text(node: JsonNode, field: String): String? =
        node.path(field).takeIf { !it.isMissingNode && !it.isNull }?.asString()?.takeIf(String::isNotBlank)

    private fun <T> withResilience(block: () -> T): T {
        val now = System.currentTimeMillis()
        if (circuitOpenUntilMillis.get() > now) {
            metrics.counter("tripventory.flight.provider.circuit", "provider", providerCode, "state", "open").increment()
            throw ServiceUnavailableException("Flight schedule provider circuit is open; retry shortly")
        }
        var last: Exception? = null
        var retryDelayMillis = 150L
        repeat(2) { attempt ->
            try {
                val result = block()
                failures.set(0)
                return result
            } catch (error: HttpClientErrorException.TooManyRequests) {
                last = error
                val retryAfter = error.responseHeaders?.getFirst("Retry-After")?.toLongOrNull()
                retryDelayMillis = retryAfter?.times(1000L)?.coerceIn(100L, 1_000L) ?: retryDelayMillis
                metrics.counter("tripventory.flight.provider.errors", "provider", providerCode, "kind", "rate_limit").increment()
            } catch (error: HttpServerErrorException) {
                last = error
                metrics.counter("tripventory.flight.provider.errors", "provider", providerCode, "kind", "server").increment()
            } catch (error: ResourceAccessException) {
                last = error
                metrics.counter("tripventory.flight.provider.errors", "provider", providerCode, "kind", "timeout_or_network").increment()
            } catch (error: HttpClientErrorException) {
                metrics.counter("tripventory.flight.provider.errors", "provider", providerCode, "kind", "client").increment()
                throw ServiceUnavailableException("Flight schedule provider rejected the request")
            }
            if (attempt == 0) {
                try {
                    Thread.sleep(retryDelayMillis)
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw ServiceUnavailableException("Flight schedule provider request was interrupted")
                }
            }
        }
        val count = failures.incrementAndGet()
        if (count >= properties.circuitFailureThreshold) {
            circuitOpenUntilMillis.set(System.currentTimeMillis() + properties.circuitOpenDuration.toMillis())
            metrics.counter("tripventory.flight.provider.circuit", "provider", providerCode, "state", "opened").increment()
        }
        throw ServiceUnavailableException("Flight schedule provider is temporarily unavailable: ${last?.javaClass?.simpleName ?: "unknown error"}")
    }
}
