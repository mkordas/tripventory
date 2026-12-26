package io.tripventory.aviation

import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.aviation.application.FlightMomentInput
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.backend.TripventoryApplication
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.shared.livemoments.LiveConsentKind
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.dao.DataAccessException
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * TV-1060 PostGIS integration tests for `POST /api/v1/flights/{id}/live-state`:
 * windows (including 14h long-haul at arrival + 2h), PLANNED->COMPLETED once with `USER_LIVE_LANDED`,
 * DEPARTED no-fact-change + UPCOMING_COUNTRY, 409 status/window gates, 404 foreign flight, SYNC_REPLAY,
 * double-tap concurrency, Undo keeping flight COMPLETED, and coordinate/origin rejection.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false"],
)
@ActiveProfiles("local")
class FlightLiveStateIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var objectMapper: ObjectMapper
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var extras: FlightExtrasService
    @Autowired private lateinit var corrections: FlightCorrectionService
    @Autowired private lateinit var sharingCircles: SharingCircleService
    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    private val http: HttpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val user: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherUser: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")

    @BeforeEach
    fun reset() {
        for (uid in listOf(user, otherUser)) {
            jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", uid)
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

    private fun grantConsents(vararg kinds: LiveConsentKind, circleName: String = "Family", owner: UUID = user): UUID {
        val circleId = UUID.fromString(sharingCircles.createCircle(owner, circleName).id)
        kinds.forEach { sharingCircles.grantConsent(owner, circleId, it, null) }
        // The synthetic flight clock and confirmed fence fixes can precede this setup.
        jdbc.update("UPDATE circle_consent SET granted_at = ? WHERE circle_id = ?",
            Timestamp.from(Instant.now().minusSeconds(2 * 3600)), circleId)
        return circleId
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

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
        builder.method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody())
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun postLiveState(
        flightId: UUID,
        state: String,
        observedAt: Instant = Instant.now().truncatedTo(ChronoUnit.SECONDS),
        occurredAt: Instant? = null,
        clientMutationId: UUID = UUID.randomUUID(),
    ): HttpResponse<String> {
        val occurredPart = occurredAt?.let { ""","occurredAt":"$it"""" } ?: ""
        return call(
            "POST",
            "/api/v1/flights/$flightId/live-state",
            """{"state":"$state","observedAt":"$observedAt","clientMutationId":"$clientMutationId"$occurredPart}""",
        )
    }

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun stringArray(node: JsonNode): List<String> = (0 until node.size()).map { node.get(it).asString() }

    @Test
    fun `existing stay override cannot reclassify an old flight during a live snapshot`() {
        val now = Instant.now()
        val flight = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(5)),
            arrivalInstant = now.minus(Duration.ofHours(3)),
            status = FlightStatus.COMPLETED,
        )
        extras.setStayOverride(user, flight, "TRANSIT")
        val concurrent = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
        TransactionTemplate(transactionManager).executeWithoutResult {
            jdbc.queryForObject("SELECT id FROM app_user WHERE id = ? FOR UPDATE", UUID::class.java, user)
            val failure = assertThrows(DataAccessException::class.java) {
                concurrent.executeWithoutResult {
                    jdbc.execute("SET LOCAL lock_timeout = '250ms'")
                    extras.setStayOverride(user, flight, "COUNT")
                }
            }
            assertEquals("55P03", (failure.mostSpecificCause as SQLException).sqlState)
            assertEquals("TRANSIT", jdbc.queryForObject(
                "SELECT mode FROM flight_country_stay_override WHERE activity_id = ? AND user_id = ?", String::class.java, flight, user,
            ))
        }
    }

    @Test
    fun `live collectible never credits a transit landing`() {
        grantConsents(LiveConsentKind.COLLECTIBLES)
        val now = Instant.now()
        val flight = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(2)),
            arrivalInstant = now.minus(Duration.ofMinutes(15)),
        )
        extras.setStayOverride(user, flight, "TRANSIT")
        val response = postLiveState(flight, "LANDED", observedAt = now)
        assertEquals(200, response.statusCode(), response.body())
        assertTrue(json(response)["completedFlight"].asBoolean())
        assertEquals(0, jdbc.queryForObject(
            "SELECT count(*) FROM live_moment WHERE user_id = ? AND kind = 'NEW_COUNTRY'", Int::class.java, user,
        ))
    }

    @Test
    fun `LANDED completes a PLANNED segment once with USER_LIVE_LANDED rounded arrival and stores one LANDED moment`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        val flightId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(2)),
            arrivalInstant = now.minus(Duration.ofMinutes(15)),
            status = FlightStatus.PLANNED,
        )
        // 35 seconds past the next minute: after consent was granted, within clock tolerance,
        // and still rounds up to the following minute.
        val tapTime = now.plusSeconds(95)
        val expectedRounded = now.plus(Duration.ofMinutes(2))

        val res = postLiveState(flightId, "LANDED", observedAt = tapTime)
        assertEquals(200, res.statusCode(), res.body())
        assertTrue(res.headers().firstValue("Cache-Control").orElse("").contains("no-store"))

        val body = json(res)
        assertEquals("COMPLETED", body["flightStatus"].asString())
        assertTrue(body["completedFlight"].asBoolean())
        assertEquals(expectedRounded.toString(), body["actualArrivalUtc"].asString())
        assertEquals("USER_LIVE_LANDED", body["actualArrivalSource"].asString())
        assertEquals("RECORDED", body["moment"]["status"].asString())
        assertEquals("LANDED", body["moment"]["kind"].asString())
        assertEquals(listOf("Family"), stringArray(body["moment"]["sharedWithCircles"]))

        // Verify persisted flight_activity, audit provenance, and moment payload.
        val row = jdbc.queryForMap(
            """SELECT f.flight_status, f.actual_departure_at, f.actual_arrival_at, f.actual_arrival_source, a.row_version
                 FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.activity_id = ?""",
            flightId,
        )
        assertEquals("COMPLETED", row["flight_status"])
        assertNull(row["actual_departure_at"])
        assertEquals(expectedRounded, (row["actual_arrival_at"] as Timestamp).toInstant())
        assertEquals("USER_LIVE_LANDED", row["actual_arrival_source"])
        val rowVersionAfterFirst = (row["row_version"] as Number).toLong()

        val auditSources = jdbc.queryForList(
            "SELECT change_source FROM flight_change_audit WHERE activity_id = ?",
            String::class.java,
            flightId,
        )
        assertEquals(listOf("USER_LIVE_LANDED"), auditSources)

        val momentRow = jdbc.queryForMap(
            "SELECT kind, origin, source_ref, payload::text AS payload FROM live_moment WHERE id = ?::uuid",
            body["moment"]["momentId"].asString(),
        )
        assertEquals("LANDED", momentRow["kind"])
        assertEquals("LIVE_FLIGHT_STATE", momentRow["origin"])
        assertEquals(flightId.toString(), momentRow["source_ref"])
        val payload = objectMapper.readTree(momentRow["payload"] as String)
        assertNotNull(payload["departureAirportEntityId"]?.asString())
        assertNotNull(payload["arrivalAirportEntityId"]?.asString())

        // Second LANDED tap does not re-complete or overwrite actual arrival, and stores no second moment.
        val second = postLiveState(flightId, "LANDED", observedAt = tapTime.plusSeconds(10))
        assertEquals(200, second.statusCode(), second.body())
        val secondBody = json(second)
        assertFalse(secondBody["completedFlight"].asBoolean())
        assertEquals(rowVersionAfterFirst, secondBody["rowVersion"].asLong())
        assertEquals(expectedRounded.toString(), secondBody["actualArrivalUtc"].asString())
        assertEquals("DUPLICATE", secondBody["moment"]["suppressionReason"].asString())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, flightId))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `LANDED on 14-hour long-haul flight at arrival plus 2h is accepted`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        // 14-hour flight: departed 16h ago, scheduled arrival 2h ago -> now is arrival + 2h.
        val longHaulId = createTimedFlight(
            originIata = "KRK",
            originZone = "Europe/Warsaw",
            destinationIata = "FMN",
            destinationZone = "America/Denver",
            departureInstant = now.minus(Duration.ofHours(16)),
            arrivalInstant = now.minus(Duration.ofHours(2)),
            status = FlightStatus.PLANNED,
            flightNumber = "LO999",
        )

        val res = postLiveState(longHaulId, "LANDED", observedAt = now)
        assertEquals(200, res.statusCode(), res.body())
        val body = json(res)
        assertEquals("COMPLETED", body["flightStatus"].asString())
        assertTrue(body["completedFlight"].asBoolean())
        assertEquals("RECORDED", body["moment"]["status"].asString())
        assertEquals("LANDED", body["moment"]["kind"].asString())
    }

    @Test
    fun `LANDED keeps existing actual arrival on already completed segment and omits actual arrival when occurredAt is sent`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        val alreadyCompletedId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(2)),
            arrivalInstant = now.minus(Duration.ofMinutes(20)),
            status = FlightStatus.COMPLETED,
            flightNumber = "LH1001",
        )
        val existingActual = jdbc.queryForObject(
            "SELECT actual_arrival_at FROM flight_activity WHERE activity_id = ?",
            Timestamp::class.java,
            alreadyCompletedId,
        )!!.toInstant()

        val completedRes = postLiveState(alreadyCompletedId, "LANDED", observedAt = now)
        assertEquals(200, completedRes.statusCode(), completedRes.body())
        assertFalse(json(completedRes)["completedFlight"].asBoolean())
        assertEquals(existingActual.toString(), json(completedRes)["actualArrivalUtc"].asString())
        assertEquals("RECORDED", json(completedRes)["moment"]["status"].asString())

        // TV-1066 landing question answer carries occurredAt = fence-fix time -> COMPLETED with no actual arrival written.
        val questionFlightId = createTimedFlight(
            originIata = "FRA",
            originZone = "Europe/Berlin",
            destinationIata = "CDG",
            destinationZone = "Europe/Paris",
            departureInstant = now.minus(Duration.ofHours(5)),
            arrivalInstant = now.minus(Duration.ofHours(3)),
            status = FlightStatus.PLANNED,
            flightNumber = "AF1119",
        )
        val questionRes = postLiveState(
            questionFlightId,
            "LANDED",
            observedAt = now,
            occurredAt = now.minus(Duration.ofMinutes(10)),
        )
        assertEquals(200, questionRes.statusCode(), questionRes.body())
        assertTrue(json(questionRes)["completedFlight"].asBoolean())
        assertTrue(json(questionRes).path("actualArrivalUtc").let { it.isMissingNode || it.isNull })
        assertNull(
            jdbc.queryForObject(
                "SELECT actual_arrival_at FROM flight_activity WHERE activity_id = ?",
                Timestamp::class.java,
                questionFlightId,
            ),
        )
    }

    @Test
    fun `DEPARTED writes no fact change and emits UPCOMING_COUNTRY only for unvisited arrival country when UPCOMING is consented`() {
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        val flightId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(3)),
            arrivalInstant = now.minus(Duration.ofHours(1)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH1365",
        )
        // Without UPCOMING consent (default off), DEPARTED writes no fact change and suppresses NO_CONSENT.
        grantConsents(LiveConsentKind.FLIGHTS, LiveConsentKind.COLLECTIBLES)
        val noConsentRes = postLiveState(flightId, "DEPARTED", observedAt = now)
        assertEquals(200, noConsentRes.statusCode(), noConsentRes.body())
        val noConsentBody = json(noConsentRes)
        assertEquals("PLANNED", noConsentBody["flightStatus"].asString())
        assertFalse(noConsentBody["completedFlight"].asBoolean())
        assertEquals(0L, noConsentBody["rowVersion"].asLong())
        assertEquals("SUPPRESSED", noConsentBody["moment"]["status"].asString())
        assertEquals("NO_CONSENT", noConsentBody["moment"]["suppressionReason"].asString())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, flightId))

        // Grant UPCOMING consent -> DEPARTED emits UPCOMING_COUNTRY with no fact change.
        grantConsents(LiveConsentKind.UPCOMING, circleName = "Close Friends")
        val consentedRes = postLiveState(flightId, "DEPARTED", observedAt = Instant.now())
        assertEquals(200, consentedRes.statusCode(), consentedRes.body())
        val consentedBody = json(consentedRes)
        assertEquals("PLANNED", consentedBody["flightStatus"].asString())
        assertFalse(consentedBody["completedFlight"].asBoolean())
        assertEquals("RECORDED", consentedBody["moment"]["status"].asString())
        assertEquals("UPCOMING_COUNTRY", consentedBody["moment"]["kind"].asString())
        assertEquals(listOf("Close Friends"), stringArray(consentedBody["moment"]["sharedWithCircles"]))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, flightId))

        // If arrival country (Germany) is already counted via an earlier completed flight, DEPARTED emits no UPCOMING_COUNTRY.
        createTimedFlight(
            departureInstant = now.minus(Duration.ofDays(30)),
            arrivalInstant = now.minus(Duration.ofDays(30)).plus(Duration.ofHours(2)),
            status = FlightStatus.COMPLETED,
            flightNumber = "LH1000",
        )
        val repeatCountryFlight = createTimedFlight(
            originIata = "CDG",
            originZone = "Europe/Paris",
            destinationIata = "FRA",
            destinationZone = "Europe/Berlin",
            departureInstant = now.plus(Duration.ofMinutes(30)),
            arrivalInstant = now.plus(Duration.ofHours(2)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH1002",
        )
        val alreadyCountedRes = postLiveState(repeatCountryFlight, "DEPARTED", observedAt = now)
        assertEquals(200, alreadyCountedRes.statusCode(), alreadyCountedRes.body())
        assertTrue(json(alreadyCountedRes).path("moment").let { it.isMissingNode || it.isNull })
    }

    @Test
    fun `outside window and CANCELLED DIVERTED UNCONFIRMED return 409 while foreign flight returns 404`() {
        grantConsents(LiveConsentKind.FLIGHTS, LiveConsentKind.UPCOMING)
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)

        // Outside DEPARTED and LANDED windows (scheduled far in the future and far in the past).
        val futureFlight = createTimedFlight(
            departureInstant = now.plus(Duration.ofHours(10)),
            arrivalInstant = now.plus(Duration.ofHours(12)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH2001",
        )
        assertEquals(409, postLiveState(futureFlight, "DEPARTED", observedAt = now).statusCode())
        assertEquals(409, postLiveState(futureFlight, "LANDED", observedAt = now).statusCode())

        val oldFlight = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(10)),
            arrivalInstant = now.minus(Duration.ofHours(7)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH2002",
        )
        assertEquals(409, postLiveState(oldFlight, "LANDED", observedAt = now).statusCode())

        // CANCELLED segment inside window -> 409.
        val cancelledId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(1)),
            arrivalInstant = now.plus(Duration.ofMinutes(30)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH2003",
        )
        corrections.correct(user, cancelledId, FlightCorrectionCommand(expectedVersion = 0, status = FlightStatus.CANCELLED))
        assertEquals(409, postLiveState(cancelledId, "DEPARTED", observedAt = now).statusCode())
        assertEquals(409, postLiveState(cancelledId, "LANDED", observedAt = now).statusCode())

        // DIVERTED segment inside window -> 409.
        val divertedId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(2)),
            arrivalInstant = now.minus(Duration.ofMinutes(20)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH2004",
        )
        val depZoned = now.minus(Duration.ofHours(2)).atZone(ZoneId.of("Europe/Warsaw"))
        val arrZoned = now.minus(Duration.ofMinutes(20)).atZone(ZoneId.of("Europe/Paris"))
        corrections.correct(
            user,
            divertedId,
            FlightCorrectionCommand(
                expectedVersion = 0,
                status = FlightStatus.DIVERTED,
                actualDeparture = FlightMomentInput(depZoned.toLocalDateTime().toString(), "Europe/Warsaw", depZoned.offset.id),
                actualArrival = FlightMomentInput(arrZoned.toLocalDateTime().toString(), "Europe/Paris", arrZoned.offset.id),
                actualDestinationIata = "CDG",
            ),
        )
        assertEquals(409, postLiveState(divertedId, "LANDED", observedAt = now).statusCode())

        // UNCONFIRMED segment inside window -> 409.
        val unconfirmedId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(5)),
            arrivalInstant = now.minus(Duration.ofHours(3)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH2005",
        )
        jdbc.update("UPDATE flight_activity SET flight_status = 'UNCONFIRMED' WHERE activity_id = ?", unconfirmedId)
        assertEquals(409, postLiveState(unconfirmedId, "LANDED", observedAt = now).statusCode())

        // Foreign flight owned by otherUser -> 404 and untouched.
        val foreignFlightId = createTimedFlight(
            owner = otherUser,
            departureInstant = now.minus(Duration.ofHours(2)),
            arrivalInstant = now.minus(Duration.ofMinutes(15)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH2099",
        )
        assertEquals(404, postLiveState(foreignFlightId, "LANDED", observedAt = now).statusCode())
        assertEquals(
            "PLANNED",
            jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, foreignFlightId),
        )
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, otherUser))
    }

    @Test
    fun `DATE_ONLY segment accepts live state on local departure date and next day only while coarse MONTH returns 409`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val warsawToday = now.atZone(ZoneId.of("Europe/Warsaw")).toLocalDate()

        val todayDateOnly = manualFlights.create(
            user,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LO383",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = ManualFlightMoment(warsawToday.toString()),
                arrival = ManualFlightMoment(warsawToday.toString()),
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.DATE_ONLY,
            ),
        ).id
        fun dateOnlyFacts() = jdbc.queryForMap(
            """SELECT f.flight_status, f.time_precision, f.scheduled_departure_date, f.scheduled_arrival_date,
                      f.scheduled_departure_at, f.scheduled_arrival_at, f.actual_departure_at, f.actual_arrival_at,
                      f.actual_departure_local, f.actual_arrival_local, f.actual_arrival_source,
                      a.occupied_start_at, a.occupied_end_at, a.row_version
                 FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.activity_id = ?""",
            todayDateOnly,
        )
        val before = dateOnlyFacts()
        val auditBefore = jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, todayDateOnly)
        val okRes = postLiveState(todayDateOnly, "LANDED", observedAt = now)
        assertEquals(200, okRes.statusCode(), okRes.body())
        val body = json(okRes)
        assertEquals("RECORDED", body["moment"]["status"].asString())
        assertEquals("LANDED", body["moment"]["kind"].asString())
        assertEquals("COMPLETED", body["flightStatus"].asString())
        assertFalse(body["completedFlight"].asBoolean())
        assertEquals((before["row_version"] as Number).toLong(), body["rowVersion"].asLong())
        assertTrue(body.path("actualArrivalUtc").let { it.isMissingNode || it.isNull })
        assertTrue(body.path("actualArrivalSource").let { it.isMissingNode || it.isNull })
        assertEquals(before, dateOnlyFacts(), "Live sharing must not fabricate a clock time or change historical flight facts")
        listOf(
            "scheduled_departure_at", "scheduled_arrival_at", "actual_departure_at", "actual_arrival_at",
            "actual_departure_local", "actual_arrival_local", "actual_arrival_source", "occupied_start_at", "occupied_end_at",
        ).forEach { column -> assertNull(before[column], column) }
        assertEquals(auditBefore, jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, todayDateOnly))

        val oldDateOnly = manualFlights.create(
            user,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = "LO384",
                originIata = "KRK",
                destinationIata = "FRA",
                departure = ManualFlightMoment(warsawToday.minusDays(3).toString()),
                arrival = ManualFlightMoment(warsawToday.minusDays(3).toString()),
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.DATE_ONLY,
            ),
        ).id
        assertEquals(409, postLiveState(oldDateOnly, "LANDED", observedAt = now).statusCode())

        val pastMonth = warsawToday.minusMonths(2).withDayOfMonth(1)
        val monthFlight = manualFlights.create(
            user,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = null,
                originIata = "KRK",
                destinationIata = "FRA",
                status = FlightStatus.COMPLETED,
                timePrecision = FlightTimePrecision.MONTH,
                departureSpanStart = pastMonth.toString(),
                departureSpanEnd = pastMonth.withDayOfMonth(pastMonth.lengthOfMonth()).toString(),
            ),
        ).id
        assertEquals(409, postLiveState(monthFlight, "LANDED", observedAt = now).statusCode())
    }

    @Test
    fun `replay after 15m suppresses SYNC_REPLAY undo keeps completed flight and double tap stores one moment`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)

        // 1. Replay after 15 min -> SYNC_REPLAY.
        val replayFlight = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(4)),
            arrivalInstant = now.minus(Duration.ofHours(2)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH3001",
        )
        val replayRes = postLiveState(replayFlight, "LANDED", observedAt = now.minus(Duration.ofMinutes(16)))
        assertEquals(200, replayRes.statusCode(), replayRes.body())
        assertEquals("SUPPRESSED", json(replayRes)["moment"]["status"].asString())
        assertEquals("SYNC_REPLAY", json(replayRes)["moment"]["suppressionReason"].asString())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))

        // 2. Concurrent double tap on a PLANNED segment -> completed once, 1 moment, then Undo keeps flight COMPLETED.
        val raceFlight = createTimedFlight(
            originIata = "FRA",
            originZone = "Europe/Berlin",
            destinationIata = "CDG",
            destinationZone = "Europe/Paris",
            departureInstant = now.minus(Duration.ofMinutes(10)),
            arrivalInstant = now.plus(Duration.ofMinutes(40)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH3002",
        )
        val barrier = CyclicBarrier(2)
        val pool = Executors.newFixedThreadPool(2)
        val recordedMomentId: UUID
        try {
            val futures = (1..2).map {
                pool.submit<HttpResponse<String>> {
                    barrier.await(5, TimeUnit.SECONDS)
                    postLiveState(raceFlight, "LANDED", observedAt = now)
                }
            }
            val responses = futures.map { it.get(15, TimeUnit.SECONDS) }
            responses.forEach { assertEquals(200, it.statusCode(), it.body()) }
            val bodies = responses.map(::json)
            assertEquals(1, bodies.count { it["completedFlight"].asBoolean() })
            assertEquals(1, bodies.count { it["moment"]["status"].asString() == "RECORDED" })
            recordedMomentId = UUID.fromString(
                bodies.first { it["moment"]["status"].asString() == "RECORDED" }["moment"]["momentId"].asString(),
            )
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))

        assertEquals(204, call("DELETE", "/api/v1/live/moments/$recordedMomentId").statusCode())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment_outbox WHERE moment_id = ?", Int::class.java, recordedMomentId))
        assertEquals(
            "COMPLETED",
            jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, raceFlight),
        )
    }

    @Test
    fun `requests carrying coordinates forged origins adversarial unicode or invalid state are rejected with 400`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val flightId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(1)),
            arrivalInstant = now.plus(Duration.ofMinutes(30)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH4001",
        )
        val mut = UUID.randomUUID()
        val forbidden = listOf(
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","latitude":50.0379,"longitude":8.5622}""",
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","Latitude":50.0379,"Longitude":8.5622}""",
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","coords":{"lat":50.0,"lon":8.5}}""",
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","origin":"LIVE_FLIGHT_STATE"}""",
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","ORIGIN":"LIVE_FLIGHT_STATE"}""",
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","\u006f\u0072\u0069\u0067\u0069\u006e":"LIVE_FLIGHT_STATE"}""",
            """{"state":"LANDED","observedAt":"$now","clientMutationId":"$mut","detected":true}""",
            """{"state":"DEPARTED","observedAt":"$now","clientMutationId":"$mut","occurredAt":"$now"}""",
            """{"state":"BOARDING","observedAt":"$now","clientMutationId":"$mut"}""",
            """{"state":"landed","observedAt":"$now","clientMutationId":"$mut"}""",
            """{"State":"LANDED","observedAt":"$now","clientMutationId":"$mut"}""",
            """{"state\u200B":"LANDED","observedAt":"$now","clientMutationId":"$mut"}""",
            """{"state":"\u0000LANDED\r\n","observedAt":"$now","clientMutationId":"$mut"}""",
            """{"state":"LANDED\u202E","observedAt":"$now","clientMutationId":"$mut"}""",
            """{"state":null,"observedAt":"$now","clientMutationId":"$mut"}""",
            """{"state":"LANDED","observedAt":1700000000,"clientMutationId":"$mut"}""",
            """[]""",
        )
        forbidden.forEach { payload ->
            val res = call("POST", "/api/v1/flights/$flightId/live-state", payload)
            assertEquals(400, res.statusCode(), "Expected 400 for payload: $payload, got ${res.body()}")
        }
        assertEquals("PLANNED", jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, flightId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
    }

    @Test
    fun `clock-skewed future observedAt and inverted occurredAt suppress CLOCK_SKEW without completing PLANNED flight`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val flightId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(1)),
            arrivalInstant = now.plus(Duration.ofMinutes(30)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH4010",
        )

        // Future observedAt (> processedAt + 2 min) inside the arrival window must NOT mutate the PLANNED flight.
        val futureRes = postLiveState(flightId, "LANDED", observedAt = now.plus(Duration.ofMinutes(10)))
        assertEquals(200, futureRes.statusCode(), futureRes.body())
        val futureBody = json(futureRes)
        assertEquals("PLANNED", futureBody["flightStatus"].asString())
        assertFalse(futureBody["completedFlight"].asBoolean())
        assertEquals(0L, futureBody["rowVersion"].asLong())
        assertTrue(futureBody.path("actualArrivalUtc").let { it.isMissingNode || it.isNull })
        assertEquals("SUPPRESSED", futureBody["moment"]["status"].asString())
        assertEquals("CLOCK_SKEW", futureBody["moment"]["suppressionReason"].asString())

        // Inverted timestamps (occurredAt > observedAt) must also suppress CLOCK_SKEW without completing the flight.
        val invertedRes = postLiveState(
            flightId,
            "LANDED",
            observedAt = now,
            occurredAt = now.plus(Duration.ofMinutes(5)),
        )
        assertEquals(200, invertedRes.statusCode(), invertedRes.body())
        val invertedBody = json(invertedRes)
        assertEquals("PLANNED", invertedBody["flightStatus"].asString())
        assertFalse(invertedBody["completedFlight"].asBoolean())
        assertEquals("SUPPRESSED", invertedBody["moment"]["status"].asString())
        assertEquals("CLOCK_SKEW", invertedBody["moment"]["suppressionReason"].asString())

        assertEquals("PLANNED", jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE activity_id = ?", String::class.java, flightId))
        assertNull(jdbc.queryForObject("SELECT actual_arrival_at FROM flight_activity WHERE activity_id = ?", Timestamp::class.java, flightId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, flightId))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(
            2,
            jdbc.queryForObject(
                "SELECT count FROM live_moment_suppression WHERE user_id = ? AND kind = 'LANDED' AND reason = 'CLOCK_SKEW'",
                Int::class.java,
                user,
            ),
        )
    }

    @Test
    fun `stale occurrence over 1h suppresses STALE_OCCURRENCE while landing-question completion omits actual arrival`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val flightId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(3)),
            arrivalInstant = now.minus(Duration.ofHours(2)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH4011",
        )
        val res = postLiveState(
            flightId,
            "LANDED",
            observedAt = now,
            occurredAt = now.minus(Duration.ofMinutes(75)),
        )
        assertEquals(200, res.statusCode(), res.body())
        val body = json(res)
        assertEquals("COMPLETED", body["flightStatus"].asString())
        assertTrue(body["completedFlight"].asBoolean())
        assertTrue(body.path("actualArrivalUtc").let { it.isMissingNode || it.isNull })
        assertEquals("SUPPRESSED", body["moment"]["status"].asString())
        assertEquals("STALE_OCCURRENCE", body["moment"]["suppressionReason"].asString())
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM live_moment WHERE user_id = ?", Int::class.java, user))
        assertEquals(
            1,
            jdbc.queryForObject(
                "SELECT count FROM live_moment_suppression WHERE user_id = ? AND kind = 'LANDED' AND reason = 'STALE_OCCURRENCE'",
                Int::class.java,
                user,
            ),
        )
    }

    @Test
    fun `invalid scheduled arrival zone falls back to airport zone and later registration edit preserves actual pair invariant`() {
        grantConsents(LiveConsentKind.FLIGHTS)
        val now = Instant.now().truncatedTo(ChronoUnit.MINUTES)
        val flightId = createTimedFlight(
            departureInstant = now.minus(Duration.ofHours(2)),
            arrivalInstant = now.minus(Duration.ofMinutes(15)),
            status = FlightStatus.PLANNED,
            flightNumber = "LH4012",
        )
        // Invalid, nonblank legacy zone must still fall back to the known airport, not UTC.
        jdbc.update("UPDATE flight_activity SET scheduled_arrival_zone = 'Not/AZone' WHERE activity_id = ?", flightId)

        val landedRes = postLiveState(flightId, "LANDED", observedAt = now)
        assertEquals(200, landedRes.statusCode(), landedRes.body())
        val landedBody = json(landedRes)
        assertEquals("COMPLETED", landedBody["flightStatus"].asString())
        assertEquals("USER_LIVE_LANDED", landedBody["actualArrivalSource"].asString())
        val versionAfterLanding = landedBody["rowVersion"].asLong()

        // Subsequent manual aircraft registration correction must preserve ck_flight_actual_pair and USER_LIVE_LANDED provenance.
        val corrected = corrections.correct(
            user,
            flightId,
            FlightCorrectionCommand(
                expectedVersion = versionAfterLanding,
                actualAircraftRegistration = "D-AIZX",
            ),
        )
        assertEquals(versionAfterLanding + 1, corrected["rowVersion"])
        val row = jdbc.queryForMap(
            """SELECT flight_status, actual_departure_at, actual_arrival_at, actual_arrival_zone,
                      actual_arrival_source, actual_aircraft_registration
                 FROM flight_activity WHERE activity_id = ?""",
            flightId,
        )
        assertEquals("COMPLETED", row["flight_status"])
        assertNull(row["actual_departure_at"])
        assertNotNull(row["actual_arrival_at"])
        assertEquals("Europe/Berlin", row["actual_arrival_zone"])
        assertEquals("USER_LIVE_LANDED", row["actual_arrival_source"])
        assertEquals("D-AIZX", row["actual_aircraft_registration"])
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_flight_live_state_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
