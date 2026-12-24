package io.tripventory.aviation

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.LiveFlightJourneyService
import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightObservation
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.application.TrackPointSnapshot
import io.tripventory.aviation.infrastructure.aerodatabox.AeroDataBoxTrackingRetention
import io.tripventory.aviation.infrastructure.aerodatabox.JdbcAeroDataBoxJourneyBudget
import io.tripventory.aviation.infrastructure.jdbc.ExpiredLiveFlightTrackException
import io.tripventory.aviation.infrastructure.jdbc.JdbcLiveFlightTrackRepository
import io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack
import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class LiveFlightJourneyIntegrationTest {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            // The local demo seeder must not leave flight rows in the shared default DB.
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_live_journey_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.local.demo-data.enabled") { "true" }
        }
    }

    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var tracks: JdbcLiveFlightTrackRepository

    @Autowired
    private lateinit var airportCatalog: AirportCatalog

    @org.springframework.beans.factory.annotation.Value("\${tripventory.local.user-id}")
    private lateinit var localUserId: UUID

    @Autowired
    private lateinit var transactions: org.springframework.transaction.support.TransactionTemplate

    @Autowired
    private lateinit var mapper: tools.jackson.databind.ObjectMapper

    private val http = HttpClient.newHttpClient()
    private val json = JsonMapper.builder().build()

    @Test
    fun `journey endpoint enforces ownership and returns recorded synthetic trajectory for local demo flight`() {
        val flightId = UUID.randomUUID()
        val otherFlightId = UUID.randomUUID()
        val otherUser = UUID.randomUUID()
        val archiveLeg = "test-leg-$flightId"
        val legKey = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(archiveLeg.toByteArray(Charsets.UTF_8)))
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        val origin = airportCatalog.findByIataCode("KRK")
        val dest = airportCatalog.findByIataCode("FRA")
        assertNotNull(origin)
        assertNotNull(dest)

        val dep = Instant.parse("2026-06-10T08:00:00Z")
        val arr = Instant.parse("2026-06-10T09:50:00Z")
        insertFlight(flightId, localUserId, origin!!.geoEntityId, dest!!.geoEntityId, "TVD802", dep, arr, "COMPLETED")
        insertFlight(otherFlightId, otherUser, origin.geoEntityId, dest.geoEntityId, "TVD803", dep, arr, "COMPLETED")

        try {
            val res = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/flights/$flightId/journey")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(200, res.statusCode(), res.body())
            val body = json.readTree(res.body())
            assertEquals("RECORDED_TRAJECTORY", body.path("positionSource").asString())
            assertEquals("DEMO_SYNTHETIC", body.path("providerCode").asString())
            assertTrue(body.path("replayAvailable").asBoolean())
            assertTrue(body.path("flownTrack").size() >= 10)
            assertNull(tracks.findByKey(LiveFlightKey("TVD802", LocalDate.parse("2026-06-10"), "KRK", "FRA", dep), true))

            val denied = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/flights/$otherFlightId/journey")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(404, denied.statusCode(), "Must not expose another user's flight journey")
            val deniedArchive = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/flights/$otherFlightId/journey/archive"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(404, deniedArchive.statusCode())
            val archive = io.tripventory.aviation.infrastructure.jdbc.PersonalFlightArchive(
                jdbc, transactions, mapper, true, 10
            )
            assertTrue(archive.reserve(flightId, archiveLeg))
            assertTrue(!archive.reserve(flightId, archiveLeg))
            val full = (0..900).map {
                io.tripventory.shared.api.FlightTrackPointDto(dep.plusSeconds(it.toLong()).toString(), 52.0, 10.0 + it / 1000.0)
            }
            archive.schedule(flightId, localUserId, archiveLeg, java.time.Instant.EPOCH)
            assertTrue(archive.scheduled(flightId, localUserId, archiveLeg))
            assertEquals(archiveLeg, archive.claimDue()?.leg)
            assertNull(archive.claimDue())
            archive.bind(flightId, localUserId, archiveLeg, "abc123")
            assertEquals("abc123", archive.boundAircraft(flightId, localUserId, archiveLeg))
            assertNull(archive.boundAircraft(flightId, localUserId, "different"))
            archive.save(flightId, localUserId, archiveLeg, full)
            jdbc.update("UPDATE flight_personal_track SET acquired_at=now()-interval '10 years' WHERE flight_id=?", flightId)
            assertEquals(full, archive.read(flightId, localUserId, archiveLeg))
            assertNull(archive.read(flightId, otherUser, archiveLeg))
            assertNull(archive.read(flightId, localUserId, "other"))
            assertTrue(!archive.reserve(otherFlightId, archiveLeg))
            jdbc.update("DELETE FROM flight_activity WHERE activity_id=?", flightId)
            assertNull(archive.read(flightId, localUserId, archiveLeg))
            assertNull(archive.boundAircraft(flightId, localUserId, archiveLeg))
            // Erasing a flight must not refund the global 24-hour provider budget or leg cooldown.
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_archive_attempt WHERE leg_key=?", Int::class.java, legKey))
            assertTrue(!archive.reserve(otherFlightId, archiveLeg))
            val exhausted = io.tripventory.aviation.infrastructure.jdbc.PersonalFlightArchive(jdbc, transactions, mapper, true, 1)
            assertTrue(!exhausted.reserve(otherFlightId, "$archiveLeg-other"))
        } finally {
            jdbc.update("DELETE FROM flight_archive_attempt WHERE leg_key = ?", legKey)
            jdbc.update("DELETE FROM flight_live_track WHERE flight_number = 'TVD802' AND origin_iata = 'KRK' AND destination_iata = 'FRA'")
            jdbc.update("DELETE FROM flight_activity WHERE activity_id IN (?, ?)", flightId, otherFlightId)
            jdbc.update("DELETE FROM activity WHERE id IN (?, ?)", flightId, otherFlightId)
            jdbc.update("DELETE FROM app_user WHERE id = ?", otherUser)
        }
    }

    @Test
    fun `JDBC isolates same-route departures and never hydrates legacy or demo evidence into factual rows`() {
        val day = LocalDate.parse("2026-06-11")
        val key = LiveFlightKey("TVTEST802", day, "KRK", "FRA", Instant.parse("2026-06-11T08:00:00Z"))
        val later = key.copy(scheduledDepartureAt = key.scheduledDepartureAt.plusSeconds(7200))
        val legacyId = UUID.randomUUID()
        val demoId = UUID.randomUUID()
        fun addPrior(id: UUID, provider: String, instant: Instant?, latitude: Double) {
            jdbc.update(
                """INSERT INTO flight_live_track
                    (id, flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at,
                     provider_code, phase, last_polled_at, aircraft_registration, actual_destination_iata)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'CRUISING', ?, 'PRIOR', 'HEL')""",
                id, key.flightNumber, day, key.originIata, key.destinationIata, instant?.let(Timestamp::from),
                provider, Timestamp.from(key.scheduledDepartureAt)
            )
            jdbc.update(
                "INSERT INTO flight_track_point(track_id, recorded_at, latitude, longitude) VALUES (?, ?, ?, ?)",
                id, Timestamp.from(key.scheduledDepartureAt), latitude, 17.0
            )
        }
        fun header(k: LiveFlightKey) = StoredLiveFlightTrack(
            id = UUID.randomUUID(), key = k, providerCode = "REAL_TEST", operationalStatus = null,
            phase = "CRUISING", latitude = null, longitude = null, altitudeMeters = null, groundSpeedKmh = null,
            headingDegrees = null, verticalSpeedMps = null, observedAt = null, revisedDepartureAt = null,
            revisedArrivalAt = null, runwayDepartureAt = null, runwayArrivalAt = null, actualDestinationIata = null,
            aircraftRegistration = null, lastPolledAt = k.scheduledDepartureAt, nextPollAfter = null, trackingStopped = false
        )
        transactions.executeWithoutResult { tx ->
            // Recreate a pre-V1201 legacy row in this test's isolated database
            // transaction, then restore the actual NOT VALID constraint before
            // exercising the real repository. Rollback restores schema and data.
            try {
                jdbc.execute("ALTER TABLE flight_live_track DROP CONSTRAINT ck_flight_live_track_proven_departure")
                addPrior(legacyId, "REAL_TEST", null, 47.0)
                jdbc.execute("ALTER TABLE flight_live_track ADD CONSTRAINT ck_flight_live_track_proven_departure CHECK (scheduled_departure_at IS NOT NULL) NOT VALID")
                assertNull(tracks.findByKey(key, true), "A legacy null-departure row cannot satisfy an exact key")
                addPrior(demoId, "DEMO_SYNTHETIC", key.scheduledDepartureAt, 48.0)
                val first = tracks.upsert(header(key), emptyList())
                assertTrue(first.id != demoId)
                assertTrue(first.points.isEmpty())
                assertNull(first.aircraftRegistration)
                assertNull(first.actualDestinationIata)
                val firstMove = TrackPointSnapshot(key.scheduledDepartureAt, 49.0, 17.0, null, null, null)
                val laterMove = TrackPointSnapshot(later.scheduledDepartureAt, 50.0, 17.0, null, null, null)
                assertEquals(first.id, tracks.upsert(header(key), listOf(firstMove)).id)
                assertTrue(tracks.upsert(header(later), listOf(laterMove)).id != first.id)
                assertEquals(listOf(49.0), tracks.findByKey(key, true)?.points?.map { it.latitude })
                assertEquals(listOf(50.0), tracks.findByKey(later, true)?.points?.map { it.latitude })
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_track_point WHERE track_id = ?", Int::class.java, legacyId))
                assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_track_point WHERE track_id = ?", Int::class.java, demoId))
            } finally {
                tx.setRollbackOnly()
            }
        }
    }

    @Test
    fun `journey budget survives worker reconstruction and isolates environment scopes`() {
        val scope = "test-${UUID.randomUUID().toString().take(20)}"
        val other = "$scope-b"
        fun budget(name: String) = JdbcAeroDataBoxJourneyBudget(jdbc, name, dailyRequests = 2, windowRequests = 3)
        try {
            assertTrue(budget(scope).reserve("first"))
            assertEquals(false, budget(scope).reserve("first"))
            assertTrue(budget(scope).reserve("second"), "Cooldown denial must not consume daily quota")
            assertEquals(false, budget(scope).reserve("third"))
            assertTrue(budget(other).reserve("first"), "The cooldown and counters are independent by environment")
            jdbc.update("UPDATE aerodatabox_journey_budget SET attempts = ARRAY[now() - interval '25 hours', now() - interval '25 hours'] WHERE scope = ?", scope)
            assertTrue(budget(scope).reserve("third"))
            assertEquals(false, budget(scope).reserve("fourth"))
            jdbc.update("UPDATE aerodatabox_journey_budget SET attempts = ARRAY[now() - interval '745 hours'] WHERE scope = ?", scope)
            assertTrue(budget(scope).reserve("fourth"))
            jdbc.update("UPDATE aerodatabox_journey_budget SET recent_legs = jsonb_build_object('fourth', now() - interval '31 minutes') WHERE scope = ?", scope)
            assertTrue(budget(scope).reserve("fourth"), "A leg may be reopened after the cooldown")
            assertEquals(2, jdbc.queryForObject("SELECT cardinality(attempts) FROM aerodatabox_journey_budget WHERE scope = ?", Int::class.java, scope))
        } finally {
            jdbc.update("DELETE FROM aerodatabox_journey_budget WHERE scope IN (?, ?)", scope, other)
        }
    }

    @Test
    fun `parallel fresh budget workers cannot oversubscribe shared paid admissions`() {
        val scope = "test-${UUID.randomUUID().toString().take(20)}"
        val workers = Executors.newFixedThreadPool(8)
        val ready = CountDownLatch(8)
        val start = CountDownLatch(1)
        try {
            val attempts = (1..8).map { worker ->
                workers.submit<Boolean> {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS))
                    JdbcAeroDataBoxJourneyBudget(jdbc, scope, 2, 50).reserve("leg-$worker")
                }
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS))
            start.countDown()
            assertEquals(2, attempts.count { it.get(15, TimeUnit.SECONDS) })
        } finally {
            start.countDown()
            workers.shutdownNow()
            workers.awaitTermination(15, TimeUnit.SECONDS)
            jdbc.update("DELETE FROM aerodatabox_journey_budget WHERE scope = ?", scope)
        }
    }

    @Test
    fun `expiry physically deletes only old AeroDataBox tracks and old points`() {
        val flight = "TVEXP802"
        val day = LocalDate.now()
        val expired = UUID.randomUUID()
        val fresh = UUID.randomUUID()
        val demo = UUID.randomUUID()
        fun add(id: UUID, provider: String, retainedAge: Long, offset: Long) {
            jdbc.update(
                """INSERT INTO flight_live_track
                    (id, flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at,
                     provider_code, phase, last_polled_at, provider_retained_from)
                    VALUES (?, ?, ?, 'KRK', 'FRA', now() + ? * interval '1 minute', ?, 'CRUISING',
                            now(), now() - ? * interval '1 hour')""", id, flight, day, offset, provider, retainedAge
            )
            jdbc.update(
                "INSERT INTO flight_track_point(track_id, recorded_at, latitude, longitude) VALUES (?, now() - interval '168 hours', 50, 20)",
                id
            )
        }
        fun count(table: String, column: String, id: UUID) =
            jdbc.queryForObject("SELECT count(*) FROM $table WHERE $column = ?", Int::class.java, id)
        try {
            add(expired, "AERODATABOX", 168, 1)
            add(fresh, "AERODATABOX", 1, 2)
            add(demo, "DEMO_SYNTHETIC", 168, 3)
            jdbc.update("INSERT INTO flight_track_point(track_id, recorded_at, latitude, longitude) VALUES (?, now(), 50, 20)", fresh)
            AeroDataBoxTrackingRetention(jdbc).purgeExpired()
            assertEquals(0, count("flight_live_track", "id", expired))
            assertEquals(0, count("flight_track_point", "track_id", expired))
            assertEquals(1, count("flight_live_track", "id", fresh))
            assertEquals(1, count("flight_track_point", "track_id", fresh))
            assertEquals(1, count("flight_live_track", "id", demo))
            assertEquals(1, count("flight_track_point", "track_id", demo))
        } finally {
            jdbc.update("DELETE FROM flight_live_track WHERE flight_number = ? AND departure_date_utc = ?", flight, day)
        }
    }

    @Test
    fun `a response or retry holding an expired provider snapshot cannot resurrect its telemetry`() {
        val flight = "TVRACE802"
        val day = LocalDate.now()
        val departure = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
        val key = LiveFlightKey(flight, day, "KRK", "FRA", departure)
        val id = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO flight_live_track
                (id, flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at,
                 provider_code, phase, last_polled_at, aircraft_registration, runway_arrival_at)
               VALUES (?, ?, ?, 'KRK', 'FRA', ?, 'AERODATABOX', 'LANDED', now(), 'OUTDATED', ?)""",
            id, flight, day, Timestamp.from(departure), Timestamp.from(departure.minusSeconds(60))
        )
        try {
            val cached = requireNotNull(tracks.findProviderByKey(key, "AERODATABOX", true))
            assertNotNull(cached.providerRetainedFrom)
            val alternate = tracks.upsert(cached.copy(
                id = UUID.randomUUID(), providerCode = "OTHER_REAL", providerRetainedFrom = null,
                aircraftRegistration = "OTHER", runwayArrivalAt = null
            ), listOf(TrackPointSnapshot(departure, 49.0, 17.0)))
            assertTrue(alternate.id != cached.id)
            assertEquals("OUTDATED", tracks.findProviderByKey(key, "AERODATABOX", true)?.aircraftRegistration)
            jdbc.update("UPDATE flight_live_track SET provider_retained_from = now() - interval '168 hours' WHERE id = ?", id)
            AeroDataBoxTrackingRetention(jdbc).purgeExpired()
            assertNull(tracks.deferPoll(cached, departure.plusSeconds(1800), false))
            assertThrows<ExpiredLiveFlightTrackException> {
                tracks.upsert(cached.copy(observedAt = departure), listOf(TrackPointSnapshot(departure, 50.0, 17.0)))
            }
            assertNull(tracks.findProviderByKey(key, "AERODATABOX", true))
            val fresh = tracks.upsert(cached.copy(
                id = UUID.randomUUID(), providerRetainedFrom = null, phase = "CRUISING",
                aircraftRegistration = null, runwayArrivalAt = null, observedAt = departure
            ), listOf(TrackPointSnapshot(departure, 51.0, 17.0)))
            assertNull(fresh.runwayArrivalAt)
            assertNull(fresh.aircraftRegistration)
            assertEquals(listOf(51.0), fresh.points.map { it.latitude })
            assertEquals("OTHER", tracks.findProviderByKey(key, "OTHER_REAL", true)?.aircraftRegistration)
            assertEquals(listOf(49.0), tracks.findProviderByKey(key, "OTHER_REAL", true)?.points?.map { it.latitude })
        } finally {
            jdbc.update("DELETE FROM flight_live_track WHERE flight_number = ? AND departure_date_utc = ?", flight, day)
        }
    }

    @Autowired
    private lateinit var flights: FlightActivityRepository

    @Test
    fun `requested identification runs once and only an explicit download archives the path`() {
        val id = UUID.randomUUID()
        val dep = Instant.parse("2026-06-10T08:00:00Z")
        val arr = Instant.parse("2026-06-10T09:50:00Z")
        val code = "TV9802"
        val origin = checkNotNull(airportCatalog.findByIataCode("KRK"))
        val dest = checkNotNull(airportCatalog.findByIataCode("FRA"))
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        insertFlight(id, localUserId, origin.geoEntityId, dest.geoEntityId, code, dep, arr, "PLANNED")
        val store = io.tripventory.aviation.infrastructure.jdbc.PersonalFlightArchive(jdbc, transactions, mapper, true, 1000)
        var searches = 0
        var downloads = 0
        val provider = object : LiveFlightTrackingProvider {
            override val enabled = true
            override val providerCode = "WINGBITS"
            override fun resolveAircraft(key: LiveFlightKey): String {
                searches++
                return "abc123"
            }
            override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation {
                downloads++
                assertEquals("abc123", context.boundAircraft)
                return LiveFlightObservation(providerCode, historicalTrack = listOf(
                    TrackPointSnapshot(dep, 50.07, 19.78), TrackPointSnapshot(arr, 50.03, 8.57)
                ))
            }
        }
        fun at(now: Instant) = LiveFlightJourneyService(
            flights, airportCatalog, tracks, provider, io.micrometer.core.instrument.simple.SimpleMeterRegistry(),
            java.time.Clock.fixed(now, java.time.ZoneOffset.UTC), store
        )
        try {
            val before = at(dep.minusSeconds(300))
            assertEquals("CAN_QUEUE", before.getJourney(localUserId, id).archiveState)
            assertEquals("QUEUED", before.getJourney(localUserId, id, identify = true).archiveState)
            assertEquals(0, searches)
            jdbc.update("UPDATE flight_wingbits_request SET due_at=now() WHERE flight_id=?", id)
            val airborne = at(dep.plusSeconds(3500))
            repeat(2) { airborne.resolveRequestedAircraft() }
            assertEquals(1, searches)
            assertEquals("LINKED", airborne.getJourney(localUserId, id).archiveState)
            jdbc.update("UPDATE flight_activity SET flight_status='COMPLETED' WHERE activity_id=?", id)
            val landed = at(arr.plusSeconds(300))
            landed.getJourney(localUserId, id)
            assertEquals(0, downloads)
            repeat(2) { assertEquals("SAVED", landed.getJourney(localUserId, id, download = true).archiveState) }
            assertEquals(1, downloads)
        } finally {
            jdbc.update("DELETE FROM flight_activity WHERE activity_id=?", id)
            jdbc.update("DELETE FROM activity WHERE id=?", id)
            val key = LiveFlightKey(code, LocalDate.parse("2026-06-10"), "KRK", "FRA", dep).cacheKey()
            for (leg in listOf("bind|$key", "$key|")) {
                val hash = java.security.MessageDigest.getInstance("SHA-256").digest(leg.toByteArray())
                jdbc.update("DELETE FROM flight_archive_attempt WHERE leg_key=?", java.util.HexFormat.of().formatHex(hash))
            }
        }
    }

    @Test
    fun `identify endpoint enforces owner isolation via HTTP 404`() {
        val otherUser = UUID.randomUUID()
        val flightId = UUID.randomUUID()
        val dep = Instant.parse("2026-06-12T08:00:00Z")
        val arr = Instant.parse("2026-06-12T10:00:00Z")
        val origin = checkNotNull(airportCatalog.findByIataCode("KRK"))
        val dest = checkNotNull(airportCatalog.findByIataCode("FRA"))
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        insertFlight(flightId, otherUser, origin.geoEntityId, dest.geoEntityId, "TV9803", dep, arr, "PLANNED")
        try {
            val response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/flights/$flightId/journey/identify"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(404, response.statusCode())
        } finally {
            jdbc.update("DELETE FROM flight_activity WHERE activity_id=?", flightId)
            jdbc.update("DELETE FROM activity WHERE id=?", flightId)
            jdbc.update("DELETE FROM app_user WHERE id=?", otherUser)
        }
    }

    @Test
    fun `upsert preserves fresher coordinates against concurrent stub writes and backfills earlier track points`() {
        val key = LiveFlightKey("TV9804", LocalDate.parse("2026-12-22"), "KRK", "FRA", Instant.parse("2026-12-22T10:00:00Z"))
        val tLive = Instant.parse("2026-12-22T11:00:00Z")
        val tEarlier = Instant.parse("2026-12-22T10:20:00Z")
        val trackId = UUID.randomUUID()
        try {
            val initial = StoredLiveFlightTrack(
                id = trackId, key = key, providerCode = "TEST_MONO", operationalStatus = "ENROUTE", phase = "CRUISING",
                latitude = 50.1, longitude = 14.2, altitudeMeters = 10500, groundSpeedKmh = 820, headingDegrees = 270.0,
                verticalSpeedMps = 0.0, observedAt = tLive, revisedDepartureAt = null, revisedArrivalAt = null,
                runwayDepartureAt = null, runwayArrivalAt = null, actualDestinationIata = null, aircraftRegistration = null,
                lastPolledAt = tLive, nextPollAfter = tLive.plusSeconds(60), trackingStopped = false
            )
            tracks.upsert(initial, listOf(TrackPointSnapshot(tLive, 50.1, 14.2, 10500, 820, 270.0)))

            // Stub write with null telemetry must NOT wipe live coordinates or observed_at.
            val stub = initial.copy(
                id = UUID.randomUUID(), operationalStatus = null, latitude = null, longitude = null,
                altitudeMeters = null, groundSpeedKmh = null, headingDegrees = null, observedAt = null,
                lastPolledAt = tLive.plusSeconds(10)
            )
            val afterStub = tracks.upsert(stub, listOf(TrackPointSnapshot(tEarlier, 50.08, 18.0, 6000, 650, 270.0)))
            assertEquals(50.1, afterStub.latitude)
            assertEquals(14.2, afterStub.longitude)
            assertEquals(tLive, afterStub.observedAt)
            assertEquals("CRUISING", afterStub.phase)
            assertEquals(listOf(tEarlier, tLive), afterStub.points.map { it.recordedAt })

            // Out-of-order older observation must NOT regress phase or telemetry.
            val stale = initial.copy(
                id = UUID.randomUUID(), operationalStatus = "SCHEDULED", phase = "CLIMBING", latitude = 50.05, longitude = 19.0,
                altitudeMeters = 4500, groundSpeedKmh = 540, observedAt = tEarlier, lastPolledAt = tEarlier,
                nextPollAfter = tEarlier.plusSeconds(60), trackingStopped = true, aircraftRegistration = "STALE"
            )
            val afterStale = tracks.upsert(stale, emptyList())
            assertEquals("CRUISING", afterStale.phase)
            assertEquals(50.1, afterStale.latitude)
            assertEquals(14.2, afterStale.longitude)
            assertEquals(tLive, afterStale.observedAt)
            assertEquals("ENROUTE", afterStale.operationalStatus)
            assertEquals(afterStub.lastPolledAt, afterStale.lastPolledAt)
            assertEquals(afterStub.nextPollAfter, afterStale.nextPollAfter)
            assertEquals(false, afterStale.trackingStopped)
            assertNull(afterStale.aircraftRegistration)
            val sameTimestamp = tracks.upsert(stale.copy(observedAt = tLive), emptyList())
            assertEquals(50.1, sameTimestamp.latitude)
            assertEquals(14.2, sameTimestamp.longitude)
            assertEquals("CRUISING", sameTimestamp.phase)

            val backedOff = checkNotNull(tracks.deferPoll(
                afterStale, tLive.plusSeconds(1800), false, attemptedAt = tLive.plusSeconds(20)
            ))
            assertEquals(tLive.plusSeconds(20), backedOff.lastPolledAt)
            val lateSuccess = tracks.upsert(
                afterStale.copy(lastPolledAt = tLive.plusSeconds(15), nextPollAfter = tLive.plusSeconds(90)),
                emptyList()
            )
            assertEquals(backedOff.lastPolledAt, lateSuccess.lastPolledAt)
            assertEquals(backedOff.nextPollAfter, lateSuccess.nextPollAfter)

            val stopped = tracks.upsert(
                lateSuccess.copy(lastPolledAt = tLive.plusSeconds(30), trackingStopped = true, nextPollAfter = null),
                emptyList()
            )
            val deferred = checkNotNull(tracks.deferPoll(afterStale, tLive.plusSeconds(60), false))
            assertEquals(true, deferred.trackingStopped)
            assertNull(deferred.nextPollAfter)
            val laterResponse = tracks.upsert(
                stopped.copy(lastPolledAt = tLive.plusSeconds(40), trackingStopped = false, nextPollAfter = tLive.plusSeconds(90)),
                emptyList()
            )
            assertEquals(true, laterResponse.trackingStopped)
            assertNull(laterResponse.nextPollAfter)
            assertEquals(listOf(tEarlier, tLive), laterResponse.points.map { it.recordedAt })
            val partial = tracks.upsert(
                initial.copy(lastPolledAt = tLive.plusSeconds(50)),
                listOf(TrackPointSnapshot(tLive, 50.1, 14.2, 10500, 820, 270.0))
            )
            assertEquals(listOf(tEarlier, tLive), partial.points.map { it.recordedAt })
            val middle = tEarlier.plusSeconds(600)
            val filledGap = tracks.upsert(
                initial.copy(lastPolledAt = tLive.plusSeconds(60)),
                listOf(TrackPointSnapshot(middle, 50.09, 16.0, 8500, 750, 270.0))
            )
            assertEquals(listOf(tEarlier, middle, tLive), filledGap.points.map { it.recordedAt })
            assertEquals(tLive, filledGap.observedAt)

        } finally {
            jdbc.update("DELETE FROM flight_live_track WHERE provider_code = 'TEST_MONO'")
        }
    }

    @Test
    fun `flight_personal_track source constraint is validated and owner_id index exists`() {
        val validated = jdbc.queryForObject(
            "SELECT convalidated FROM pg_constraint WHERE conname = 'flight_personal_track_source_check'",
            Boolean::class.java
        )
        assertEquals(true, validated, "V1201 must validate flight_personal_track_source_check")
        val hasOwnerIndex = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM pg_indexes WHERE tablename = 'flight_personal_track' AND indexname = 'idx_flight_personal_track_owner_id')",
            Boolean::class.java
        )
        assertEquals(true, hasOwnerIndex, "V1201 must create idx_flight_personal_track_owner_id")
    }

    @Test
    fun `hardening preserves unbound legacy observations and rejects new ambiguous tracks`() {
        transactions.executeWithoutResult { tx ->
            try {
                val schema = "tv_v1201_" + UUID.randomUUID().toString().replace("-", "")
                jdbc.execute("CREATE SCHEMA $schema")
                jdbc.execute("SET LOCAL search_path TO $schema")
                fun migration(name: String) {
                    jdbc.execute(org.springframework.jdbc.core.ConnectionCallback<Unit> { connection ->
                        org.springframework.jdbc.datasource.init.ScriptUtils.executeSqlScript(
                            connection, org.springframework.core.io.ClassPathResource("db/migration/$name")
                        )
                    })
                }
                migration("V1093__live_flight_journey.sql")
                migration("V1093_1__bind_live_flight_track_to_scheduled_departure.sql")
                migration("V1093_4__isolate_live_tracking_by_provider.sql")
                jdbc.execute("CREATE TABLE flight_personal_track (owner_id UUID, source TEXT)")
                jdbc.execute("ALTER TABLE flight_personal_track ADD CONSTRAINT flight_personal_track_source_check CHECK (source IS NOT NULL) NOT VALID")
                val first = UUID.randomUUID()
                val second = UUID.randomUUID()
                fun insert(id: UUID, departure: String?) {
                    jdbc.update(
                        """INSERT INTO flight_live_track(id,flight_number,departure_date_utc,origin_iata,destination_iata,provider_code,phase,last_polled_at,scheduled_departure_at)
                            VALUES (?, 'TEST1', DATE '2026-12-22', 'KRK', 'FRA', 'TEST', 'CRUISE', now(), CAST(? AS timestamptz))""",
                        id, departure
                    )
                }
                insert(first, null)
                insert(second, null)
                jdbc.update("INSERT INTO flight_track_point(track_id,recorded_at,latitude,longitude) VALUES (?,now(),50,19),(?,now(),51,20)", first, second)
                migration("V1201__live_flight_journey_hardening.sql")
                assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_live_track", Int::class.java))
                assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM flight_track_point", Int::class.java))
                assertEquals(listOf(50.0, 51.0), jdbc.queryForList("SELECT latitude FROM flight_track_point ORDER BY latitude", Double::class.java))
                insert(UUID.randomUUID(), "2026-12-22T10:00:00Z")
                assertThrows<org.springframework.dao.DataIntegrityViolationException> { insert(UUID.randomUUID(), null) }
            } finally {
                tx.setRollbackOnly()
            }
        }
    }

    private fun insertFlight(
        id: UUID, userId: UUID, originId: UUID, destId: UUID, number: String, dep: Instant, arr: Instant, status: String
    ) {
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'COMPLETED', ?, ?)",
            id, userId, Timestamp.from(dep), Timestamp.from(arr)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                   activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                   origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                   flight_status)
               VALUES (?, ?, 'MANUAL', ?, ?, ?, ?, '2026-06-10T08:00:00', 'UTC', 'Z', ?, '2026-06-10T09:50:00', 'UTC', 'Z', ?, ?)""",
            id, userId, id.toString(), number, originId, destId, Timestamp.from(dep), Timestamp.from(arr), status
        )
    }
}
