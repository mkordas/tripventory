package io.tripventory.geography.application

import io.tripventory.geography.api.AirportWeatherResponse
import io.tripventory.geography.domain.Airport
import tools.jackson.databind.JsonNode
import org.springframework.stereotype.Service
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

@Service
class AirportWeatherService(private val client: AviationWeatherClient) {
    private data class Cached(val savedAt: Instant, val value: AirportWeatherResponse)
    private val cache = ConcurrentHashMap<String, Cached>()

    fun current(airport: Airport): AirportWeatherResponse? {
        val station = airport.icaoCode ?: return null
        val now = Instant.now()
        cache[station]?.let { cached ->
            if (cached.savedAt.plusSeconds(300).isAfter(now)) return cached.value
            cache.remove(station, cached)
        }
        val value = runCatching { fetch(station) }.getOrNull() ?: return null
        cache[station] = Cached(now, value)
        if (cache.size > 500) {
            val cutoff = now.minusSeconds(600)
            cache.entries.removeIf { it.value.savedAt.isBefore(cutoff) }
        }
        return value
    }

    private fun fetch(station: String): AirportWeatherResponse? {
        val metar = runCatching { client.getArray("/api/data/metar", station) }.getOrNull()?.firstRecord()
        val taf = runCatching { client.getArray("/api/data/taf", station) }.getOrNull()?.firstRecord()
        if (metar == null && taf == null) return null
        val obsTime = metar?.path("obsTime")?.takeIf { it.isNumber }?.asLong()
            ?.let { runCatching { Instant.ofEpochSecond(it).toString() }.getOrNull() }
        return AirportWeatherResponse(
            observedAt = obsTime,
            temperatureC = metar?.numberOrNull("temp"),
            windDirectionDegrees = metar?.intOrNull("wdir"),
            windSpeedKnots = metar?.intOrNull("wspd"),
            visibilityStatuteMiles = metar?.textOrNull("visib"),
            flightCategory = metar?.textOrNull("fltCat"),
            metarRaw = metar?.textOrNull("rawOb"),
            tafRaw = taf?.textOrNull("rawTAF")
        )
    }

    private fun JsonNode.firstRecord(): JsonNode? =
        if (isArray && size() > 0) get(0) else null

    private fun JsonNode.textOrNull(field: String): String? =
        path(field).takeIf { !it.isMissingNode && !it.isNull }?.asText()?.takeIf(String::isNotBlank)

    private fun JsonNode.numberOrNull(field: String): Double? =
        path(field).takeIf { it.isNumber }?.asDouble()

    private fun JsonNode.intOrNull(field: String): Int? =
        path(field).takeIf { it.isNumber }?.asInt()
}
