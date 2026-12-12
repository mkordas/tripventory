package io.tripventory.aviation.infrastructure.aerodatabox

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.common.ServiceUnavailableException
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import org.springframework.web.util.UriBuilder
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** One process-local request budget for every endpoint using the commercial subscription. */
class AeroDataBoxClient(
    private val client: RestClient,
    properties: AeroDataBoxProperties,
    private val metrics: MeterRegistry,
    private val clock: Clock = Clock.systemUTC()
) {
    private val quotaRequests = properties.quotaRequests
    private val quotaWindow = properties.quotaWindow
    private val minRequestInterval = properties.minRequestInterval
    private val errorBackoff = properties.errorBackoff
    private val circuitFailureThreshold = properties.circuitFailureThreshold
    private val circuitOpenDuration = properties.circuitOpenDuration

    private val attempts = ArrayDeque<Instant>()
    private var nextRequestAt = Instant.MIN
    private var backoffUntil = Instant.MIN
    private var consecutiveFailures = 0

    init {
        require(quotaRequests in 1..1_000_000 && quotaWindow in Duration.ofSeconds(1)..Duration.ofDays(366)) {
            "AeroDataBox needs a quota of 1 to 1,000,000 requests over a window of 1 second to 366 days"
        }
        require(minRequestInterval in Duration.ofMillis(1)..quotaWindow) {
            "AeroDataBox minimum request interval must be between 1 ms and the quota window"
        }
        require(errorBackoff in Duration.ofMillis(1)..Duration.ofMinutes(1) &&
            circuitFailureThreshold > 0 && circuitOpenDuration in errorBackoff..Duration.ofHours(1)) {
            "AeroDataBox backoff and circuit settings are invalid"
        }
    }

    // One outbound attempt per caller operation. A later request can try again after the cooldown.
    fun get(uri: (UriBuilder) -> URI): JsonNode? {
        reserveAttempt()?.let { unavailable(it) }
        metrics.counter("tripventory.flight.provider.attempts", "provider", "AERODATABOX").increment()
        return try {
            val result = client.get().uri(uri).retrieve().body(JsonNode::class.java)
            resetFailures()
            result
        } catch (error: HttpClientErrorException.TooManyRequests) {
            backOff(error.responseHeaders?.getFirst("Retry-After"))
            unavailable("upstream_rate_limit")
        } catch (error: HttpServerErrorException) {
            backOff(error.responseHeaders?.getFirst("Retry-After"))
            unavailable("upstream_server")
        } catch (_: ResourceAccessException) {
            backOff(null)
            unavailable("timeout_or_network")
        } catch (_: HttpClientErrorException) {
            unavailable("upstream_client")
        } catch (_: RestClientException) {
            backOff(null)
            unavailable("upstream_response")
        }
    }

    @Synchronized
    private fun reserveAttempt(): String? {
        val now = clock.instant()
        if (now < backoffUntil) return "backoff"
        val cutoff = now.minus(quotaWindow)
        while (attempts.firstOrNull()?.let { it <= cutoff } == true) {
            attempts.removeFirst()
        }
        if (attempts.size >= quotaRequests) return "quota"
        if (now < nextRequestAt) return "local_rate_limit"
        attempts.addLast(now)
        nextRequestAt = now.plus(minRequestInterval)
        return null
    }

    @Synchronized
    private fun resetFailures() {
        consecutiveFailures = 0
    }

    @Synchronized
    private fun backOff(retryAfter: String?) {
        val now = clock.instant()
        consecutiveFailures = (consecutiveFailures + 1L).coerceAtMost(circuitFailureThreshold.toLong()).toInt()
        val localDelay = if (consecutiveFailures >= circuitFailureThreshold) circuitOpenDuration else errorBackoff
        val upstreamDeadline = retryAfter?.let { retryDeadline(it.trim(), now) } ?: now
        backoffUntil = maxOf(backoffUntil, now.plus(localDelay), upstreamDeadline)
    }

    private fun retryDeadline(value: String, now: Instant): Instant? {
        val seconds = value.toLongOrNull()
        if (seconds != null && seconds >= 0) {
            return runCatching { now.plusSeconds(seconds) }.getOrDefault(Instant.MAX)
        }
        return runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
    }

    private fun unavailable(kind: String): Nothing {
        metrics.counter("tripventory.flight.provider.errors", "provider", "AERODATABOX", "kind", kind).increment()
        throw ServiceUnavailableException("Flight schedule provider is temporarily unavailable")
    }
}
