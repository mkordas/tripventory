package io.tripventory.aviation.infrastructure.opensky

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.HttpURLConnection
import java.net.URI
import java.time.Clock
import java.time.Duration

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OpenSkyProperties::class)
@Profile("!geonames-import")
@ConditionalOnProperty(prefix = "tripventory.flight.opensky", name = ["enabled"], havingValue = "true")
class OpenSkyConfiguration {
    @Bean
    fun openSkyClient(properties: OpenSkyProperties, metrics: MeterRegistry, clock: Clock): OpenSkyClient {
        require(properties.writtenAgreementConfirmed) {
            "OpenSky operational REST use requires prior written agreement (https://opensky-network.org/about/terms-of-use)"
        }
        val base = validateHttpsUrl(properties.baseUrl, "OpenSky base URL")
        val hasCredentials = properties.clientId.isNotBlank() && properties.clientSecret.isNotBlank()
        require(hasCredentials || properties.allowAnonymous) {
            "TRIPVENTORY_OPENSKY_CLIENT_ID and TRIPVENTORY_OPENSKY_CLIENT_SECRET are required when OpenSky is enabled (unless allow-anonymous=true)"
        }
        require(
            properties.connectTimeout in Duration.ofMillis(1)..Duration.ofMinutes(1) &&
                properties.readTimeout in Duration.ofMillis(1)..Duration.ofMinutes(1)
        ) {
            "OpenSky connect and read timeouts must each be between 1 ms and 1 minute"
        }

        val requestFactory = noRedirectRequestFactory(properties.connectTimeout, properties.readTimeout)
        val apiClient = RestClient.builder()
            .baseUrl(base.toString().trimEnd('/'))
            .requestFactory(requestFactory)
            .defaultHeader("Accept", "application/json")
            .defaultStatusHandler({ it.is3xxRedirection }) { _, _ ->
                throw OpenSkyRedirectException()
            }
            .build()

        val tokenClient = if (hasCredentials) {
            val tokenUri = validateHttpsUrl(properties.tokenUrl, "OpenSky OAuth2 token URL")
            RestClient.builder()
                .baseUrl(tokenUri.toString())
                .requestFactory(requestFactory)
                .defaultHeader("Accept", "application/json")
                .defaultStatusHandler({ it.is3xxRedirection }) { _, _ ->
                    throw OpenSkyRedirectException()
                }
                .build()
        } else {
            null
        }

        return OpenSkyClient(apiClient, tokenClient, properties, metrics, clock)
    }

    @Bean
    fun airlineIcaoLookup(): AirlineIcaoLookup = AirlineIcaoLookup.fromClasspath()

    @Bean
    fun openSkyLiveFlightTrackingProvider(
        client: OpenSkyClient,
        airlineLookup: AirlineIcaoLookup,
        clock: Clock
    ): LiveFlightTrackingProvider = OpenSkyLiveFlightTrackingProvider(client, airlineLookup, clock)

    private fun validateHttpsUrl(raw: String, label: String): URI {
        val uri = runCatching { URI(raw) }.getOrNull()
        require(
            uri?.scheme == "https" &&
                uri.host != null &&
                uri.rawUserInfo == null &&
                uri.rawQuery == null &&
                uri.rawFragment == null
        ) {
            "$label must be HTTPS without user information, query, or fragment"
        }
        return uri
    }

    private fun noRedirectRequestFactory(connectTimeout: Duration, readTimeout: Duration): SimpleClientHttpRequestFactory =
        object : SimpleClientHttpRequestFactory() {
            override fun prepareConnection(connection: HttpURLConnection, httpMethod: String) {
                super.prepareConnection(connection, httpMethod)
                connection.instanceFollowRedirects = false
            }
        }.apply {
            setConnectTimeout(connectTimeout)
            setReadTimeout(readTimeout)
        }
}
