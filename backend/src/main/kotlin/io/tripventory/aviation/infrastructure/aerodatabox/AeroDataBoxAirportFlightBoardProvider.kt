package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.geography.api.AirportBoardFlightResponse
import io.tripventory.geography.api.AirportFlightBoardResponse
import io.tripventory.geography.application.AirportDelayIndexCalculator
import io.tripventory.geography.application.AirportFlightBoardProvider
import io.tripventory.geography.domain.Airport
import tools.jackson.databind.JsonNode
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap

/** FIDS is optional. Missing provider data is not represented as an on-time flight board. */
class AeroDataBoxAirportFlightBoardProvider(
    private val client: RestClient,
    private val clock: Clock = Clock.systemUTC()
) : AirportFlightBoardProvider {
    private data class CachedBoard(val savedAt: Instant, val value: AirportFlightBoardResponse)
    private val cache = ConcurrentHashMap<String, CachedBoard>()

    override fun load(airport: Airport): AirportFlightBoardResponse? {
        val code = airport.icaoCode ?: airport.iataCode ?: return null
        val codeType = if (airport.icaoCode != null) "icao" else "iata"
        val cacheKey = "$codeType:$code"
        val nowInstant = clock.instant()
        cache[cacheKey]?.let { cached ->
            if (cached.savedAt.plusSeconds(45).isAfter(nowInstant)) return cached.value
            cache.remove(cacheKey, cached)
        }
        val zone = airport.timeZoneId?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: return null
        val now = LocalDateTime.now(clock.withZone(zone))
        val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
        val from = now.minusHours(2).format(formatter)
        val to = now.plusHours(10).format(formatter)
        val result = fetch(codeType, code, from, to)
        if (!result.successful) return null
        val departures = mapFlights(result.response, "Departure")
        val arrivals = mapFlights(result.response, "Arrival")
        val board = AirportFlightBoardResponse(
            sourceCode = "AERODATABOX",
            refreshedAt = nowInstant,
            departures = departures,
            arrivals = arrivals,
            delayIndex = AirportDelayIndexCalculator.calculate(departures + arrivals)
        )
        cache[cacheKey] = CachedBoard(nowInstant, board)
        if (cache.size > 500) {
            val cutoff = nowInstant.minusSeconds(600)
            cache.entries.removeIf { it.value.savedAt.isBefore(cutoff) }
            if (cache.size > 500) {
                cache.entries.minByOrNull { it.value.savedAt }?.key?.let(cache::remove)
            }
        }
        return board
    }

    private data class FetchResult(val successful: Boolean, val response: JsonNode?)

    private fun fetch(codeType: String, code: String, from: String, to: String): FetchResult = try {
        val response = client.get()
            .uri { builder ->
                builder.path("/flights/airports/{codeType}/{code}/{from}/{to}")
                    .queryParam("direction", "Both")
                    .queryParam("withLeg", true)
                    .queryParam("withCancelled", true)
                    .queryParam("withCodeshared", true)
                    .queryParam("withCargo", false)
                    .queryParam("withPrivate", false)
                    .build(codeType, code, from, to)
            }
            .retrieve()
            .body(JsonNode::class.java)
        FetchResult(true, response)
    } catch (_: Exception) {
        FetchResult(false, null)
    }

    private fun mapFlights(response: JsonNode?, direction: String): List<AirportBoardFlightResponse> {
        if (response == null) return emptyList()
        val key = if (direction == "Departure") "departures" else "arrivals"
        val items = response.path(key).takeIf { it.isArray }
            ?: response.path("items").takeIf { it.isArray }
            ?: return emptyList()
        return (0 until items.size()).mapNotNull { index ->
            val item = items.get(index)
            val airportSide = if (direction == "Departure") item.path("departure") else item.path("arrival")
            val otherSide = if (direction == "Departure") item.path("arrival") else item.path("departure")
            val scheduled = airportSide.path("scheduledTime").textOrNull("local")
            val estimated = airportSide.path("revisedTime").textOrNull("local")
                ?: airportSide.path("estimatedTime").textOrNull("local")
            val number = item.textOrNull("number") ?: item.textOrNull("flightNumber") ?: return@mapNotNull null
            val codeshareStatus = item.textOrNull("codeshareStatus")
            val isCodeshare = codeshareStatus?.equals("IsCodeshared", ignoreCase = true) == true
            AirportBoardFlightResponse(
                flightNumber = number,
                airlineName = item.path("airline").textOrNull("name"),
                direction = direction.uppercase(),
                otherAirportCode = otherSide.path("airport").textOrNull("iata")
                    ?: otherSide.path("airport").textOrNull("icao"),
                otherAirportName = otherSide.path("airport").textOrNull("name"),
                scheduledTimeLocal = scheduled,
                estimatedTimeLocal = estimated,
                terminal = airportSide.textOrNull("terminal"),
                gate = airportSide.textOrNull("gate"),
                status = item.textOrNull("status"),
                delayMinutes = AirportDelayIndexCalculator.delayMinutes(scheduled, estimated),
                isCodeshare = isCodeshare
            )
        }
    }

    private fun JsonNode.textOrNull(field: String): String? =
        path(field).takeIf { !it.isMissingNode && !it.isNull && it.isValueNode }?.asString()?.takeIf(String::isNotBlank)
}

@Configuration
@Profile("!local & !geonames-import")
class AeroDataBoxAirportFlightBoardConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["enabled"], havingValue = "true")
    fun aeroDataBoxAirportFlightBoardProvider(properties: AeroDataBoxProperties): AirportFlightBoardProvider {
        require(properties.apiKey.isNotBlank()) {
            "TRIPVENTORY_AERODATABOX_API_KEY is required when the AeroDataBox airport board is enabled"
        }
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
        return AeroDataBoxAirportFlightBoardProvider(client)
    }
}
