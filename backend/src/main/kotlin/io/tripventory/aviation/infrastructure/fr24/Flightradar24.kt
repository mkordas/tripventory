package io.tripventory.aviation.infrastructure.fr24

import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightObservation
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.TrackPointSnapshot
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.databind.JsonNode
import java.net.HttpURLConnection
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

@Configuration(proxyBeanMethods = false)
@Profile("!geonames-import")
@ConditionalOnProperty(prefix = "tripventory.flight.fr24", name = ["enabled"], havingValue = "true")
class FlightradarConfiguration {
    @Bean
    fun historyProvider(@Value("\${tripventory.flight.fr24.token}") token: String, clock: Clock): LiveFlightTrackingProvider {
        require(token.isNotBlank()) { "TRIPVENTORY_FR24_TOKEN is required" }
        val factory = object : SimpleClientHttpRequestFactory() {
            override fun prepareConnection(connection: HttpURLConnection, httpMethod: String) {
                super.prepareConnection(connection, httpMethod)
                connection.instanceFollowRedirects = false
            }
        }
        factory.setConnectTimeout(Duration.ofSeconds(3))
        factory.setReadTimeout(Duration.ofSeconds(8))
        return Flightradar24(
            RestClient.builder().baseUrl("https://fr24api.flightradar24.com/api")
                .requestFactory(factory).defaultHeader("Authorization", "Bearer $token")
                .defaultHeader("Accept-Version", "v1").defaultHeader("Accept", "application/json")
                .defaultStatusHandler({ it.is3xxRedirection }) { _, _ -> throw RestClientException("Redirect") }
                .build(), clock
        )
    }
}

class Flightradar24(private val client: RestClient, private val clock: Clock) : LiveFlightTrackingProvider {
    override val providerCode = "FR24"
    override val enabled = true
    override val automaticRefresh = false
    private val utc = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)

    override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? = try {
        history(context)
    } catch (_: RestClientException) {
        null
    }

    private fun history(context: LiveFlightLookupContext): LiveFlightObservation? {
        if (!context.historical || context.flightStatus == "CANCELLED") return null
        val now = clock.instant()
        val departure = context.actualDepartureAt ?: context.scheduledDepartureAt
        val arrival = context.actualArrivalAt ?: context.scheduledArrivalAt
        val from = context.origin?.icaoCode ?: return null
        val to = context.destination?.icaoCode ?: return null
        val earliest = now.minus(Duration.ofDays(30))
        if (departure < earliest || arrival > now || departure >= arrival) return null
        val number = context.key.flightNumber
        val rows = client.get().uri {
            it.path("/flight-summary/light").queryParam("flights", number)
                .queryParam("flight_datetime_from", utc.format(maxOf(earliest, departure.minusSeconds(7200))))
                .queryParam("flight_datetime_to", utc.format(minOf(now, departure.plusSeconds(7200))))
                .queryParam("limit", 10).build()
        }.retrieve().body(JsonNode::class.java)?.path("data") ?: return null
        if (!rows.isArray || rows.size() >= 10) return null
        val leg = rows.singleOrNull {
            val start = it.time("datetime_takeoff") ?: return@singleOrNull false
            val end = it.time("datetime_landed") ?: return@singleOrNull false
            it.field("flight") == number && it.field("orig_icao") == from &&
                (it.field("dest_icao_actual") ?: it.field("dest_icao")) == to &&
                start < end && end <= now && Duration.between(departure, start).abs().toMinutes() <= 120 &&
                Duration.between(arrival, end).abs().toMinutes() <= 120
        } ?: return null
        val id = leg.field("fr24_id")?.takeIf { it.matches(Regex("[a-fA-F0-9]{1,16}")) } ?: return null
        val response = client.get().uri { it.path("/flight-tracks").queryParam("flight_id", id).build() }
            .retrieve().body(JsonNode::class.java) ?: return null
        val track = response.singleOrNull { it.field("fr24_id") == id }?.path("tracks") ?: return null
        val begin = leg.time("datetime_takeoff")!!.minusSeconds(1800)
        val end = minOf(now, leg.time("datetime_landed")!!.plusSeconds(1800))
        val points = track.mapNotNull {
            val time = it.time("timestamp")?.takeIf { t -> t in begin..end } ?: return@mapNotNull null
            val lat = it.number("lat", -90.0..90.0) ?: return@mapNotNull null
            val lon = it.number("lon", -180.0..180.0) ?: return@mapNotNull null
            TrackPointSnapshot(
                time, lat, lon, it.number("alt", -2000.0..80000.0)?.let { ft -> (ft * 0.3048).roundToInt() },
                it.number("gspeed", 0.0..1500.0)?.let { knots -> (knots * 1.852).roundToInt() },
                it.number("track", 0.0..359.999), it.number("vspeed", -30000.0..30000.0)?.times(0.00508)
            )
        }.distinctBy { it.recordedAt }.sortedBy { it.recordedAt }
        return if (points.size < 2) null else LiveFlightObservation(providerCode, historicalTrack = points)
    }

    private fun JsonNode.field(key: String) = get(key)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotBlank() }
    private fun JsonNode.number(key: String, range: ClosedRange<Double>) =
        get(key)?.takeIf { it.isNumber }?.asDouble()?.takeIf { it in range }

    private fun JsonNode.time(key: String): Instant? {
        val raw = field(key)?.replace(' ', 'T') ?: return null
        return runCatching { Instant.parse(if (raw.length == 19) raw + "Z" else raw) }.getOrNull()
    }
}
