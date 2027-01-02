package io.tripventory.aviation.infrastructure.aerodatabox

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.common.ServiceUnavailableException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withNoContent
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class AeroDataBoxClientTest {
    private val base = "https://provider.test"
    private val builder = RestClient.builder().baseUrl(base)
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val clock = AeroDataBoxTestClock(Instant.parse("2026-12-05T10:00:00Z"))
    private val metrics = SimpleMeterRegistry()
    private val client = fakeAeroDataBoxClient(builder.build(), clock, metrics, quota = 3, circuitThreshold = 2)

    @Test
    fun radarUpstreamFailuresDebitOnceAndDoNotRetryDuringCooldown() {
        for (status in listOf(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.TOO_MANY_REQUESTS,
            HttpStatus.BAD_GATEWAY, HttpStatus.OK, HttpStatus.REQUEST_TIMEOUT)) {
            val transport = RestClient.builder().baseUrl(base)
            val mock = MockRestServiceServer.bindTo(transport).build()
            val expected = mock.expect(requestTo("$base/flights/reg/SYNTH/2026-12-05?dateLocalRole=Both&withLocation=true"))
            when (status) {
                HttpStatus.REQUEST_TIMEOUT -> expected.andRespond { throw java.net.SocketTimeoutException("synthetic") }
                HttpStatus.OK -> expected.andRespond(withStatus(status)
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body("{"))
                else -> expected.andRespond(withStatus(status).header(HttpHeaders.RETRY_AFTER, "120"))
            }
            val api = fakeAeroDataBoxClient(transport.build(), clock)
            var debits = 0
            api.sharedBudget = { op, _ -> assertEquals("RADAR", op); debits++; true }
            repeat(2) {
                assertFailsWith<ServiceUnavailableException> {
                    api.movements("SYNTH", java.time.LocalDate.parse("2026-12-05")) { error("unexpected local refusal") }
                }
                if (status == HttpStatus.TOO_MANY_REQUESTS) clock.advanceSeconds(61)
            }
            mock.verify()
            assertEquals(1, debits, status.toString())
        }
    }

    @Test
    fun radarLocalDenialDoesNotPoisonAnotherFlight() {
        var allowed = false
        var denied = 0
        client.sharedBudget = { _, _ -> allowed }
        val date = java.time.LocalDate.parse("2026-12-05")
        server.expect(requestTo("$base/flights/reg/SYNTH/$date?dateLocalRole=Both&withLocation=true")).andRespond(withNoContent())
        assertFailsWith<ServiceUnavailableException> { client.movements("SYNTH", date) { denied++ } }
        allowed = true
        assertEquals(emptyList(), client.movements("SYNTH", date) { denied++ })
        // A process-local quota cap must not install a provider failure in the shared cache.
        val capped = AeroDataBoxClient(builder.build(), AeroDataBoxProperties().apply {
            quotaRequests = 1
            quotaWindow = Duration.ofMinutes(1)
            minRequestInterval = Duration.ofSeconds(1)
            boardReserveRequests = 1
        }, metrics, clock)
        capped.sharedBudget = { _, _ -> error("Local admission must precede durable debit") }
        assertFailsWith<ServiceUnavailableException> { capped.movements("SYNTH", date) { denied++ } }
        assertEquals(2, denied)
        server.verify()
    }

    @Test
    fun planReservesTwoUnitsAndLeavesOneForSearch() {
        server.expect(requestTo("$base/plan")).andRespond(withNoContent())
        server.expect(requestTo("$base/search")).andRespond(withNoContent())
        client.get(AeroDataBoxClient.Operation.DETAIL_PLAN) { it.path("/plan").build() }
        clock.advanceSeconds(1)
        assertFailsWith<ServiceUnavailableException> {
            client.get(AeroDataBoxClient.Operation.DETAIL_PLAN) { it.path("/plan").build() }
        }
        request("/search")
        server.verify()
    }

    @Test
    fun `journey-only mode cannot spend quota on search or boards and denies unreserved tracking`() {
        var reservations = 0
        val safe = AeroDataBoxClient(builder.build(), AeroDataBoxProperties().apply {
            journeyOnly = true
            quotaRequests = 5
            quotaWindow = Duration.ofMinutes(1)
            minRequestInterval = Duration.ofSeconds(1)
            boardReserveRequests = 0
        }, metrics, clock, reserveJourneyBudget = { ++reservations == 1 })
        server.expect(requestTo("$base/journey")).andRespond(withNoContent())

        assertFailsWith<ServiceUnavailableException> { safe.get(AeroDataBoxClient.Operation.SEARCH) { it.path("/search").build() } }
        assertFailsWith<ServiceUnavailableException> { safe.get(AeroDataBoxClient.Operation.BOARD) { it.path("/board").build() } }
        assertFailsWith<ServiceUnavailableException> { safe.get(AeroDataBoxClient.Operation.DETAIL) { it.path("/detail").build() } }
        assertEquals(0, reservations)
        assertNull(safe.get(AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "test-leg") { it.path("/journey").build() })
        clock.advanceSeconds(1)
        assertFailsWith<ServiceUnavailableException> { safe.get(AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "test-leg") { it.path("/journey").build() } }
        assertEquals(2, reservations)
        server.verify()
    }

    @Test
    fun `journey-only mode fails closed when persistent budget storage is unavailable`() {
        val safe = AeroDataBoxClient(builder.build(), AeroDataBoxProperties().apply {
            journeyOnly = true
            quotaRequests = 5
            quotaWindow = Duration.ofMinutes(1)
            minRequestInterval = Duration.ofSeconds(1)
            boardReserveRequests = 0
        }, metrics, clock, reserveJourneyBudget = {
            throw org.springframework.dao.DataAccessResourceFailureException("test outage")
        })
        assertFailsWith<ServiceUnavailableException> {
            safe.get(AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "test-leg") { it.path("/journey").build() }
        }
        assertEquals(0.0, metrics.counter("tripventory.flight.provider.attempts", "provider", "AERODATABOX").count())
        server.verify()
    }

    @Test
    fun `search and board share rate and quota and expired reservations release capacity`() {
        server.expect(requestTo("$base/search")).andRespond(withNoContent())
        server.expect(requestTo("$base/board")).andRespond(withNoContent())
        server.expect(requestTo("$base/board")).andRespond(withNoContent())
        server.expect(requestTo("$base/search")).andRespond(withNoContent())

        assertNull(request("/search"))
        assertFailsWith<ServiceUnavailableException> { request("/board") }
        clock.advanceSeconds(1)
        assertNull(request("/board"))
        clock.advanceSeconds(1)
        assertNull(request("/board"))
        clock.advanceSeconds(57)
        assertFailsWith<ServiceUnavailableException> { request("/search") }
        clock.advanceSeconds(1)
        assertNull(request("/search"))

        assertEquals(1.0, errors("local_rate_limit"))
        assertEquals(1.0, errors("quota"))
        server.verify()
    }

    @Test
    fun `429 HTTP date suppresses later calls and failed attempts still count`() {
        server.expect(requestTo("$base/search")).andRespond(
            withStatus(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, "Sat, 5 Dec 2026 10:00:10 GMT")
                .body("upstream diagnostic containing fake-test-key")
        )
        server.expect(requestTo("$base/board")).andRespond(withNoContent())
        server.expect(requestTo("$base/board")).andRespond(withNoContent())

        val error = assertFailsWith<ServiceUnavailableException> { request("/search") }
        assertEquals("Flight schedule provider is temporarily unavailable", error.message)
        assertNull(error.cause)
        clock.advanceSeconds(9)
        assertFailsWith<ServiceUnavailableException> { request("/board") }
        clock.advanceSeconds(1)
        assertNull(request("/board"))
        clock.advanceSeconds(1)
        assertNull(request("/board"))
        clock.advanceSeconds(1)
        assertFailsWith<ServiceUnavailableException> { request("/search") }

        assertEquals(1.0, errors("upstream_rate_limit"))
        assertEquals(1.0, errors("backoff"))
        assertEquals(1.0, errors("quota"))
        server.verify()
    }

    @Test
    fun `network failure uses backoff without an automatic retry`() {
        server.expect(requestTo("$base/search")).andRespond { throw java.net.SocketTimeoutException("fake timeout") }
        server.expect(requestTo("$base/search")).andRespond(withNoContent())

        assertFailsWith<ServiceUnavailableException> { request("/search") }
        assertFailsWith<ServiceUnavailableException> { request("/search") }
        clock.advanceSeconds(1)
        assertNull(request("/search"))

        assertEquals(1.0, errors("timeout_or_network"))
        assertEquals(1.0, errors("backoff"))
        server.verify()
    }

    @Test
    fun `repeated transient failures open the circuit for the configured duration`() {
        server.expect(requestTo("$base/search")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        server.expect(requestTo("$base/board")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        server.expect(requestTo("$base/search")).andRespond(withNoContent())

        assertFailsWith<ServiceUnavailableException> { request("/search") }
        clock.advanceSeconds(1)
        assertFailsWith<ServiceUnavailableException> { request("/board") }
        clock.advanceSeconds(29)
        assertFailsWith<ServiceUnavailableException> { request("/search") }
        clock.advanceSeconds(1)
        assertNull(request("/search"))
        server.verify()
    }

    @Test
    fun `authentication failure opens circuit without spending remaining quota`() {
        server.expect(requestTo("$base/search")).andRespond(withStatus(HttpStatus.UNAUTHORIZED))
        assertFailsWith<ServiceUnavailableException> { request("/search") }
        clock.advanceSeconds(60)
        assertFailsWith<ServiceUnavailableException> { request("/board") }
        assertEquals(1.0, errors("upstream_auth"))
        assertEquals(1.0, errors("backoff"))
        server.verify()
    }

    @Test
    fun `invalid response schema counts as upstream failure`() {
        server.expect(requestTo("$base/search")).andRespond(withStatus(HttpStatus.OK)
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).body("{}"))
        assertFailsWith<ServiceUnavailableException> {
            client.get(validate = { it?.isArray == true }) { it.path("/search").build() }
        }
        assertFailsWith<ServiceUnavailableException> { request("/board") }
        assertEquals(1.0, errors("upstream_schema"))
        server.verify()
    }

    @Test
    fun `board cannot consume the reserved budget`() {
        val protectedClient = fakeAeroDataBoxClient(builder.build(), clock, metrics, quota = 5)
        repeat(4) { server.expect(requestTo("$base/board")).andRespond(withNoContent()) }
        server.expect(requestTo("$base/search")).andRespond(withNoContent())
        repeat(4) {
            protectedClient.get(AeroDataBoxClient.Operation.BOARD) { it.path("/board").build() }
            clock.advanceSeconds(1)
        }
        assertFailsWith<ServiceUnavailableException> {
            protectedClient.get(AeroDataBoxClient.Operation.BOARD) { it.path("/board").build() }
        }
        assertFailsWith<ServiceUnavailableException> {
            protectedClient.get(AeroDataBoxClient.Operation.DETAIL) { it.path("/detail").build() }
        }
        assertEquals(1.0, errors("detail_reserve"))
        assertNull(protectedClient.get { it.path("/search").build() })
        assertEquals(1.0, errors("board_reserve"))
        server.verify()
    }

    @Test
    fun `punctuality reserves three detail units without consuming the search reserve`() {
        val protectedClient = fakeAeroDataBoxClient(builder.build(), clock, metrics, quota = 5)
        server.expect(requestTo("$base/delays")).andRespond(withNoContent())
        server.expect(requestTo("$base/detail")).andRespond(withNoContent())
        server.expect(requestTo("$base/search")).andRespond(withNoContent())
        assertNull(protectedClient.get(AeroDataBoxClient.Operation.DETAIL_DELAYS) { it.path("/delays").build() })
        clock.advanceSeconds(1)
        assertFailsWith<ServiceUnavailableException> {
            protectedClient.get(AeroDataBoxClient.Operation.DETAIL_PLAN) { it.path("/plan").build() }
        }
        assertEquals(1.0, errors("detail_reserve"))
        assertNull(protectedClient.get(AeroDataBoxClient.Operation.DETAIL) { it.path("/detail").build() })
        clock.advanceSeconds(1)
        assertFailsWith<ServiceUnavailableException> {
            protectedClient.get(AeroDataBoxClient.Operation.DETAIL_DELAYS) { it.path("/delays").build() }
        }
        assertEquals(1.0, errors("quota"))
        assertNull(protectedClient.get { it.path("/search").build() })
        server.verify()
    }

    @Test
    fun `older success cannot erase a newer failure`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        server.expect(requestTo("$base/slow")).andRespond { request ->
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            withNoContent().createResponse(request)
        }
        server.expect(requestTo("$base/failure")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        server.expect(requestTo("$base/failure")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        try {
            val slow = pool.submit<JsonNode?> { request("/slow") }
            check(started.await(5, TimeUnit.SECONDS))
            clock.advanceSeconds(1)
            assertFailsWith<ServiceUnavailableException> { request("/failure") }
            release.countDown()
            assertNull(slow.get(5, TimeUnit.SECONDS))
            clock.advanceSeconds(1)
            assertFailsWith<ServiceUnavailableException> { request("/failure") }
            clock.advanceSeconds(1)
            assertFailsWith<ServiceUnavailableException> { request("/board") }
            assertEquals(1.0, errors("backoff"))
            server.verify()
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `bulkhead rejects simultaneous work without consuming quota`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        val bounded = AeroDataBoxClient(builder.build(), AeroDataBoxProperties().apply {
            quotaRequests = 3
            quotaWindow = Duration.ofMinutes(1)
            minRequestInterval = Duration.ofSeconds(1)
            maxInFlight = 1
        }, SimpleMeterRegistry(), clock)
        server.expect(requestTo("$base/slow")).andRespond { request ->
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            withNoContent().createResponse(request)
        }
        server.expect(requestTo("$base/search")).andRespond(withNoContent())
        try {
            val slow = pool.submit<JsonNode?> { bounded.get { it.path("/slow").build() } }
            check(started.await(5, TimeUnit.SECONDS))
            clock.advanceSeconds(1)
            assertFailsWith<ServiceUnavailableException> { bounded.get { it.path("/search").build() } }
            release.countDown()
            assertNull(slow.get(5, TimeUnit.SECONDS))
            assertNull(bounded.get { it.path("/search").build() })
            server.verify()
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `half open admits one probe until recovery completes`() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        val breaker = fakeAeroDataBoxClient(builder.build(), clock, SimpleMeterRegistry(), quota = 5, circuitThreshold = 1)
        server.expect(requestTo("$base/failure")).andRespond(withStatus(HttpStatus.BAD_GATEWAY))
        server.expect(requestTo("$base/probe")).andRespond { request ->
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            withNoContent().createResponse(request)
        }
        server.expect(requestTo("$base/search")).andRespond(withNoContent())
        try {
            assertFailsWith<ServiceUnavailableException> { breaker.get { it.path("/failure").build() } }
            clock.advanceSeconds(30)
            val probe = pool.submit<JsonNode?> { breaker.get { it.path("/probe").build() } }
            check(started.await(5, TimeUnit.SECONDS))
            clock.advanceSeconds(1)
            assertFailsWith<ServiceUnavailableException> { breaker.get { it.path("/search").build() } }
            release.countDown()
            assertNull(probe.get(5, TimeUnit.SECONDS))
            assertNull(breaker.get { it.path("/search").build() })
            server.verify()
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test
    fun `journeyOnly denied persistent budget does not drain in-memory quota or pacing`() {
        var allowBudget = false
        val journeyMetrics = SimpleMeterRegistry()
        val journeyClient = AeroDataBoxClient(
            builder.build(),
            AeroDataBoxProperties().apply {
                quotaRequests = 1
                quotaWindow = Duration.ofMinutes(1)
                minRequestInterval = Duration.ofSeconds(10)
                boardReserveRequests = 0
                journeyOnly = true
            },
            journeyMetrics,
            clock,
            reserveJourneyBudget = { allowBudget }
        )
        server.expect(requestTo("$base/live")).andRespond(withNoContent())
        assertFailsWith<ServiceUnavailableException> {
            journeyClient.get(operation = AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "LEG-1") {
                it.path("/live").build()
            }
        }
        assertEquals(1.0, journeyMetrics.counter("tripventory.flight.provider.errors", "provider", "AERODATABOX", "kind", "journey_budget").count())
        // Now permit the persistent budget without advancing clock: in-memory quota & pacing must still be intact.
        allowBudget = true
        assertNull(journeyClient.get(operation = AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "LEG-1") {
            it.path("/live").build()
        })
        server.verify()
    }

    @Test
    fun `concurrent journey requests cannot debit two reservations for one local slot`() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val racingDebit = CountDownLatch(1)
        val safe = AeroDataBoxClient(builder.build(), AeroDataBoxProperties().apply {
            quotaRequests = 1
            quotaWindow = Duration.ofMinutes(1)
            boardReserveRequests = 0
            minRequestInterval = Duration.ofSeconds(1)
            journeyOnly = true
        }, metrics, clock, reserveJourneyBudget = {
            if (calls.incrementAndGet() == 1) {
                entered.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            } else {
                racingDebit.countDown()
            }
            true
        })
        server.expect(requestTo("$base/live")).andRespond(withNoContent())
        val pool = Executors.newSingleThreadExecutor()
        val first = pool.submit<Boolean> {
            runCatching { safe.get(AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "A") { it.path("/live").build() } }.isSuccess
        }
        val secondResult = AtomicReference<Boolean>()
        val second = Thread {
            secondResult.set(runCatching {
                safe.get(AeroDataBoxClient.Operation.LIVE_TRACKING, journeyLegKey = "B") { it.path("/live").build() }
            }.isSuccess)
        }
        try {
            check(entered.await(5, TimeUnit.SECONDS))
            second.start()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (second.state != Thread.State.BLOCKED && racingDebit.count != 0L && System.nanoTime() < deadline) {
                Thread.sleep(1)
            }
            check(second.state == Thread.State.BLOCKED || racingDebit.count == 0L)
            release.countDown()
            second.join(5000)
            assertEquals(1, calls.get())
            assertEquals(true, first.get(5, TimeUnit.SECONDS))
            assertEquals(false, secondResult.get())
            server.verify()
        } finally {
            release.countDown()
            second.join(5000)
            pool.shutdownNow()
        }
    }

    private fun request(path: String) = client.get { it.path(path).build() }

    private fun errors(kind: String) =
        metrics.get("tripventory.flight.provider.errors").tag("kind", kind).counter().count()
}

internal fun fakeAeroDataBoxClient(
    client: RestClient,
    clock: Clock = Clock.systemUTC(),
    metrics: SimpleMeterRegistry = SimpleMeterRegistry(),
    quota: Int = 10,
    circuitThreshold: Int = 5
) = AeroDataBoxClient(
    client,
    AeroDataBoxProperties().apply {
        quotaRequests = quota
        quotaWindow = Duration.ofMinutes(1)
        minRequestInterval = Duration.ofSeconds(1)
        circuitFailureThreshold = circuitThreshold
    },
    metrics,
    clock
)

internal class AeroDataBoxTestClock private constructor(
    private val current: AtomicReference<Instant>,
    private val zone: ZoneId
) : Clock() {
    constructor(initial: Instant) : this(AtomicReference(initial), ZoneId.of("UTC"))

    fun advanceSeconds(seconds: Long) {
        current.updateAndGet { it.plusSeconds(seconds) }
    }

    override fun getZone(): ZoneId = zone
    override fun withZone(zone: ZoneId): Clock = AeroDataBoxTestClock(current, zone)
    override fun instant(): Instant = current.get()
}
