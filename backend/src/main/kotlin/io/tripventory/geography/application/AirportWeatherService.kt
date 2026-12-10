package io.tripventory.geography.application

import io.tripventory.geography.api.AirportWeatherResponse
import io.tripventory.geography.domain.Airport
import tools.jackson.databind.JsonNode
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Service
class AirportWeatherService(
    private val client: AviationWeatherClient,
    private val clock: Clock = Clock.systemUTC()
) {
    @Autowired
    constructor(client: AviationWeatherClient) : this(client, Clock.systemUTC())

    private data class Cached(val expiresAt: Instant, val value: AirportWeatherResponse?)
    private data class FetchResult(val value: AirportWeatherResponse?, val failed: Boolean)

    private val cache = ConcurrentHashMap<String, Cached>()

    fun current(airport: Airport): AirportWeatherResponse? {
        val station = airport.icaoCode ?: return null
        val now = clock.instant()
        cache[station]?.let { cached ->
            if (cached.expiresAt.isAfter(now)) return cached.value
            cache.remove(station, cached)
        }
        val result = fetch(station)
        val ttlSeconds = if (result.failed) 30L else 300L
        cache[station] = Cached(now.plusSeconds(ttlSeconds), result.value)
        if (cache.size > 500) {
            cache.entries.removeIf { !it.value.expiresAt.isAfter(now) }
            if (cache.size > 500) {
                cache.entries.minByOrNull { it.value.expiresAt }?.key?.let(cache::remove)
            }
        }
        return result.value
    }

    private fun fetch(station: String): FetchResult {
        var anyFailed = false
        val metar = try {
            client.getArray("/api/data/metar", station)?.firstRecord()
        } catch (_: Exception) {
            anyFailed = true
            null
        }
        val taf = try {
            client.getArray("/api/data/taf", station)?.firstRecord()
        } catch (_: Exception) {
            anyFailed = true
            null
        }
        if (metar == null && taf == null) return FetchResult(value = null, failed = anyFailed)
        val obsTime = metar?.path("obsTime")?.takeIf { it.isNumber }?.asLong()
            ?.let { runCatching { Instant.ofEpochSecond(it).toString() }.getOrNull() }
        val response = AirportWeatherResponse(
            observedAt = obsTime,
            temperatureC = metar?.numberOrNull("temp"),
            windDirectionDegrees = metar?.intOrNull("wdir"),
            windSpeedKnots = metar?.intOrNull("wspd"),
            visibilityStatuteMiles = metar?.textOrNull("visib"),
            flightCategory = metar?.textOrNull("fltCat"),
            metarRaw = metar?.textOrNull("rawOb"),
            tafRaw = taf?.textOrNull("rawTAF")
        )
        return FetchResult(value = response, failed = false)
    }

    private fun JsonNode.firstRecord(): JsonNode? =
        if (isArray && size() > 0) get(0) else null

    private fun JsonNode.textOrNull(field: String): String? =
        path(field).takeIf { !it.isMissingNode && !it.isNull }?.asString()?.takeIf(String::isNotBlank)

    private fun JsonNode.numberOrNull(field: String): Double? =
        path(field).takeIf { it.isNumber }?.asDouble()

    private fun JsonNode.intOrNull(field: String): Int? =
        path(field).takeIf { it.isNumber }?.asInt()
}
