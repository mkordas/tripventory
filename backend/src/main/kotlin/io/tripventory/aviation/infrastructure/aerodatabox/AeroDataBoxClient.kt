package io.tripventory.aviation.infrastructure.aerodatabox

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Gauge
import io.tripventory.common.ServiceUnavailableException
import org.slf4j.LoggerFactory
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
import java.util.concurrent.TimeUnit

/** One process-local request budget for every endpoint using the commercial subscription. */
class AeroDataBoxClient(
    private val client: RestClient,
    properties: AeroDataBoxProperties,
    private val metrics: MeterRegistry,
    private val clock: Clock = Clock.systemUTC(),
    private val reserveJourneyBudget: ((String) -> Boolean)? = null
) {
    private val logger = LoggerFactory.getLogger(AeroDataBoxClient::class.java)
    private val journeyOnly = properties.journeyOnly
    private val quotaRequests = properties.quotaRequests
    private val quotaWindow = properties.quotaWindow
    private val minRequestInterval = properties.minRequestInterval
    private val errorBackoff = properties.errorBackoff
    private val circuitFailureThreshold = properties.circuitFailureThreshold
    private val circuitOpenDuration = properties.circuitOpenDuration

    enum class Operation { SEARCH, NUMBER, SELECTION, BOARD, BATCH, LIVE_TRACKING, DETAIL, DETAIL_PLAN, DETAIL_DELAYS, RADAR }
    private data class Attempt(val generation: Long, val probe: Boolean)
    private data class Admission(val attempt: Attempt? = null, val reason: String? = null, val wait: Duration = Duration.ZERO)
    private val maxInFlight = properties.maxInFlight
    private val boardReserve = if (properties.boardReserveRequests == -1) quotaRequests / 5 else properties.boardReserveRequests
    private val maxLocalWait = properties.maxLocalWait
    private val authBackoff = properties.authBackoff
    private val attempts = ArrayDeque<Instant>()
    private var inFlight = 0
    private var generation = 0L
    private var circuitOpen = false
    private var probeInFlight = false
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
        require(maxInFlight in 1..64 && boardReserve in 0..quotaRequests &&
            maxLocalWait in Duration.ZERO..Duration.ofSeconds(10) &&
            authBackoff in Duration.ofSeconds(1)..Duration.ofDays(1)) {
            "AeroDataBox concurrency, reserve or wait settings are invalid"
        }
        Gauge.builder("tripventory.flight.provider.budget.remaining", this) { it.remaining().toDouble() }
            .tag("provider", "AERODATABOX").register(metrics)
        Gauge.builder("tripventory.flight.provider.inflight", this) { it.active().toDouble() }
            .tag("provider", "AERODATABOX").register(metrics)
        Gauge.builder("tripventory.flight.provider.circuit.state", this) { it.circuitState().toDouble() }
            .tag("provider", "AERODATABOX").register(metrics)
    }

    // Wait only for local pacing, never retry a paid attempt or wait for upstream recovery.
    internal fun observationTime(): Instant = clock.instant()

    fun get(
        operation: Operation = Operation.SEARCH,
        validate: (JsonNode?) -> Boolean = { true },
        waitForPacing: Boolean = operation == Operation.BATCH || operation == Operation.SELECTION,
        journeyLegKey: String? = null,
        onLocalDenial: () -> Unit = {},
        uri: (UriBuilder) -> URI
    ): JsonNode? {
        if (journeyOnly && operation != Operation.LIVE_TRACKING) unavailable("journey_only")
        val start = System.nanoTime()
        var admission = reserveAttempt(operation, journeyLegKey)
        while (admission.reason == "local_rate_limit" &&
            waitForPacing &&
            !maxLocalWait.isZero) {
            val remaining = maxLocalWait.minusNanos(System.nanoTime() - start)
            if (remaining < admission.wait || remaining.isNegative) break
            try {
                TimeUnit.NANOSECONDS.sleep(admission.wait.toNanos().coerceAtLeast(1L))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                unavailable("interrupted")
            }
            admission = reserveAttempt(operation, journeyLegKey)
        }
        val attempt = admission.attempt ?: run {
            if (admission.reason == "shared_budget") onLocalDenial()
            unavailable(checkNotNull(admission.reason))
        }
        return try {
            metrics.counter("tripventory.flight.provider.attempts", "provider", "AERODATABOX").increment()
            metrics.counter("tripventory.flight.provider.operations", "provider", "AERODATABOX", "operation", operation.name).increment()
            val response = client.get().uri(uri).retrieve().toEntity(JsonNode::class.java)
            val result = response.body
            if ((result == null && response.statusCode.value() != 204) || !validate(result)) {
                backOff(attempt, null)
                unavailable("upstream_schema")
            }
            resetFailures(attempt)
            result
        } catch (error: HttpClientErrorException.TooManyRequests) {
            backOff(attempt, error.responseHeaders?.getFirst("Retry-After"))
            unavailable("upstream_rate_limit")
        } catch (error: HttpServerErrorException) {
            backOff(attempt, error.responseHeaders?.getFirst("Retry-After"))
            unavailable("upstream_server")
        } catch (_: ResourceAccessException) {
            backOff(attempt, null)
            unavailable("timeout_or_network")
        } catch (error: HttpClientErrorException) {
            if (error.statusCode.value() in setOf(401, 403)) {
                backOff(attempt, error.responseHeaders?.getFirst("Retry-After"), authBackoff)
                logger.warn("AeroDataBox authorization or entitlement rejected (HTTP {}); provider cooldown applied", error.statusCode.value())
                unavailable("upstream_auth")
            }
            if (attempt.probe) backOff(attempt, null)
            unavailable("upstream_client")
        } catch (_: RestClientException) {
            backOff(attempt, null)
            unavailable("upstream_response")
        } catch (_: AeroDataBoxRedirectException) {
            backOff(attempt, null)
            unavailable("upstream_redirect")
        } finally {
            release(attempt)
        }
    }

    internal var sharedBudget: ((String, Int) -> Boolean)? = null

    @Synchronized
    private fun reserveAttempt(operation: Operation, journeyLegKey: String?): Admission {
        val now = clock.instant()
        if (now < backoffUntil || probeInFlight) return Admission(reason = "backoff")
        prune(now)
        // Protect the existing local budget in ordinary Flight Status (Tier 2)
        // equivalents: the optional plan can double that charge, and Tier 3
        // punctuality costs three times Tier 2 on the published direct plans.
        // Actual provider entitlement and billing remain separate activation gates.
        val units = when (operation) {
            Operation.DETAIL_PLAN -> 2
            Operation.DETAIL_DELAYS -> 3
            else -> 1
        }
        if (attempts.size + units > quotaRequests) return Admission(reason = "quota")
        if ((operation == Operation.RADAR || operation == Operation.BOARD || operation == Operation.LIVE_TRACKING || operation == Operation.DETAIL || operation == Operation.DETAIL_PLAN || operation == Operation.DETAIL_DELAYS) &&
            attempts.size + units > quotaRequests - boardReserve
        ) {
            return Admission(reason = when (operation) {
                Operation.BOARD -> "board_reserve"
                Operation.DETAIL, Operation.DETAIL_PLAN, Operation.DETAIL_DELAYS -> "detail_reserve"
                else -> "live_tracking_reserve"
            })
        }
        if (inFlight >= maxInFlight) return Admission(reason = "bulkhead")
        if (now < nextRequestAt) return Admission(reason = "local_rate_limit", wait = Duration.between(now, nextRequestAt))
        // Local admission and durable reservation must be one atomic decision.
        // Never debit durable quota for a request rejected by local pacing or capacity.
        if (journeyOnly) {
            val reserved = try {
                journeyLegKey != null && reserveJourneyBudget?.invoke(journeyLegKey) == true
            } catch (_: org.springframework.dao.DataAccessException) {
                return Admission(reason = "journey_budget_unavailable")
            }
            if (!reserved) return Admission(reason = "journey_budget")
        }
        if (operation == Operation.RADAR && sharedBudget == null) return Admission(reason = "shared_budget")
        if (!journeyOnly && sharedBudget?.invoke(operation.name, units) == false) return Admission(reason = "shared_budget")
        val admittedAt = clock.instant()
        repeat(units) { attempts.addLast(admittedAt) }
        nextRequestAt = admittedAt.plus(minRequestInterval)
        inFlight++
        val probe = circuitOpen
        if (probe) probeInFlight = true
        return Admission(attempt = Attempt(generation, probe))
    }

    private fun prune(now: Instant) {
        val cutoff = now.minus(quotaWindow)
        while (attempts.firstOrNull()?.let { it <= cutoff } == true) attempts.removeFirst()
    }

    @Synchronized
    private fun remaining(): Int {
        prune(clock.instant())
        return quotaRequests - attempts.size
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
        // A success admitted before a more recent failure cannot erase it.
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
        if (attempt.probe || consecutiveFailures >= circuitFailureThreshold || forcedDelay != null) circuitOpen = true
        val localDelay = forcedDelay ?: if (circuitOpen) circuitOpenDuration else errorBackoff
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

internal class AeroDataBoxRedirectException : RuntimeException()
