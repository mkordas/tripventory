package io.tripventory.aviation.infrastructure.opensky

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.common.ServiceUnavailableException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenSkyClientTest {
    private val baseUrl = "https://opensky-network.org/api"
    private val tokenUrl = "https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token"

    private fun testProperties(allowAnonymous: Boolean = false) = OpenSkyProperties().apply {
        clientId = if (allowAnonymous) "" else "synth-client-id"
        clientSecret = if (allowAnonymous) "" else "synth-client-secret"
        this.allowAnonymous = allowAnonymous
        errorBackoff = Duration.ofSeconds(2)
        authBackoff = Duration.ofMinutes(5)
        circuitFailureThreshold = 2
        circuitOpenDuration = Duration.ofSeconds(30)
        maxInFlight = 2
    }

    @Test
    fun `exchanges oauth2 token once caches it and tracks rate limit header`() {
        val clock = MutableClock(Instant.parse("2026-12-22T12:00:00Z"))
        val metrics = SimpleMeterRegistry()
        val apiBuilder = RestClient.builder().baseUrl(baseUrl)
        val tokenBuilder = RestClient.builder().baseUrl(tokenUrl)
        val apiServer = MockRestServiceServer.bindTo(apiBuilder).build()
        val tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build()

        tokenServer.expect(requestTo(tokenUrl))
            .andExpect(method(HttpMethod.POST))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("grant_type=client_credentials")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("client_id=synth-client-id")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("client_secret=synth-client-secret")))
            .andRespond(withSuccess("""{"access_token":"synth-token-1","expires_in":1800}""", MediaType.APPLICATION_JSON))

        val remainingHeaders = HttpHeaders().apply { add("X-Rate-Limit-Remaining", "398") }
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=4891a2"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synth-token-1"))
            .andRespond(withSuccess("""{"time":1797940800,"states":[]}""", MediaType.APPLICATION_JSON).headers(remainingHeaders))

        apiServer.expect(requestTo("$baseUrl/states/all?icao24=4891a2"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synth-token-1"))
            .andRespond(
                withSuccess("""{"time":1797940860,"states":[]}""", MediaType.APPLICATION_JSON)
                    .headers(HttpHeaders().apply { add("X-Rate-Limit-Remaining", "397") })
            )

        val client = OpenSkyClient(apiBuilder.build(), tokenBuilder.build(), testProperties(), metrics, clock)
        assertNotNull(client.get { it.path("/states/all").queryParam("icao24", "4891a2").build() })
        clock.advance(Duration.ofMinutes(10))
        assertNotNull(client.get { it.path("/states/all").queryParam("icao24", "4891a2").build() })

        assertEquals(397.0, metrics.find("tripventory.flight.provider.budget.remaining").tag("provider", "OPENSKY").gauge()?.value())
        assertEquals(2.0, metrics.find("tripventory.flight.provider.attempts").tag("provider", "OPENSKY").counter()?.count())
        tokenServer.verify()
        apiServer.verify()
    }

    @Test
    fun `refreshes oauth2 token within five minute buffer`() {
        val clock = MutableClock(Instant.parse("2026-12-22T12:00:00Z"))
        val metrics = SimpleMeterRegistry()
        val apiBuilder = RestClient.builder().baseUrl(baseUrl)
        val tokenBuilder = RestClient.builder().baseUrl(tokenUrl)
        val apiServer = MockRestServiceServer.bindTo(apiBuilder).build()
        val tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build()

        tokenServer.expect(requestTo(tokenUrl))
            .andRespond(withSuccess("""{"access_token":"synth-token-1","expires_in":1800}""", MediaType.APPLICATION_JSON))
        tokenServer.expect(requestTo(tokenUrl))
            .andRespond(withSuccess("""{"access_token":"synth-token-2","expires_in":1800}""", MediaType.APPLICATION_JSON))

        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synth-token-1"))
            .andRespond(withSuccess("""{"states":[]}""", MediaType.APPLICATION_JSON))
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synth-token-2"))
            .andRespond(withSuccess("""{"states":[]}""", MediaType.APPLICATION_JSON))

        val client = OpenSkyClient(apiBuilder.build(), tokenBuilder.build(), testProperties(), metrics, clock)
        client.get { it.path("/states/all").queryParam("icao24", "abc123").build() }
        clock.advance(Duration.ofMinutes(26))
        client.get { it.path("/states/all").queryParam("icao24", "abc123").build() }

        tokenServer.verify()
        apiServer.verify()
    }

    @Test
    fun `returns null on 404 without tripping circuit breaker`() {
        val metrics = SimpleMeterRegistry()
        val apiBuilder = RestClient.builder().baseUrl(baseUrl)
        val apiServer = MockRestServiceServer.bindTo(apiBuilder).build()
        apiServer.expect(requestTo("$baseUrl/tracks/all?icao24=abc123&time=0"))
            .andRespond(withStatus(HttpStatus.NOT_FOUND))

        val client = OpenSkyClient(apiBuilder.build(), null, testProperties(allowAnonymous = true), metrics)
        assertNull(client.get { it.path("/tracks/all").queryParam("icao24", "abc123").queryParam("time", 0).build() })
        assertEquals(0.0, metrics.find("tripventory.flight.provider.circuit.state").tag("provider", "OPENSKY").gauge()?.value())
        assertNull(metrics.find("tripventory.flight.provider.errors").tag("provider", "OPENSKY").counter())
        apiServer.verify()
    }

    @Test
    fun `honors X-Rate-Limit-Retry-After-Seconds on 429 and opens backoff`() {
        val clock = MutableClock(Instant.parse("2026-12-22T12:00:00Z"))
        val metrics = SimpleMeterRegistry()
        val apiBuilder = RestClient.builder().baseUrl(baseUrl)
        val apiServer = MockRestServiceServer.bindTo(apiBuilder).build()
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123"))
            .andRespond(
                withStatus(HttpStatus.TOO_MANY_REQUESTS)
                    .headers(HttpHeaders().apply { add("X-Rate-Limit-Retry-After-Seconds", "120") })
            )
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123"))
            .andRespond(withSuccess("""{"states":[]}""", MediaType.APPLICATION_JSON))

        val client = OpenSkyClient(apiBuilder.build(), null, testProperties(allowAnonymous = true), metrics, clock)
        assertFailsWith<ServiceUnavailableException> {
            client.get { it.path("/states/all").queryParam("icao24", "abc123").build() }
        }
        clock.advance(Duration.ofSeconds(60))
        assertFailsWith<ServiceUnavailableException> {
            client.get { it.path("/states/all").queryParam("icao24", "abc123").build() }
        }
        clock.advance(Duration.ofSeconds(61))
        assertNotNull(client.get { it.path("/states/all").queryParam("icao24", "abc123").build() })

        assertEquals(1.0, metrics.find("tripventory.flight.provider.errors").tags("provider", "OPENSKY", "kind", "upstream_rate_limit").counter()?.count())
        assertEquals(1.0, metrics.find("tripventory.flight.provider.errors").tags("provider", "OPENSKY", "kind", "backoff").counter()?.count())
        apiServer.verify()
    }

    @Test
    fun `clears cached token and applies auth backoff on 401`() {
        val clock = MutableClock(Instant.parse("2026-12-22T12:00:00Z"))
        val metrics = SimpleMeterRegistry()
        val apiBuilder = RestClient.builder().baseUrl(baseUrl)
        val tokenBuilder = RestClient.builder().baseUrl(tokenUrl)
        val apiServer = MockRestServiceServer.bindTo(apiBuilder).build()
        val tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build()

        tokenServer.expect(requestTo(tokenUrl))
            .andRespond(withSuccess("""{"access_token":"synth-bad","expires_in":1800}""", MediaType.APPLICATION_JSON))
        tokenServer.expect(requestTo(tokenUrl))
            .andRespond(withSuccess("""{"access_token":"synth-good","expires_in":1800}""", MediaType.APPLICATION_JSON))

        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synth-bad"))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED))
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123"))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synth-good"))
            .andRespond(withSuccess("""{"states":[]}""", MediaType.APPLICATION_JSON))

        val client = OpenSkyClient(apiBuilder.build(), tokenBuilder.build(), testProperties(), metrics, clock)
        assertFailsWith<ServiceUnavailableException> {
            client.get { it.path("/states/all").queryParam("icao24", "abc123").build() }
        }
        assertEquals(1.0, metrics.find("tripventory.flight.provider.circuit.state").tag("provider", "OPENSKY").gauge()?.value())
        clock.advance(Duration.ofMinutes(5).plusSeconds(1))
        assertNotNull(client.get { it.path("/states/all").queryParam("icao24", "abc123").build() })
        assertEquals(0.0, metrics.find("tripventory.flight.provider.circuit.state").tag("provider", "OPENSKY").gauge()?.value())

        tokenServer.verify()
        apiServer.verify()
    }

    @Test
    fun `opens circuit after configured consecutive server failures`() {
        val clock = MutableClock(Instant.parse("2026-12-22T12:00:00Z"))
        val metrics = SimpleMeterRegistry()
        val apiBuilder = RestClient.builder().baseUrl(baseUrl)
        val apiServer = MockRestServiceServer.bindTo(apiBuilder).build()
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        apiServer.expect(requestTo("$baseUrl/states/all?icao24=abc123")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))

        val client = OpenSkyClient(apiBuilder.build(), null, testProperties(allowAnonymous = true), metrics, clock)
        assertFailsWith<ServiceUnavailableException> { client.get { it.path("/states/all").queryParam("icao24", "abc123").build() } }
        clock.advance(Duration.ofSeconds(3))
        assertFailsWith<ServiceUnavailableException> { client.get { it.path("/states/all").queryParam("icao24", "abc123").build() } }
        assertTrue(metrics.find("tripventory.flight.provider.circuit.state").tag("provider", "OPENSKY").gauge()?.value() == 1.0)
        clock.advance(Duration.ofSeconds(10))
        assertFailsWith<ServiceUnavailableException> { client.get { it.path("/states/all").queryParam("icao24", "abc123").build() } }
        assertEquals(2.0, metrics.find("tripventory.flight.provider.errors").tags("provider", "OPENSKY", "kind", "upstream_server").counter()?.count())
        assertEquals(1.0, metrics.find("tripventory.flight.provider.errors").tags("provider", "OPENSKY", "kind", "backoff").counter()?.count())
        apiServer.verify()
    }

    private class MutableClock(private var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current
        fun advance(duration: Duration) {
            current = current.plus(duration)
        }
    }
}
