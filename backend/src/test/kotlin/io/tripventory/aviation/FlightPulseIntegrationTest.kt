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
    @Test fun expiredPendingNeverPromotesLateMovements() {
        val cfg = radarConfig().apply { radar = true }
        val quota = PulseQuota(cfg, jdbc, transactionManager, MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true"))
        val shared = FlightPulseStore(jdbc, flights, cfg, quota)
        val replica = PulseWorker(jdbc, org.springframework.transaction.support.TransactionTemplate(transactionManager), cfg,
            quota, io.tripventory.aviation.application.FlightDetailTimes(flights, emptyList()),
            PulseRadar(jdbc, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry()))
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val start = now.plusSeconds(7200)
        val date = start.atZone(ZoneId.of("Europe/Warsaw")).toLocalDate()
        val id = createTimedFlight(departureInstant=start, arrivalInstant=start.plusSeconds(5400))
        shared.save(user,id,PulseSaveDto(shared.detail(user,id,null).segmentVersion,0,PulsePreferencesDto(enabled=true)))
        val occurrence = jdbc.queryForObject("SELECT occurrence_id FROM pulse_watch WHERE flight_id=?", UUID::class.java, id)!!
        val stamp = now.toEpochMilli()
        val leg = RadarLegDto("ZZ101","BIO","KRK",stamp-600000, status="DEPARTED", updated=stamp,
            position=RadarPositionDto(44.0,3.0,stamp))
        val prior = AircraftRadarDto("AERODATABOX",stamp-1000,listOf(leg.copy(number="ZZ098")),true,
            active=0,predecessor=0,historyUntil=stamp+60000)
        val pending = FlightDetailTimesDto(radarPending=true,registration="SYNFULL",scheduledDeparture="${date}T12:00",
            assignedAt=stamp,receivedAtUtc=now.toString())
        fun seed(data: FlightDetailTimesDto) = jdbc.update("""UPDATE pulse_occurrence SET reading=?::jsonb,
            observed_at=statement_timestamp(),valid_until=statement_timestamp(),lease_id=NULL,leased_until=NULL
            WHERE occurrence_id=?""",pulseJson.encodeToString(data),occurrence)
        fun stored() = jdbc.queryForObject("SELECT reading::text FROM pulse_occurrence WHERE occurrence_id=?",String::class.java,occurrence)
            ?.let { pulseJson.decodeFromString<FlightDetailTimesDto>(it) }
        fun batch() = shared.batch(user).flights.single().reading
        seed(pending)
        jdbc.update("""INSERT INTO pulse_radar_cache(cache_key,expires_at,fetched_at,movements)
            VALUES(?,now()+interval '5 minutes',now(),?::jsonb)""", "adb:${cfg.scope}:SYNFULL:$date:both:location",
            pulseJson.encodeToString(listOf(leg)))
        assertNull(batch())
        replica.settlePending()
        assertNull(stored())
        assertNull(batch())
        seed(pending.copy(radar=prior))
        fun checkHistory(data: FlightDetailTimesDto?) {
            val result = requireNotNull(data)
            assertFalse(result.radarPending)
            assertTrue(result.rotations.isEmpty())
            assertNull(result.forecast)
            val history = requireNotNull(result.radar)
            assertEquals("HISTORY",history.reason)
            assertEquals(prior.observed,history.observed)
            assertEquals(prior.historyUntil,history.historyUntil)
            assertNull(history.active)
            assertNull(history.predecessor)
            assertFalse(history.inbound)
            assertEquals("ZZ098",history.legs.single().number)
            assertNull(history.legs.single().position)
        }
        checkHistory(batch())
        replica.settlePending()
        checkHistory(stored())
        checkHistory(batch())
        // Interleave independent committed writes exactly after the SELECT, before
        // the worker executes its conditional UPDATE. No sleeps or extra connections held.
        fun race(advanceClock: Boolean = false, change: () -> Unit) {
            seed(pending.copy(radar=prior))
            jdbc.update("UPDATE pulse_occurrence SET valid_until=now()+interval '1 minute' WHERE occurrence_id=?", occurrence)
            var intercepted = false
            val interleaved = object : JdbcTemplate(jdbc.dataSource!!) {
                override fun update(sql: String, vararg args: Any?): Int {
                    if (sql.startsWith("UPDATE pulse_occurrence")) {
                        change()
                        intercepted = true
                    }
                    // Advance the DB clock only for this publication, without a wall-clock sleep.
                    val statement = if (advanceClock) sql.replace("clock_timestamp()",
                        "(clock_timestamp()+interval '2 minutes')") else sql
                    return super.update(statement, *args)
                }
            }
            PulseWorker(interleaved, org.springframework.transaction.support.TransactionTemplate(transactionManager), cfg,
                quota, io.tripventory.aviation.application.FlightDetailTimes(flights, emptyList()),
                PulseRadar(jdbc, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry())).settlePending()
            assertTrue(intercepted)
        }
        race { jdbc.update("UPDATE pulse_occurrence SET valid_until=clock_timestamp() WHERE occurrence_id=?",occurrence) }
        checkHistory(stored())
        checkHistory(batch())
        race(advanceClock = true) {}
        assertNull(stored())
        assertNull(batch())
        race { jdbc.update("UPDATE pulse_occurrence SET revision=revision+1, reading=?::jsonb WHERE occurrence_id=?",
            pulseJson.encodeToString(pending.copy(registration="NEW")),occurrence) }
        assertEquals("NEW",stored()?.registration)
        race { jdbc.update("UPDATE pulse_occurrence SET lease_id=gen_random_uuid(),leased_until=now()+interval '1 minute' WHERE occurrence_id=?",occurrence) }
        assertTrue(stored()!!.radarPending)
        race { jdbc.update("UPDATE pulse_watch SET enabled=false WHERE flight_id=?",id) }
        assertTrue(stored()!!.radarPending)
        assertTrue(shared.batch(user).flights.none { it.reading != null })
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM pulse_attempt WHERE scope=?",Int::class.java,cfg.scope))
    }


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
    fun finishNeverPublishesExpiredMovementWithFreshStatus() {
        val start = Instant.now().plusSeconds(3600)
        val id = createTimedFlight(user, departureInstant = start, arrivalInstant = start.plusSeconds(5400))
        store.save(user, id, PulseSaveDto(store.detail(user, id, null).segmentVersion, 0, PulsePreferencesDto(enabled = true)))
        val job = requireNotNull(worker.claim())
        val at = Instant.now()
        val oldest = at.minusSeconds(7 * 3600).toEpochMilli()
        val leg = RadarLegDto("ZZ123", "BIO", "KRK", at.minusSeconds(3600).toEpochMilli(), fetchedAt = oldest)
        val radar = AircraftRadarDto("AERODATABOX", at.toEpochMilli(), listOf(leg))
        val data = FlightDetailTimesDto(segmentVersion = job.version, receivedAtUtc = at.toString(),
            providerDepartureUtc = start.toString(), registration = "SYN-TH", radar = radar,
            departure = FlightStationDto("KRK", gate = "A08"))
        val accepted = requireNotNull(worker.finish(job, data))
        assertEquals("A08", accepted.departure?.gate)
        assertNull(accepted.radar)
        val stored = pulseJson.decodeFromString<FlightDetailTimesDto>(requireNotNull(jdbc.queryForObject(
            "SELECT reading::text FROM pulse_occurrence WHERE occurrence_id=?", String::class.java, job.occurrence)))
        assertEquals("A08", stored.departure?.gate)
        assertNull(stored.radar)
        assertTrue(stored.rotations.isEmpty())
        assertNull(stored.forecast)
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
    fun coldConcurrentWatchersUseOneHttpPair() = coldWatchers(false)

    @Test
    fun slowLeaderDoesNotHoldFiftyOwners() = coldWatchers(true)

    @Test fun singleWatcherCost() = coldWatchers(false, 1)

    private fun coldWatchers(slow: Boolean, callsCount: Int = 50) {
        val cfg = radarConfig().apply { radar = true }
        val env = MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true")
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val start = now.plusSeconds(7200).truncatedTo(ChronoUnit.MINUTES)
        val end = start.plusSeconds(5400)
        val owners = listOf(user, otherUser).take(callsCount) + List(if (slow) 48 else 0) { UUID.randomUUID() }
        val watchers = owners.map { owner ->
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT DO NOTHING", owner)
            val id = createTimedFlight(owner, departureInstant = start, arrivalInstant = end)
            val version = store.detail(owner, id, null).segmentVersion
            store.save(owner, id, PulseSaveDto(version, 0, PulsePreferencesDto(enabled = true)))
            owner to id
        }
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val number = java.util.concurrent.atomic.AtomicInteger()
        val registration = java.util.concurrent.atomic.AtomicInteger()
        val upstream = java.util.concurrent.CountDownLatch(1)
        val httpNanos = java.util.concurrent.atomic.AtomicLong()
        val published = java.util.concurrent.atomic.AtomicLong()
        val leader = java.util.concurrent.atomic.AtomicInteger(-1)
        val caller = ThreadLocal<Int>()
        val sqlNanos = java.util.concurrent.atomic.AtomicLong()
        val alias = if (slow) UUID.randomUUID().also { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) } else null
        val second = alias?.let {
            val id = createTimedFlight(it, departureInstant = start.plusSeconds(300), arrivalInstant = end.plusSeconds(300))
            val version = store.detail(it, id, null).segmentVersion
            store.save(it, id, PulseSaveDto(version, 0, PulsePreferencesDto(enabled = true)))
            requireNotNull(worker.claim(it, id))
        }
        server.createContext("/flights/") { exchange ->
            val startHttp = System.nanoTime()
            val body = when {
                exchange.requestURI.path.startsWith("/flights/number/LH1363/") -> {
                    number.incrementAndGet()
                    """[{"number":"LH1363","aircraft":{"reg":"SYN-TH"},"codeshareStatus":"Unknown",
                        "departure":{"airport":{"iata":"KRK"},"scheduledTime":{"utc":"$start"}},
                        "arrival":{"airport":{"iata":"FRA"},"scheduledTime":{"utc":"$end"}}}]"""
                }
                exchange.requestURI.path.startsWith("/flights/reg/SYNTH/") -> {
                    registration.incrementAndGet()
                    upstream.countDown()
                    Thread.sleep(if (slow) 4300 else 250)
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
            httpNanos.addAndGet(System.nanoTime() - startHttp)
        }
        server.start()
        try {
            val sql = java.util.concurrent.atomic.AtomicInteger()
            val counted = JdbcTemplate(object : org.springframework.jdbc.datasource.DelegatingDataSource(jdbc.dataSource!!) {
                override fun getConnection(): java.sql.Connection {
                    val connection = super.getConnection()
                    return java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader, arrayOf(java.sql.Connection::class.java)) { _, method, args ->
                        if (method.name in setOf("prepareStatement", "createStatement")) sql.incrementAndGet()
                        try {
                            val value = method.invoke(connection, *args.orEmpty())
                            if (value !is java.sql.PreparedStatement) value else {
                                val query = args?.firstOrNull().toString()
                                java.lang.reflect.Proxy.newProxyInstance(javaClass.classLoader,
                                    arrayOf(java.sql.PreparedStatement::class.java)) { _, op, params ->
                                    val started = System.nanoTime()
                                    try {
                                        op.invoke(value, *params.orEmpty()).also {
                                            if (op.name.startsWith("execute")) {
                                                sqlNanos.addAndGet(System.nanoTime() - started)
                                                if (query.startsWith("UPDATE pulse_occurrence SET observed_at")) {
                                                    caller.get()?.let { index ->
                                                        check(leader.compareAndSet(-1, index))
                                                        published.set(System.nanoTime())
                                                    }
                                                }
                                            }
                                        }
                                    } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
                                }
                            }
                        }
                        catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
                    } as java.sql.Connection
                }
            })
            val manager = org.springframework.jdbc.datasource.DataSourceTransactionManager(counted.dataSource!!)
            val readers = List(2) {
                val quota = PulseQuota(cfg, counted, manager, env)
                val api = fakeAeroDataBoxClient(RestClient.builder().baseUrl("http://127.0.0.1:${server.address.port}").build())
                api.sharedBudget = quota::reserve
                val provider = AeroDataBoxDetailTimes(api) { ZoneId.of("Europe/Warsaw") to ZoneId.of("Europe/Berlin") }
                PulseWorker(counted, org.springframework.transaction.support.TransactionTemplate(manager), cfg, quota,
                    io.tripventory.aviation.application.FlightDetailTimes(flights, listOf(provider)),
                    PulseRadar(counted, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry(), api))
            }
            val shared = FlightPulseStore(counted, flights, cfg, PulseQuota(cfg, counted, manager, env))
            val barrier = java.util.concurrent.CyclicBarrier(callsCount)
            val elapsed = LongArray(callsCount)
            val results = Executors.newFixedThreadPool(callsCount).use { pool ->
                val calls = List(callsCount) { index -> pool.submit<FlightDetailTimesDto> {
                    val (owner, id) = watchers[index % watchers.size]
                    barrier.await(20, java.util.concurrent.TimeUnit.SECONDS)
                    val begin = System.nanoTime()
                    caller.set(index)
                    try {
                        readers[index % 2].manual(owner, id).also { elapsed[index] = (System.nanoTime() - begin) / 1000000 }
                    } finally { caller.remove() }
                } }
                if (second != null) {
                    assertTrue(upstream.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    val api = fakeAeroDataBoxClient(RestClient.builder().baseUrl("http://127.0.0.1:${server.address.port}").build())
                    val service = PulseRadar(counted, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry(), api)
                    val stamp = Instant.now()
                    val data = FlightDetailTimesDto(segmentVersion = second.version, registration = "SYN-TH",
                        scheduledDeparture = start.atZone(ZoneId.of("Europe/Warsaw")).toLocalDateTime().toString(),
                        providerDepartureUtc = start.toString(), radarMatch = "MATCH", receivedAtUtc = stamp.toString())
                    val pending = service.enrich(second, data, true, stamp)
                    assertTrue(pending.radarPending)
                    assertTrue(readers.last().finish(second, pending)!!.radarPending)
                    assertTrue(shared.batch(second.owner).flights.single().reading!!.radarPending)
                }
                calls.map { it.get(30, java.util.concurrent.TimeUnit.SECONDS) }
            }
            assertEquals(1, number.get())
            assertEquals(1, registration.get())
            assertTrue(leader.get() in elapsed.indices)
            val p95 = elapsed.filterIndexed { index, _ -> index != leader.get() }.sorted().getOrNull(46)
            val initialSql = sql.get()
            val after = System.nanoTime()
            // The fake Direct client enforces 1s between HTTP starts even for the 250ms fixture.
            val resolved = results.mapIndexed { index, result ->
                if (!result.radarPending) result else shared.batch(watchers[index % watchers.size].first).flights.single().reading!!
            }
            println("Radar SQL-execute-sum-ms=${sqlNanos.get()/1000000} HTTP-handler-ms=${httpNanos.get()/1000000} " +
                "publication-SQL-to-batch-ms=${(System.nanoTime()-published.get())/1000000} batch-ms=${(System.nanoTime()-after)/1000000}")
            if (second != null) {
                val row = shared.batch(second.owner).flights.single().reading!!
                assertFalse(row.radarPending)
                assertEquals("STALE", row.radar?.reason)
                val directRadar = requireNotNull(row.radar)
                val oldest = minOf(directRadar.observed, directRadar.legs.mapNotNull { it.fetchedAt }.minOrNull() ?: directRadar.observed)
                assertEquals(oldest + cfg.retentionHours * 3600000L, directRadar.historyUntil)
                assertTrue(requireNotNull(directRadar.historyUntil) > now.toEpochMilli())
                readers.last().settlePending()
                jdbc.update("DELETE FROM pulse_radar_cache WHERE cache_key LIKE ?", "adb:${cfg.scope}:%")
                val settled = shared.batch(second.owner).flights.single().reading?.radar
                assertEquals(row.radar?.legs, settled?.legs)
                assertEquals(directRadar.historyUntil, settled?.historyUntil)
            }
            println("SQL before convergence=$initialSql convergenceMs=${(System.nanoTime() - after) / 1000000}")
            println("Radar owners=${owners.size} calls=$callsCount slow=$slow SQL(worker+quota+cache)=${sql.get()} p95=$p95 ms leader=${elapsed[leader.get()]} ms HTTP=${number.get() + registration.get()}")
            if (slow) {
                assertTrue(requireNotNull(p95) < 1000)
                assertEquals(49, results.count { it.radarPending })
                assertTrue(initialSql < 260)
            }
            assertEquals(callsCount, resolved.count { it.radar?.reason == "STALE" && it.forecast == null &&
                it.radar?.legs?.singleOrNull()?.position?.reportedAt == now.minusSeconds(8).toEpochMilli() })
            assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM pulse_attempt WHERE scope=?", Int::class.java, cfg.scope))
            assertEquals(4, jdbc.queryForObject("SELECT sum(units) FROM pulse_attempt WHERE scope=?", Int::class.java, cfg.scope))
            jdbc.update("UPDATE pulse_occurrence SET valid_until=now()-interval '1 second'")
            val history = store.batch(owners.last()).flights.single().reading
            assertEquals("HISTORY", history?.radar?.reason)
            assertEquals(resolved.first().radar?.observed, history?.radar?.observed)
            assertNull(history?.forecast)
            assertNull(history?.departure)
        } finally { server.stop(0) }
    }

    @Test fun settleMoreThanOnePageIncludingEmptyResults() {
        val cfg = radarConfig().apply { radar = true }
        val env = MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true")
        fun replica() = PulseWorker(jdbc, org.springframework.transaction.support.TransactionTemplate(transactionManager), cfg,
            PulseQuota(cfg, jdbc, transactionManager, env), io.tripventory.aviation.application.FlightDetailTimes(flights, emptyList()),
            PulseRadar(jdbc, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry()))
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val start = now.plusSeconds(7200)
        val date = start.atZone(ZoneId.of("Europe/Warsaw")).toLocalDate()
        val shared = FlightPulseStore(jdbc, flights, cfg, PulseQuota(cfg, jdbc, transactionManager, env))
        val leg = RadarLegDto("ZZ101","BIO","KRK",now.minusSeconds(1000).toEpochMilli(),
            status="ARRIVED", stand=now.toEpochMilli(), updated=now.toEpochMilli())
        for (tail in listOf("SYNEMPTY", "SYNFULL")) {
            jdbc.update("""INSERT INTO pulse_radar_cache(cache_key,expires_at,fetched_at,movements)
                VALUES(?,now()+interval '5 minutes',now(),?::jsonb)""", "adb:${cfg.scope}:$tail:$date:both:location",
                pulseJson.encodeToString(if (tail == "SYNFULL") listOf(leg) else emptyList()))
        }
        jdbc.update("""INSERT INTO pulse_radar_cache(cache_key,expires_at,fetched_at,movements)
            VALUES(?,now()+interval '5 minutes',now(),'[]')""", "adb:${cfg.scope}:SYNEMPTY:${date.minusDays(1)}:both:location")
        repeat(200) { n ->
            val owner = UUID.randomUUID()
            jdbc.update("INSERT INTO app_user(id) VALUES (?)", owner)
            val id = createTimedFlight(owner, departureInstant=start, arrivalInstant=start.plusSeconds(5400), flightNumber="ZZ${1000+n}")
            val version = shared.detail(owner,id,null).segmentVersion
            shared.save(owner,id,PulseSaveDto(version,0,PulsePreferencesDto(enabled=true)))
            val reading = FlightDetailTimesDto(radarPending=true, registration=if (n < 160) "SYNEMPTY" else "SYNFULL",
                scheduledDeparture="${date}T12:00", assignedAt=now.toEpochMilli(), receivedAtUtc=now.toString(),
                radar=if (n < 160) null else AircraftRadarDto("PULSE",now.toEpochMilli(),listOf(leg.copy(number="ZZ098"))))
            jdbc.update("""UPDATE pulse_occurrence SET reading=?::jsonb,observed_at=now(),valid_until=now()+interval '5 minutes'
                WHERE occurrence_id=(SELECT occurrence_id FROM pulse_watch WHERE flight_id=?)""",pulseJson.encodeToString(reading),id)
        }
        fun pendingCount() = jdbc.queryForObject("SELECT count(*) FROM pulse_occurrence WHERE reading->>'radarPending'='true'", Int::class.java)
        jdbc.update("""UPDATE pulse_occurrence SET lease_id=gen_random_uuid(), leased_until=now()-interval '1 second',
            valid_until=now()-interval '1 second' WHERE reading->>'registration'='SYNFULL'""")
        assertEquals(200,pendingCount())
        val observer = jdbc.queryForObject("SELECT user_id FROM pulse_watch JOIN pulse_occurrence USING(occurrence_id) WHERE reading->>'registration'='SYNEMPTY' LIMIT 1",UUID::class.java)!!
        // Force a leased snapshot, followed by a publication before the next projection.
        val todayKey = "adb:${cfg.scope}:SYNEMPTY:$date:both:location"
        val yesterdayKey = "adb:${cfg.scope}:SYNEMPTY:${date.minusDays(1)}:both:location"
        jdbc.update("UPDATE pulse_radar_cache SET movements=NULL, fetched_at=NULL, lease=gen_random_uuid() WHERE cache_key=?", todayKey)
        assertTrue(shared.batch(observer).flights.single().reading!!.radarPending)
        jdbc.update("UPDATE pulse_radar_cache SET movements='[]', fetched_at=now(), lease=NULL WHERE cache_key=?", todayKey)
        jdbc.update("UPDATE pulse_radar_cache SET movements=?::jsonb WHERE cache_key=?", pulseJson.encodeToString(listOf(leg)), yesterdayKey)
        val midnight = date.atStartOfDay(ZoneId.of("Europe/Warsaw")).toInstant()
        fun at(stamp: Instant) {
            jdbc.update("""UPDATE pulse_occurrence SET observed_at=? WHERE occurrence_id IN
                (SELECT occurrence_id FROM pulse_watch WHERE user_id=?)""", java.sql.Timestamp.from(stamp), observer)
        }
        at(midnight.plusSeconds(21600))
        assertTrue(shared.batch(observer).flights.single().reading!!.radar!!.legs.isEmpty())
        at(midnight.plusSeconds(21599))
        assertEquals(leg.number, shared.batch(observer).flights.single().reading!!.radar!!.legs.single().number)
        jdbc.update("UPDATE pulse_radar_cache SET expires_at=now() WHERE cache_key=?",yesterdayKey)
        jdbc.update("UPDATE pulse_radar_cache SET fetched_at=now()-interval '14 seconds' WHERE cache_key=?",todayKey)
        assertTrue(shared.batch(observer).flights.single().reading!!.radarPending)
        jdbc.update("UPDATE pulse_radar_cache SET fetched_at=now()-interval '16 seconds' WHERE cache_key=?",todayKey)
        assertEquals("EXPIRED", shared.batch(observer).flights.single().reading!!.radar!!.reason)
        jdbc.update("UPDATE pulse_radar_cache SET expires_at=now()+interval '5 minutes' WHERE cache_key=?",yesterdayKey)
        assertEquals(leg.number, shared.batch(observer).flights.single().reading!!.radar!!.legs.single().number)
        jdbc.update("UPDATE pulse_radar_cache SET lease=gen_random_uuid(),movements=NULL,fetched_at=NULL WHERE cache_key=?",yesterdayKey)
        assertTrue(shared.batch(observer).flights.single().reading!!.radarPending)
        jdbc.update("UPDATE pulse_radar_cache SET lease=NULL, movements='[]', fetched_at=now() WHERE cache_key=?",yesterdayKey)
        at(now)
        Executors.newSingleThreadExecutor().use { pool ->
            val batch = pool.submit<Boolean> { shared.batch(observer).flights.single().reading?.radarPending == false }
            replica().settlePending()
            assertTrue(batch.get())
        }
        assertEquals(72,pendingCount())
        Executors.newFixedThreadPool(2).use { pool ->
            val passes = List(2) { pool.submit { replica().settlePending() } }
            passes.forEach { it.get() }
        }
        assertEquals(0,pendingCount())
        assertEquals(40,jdbc.queryForObject("SELECT count(*) FROM pulse_occurrence WHERE reading->'radar'->'legs'->0->>'number'='ZZ098'",Int::class.java))
        jdbc.update("DELETE FROM pulse_radar_cache WHERE cache_key LIKE ?", "adb:${cfg.scope}:%")
        assertEquals(40,jdbc.queryForObject("SELECT count(*) FROM pulse_occurrence WHERE reading->'radar'->'legs'->0 IS NOT NULL",Int::class.java))
        assertEquals(0,jdbc.queryForObject("SELECT count(*) FROM pulse_attempt WHERE scope=?",Int::class.java,cfg.scope))
    }

    private fun radarConfig() = PulseConfig().apply {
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

    @Test
    fun loopbackErrorsAndDenialsChargeOnlyAdmittedAttempts() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val requests = java.util.concurrent.atomic.AtomicInteger()
        val codes = listOf(401, 403, 429, 503, 200, 408)
        server.createContext("/flights/reg/") { exchange ->
            val code = codes[requests.getAndIncrement()]
            if (code == 429) exchange.responseHeaders.set("Retry-After", "120")
            if (code == 408) Thread.sleep(1200)
            exchange.responseHeaders.set("Content-Type", "application/json")
            try {
                exchange.sendResponseHeaders(code, 1)
                exchange.responseBody.use { it.write('{'.code) }
            } catch (_: java.io.IOException) {
                check(code == 408) // The timeout fixture deliberately disconnects first.
            } finally { exchange.close() }
        }
        server.start()
        try {
            val env = MockEnvironment().withProperty("tripventory.flight.aerodatabox.enabled", "true")
            val cfg = radarConfig().apply {
                radar = true
                radarBudget = 12
            }
            val quota = PulseQuota(cfg, jdbc, transactionManager, env)
            val date = java.time.LocalDate.of(2030, 1, 3)
            fun failRead(id: UUID, budget: PulseQuota, code: Int) {
                val clock = AeroDataBoxTestClock(Instant.now())
                val factory = org.springframework.http.client.SimpleClientHttpRequestFactory().apply {
                    setReadTimeout(if (code == 408) 300 else 3000)
                }
                val api = fakeAeroDataBoxClient(RestClient.builder().requestFactory(factory)
                    .baseUrl("http://127.0.0.1:${server.address.port}").build(), clock)
                api.sharedBudget = budget::reserve
                budget.monitor(id) {
                    repeat(2) {
                        assertThrows(io.tripventory.common.ServiceUnavailableException::class.java) {
                            api.movements("SYNTH", date) {}
                        }
                        if (code == 429) clock.advanceSeconds(61)
                    }
                }
            }
            codes.forEachIndexed { index, code ->
                failRead(UUID.randomUUID(), quota, code)
                assertEquals(index + 1, requests.get())
            }
            failRead(UUID.randomUUID(), quota, 0)
            val unavailable = JdbcTemplate(object : org.springframework.jdbc.datasource.AbstractDataSource() {
                override fun getConnection(): java.sql.Connection = throw java.sql.SQLException("synthetic outage")
                override fun getConnection(username: String, password: String) = getConnection()
            })
            failRead(UUID.randomUUID(), PulseQuota(cfg, unavailable, transactionManager, env), 0)
            assertEquals(6, requests.get())
            assertEquals(12, jdbc.queryForObject("SELECT sum(units) FROM pulse_attempt WHERE scope=?", Int::class.java, cfg.scope))
        } finally { server.stop(0) }
    }

    @Test
    fun numberToRegistrationToSharedReading() {
        val cfg = radarConfig()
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
        // The last displayed row is cancelled. Only the indexed arrival proves parking.
        val parked = result.radar!!.legs.single().copy(status = "ARRIVED", stand = now.minusSeconds(120).toEpochMilli(), position = null)
        val cancelled = parked.copy(number = "ZZ222", status = "CANCELLED", stand = null, departure = start.minusSeconds(900).toEpochMilli())
        val prior = result.copy(radar = result.radar!!.copy(legs = listOf(parked, cancelled), active = null, predecessor = 0,
            observed = now.minusSeconds(600).toEpochMilli()))
        jdbc.update("UPDATE pulse_occurrence SET valid_until=now(),reading=?::jsonb WHERE occurrence_id=?",
            pulseJson.encodeToString(prior), occurrence)
        jdbc.update("DELETE FROM pulse_radar_cache WHERE cache_key LIKE ?", "adb:${cfg.scope}:%")
        val job = requireNotNull(reader.claim(user, flight))
        val numberOnly = result.copy(radar = null, rotations = emptyList(), forecast = null)
        assertEquals(0, radar.enrich(job, numberOnly, true, Instant.now()).radar?.predecessor)
        server.verify()
        val swapBuilder = RestClient.builder().baseUrl("https://example.test")
        val swapServer = MockRestServiceServer.bindTo(swapBuilder).build()
        swapServer.expect(requestTo("https://example.test/flights/reg/SYNB/$date?dateLocalRole=Both&withLocation=true"))
            .andRespond(withSuccess("""[{"number":"ZZ222","aircraft":{"reg":"SYN-B"},"status":"Arrived",
                "lastUpdatedUtc":"$now","departure":{"airport":{"iata":"FRA"},"scheduledTime":{"utc":"${now.minusSeconds(5000)}"}},
                "arrival":{"airport":{"iata":"KRK"},"scheduledTime":{"utc":"${now.minusSeconds(500)}"}}}]""", MediaType.APPLICATION_JSON))
        val swapApi = fakeAeroDataBoxClient(swapBuilder.build()).apply { sharedBudget = replicas.first()::reserve }
        val swapRadar = PulseRadar(jdbc, cfg, io.micrometer.core.instrument.simple.SimpleMeterRegistry(), swapApi)
        val swapped = replicas.first().monitor(occurrence) {
            swapRadar.enrich(job, numberOnly.copy(registration = "SYN-B"), true, Instant.now())
        }
        assertEquals("ZZ222", swapped.radar?.legs?.single()?.number)
        swapServer.verify()
        jdbc.update("""UPDATE pulse_occurrence SET lease_id=NULL,leased_until=NULL,valid_until=now()+interval '1 minute',
            reading=jsonb_set(reading #- '{radar,historyUntil}','{radar,legs,0,fetchedAt}','0'::jsonb)
            WHERE occurrence_id=?""", occurrence)
        // Older storage may have no historyUntil. A fresh aggregate must still
        // discard all movement evidence at its oldest constituent's fetch boundary.
        worker.expire()
        assertFalse(jdbc.queryForObject("SELECT jsonb_exists(reading, 'radar') FROM pulse_occurrence WHERE occurrence_id=?",
            Boolean::class.java, occurrence)!!)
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
            assertEquals(3, attempts.count { it.get() })
        }
        val shifted = UUID.randomUUID()
        jdbc.update("""INSERT INTO pulse_occurrence(occurrence_id,leg_key,departure_at,arrival_at,due_at)
            SELECT ?,leg_key||'|shift',departure_at+interval '5 minutes',arrival_at+interval '5 minutes',now()
            FROM pulse_occurrence WHERE occurrence_id=?""", shifted, occurrence)
        val replica = replicas.first()
        assertFalse(replica.monitor(shifted) { replica.reserve("RADAR", 1) })
        fun reimport(minutes: Long): UUID {
            val owner = UUID.randomUUID()
            jdbc.update("INSERT INTO app_user(id) VALUES (?)", owner)
            val moved = createTimedFlight(owner, departureInstant = start.plusSeconds(minutes * 60),
                arrivalInstant = end.plusSeconds(minutes * 60))
            val v = store.detail(owner, moved, null).segmentVersion
            store.save(owner, moved, PulseSaveDto(v, 0, PulsePreferencesDto(enabled = true)))
            return jdbc.queryForObject("SELECT occurrence_id FROM pulse_watch WHERE flight_id=?", UUID::class.java, moved)!!
        }
        // All three imports match one exact provider schedule at +8, independent of watch IDs.
        val matched = result.copy(providerDepartureUtc = start.plusSeconds(480).toString(),
            scheduledArrival = end.plusSeconds(480).atZone(ZoneId.of("Europe/Berlin")).toLocalDateTime().toString())
        fun radarDebit(id: UUID, evidence: FlightDetailTimesDto) = replica.monitor(id) {
            replica.confirmSchedule(evidence)
            replica.reserve("RADAR", 1)
        }
        // The original watch observes the corrected plan without spending another radar unit.
        replica.monitor(occurrence) { replica.confirmSchedule(matched) }
        assertFalse(radarDebit(reimport(8), matched))
        val at16 = reimport(16)
        assertFalse(radarDebit(at16, matched))
        val movedAgain = matched.copy(providerDepartureUtc = start.plusSeconds(960).toString(),
            scheduledArrival = end.plusSeconds(960).atZone(ZoneId.of("Europe/Berlin")).toLocalDateTime().toString())
        assertFalse(radarDebit(at16, movedAgain))
        // With no shared confirmed observation, nearby imports alone cannot propagate the link.
        val unlinked = matched.copy(providerDepartureUtc = start.plusSeconds(1440).toString(),
            scheduledArrival = end.plusSeconds(1440).atZone(ZoneId.of("Europe/Berlin")).toLocalDateTime().toString())
        assertTrue(radarDebit(reimport(24), unlinked))
        assertEquals(12, jdbc.queryForObject("SELECT sum(units) FROM pulse_attempt WHERE scope=? AND operation='RADAR'",
            Int::class.java, cfg.scope))
        assertTrue(radarDebit(reimport(180), matched.copy(providerDepartureUtc = start.plusSeconds(10800).toString(),
            scheduledArrival = end.plusSeconds(10800).atZone(ZoneId.of("Europe/Berlin")).toLocalDateTime().toString())))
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
