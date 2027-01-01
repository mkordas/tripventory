package io.tripventory.aviation

import io.tripventory.aviation.infrastructure.aerodatabox.*
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import io.tripventory.aviation.pulse.*
import io.tripventory.shared.api.*
import org.springframework.mock.env.MockEnvironment
import java.util.concurrent.Executors
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false", "tripventory.pulse.shared-use-approved=true", "tripventory.pulse.retention-hours=6", "tripventory.pulse.delivery-delay=3600000"],
)
@ActiveProfiles("local")
class FlightPulseIntegrationTest {

    @Autowired private lateinit var jdbc: JdbcTemplate

    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    private val user: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherUser: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")

    @BeforeEach
    fun reset() {
        jdbc.update("DELETE FROM pulse_occurrence")
        for (uid in listOf(user, otherUser)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
            jdbc.update("DELETE FROM pulse_watch WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)", uid)
            jdbc.update("DELETE FROM live_moment WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM circle_consent WHERE circle_id IN (SELECT id FROM sharing_circle WHERE user_id = ?)", uid)
            jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM visit_episode_country_scope WHERE visit_episode_id IN (SELECT id FROM visit_episode WHERE user_id = ?)", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
        }
    }
    private fun createTimedFlight(
        owner: UUID = user,
        originIata: String = "KRK",
        originZone: String = "Europe/Warsaw",
        destinationIata: String = "FRA",
        destinationZone: String = "Europe/Berlin",
        departureInstant: Instant,
        arrivalInstant: Instant,
        status: FlightStatus = FlightStatus.PLANNED,
        flightNumber: String = "LH1363",
    ): UUID {
        val depZoned = departureInstant.truncatedTo(ChronoUnit.MINUTES).atZone(ZoneId.of(originZone))
        val arrZoned = arrivalInstant.truncatedTo(ChronoUnit.MINUTES).atZone(ZoneId.of(destinationZone))
        return manualFlights.create(
            owner,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = flightNumber,
                originIata = originIata,
                destinationIata = destinationIata,
                departure = ManualFlightMoment(depZoned.toLocalDateTime().toString(), depZoned.offset.id),
                arrival = ManualFlightMoment(arrZoned.toLocalDateTime().toString(), arrZoned.offset.id),
                status = status,
            ),
        ).id
    }

    @Autowired private lateinit var store: FlightPulseStore
    @Autowired private lateinit var worker: PulseWorker
    @Autowired private lateinit var manualFlights: ManualFlightService

    @Test
    fun privateCutoffsUseTheirOwnAirportAndSurviveWithoutMonitoring() {
        val id = createTimedFlight(destinationIata = "FMN", destinationZone = "America/Denver",
            departureInstant = Instant.parse("2028-05-01T08:00:00Z"),
            arrivalInstant = Instant.parse("2028-05-01T19:00:00Z"), flightNumber = "ZZ124")
        val version = store.detail(user, id, null).segmentVersion
        val gate = PulseDeadlineDto("GATE", "2028-05-01", "09:30", "Europe/Warsaw", 10, 20)
        val car = PulseDeadlineDto("CAR", "2028-05-01", "13:25", "America/Denver", 20, 35)
        fun save(vararg paths: PulseDeadlineDto) = store.save(user, id,
            PulseSaveDto(version, 0, PulsePreferencesDto(deadlines = paths.toList())))
        assertThrows(IllegalArgumentException::class.java) { save(gate.copy(zone = car.zone)) }
        assertThrows(IllegalArgumentException::class.java) { save(car.copy(zone = gate.zone)) }
        assertThrows(IllegalArgumentException::class.java) { save(gate.copy(date = "2028-10-29", time = "02:30")) }
        save(gate, car)
        assertThrows(io.tripventory.common.ConflictException::class.java) { save(gate) }
        assertEquals(listOf(gate, car), store.batch(user).flights.single().preferences.deadlines)
        assertTrue(store.batch(otherUser).flights.isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM pulse_occurrence", Int::class.java))
        assertNull(worker.claim())
    }

    @Test
    fun assignmentSurvivesMissingSnapshotWithoutExtendingItsAge() {
        val start = Instant.now().plusSeconds(3600)
        val id = createTimedFlight(user, departureInstant = start, arrivalInstant = start.plusSeconds(5400))
        store.save(user, id, PulseSaveDto(store.detail(user, id, null).segmentVersion, 0, PulsePreferencesDto(enabled = true)))
        val first = requireNotNull(worker.claim())
        fun update(tail: String?, job: PulseLease? = null): FlightDetailTimesDto {
            if (job == null) jdbc.update("UPDATE pulse_occurrence SET due_at=now(),valid_until=now() WHERE occurrence_id=?", first.occurrence)
            val lease = job ?: requireNotNull(worker.claim())
            worker.finish(lease, FlightDetailTimesDto(segmentVersion = lease.version, registration = tail,
                providerDepartureUtc = start.toString(), receivedAtUtc = Instant.now().toString()))
            return requireNotNull(store.detail(user, id, null).reading)
        }
        val a = update("SYN-A", first)
        assertFalse(a.assignmentChanged)
        assertEquals(a.assignedAt, update(null).assignedAt)
        val b = update("SYN-B")
        assertTrue(b.assignmentChanged)
        assertFalse(update("SYNB").assignmentChanged)
        val again = update("SYN-A")
        assertTrue(again.assignmentRevision > b.assignmentRevision)
        assertEquals(again, update("SYN-C", first))
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM pulse_change WHERE occurrence_id=? AND field='TAIL'",
            Int::class.java, first.occurrence))
    }

    @Test
    fun sharedReadAndLeaseFencing() {
        val start = Instant.now().plusSeconds(3600)
        fun watch(owner: UUID): UUID {
            val id = createTimedFlight(owner, departureInstant = start, arrivalInstant = start.plusSeconds(5400))
            val current = store.detail(owner, id, null)
            store.save(owner, id, PulseSaveDto(current.segmentVersion, 0, PulsePreferencesDto(enabled = true)))
            return id
        }
        val id = watch(user)
        watch(otherUser)
        assertThrows(io.tripventory.common.NotFoundException::class.java) { store.detail(otherUser, id, null) }
        val old = requireNotNull(worker.claim())
        assertNull(worker.claim())
        fun due() = jdbc.update("UPDATE pulse_occurrence SET leased_until=now(),due_at=now(),valid_until=now() WHERE occurrence_id=?", old.occurrence)
        fun publish(job: PulseLease, gate: String) = worker.finish(job, FlightDetailTimesDto(
            segmentVersion = job.version, receivedAtUtc = Instant.now().toString(), departure = FlightStationDto("KRK", gate = gate)))
        due()
        val lease = requireNotNull(worker.claim())
        publish(old, "INVALID")
        publish(lease, "A08")
        for (gate in listOf("A24", "A08")) {
            due()
            publish(requireNotNull(worker.claim()), gate)
        }
        assertEquals(listOf("A08","A24","A08"), store.detail(user, id, null).history.map { it.after })
        assertEquals("A08", store.batch(otherUser).flights.single().reading?.departure?.gate)
        due()
        val pending = requireNotNull(worker.claim())
        store.save(pending.owner, pending.flight, PulseSaveDto(pending.version, pending.watch, PulsePreferencesDto()))
        assertFalse(worker.current(pending))
        publish(pending, "INVALID")
        assertTrue(store.batch(pending.owner).flights.isEmpty())
        assertEquals(3L, jdbc.queryForObject("SELECT count(*) FROM pulse_change WHERE occurrence_id=?", Long::class.java, old.occurrence))
    }

    @Autowired private lateinit var config: PulseConfig
    @Autowired private lateinit var delivery: PulseDelivery

    @Test
    fun deliveryRechecksOwnerConsentAndNeverExposesTheGateByDefault() {
        val start = Instant.now().plusSeconds(3600)
        val flight = createTimedFlight(departureInstant = start, arrivalInstant = start.plusSeconds(5400))
        val current = store.detail(user, flight, null)
        val device = UUID.randomUUID()
        val session = UUID.randomUUID()
        jdbc.update("""INSERT INTO auth_session(id,user_id,oidc_issuer,oidc_subject,client_platform,expires_at)
            VALUES(?,?,'https://example.invalid','SYNTH','WEB',now()+interval '1 hour')""", session, user)
        val preferences = PulsePreferencesDto(enabled = true, alerts = true)
        val version = current.segmentVersion
        config.fcmProject = "synthetic-project"
        config.delivery = true
        try {
            store.register(user, PulseDeviceDto(device.toString(), "ANDROID", "SYNTH".repeat(4), "pl"), session)
            store.save(user, flight, PulseSaveDto(version, 0, preferences))
            fun gate(value: String) {
                val job = requireNotNull(worker.claim())
                worker.finish(job, FlightDetailTimesDto(segmentVersion = version, receivedAtUtc = Instant.now().toString(),
                    departure = FlightStationDto("KRK", gate = value)))
            }
            gate("A08")
            val original = jdbc.queryForObject("SELECT occurrence_id FROM pulse_watch WHERE flight_id=?", UUID::class.java, flight)
            val sent = mutableListOf<Map<String,String>>()
            assertTrue(delivery.dispatch { sent += it; 202 })
            assertEquals("UPDATE", sent.single()["field"])
            assertEquals("", sent.single()["after"])
            jdbc.update("UPDATE pulse_occurrence SET due_at=now(),valid_until=now()")
            gate("A24")
            assertTrue(delivery.dispatch { sent += it; 202 })
            val detailed = preferences.copy(disclose = true)
            store.save(user, flight, PulseSaveDto(version, 1, detailed))
            jdbc.update("UPDATE pulse_occurrence SET due_at=now(),valid_until=now()")
            worker.finish(requireNotNull(worker.claim()), FlightDetailTimesDto(segmentVersion = version,
                receivedAtUtc = Instant.now().toString(), operationalStatus = "CANCELLED"))
            // An identical later observation must not silently invalidate the only pending alert.
            jdbc.update("UPDATE pulse_occurrence SET valid_until=now()")
            worker.finish(requireNotNull(worker.claim(user, flight)), FlightDetailTimesDto(segmentVersion = version,
                receivedAtUtc = Instant.now().toString(), operationalStatus = "CANCELLED"))
            assertTrue(delivery.dispatch { sent += it; 202 })
            assertEquals("STATUS", sent.last()["field"])
            assertEquals("CANCELLED", sent.last()["after"])
            assertEquals("Odwołany", pulsePayload(sent.last())["body"])
            jdbc.update("UPDATE pulse_occurrence SET valid_until=now()")
            assertTrue(store.batch(user).flights.single().suspended)
            assertNull(worker.claim())
            val restore = requireNotNull(worker.claim(user, flight))
            worker.finish(restore, FlightDetailTimesDto(segmentVersion = version, receivedAtUtc = Instant.now().toString(),
                operationalStatus = "SCHEDULED"))
            jdbc.update("UPDATE auth_session SET revoked_at=now() WHERE id=?", session)
            assertTrue(delivery.dispatch { error("Logged out") })
            store.save(user, flight, PulseSaveDto(version, 2, PulsePreferencesDto()))
            worker.expire()
            store.save(user, flight, PulseSaveDto(version, 3, preferences))
            assertEquals(original, requireNotNull(worker.claim()).occurrence)
            assertFalse(delivery.dispatch { error("Revoked") })
        } finally {
            config.delivery = false
            store.forget(user, device)
            jdbc.update("DELETE FROM auth_session WHERE id=?", session)
        }
    }

    @Test
    fun independentReplicasShareWeightedLimit() {
        val cfg = PulseConfig().apply {
            monitoring = true
            sharedUseApproved = true
            retentionHours = 2
            entitlement = true
            scope = "test-" + UUID.randomUUID().toString().take(12)
            daily = 10
            billing = 20
            background = 10
            perEndpoint = 15
            perFlight = 5
            manual = 3
        }
        val env = MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true")
        val replicas = List(2) { PulseQuota(cfg, jdbc, transactionManager, env) }
        val leg = UUID.randomUUID()
        val pool = Executors.newFixedThreadPool(4)
        try {
            val requests = List(16) { i -> pool.submit<Boolean> {
                val quota = replicas[i % 2]
                quota.monitor(leg) { quota.reserve("DETAIL_PLAN", 2) }
            } }
            assertEquals(2, requests.count { it.get() })
            assertTrue(replicas.first().reserve("DETAIL_DELAYS", 3))
            assertFalse(replicas.last().reserve("DETAIL", 1))
        } finally { pool.shutdownNow() }
    }

    @Autowired private lateinit var flights: io.tripventory.aviation.application.FlightActivityRepository

    @Test
    fun coldConcurrentWatchersUseOneHttpPair() {
        val cfg = PulseConfig().apply {
            monitoring = true
            sharedUseApproved = true
            retentionHours = 2
            entitlement = true
            scope = "test-" + UUID.randomUUID().toString().take(12)
            daily = 100
            billing = 200
            background = 60
            perEndpoint = 50
            perFlight = 20
            manual = 10
            radarBudget = 30
            radarUnits = 2
            tierTwoUnits = 2
            radar = true
        }
        val env = MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true")
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val start = now.plusSeconds(7200).truncatedTo(ChronoUnit.MINUTES)
        val end = start.plusSeconds(5400)
        val watchers = listOf(user, otherUser).map { owner ->
            val id = createTimedFlight(owner, departureInstant = start, arrivalInstant = end)
            val version = store.detail(owner, id, null).segmentVersion
            store.save(owner, id, PulseSaveDto(version, 0, PulsePreferencesDto(enabled = true)))
            owner to id
        }
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val number = java.util.concurrent.atomic.AtomicInteger()
        val registration = java.util.concurrent.atomic.AtomicInteger()
        server.createContext("/flights/") { exchange ->
            val body = when {
                exchange.requestURI.path.startsWith("/flights/number/LH1363/") -> {
                    number.incrementAndGet()
                    """[{"number":"LH1363","aircraft":{"reg":"SYN-TH"},"codeshareStatus":"Unknown",
                        "departure":{"airport":{"iata":"KRK"},"scheduledTime":{"utc":"$start"}},
                        "arrival":{"airport":{"iata":"FRA"},"scheduledTime":{"utc":"$end"}}}]"""
                }
                exchange.requestURI.path.startsWith("/flights/reg/SYNTH/") -> {
                    registration.incrementAndGet()
                    Thread.sleep(250)
                    """[{"number":"ZZ111","aircraft":{"reg":"SYNTH"},"status":"EnRoute",
                        "location":{"lat":50.1,"lon":12.3,"reportedAtUtc":"${now.minusSeconds(8)}"},
                        "lastUpdatedUtc":"${now.minusSeconds(1380)}","departure":{"airport":{"iata":"FRA"},"scheduledTime":{"utc":"${now.minusSeconds(2000)}"}},
                        "arrival":{"airport":{"iata":"KRK"},"scheduledTime":{"utc":"${start.minusSeconds(1800)}"}}}]"""
                }
                else -> "[]"
            }.toByteArray()
            exchange.responseHeaders.set("Content-Type","application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val readers = List(2) {
                val quota = PulseQuota(cfg, jdbc, transactionManager, env)
                val api = fakeAeroDataBoxClient(RestClient.builder().baseUrl("http://127.0.0.1:${server.address.port}").build())
                api.sharedBudget = quota::reserve
                val provider = AeroDataBoxDetailTimes(api) { ZoneId.of("Europe/Warsaw") to ZoneId.of("Europe/Berlin") }
                PulseWorker(jdbc, org.springframework.transaction.support.TransactionTemplate(transactionManager), cfg, quota,
                    io.tripventory.aviation.application.FlightDetailTimes(flights, listOf(provider)),
                    PulseRadar(jdbc, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry(), api))
            }
            val barrier = java.util.concurrent.CyclicBarrier(50)
            val results = Executors.newFixedThreadPool(50).use { pool ->
                List(50) { index -> pool.submit<FlightDetailTimesDto> {
                    val (owner, id) = watchers[index % 2]
                    barrier.await(20, java.util.concurrent.TimeUnit.SECONDS)
                    readers[index % 2].manual(owner, id)
                } }.map { it.get(30, java.util.concurrent.TimeUnit.SECONDS) }
            }
            assertEquals(1, number.get())
            assertEquals(1, registration.get())
            assertEquals(50, results.count { it.radar?.reason == "STALE" && it.forecast == null &&
                it.radar?.legs?.singleOrNull()?.position?.reportedAt == now.minusSeconds(8).toEpochMilli() })
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM pulse_attempt WHERE scope=?", Int::class.java, cfg.scope))
            assertEquals(4, jdbc.queryForObject("SELECT sum(units) FROM pulse_attempt WHERE scope=?", Int::class.java, cfg.scope))
            jdbc.update("UPDATE pulse_occurrence SET valid_until=now()-interval '1 second'")
            val history = store.batch(otherUser).flights.single().reading
            assertEquals("HISTORY", history?.radar?.reason)
            assertEquals(results.first().radar?.observed, history?.radar?.observed)
            assertNull(history?.forecast)
            assertNull(history?.departure)
        } finally { server.stop(0) }
    }

    @Test
    fun numberToRegistrationToSharedReading() {
        val cfg = PulseConfig().apply {
            monitoring = true
            sharedUseApproved = true
            retentionHours = 2
            entitlement = true
            scope = "test-" + UUID.randomUUID().toString().take(12)
            daily = 100
            billing = 200
            background = 60
            perEndpoint = 50
            perFlight = 20
            manual = 10
            radarBudget = 30
            radarUnits = 2
            tierTwoUnits = 2
        }
        val env = MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true")
        val replicas = List(2) { PulseQuota(cfg, jdbc, transactionManager, env) }
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val start = now.plusSeconds(7200).truncatedTo(ChronoUnit.MINUTES)
        val end = start.plusSeconds(5400)
        val date = start.atZone(ZoneId.of("Europe/Warsaw")).toLocalDate()
        val flight = createTimedFlight(departureInstant = start, arrivalInstant = end)
        val version = store.detail(user, flight, null).segmentVersion
        store.save(user, flight, PulseSaveDto(version, 0, PulsePreferencesDto(enabled = true)))
        val occurrence = jdbc.queryForObject("SELECT occurrence_id FROM pulse_watch WHERE flight_id=?", UUID::class.java, flight)!!
        val builder = RestClient.builder().baseUrl("https://example.test")
        val server = MockRestServiceServer.bindTo(builder).build()
        server.expect(requestTo("https://example.test/flights/number/LH1363/$date?dateLocalRole=Departure&withAircraftImage=true&withLocation=false"))
            .andRespond(withSuccess("""[{"number":"LH1363","aircraft":{"reg":"SYN-TH","model":"TEST"},"codeshareStatus":"IsOperator","airline":{"iata":"LH"},
                "departure":{"airport":{"iata":"KRK"},"scheduledTime":{"utc":"$start"}},
                "arrival":{"airport":{"iata":"FRA"},"scheduledTime":{"utc":"$end"}}}]""", MediaType.APPLICATION_JSON))
        server.expect(requestTo("https://example.test/flights/reg/SYNTH/$date?dateLocalRole=Both&withLocation=true"))
            .andRespond(withSuccess("""[{"number":"ZZ 111","aircraft":{"reg":"synth"},"status":"EnRoute",
                "location":{"lat":50.1,"lon":12.3,"reportedAtUtc":"${now.minusSeconds(30)}","trueTrack":{"deg":86.5}},
                "lastUpdatedUtc":"$now","departure":{"airport":{"iata":"FRA"},"scheduledTime":{"utc":"${now.minusSeconds(600)}"}},
                "arrival":{"airport":{"iata":"KRK"},"scheduledTime":{"utc":"${start.minusSeconds(3600)}"},"runwayTime":{"utc":"${start.plusSeconds(300)}"},
                "revisedTime":{"utc":"${start.plusSeconds(600)}"}}}]""", MediaType.APPLICATION_JSON))
        val api = fakeAeroDataBoxClient(builder.build())
        api.sharedBudget = replicas.first()::reserve
        val provider = AeroDataBoxDetailTimes(api) { ZoneId.of("Europe/Warsaw") to ZoneId.of("Europe/Berlin") }
        val times = io.tripventory.aviation.application.FlightDetailTimes(flights, listOf(provider))
        val radar = PulseRadar(jdbc, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry(), api)
        val reader = PulseWorker(jdbc, org.springframework.transaction.support.TransactionTemplate(transactionManager),
            cfg, replicas.first(), times, radar)
        assertFalse(replicas.first().monitor(occurrence) { replicas.first().reserve("RADAR", 1) })
        cfg.turns = listOf(RadarTurn().apply {
            airport = "KRK"
            operatorCode = "LH"
            model = "TEST"
            source = "SYNTH"
            sample = 100
            validUntil = end
            low = 25
            typical = 35
            high = 45
        })
        cfg.radar = true
        assertFalse(replicas.first().reserve("RADAR", 1))
        val result = reader.manual(user, flight)
        server.verify()
        assertEquals(true, result.radar?.inbound)
        assertEquals(io.tripventory.shared.api.RadarPositionDto(50.1, 12.3, now.minusSeconds(30).toEpochMilli(), 86.5),
            result.radar?.legs?.single()?.position)
        assertEquals(start.plusSeconds(600).toEpochMilli(), result.radar?.legs?.single()?.stand)
        assertEquals(start.plusSeconds(2700).toEpochMilli(), result.forecast?.departure)
        assertEquals("ZZ111", result.rotations.single().number)
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM pulse_attempt WHERE scope=?", Int::class.java, cfg.scope))
        assertEquals(result.radar, store.detail(user, flight, null).reading?.radar)
        assertEquals(result.radar, reader.manual(user, flight).radar)
        server.verify()
        jdbc.update("""UPDATE pulse_occurrence SET reading=jsonb_set(reading,'{radar,observed}','0'::jsonb)
            WHERE occurrence_id=?""", occurrence)
        worker.expire()
        val expired = store.detail(user, flight, null).reading
        assertEquals("SYN-TH", expired?.registration)
        assertNull(expired?.radar)
        assertNull(expired?.forecast)
        assertTrue(expired?.rotations?.isEmpty() == true)
        Executors.newFixedThreadPool(8).use { pool ->
            val attempts = List(50) { index -> pool.submit<Boolean> {
                val quota = replicas[index % 2]
                quota.monitor(occurrence) { quota.reserve("RADAR", 1) }
            } }
            assertEquals(4, attempts.count { it.get() })
        }
        val shifted = UUID.randomUUID()
        jdbc.update("""INSERT INTO pulse_occurrence(occurrence_id,leg_key,departure_at,arrival_at,due_at)
            SELECT ?,leg_key||'|shift',departure_at+interval '5 minutes',arrival_at+interval '5 minutes',now()
            FROM pulse_occurrence WHERE occurrence_id=?""", shifted, occurrence)
        val replica = replicas.first()
        assertFalse(replica.monitor(shifted) { replica.reserve("RADAR", 1) })
        assertEquals(10, jdbc.queryForObject("SELECT sum(units) FROM pulse_attempt WHERE scope=? AND operation='RADAR'",
            Int::class.java, cfg.scope))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_flight_pulse_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
