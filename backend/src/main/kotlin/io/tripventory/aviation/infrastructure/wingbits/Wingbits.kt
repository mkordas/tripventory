package io.tripventory.aviation.infrastructure.wingbits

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

@Configuration(proxyBeanMethods = false)
@Profile("!geonames-import")
@ConditionalOnProperty(prefix = "tripventory.flight.wingbits", name = ["enabled"], havingValue = "true")
class WingbitsConfiguration {
    @Bean
    fun historyProvider(@Value("\${tripventory.flight.wingbits.token}") token: String, clock: Clock): LiveFlightTrackingProvider {
        require(token.isNotBlank()) { "TRIPVENTORY_WINGBITS_TOKEN is required" }
        val factory = object : SimpleClientHttpRequestFactory() {
            override fun prepareConnection(connection: HttpURLConnection, httpMethod: String) {
                super.prepareConnection(connection, httpMethod)
                connection.instanceFollowRedirects = false
            }
        }
        factory.setConnectTimeout(Duration.ofSeconds(3))
        factory.setReadTimeout(Duration.ofSeconds(8))
        return Wingbits(
            RestClient.builder().baseUrl("https://customer-api.wingbits.com/v1")
                .requestFactory(factory).defaultHeader("x-api-key", token)
                .defaultHeader("Accept", "application/json")
                .defaultStatusHandler({ it.is3xxRedirection }) { _, _ -> throw RestClientException("Redirect") }
                .build(), clock
        )
    }
}

class Wingbits(private val client: RestClient, private val clock: Clock) : LiveFlightTrackingProvider {
    override val providerCode = "WINGBITS"
    override val enabled = true
    override val automaticRefresh = false
    private val hex = Regex("[a-f0-9]{6}")

    // Search only resolves currently visible aircraft. A retained path can outlive that visibility.
    override fun resolveAircraft(key: io.tripventory.aviation.application.LiveFlightKey): String? {
        val number = key.flightNumber.replace(" ", "")
        if (!number.matches(Regex("[A-Z0-9]{2,3}[0-9]{1,4}[A-Z]?"))) return null
        val match = try {
            client.get().uri { it.path("/flights/search").queryParam("query", number).build() }
                .retrieve().body(JsonNode::class.java)?.path("flight")
        } catch (_: RestClientException) {
            null
        } ?: return null
        val received = match.get("ra")?.takeIf { it.isString }?.asString() ?: return null
        val seen = runCatching { Instant.parse(received) }.getOrNull() ?: return null
        if (Duration.between(seen, clock.instant()).seconds !in 0..300) return null
        return match.get("h")?.takeIf { it.isString }?.asString()?.lowercase()?.takeIf(hex::matches)
    }

    override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
        if (!context.historical || context.flightStatus == "CANCELLED") return null
        val now = clock.instant()
        val departure = context.actualDepartureAt ?: context.scheduledDepartureAt
        val arrival = context.actualArrivalAt ?: context.scheduledArrivalAt
        if (arrival > now || departure >= arrival) return null
        val origin = context.origin ?: return null
        val destination = context.destination ?: return null
        val id = context.boundAircraft ?: resolveAircraft(context.key) ?: return null
        if (!hex.matches(id)) return null
        val flight = try {
            client.get().uri("/flights/{id}/path", id).retrieve().body(JsonNode::class.java)?.path("flight")
        } catch (_: RestClientException) {
            null
        } ?: return null
        if (!flight.path("id").asString("").equals(id, ignoreCase = true)) return null
        val path = flight.path("path")
        if (!path.isArray) return null
        val points = path.mapNotNull { item ->
            val stamp = item.get("timestamp")?.takeIf { it.isNumber }?.asDouble() ?: return@mapNotNull null
            val ms = if (stamp < 1e11) stamp * 1000 else stamp
            if (!ms.isFinite()) return@mapNotNull null
            val time = Instant.ofEpochMilli(ms.toLong())
            if (time > now || time < departure.minusSeconds(3600) || time > arrival.plusSeconds(3600)) return@mapNotNull null
            val lat = item.get("latitude")?.takeIf { it.isNumber }?.asDouble() ?: return@mapNotNull null
            val lon = item.get("longitude")?.takeIf { it.isNumber }?.asDouble() ?: return@mapNotNull null
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
            // The path schema does not specify altitude units.
            TrackPointSnapshot(time, lat, lon)
        }.distinctBy { it.recordedAt }.sortedBy { it.recordedAt }
        if (points.size < 2) return null
        val start = points.first()
        val end = points.last()
        if (Duration.between(departure, start.recordedAt).abs().seconds > 3600 ||
            Duration.between(arrival, end.recordedAt).abs().seconds > 3600 ||
            !near(start, origin) || !near(end, destination)) return null
        return LiveFlightObservation(providerCode, historicalTrack = points)
    }

    private fun near(point: TrackPointSnapshot, airport: io.tripventory.geography.domain.Airport): Boolean {
        val expected = io.tripventory.shared.domain.GeoCoordinate.fromNullable(airport.latitude, airport.longitude) ?: return false
        val actual = io.tripventory.shared.domain.GeoCoordinate.fromNullable(point.latitude, point.longitude) ?: return false
        return io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(expected, actual) <= 35
    }
}
