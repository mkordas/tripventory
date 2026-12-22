package io.tripventory.aviation.infrastructure.opensky

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.common.ServiceUnavailableException
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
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
import java.util.concurrent.atomic.AtomicReference

@ConfigurationProperties("tripventory.flight.opensky")
class OpenSkyProperties {
    var enabled = false
    var writtenAgreementConfirmed = false
    var baseUrl = "https://opensky-network.org/api"
    var tokenUrl = "https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token"
    var clientId = ""
    var clientSecret = ""
    var allowAnonymous = false
    var connectTimeout: Duration = Duration.ofSeconds(3)
    var readTimeout: Duration = Duration.ofSeconds(8)
    var errorBackoff: Duration = Duration.ofSeconds(2)
    var authBackoff: Duration = Duration.ofMinutes(5)
    var circuitFailureThreshold = 5
    var circuitOpenDuration: Duration = Duration.ofSeconds(60)
    var maxInFlight = 4
}

/**
 * HTTP client for the OpenSky Network REST API using OAuth2 client credentials.
 * Never logs credentials, access tokens, or response payloads.
 */
class OpenSkyClient(
    private val apiClient: RestClient,
    private val tokenClient: RestClient?,
    properties: OpenSkyProperties,
    private val metrics: MeterRegistry,
    private val clock: Clock = Clock.systemUTC()
) {
    private val logger = LoggerFactory.getLogger(OpenSkyClient::class.java)
    private val clientId = properties.clientId
    private val clientSecret = properties.clientSecret
    private val allowAnonymous = properties.allowAnonymous
    private val errorBackoff = properties.errorBackoff
    private val authBackoff = properties.authBackoff
    private val circuitFailureThreshold = properties.circuitFailureThreshold
    private val circuitOpenDuration = properties.circuitOpenDuration
    private val maxInFlight = properties.maxInFlight

    private data class Attempt(val generation: Long, val probe: Boolean)
    private data class Admission(val attempt: Attempt? = null, val reason: String? = null)
    private data class CachedToken(val value: String, val refreshAt: Instant)

    private val tokenLock = Any()
    private val cachedToken = AtomicReference<CachedToken?>(null)
    private val rateLimitRemaining = AtomicReference<Long?>(null)

    private var inFlight = 0
    private var generation = 0L
    private var circuitOpen = false
    private var probeInFlight = false
    private var backoffUntil = Instant.MIN
    private var consecutiveFailures = 0

    init {
        require(
            errorBackoff in Duration.ofMillis(1)..Duration.ofMinutes(5) &&
                circuitFailureThreshold > 0 &&
                circuitOpenDuration in errorBackoff..Duration.ofHours(1)
        ) {
            "OpenSky backoff and circuit settings are invalid"
        }
        require(maxInFlight in 1..64 && authBackoff in Duration.ofSeconds(1)..Duration.ofDays(1)) {
            "OpenSky concurrency or auth backoff settings are invalid"
        }
        Gauge.builder("tripventory.flight.provider.budget.remaining", this) {
            it.rateLimitRemaining.get()?.toDouble() ?: Double.NaN
        }.tag("provider", PROVIDER_TAG).register(metrics)
        Gauge.builder("tripventory.flight.provider.inflight", this) { it.active().toDouble() }
            .tag("provider", PROVIDER_TAG).register(metrics)
        Gauge.builder("tripventory.flight.provider.circuit.state", this) { it.circuitState().toDouble() }
            .tag("provider", PROVIDER_TAG).register(metrics)
    }

    /**
     * Executes a GET request against OpenSky REST API.
     * Returns `null` on HTTP 404 (no matching flight or track) without counting as an outage.
     */
    fun get(uri: (UriBuilder) -> URI): JsonNode? {
        val admission = reserveAttempt()
        val attempt = admission.attempt ?: unavailable(checkNotNull(admission.reason))
        metrics.counter("tripventory.flight.provider.attempts", "provider", PROVIDER_TAG).increment()
        return try {
            val token = resolveBearerToken()
            val request = apiClient.get().uri(uri)
            if (token != null) {
                request.header(HttpHeaders.AUTHORIZATION, "Bearer $token")
            }
            val response = request.retrieve().toEntity(JsonNode::class.java)
            updateRemainingHeader(response.headers)
            resetFailures(attempt)
            if (response.statusCode.value() == 204) null else response.body
        } catch (error: HttpClientErrorException.NotFound) {
            updateRemainingHeader(error.responseHeaders)
            resetFailures(attempt)
            null
        } catch (error: HttpClientErrorException.TooManyRequests) {
            updateRemainingHeader(error.responseHeaders)
            val retryAfter = error.responseHeaders?.getFirst(RETRY_AFTER_HEADER)
                ?: error.responseHeaders?.getFirst(HttpHeaders.RETRY_AFTER)
            backOff(attempt, retryAfter)
            unavailable("upstream_rate_limit")
        } catch (error: HttpServerErrorException) {
            updateRemainingHeader(error.responseHeaders)
            backOff(attempt, error.responseHeaders?.getFirst(HttpHeaders.RETRY_AFTER))
            unavailable("upstream_server")
        } catch (_: ResourceAccessException) {
            backOff(attempt, null)
            unavailable("timeout_or_network")
        } catch (error: HttpClientErrorException) {
            updateRemainingHeader(error.responseHeaders)
            if (error.statusCode.value() in AUTH_FAILURE_STATUSES) {
                cachedToken.set(null)
                backOff(attempt, error.responseHeaders?.getFirst(HttpHeaders.RETRY_AFTER), authBackoff)
                logger.warn("OpenSky authorization rejected (HTTP {}); cooldown applied", error.statusCode.value())
                unavailable("upstream_auth")
            }
            if (attempt.probe) backOff(attempt, null)
            unavailable("upstream_client")
        } catch (_: OpenSkyRedirectException) {
            backOff(attempt, null)
            unavailable("upstream_redirect")
        } catch (_: RestClientException) {
            backOff(attempt, null)
            unavailable("upstream_response")
        } finally {
            release(attempt)
        }
    }

    private fun resolveBearerToken(): String? {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            if (allowAnonymous) return null
            backOffStandalone(authBackoff)
            unavailable("missing_credentials")
        }
        val now = clock.instant()
        cachedToken.get()?.let { token ->
            if (now.isBefore(token.refreshAt)) return token.value
        }
        synchronized(tokenLock) {
            val currentTime = clock.instant()
            cachedToken.get()?.let { token ->
                if (currentTime.isBefore(token.refreshAt)) return token.value
            }
            val restClient = tokenClient ?: run {
                backOffStandalone(authBackoff)
                unavailable("missing_token_client")
            }
            val body = LinkedMultiValueMap<String, String>().apply {
                add("grant_type", "client_credentials")
                add("client_id", clientId)
                add("client_secret", clientSecret)
            }
            val response = try {
                restClient.post()
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(body)
                    .retrieve()
                    .toEntity(JsonNode::class.java)
            } catch (error: HttpClientErrorException) {
                cachedToken.set(null)
                val status = error.statusCode.value()
                if (status == 429) {
                    val retryAfter = error.responseHeaders?.getFirst(RETRY_AFTER_HEADER)
                        ?: error.responseHeaders?.getFirst(HttpHeaders.RETRY_AFTER)
                    backOffStandalone(retryDelay(retryAfter, errorBackoff))
                    unavailable("token_rate_limit")
                }
                backOffStandalone(authBackoff)
                logger.warn("OpenSky OAuth2 token request rejected (HTTP {}); cooldown applied", status)
                unavailable("token_auth")
            } catch (_: HttpServerErrorException) {
                backOffStandalone(errorBackoff)
                unavailable("token_server")
            } catch (_: ResourceAccessException) {
                backOffStandalone(errorBackoff)
                unavailable("token_network")
            } catch (_: OpenSkyRedirectException) {
                backOffStandalone(authBackoff)
                unavailable("token_redirect")
            } catch (_: RestClientException) {
                backOffStandalone(errorBackoff)
                unavailable("token_response")
            }

            val payload = response.body
            val accessToken = payload?.path("access_token")
                ?.takeIf { !it.isMissingNode && !it.isNull && it.isValueNode }
                ?.asString()
                ?.takeIf(String::isNotBlank)
                ?: run {
                    backOffStandalone(authBackoff)
                    unavailable("token_schema")
                }
            val expiresInSeconds = payload.path("expires_in")
                .takeIf { !it.isMissingNode && !it.isNull && it.isNumber }
                ?.asLong()
                ?.takeIf { it > 0L }
                ?: DEFAULT_TOKEN_TTL_SECONDS
            val refreshBuffer = minOf(TOKEN_REFRESH_BUFFER, Duration.ofSeconds((expiresInSeconds / 2L).coerceAtLeast(1L)))
            val refreshAt = clock.instant().plusSeconds(expiresInSeconds).minus(refreshBuffer)
            cachedToken.set(CachedToken(accessToken, refreshAt))
            return accessToken
        }
    }

    private fun updateRemainingHeader(headers: HttpHeaders?) {
        val raw = headers?.getFirst(REMAINING_HEADER)?.trim() ?: return
        val value = raw.toLongOrNull() ?: return
        if (value >= 0L) {
            rateLimitRemaining.set(value)
        }
    }

    @Synchronized
    private fun reserveAttempt(): Admission {
        val now = clock.instant()
        if (now < backoffUntil || probeInFlight) return Admission(reason = "backoff")
        if (inFlight >= maxInFlight) return Admission(reason = "bulkhead")
        inFlight++
        val probe = circuitOpen
        if (probe) probeInFlight = true
        return Admission(attempt = Attempt(generation, probe))
    }

    @Synchronized
    private fun active(): Int = inFlight

    @Synchronized
    private fun circuitState(): Int = if (!circuitOpen) 0 else if (clock.instant() < backoffUntil) 1 else 2

    @Synchronized
    private fun release(attempt: Attempt) {
        inFlight--
        if (attempt.probe) probeInFlight = false
    }

    @Synchronized
    private fun resetFailures(attempt: Attempt) {
        if (attempt.generation != generation) return
        consecutiveFailures = 0
        if (attempt.probe) {
            circuitOpen = false
            backoffUntil = Instant.MIN
        }
    }

    @Synchronized
    private fun backOff(attempt: Attempt, retryAfter: String?, forcedDelay: Duration? = null) {
        val now = clock.instant()
        generation++
        consecutiveFailures = (consecutiveFailures + 1L).coerceAtMost(circuitFailureThreshold.toLong()).toInt()
        if (attempt.probe || consecutiveFailures >= circuitFailureThreshold || forcedDelay != null) {
            circuitOpen = true
        }
        val localDelay = forcedDelay ?: if (circuitOpen) circuitOpenDuration else errorBackoff
        val upstreamDeadline = retryAfter?.let { retryDeadline(it.trim(), now) } ?: now
        backoffUntil = maxOf(backoffUntil, now.plus(localDelay), upstreamDeadline)
    }

    @Synchronized
    private fun backOffStandalone(delay: Duration) {
        val now = clock.instant()
        generation++
        consecutiveFailures = (consecutiveFailures + 1L).coerceAtMost(circuitFailureThreshold.toLong()).toInt()
        if (consecutiveFailures >= circuitFailureThreshold || delay >= authBackoff) {
            circuitOpen = true
        }
        backoffUntil = maxOf(backoffUntil, now.plus(delay))
    }

    private fun retryDelay(retryAfter: String?, fallback: Duration): Duration {
        val raw = retryAfter?.trim() ?: return fallback
        val seconds = raw.toLongOrNull()
        if (seconds != null && seconds >= 0L) {
            return Duration.ofSeconds(seconds.coerceAtMost(MAX_RETRY_AFTER_SECONDS))
        }
        val now = clock.instant()
        val parsed = runCatching { ZonedDateTime.parse(raw, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            ?: return fallback
        return Duration.between(now, parsed).takeIf { !it.isNegative } ?: fallback
    }

    private fun retryDeadline(value: String, now: Instant): Instant? {
        val seconds = value.toLongOrNull()
        if (seconds != null && seconds >= 0L) {
            return runCatching { now.plusSeconds(seconds.coerceAtMost(MAX_RETRY_AFTER_SECONDS)) }.getOrDefault(Instant.MAX)
        }
        return runCatching { ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
    }

    private fun unavailable(kind: String): Nothing {
        metrics.counter("tripventory.flight.provider.errors", "provider", PROVIDER_TAG, "kind", kind).increment()
        throw ServiceUnavailableException("Live flight tracking provider is temporarily unavailable")
    }

    companion object {
        const val PROVIDER_TAG = "OPENSKY"
        private const val REMAINING_HEADER = "X-Rate-Limit-Remaining"
        private const val RETRY_AFTER_HEADER = "X-Rate-Limit-Retry-After-Seconds"
        private const val DEFAULT_TOKEN_TTL_SECONDS = 1800L
        private const val MAX_RETRY_AFTER_SECONDS = 86_400L
        private val TOKEN_REFRESH_BUFFER: Duration = Duration.ofMinutes(5)
        private val AUTH_FAILURE_STATUSES = setOf(401, 403)
    }
}

internal class OpenSkyRedirectException : RuntimeException()
