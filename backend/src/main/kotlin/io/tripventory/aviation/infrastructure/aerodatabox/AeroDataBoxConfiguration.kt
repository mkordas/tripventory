package io.tripventory.aviation.infrastructure.aerodatabox

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.aviation.application.FlightSearchProvider
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportFlightBoardProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.client.RestClient
import java.net.HttpURLConnection
import java.net.URI
import java.time.Duration

@ConfigurationProperties("tripventory.flight.aerodatabox")
class AeroDataBoxProperties {
    var enabled = false
    var detailFlightPlan = false
    var detailDelays = false
    var baseUrl = "https://api.aerodatabox.com"
    var apiKey = ""
    var connectTimeout: Duration = Duration.ofSeconds(3)
    var readTimeout: Duration = Duration.ofSeconds(8)
    var quotaRequests = 0
    var quotaWindow: Duration = Duration.ZERO
    var minRequestInterval: Duration = Duration.ZERO
    var errorBackoff: Duration = Duration.ofSeconds(1)
    var circuitFailureThreshold = 5
    var circuitOpenDuration: Duration = Duration.ofSeconds(30)
    var maxInFlight = 4
    var boardReserveRequests = -1
    var maxLocalWait: Duration = Duration.ofSeconds(2)
    var authBackoff: Duration = Duration.ofMinutes(5)
    var rapidApi = false
    var routeWindowHours = 12
    var journeyOnly = false
    var journeyBudgetScope = ""
    var journeyDailyRequests = 2
    var journeyWindowRequests = 50
    var journeyAutomaticRefresh = false
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AeroDataBoxProperties::class)
@Profile("!geonames-import")
@ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["enabled"], havingValue = "true")
class AeroDataBoxConfiguration {
    @org.springframework.beans.factory.annotation.Autowired
    private var pulseQuota: io.tripventory.aviation.pulse.PulseQuota? = null
    @Bean
    fun aeroDataBoxClient(properties: AeroDataBoxProperties, metrics: MeterRegistry, jdbc: JdbcTemplate): AeroDataBoxClient {
        require(properties.apiKey.isNotBlank()) {
            "TRIPVENTORY_AERODATABOX_API_KEY is required when the AeroDataBox provider is enabled"
        }
        val base = runCatching { URI(properties.baseUrl) }.getOrNull()
        require(base?.scheme == "https" && base.host != null && base.rawUserInfo == null &&
            base.rawQuery == null && base.rawFragment == null) {
            "AeroDataBox base URL must be HTTPS without user information, query, or fragment"
        }
        require(properties.connectTimeout in Duration.ofMillis(1)..Duration.ofMinutes(1) &&
            properties.readTimeout in Duration.ofMillis(1)..Duration.ofMinutes(1)) {
            "AeroDataBox connect and read timeouts must each be between 1 ms and 1 minute"
        }
        val requestFactory = object : SimpleClientHttpRequestFactory() {
            override fun prepareConnection(connection: HttpURLConnection, httpMethod: String) {
                super.prepareConnection(connection, httpMethod)
                connection.instanceFollowRedirects = false
            }
        }.apply {
            setConnectTimeout(properties.connectTimeout)
            setReadTimeout(properties.readTimeout)
        }
        val builder = RestClient.builder()
            .baseUrl(base.toString().trimEnd('/'))
            .requestFactory(requestFactory)
        if (properties.rapidApi) {
            require(base.host == "aerodatabox.p.rapidapi.com") { "RapidAPI requires the official AeroDataBox host" }
            builder.defaultHeader("X-RapidAPI-Key", properties.apiKey)
            builder.defaultHeader("X-RapidAPI-Host", base.host)
        } else {
            builder.defaultHeader("X-Api-Key", properties.apiKey)
        }
        val client = builder
            .defaultHeader("Accept", "application/json")
            .defaultStatusHandler({ it.is3xxRedirection }) { _, _ ->
                throw AeroDataBoxRedirectException()
            }
            .build()
        val reserve = if (properties.journeyOnly) {
            require(properties.journeyBudgetScope.matches(Regex("[a-z][a-z0-9-]{0,31}")) &&
                properties.journeyDailyRequests in 1..2 && properties.journeyWindowRequests in 1..50) {
                "Journey-only mode requires a stable budget scope and caps of at most 2 requests/24h and 50 requests/31d"
            }
            val budget = JdbcAeroDataBoxJourneyBudget(jdbc, properties.journeyBudgetScope,
                properties.journeyDailyRequests, properties.journeyWindowRequests)
            budget::reserve
        } else null
        return AeroDataBoxClient(client, properties, metrics, reserveJourneyBudget = reserve).also {
            it.sharedBudget = pulseQuota?.let { quota -> quota::reserve }
        }
    }

    @Bean
    fun aeroDataBoxFlightSearchProvider(
        client: AeroDataBoxClient,
        airports: AirportCatalogService,
        metrics: MeterRegistry,
        properties: AeroDataBoxProperties
    ): FlightSearchProvider = AeroDataBoxFlightSearchProvider(client, airports, metrics, properties.routeWindowHours)

    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["journey-only"], havingValue = "false", matchIfMissing = true)
    fun aeroDataBoxDetailTimes(client: AeroDataBoxClient, properties: AeroDataBoxProperties, airports: io.tripventory.geography.application.AirportCatalog):
        io.tripventory.aviation.application.FlightDetailTimesProvider =
        AeroDataBoxDetailTimes(client, properties.detailFlightPlan, properties.detailDelays) { (origin, destination) ->
            val endpoints = airports.findForRarity(setOf(origin, destination)).associateBy { it.geoEntityId }
            fun zone(id: java.util.UUID) = endpoints[id]?.timeZoneId?.let {
                try { java.time.ZoneId.of(it) } catch (_: java.time.DateTimeException) { null }
            }
            val from = zone(origin)
            val arrival = zone(destination)
            if (from != null && arrival != null) from to arrival else null
        }

    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["journey-only"], havingValue = "false", matchIfMissing = true)
    fun boardRadarProvider(client: AeroDataBoxClient, properties: AeroDataBoxProperties): io.tripventory.aviation.application.BoardRadarProvider {
        val radar = AeroDataBoxLiveFlightTrackingProvider(client, properties.journeyAutomaticRefresh)
        return object : io.tripventory.aviation.application.BoardRadarProvider {
            override val automaticRefreshAllowed = properties.journeyAutomaticRefresh
            override fun lookup(key: io.tripventory.aviation.application.LiveFlightKey, date: java.time.LocalDate) = radar.boardRadar(key, date)
        }
    }

    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.aerodatabox", name = ["journey-only"], havingValue = "false", matchIfMissing = true)
    fun aeroDataBoxAirportFlightBoardProvider(client: AeroDataBoxClient): AirportFlightBoardProvider =
        AeroDataBoxAirportFlightBoardProvider(client)

    @Bean
    @ConditionalOnProperty(prefix = "tripventory.flight.wingbits", name = ["enabled"], havingValue = "false", matchIfMissing = true)
    fun aeroDataBoxLiveFlightTrackingProvider(
        client: AeroDataBoxClient,
        properties: AeroDataBoxProperties
    ): io.tripventory.aviation.application.LiveFlightTrackingProvider =
        AeroDataBoxLiveFlightTrackingProvider(client, automaticRefresh = !properties.journeyOnly && properties.journeyAutomaticRefresh)
}
