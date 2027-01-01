package io.tripventory.flightshare

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.ForbiddenException
import io.tripventory.common.NotFoundException
import io.tripventory.flightshare.application.FlightRecurringShareService
import io.tripventory.flightshare.application.FlightShareService
import io.tripventory.flightshare.application.FlightShareStatusService
import io.tripventory.flightshare.application.GuestFlightShareService
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareAudienceRepository
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.CreateFlightShareSessionRequestDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.JoinByCodeRequestDto
import io.tripventory.shared.api.PersonalArrivalRequestDto
import io.tripventory.shared.api.RespondFlightInvitationRequestDto
import io.tripventory.shared.api.SendFlightInvitationsRequestDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "tripventory.local.demo-data.enabled=false",
        "tripventory.web-base-url=https://tripventory.example",
    ],
)
@ActiveProfiles("local")
class FlightShareConcurrencyAndSecurityIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactionManager: PlatformTransactionManager
    @Autowired private lateinit var shareService: FlightShareService
    @Autowired private lateinit var recurringService: FlightRecurringShareService
    @Autowired private lateinit var guestService: GuestFlightShareService
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var sessions: JdbcFlightShareSessionRepository
    @Autowired private lateinit var audience: JdbcFlightShareAudienceRepository
    @Autowired private lateinit var statusService: FlightShareStatusService
    @Autowired private lateinit var flightActivities: FlightActivityRepository
    private val http: HttpClient = HttpClient.newHttpClient()

    private val krkId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val alcId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val istId = UUID.fromString("00000000-0000-4000-8000-000000000103")
    private val ebbId = UUID.fromString("00000000-0000-4000-8000-000000000104")
    private val countryPl = UUID.fromString("00000000-0000-4000-8000-000000000201")
    private val countryEs = UUID.fromString("00000000-0000-4000-8000-000000000202")
    private val countryTr = UUID.fromString("00000000-0000-4000-8000-000000000203")
    private val countryUg = UUID.fromString("00000000-0000-4000-8000-000000000204")

    private val host = UUID.fromString("20000000-0000-4000-8000-000000000001")
    private val senderB = UUID.fromString("20000000-0000-4000-8000-000000000002")
    private val peer = UUID.fromString("20000000-0000-4000-8000-000000000003")
    private val parent = UUID.fromString("20000000-0000-4000-8000-000000000004")
    private val stranger = UUID.fromString("20000000-0000-4000-8000-000000000005")

    @BeforeEach
    fun seed() {
        val pl = seedCountry(countryPl, "Poland", "PL", "POL")
        val es = seedCountry(countryEs, "Spain", "ES", "ESP")
        val tr = seedCountry(countryTr, "Turkey", "TR", "TUR")
        val ug = seedCountry(countryUg, "Uganda", "UG", "UGA")
        seedAirport(krkId, "Krakow", "KRK", "EPKK", pl, "Europe/Warsaw", 50.0777, 19.7848)
        seedAirport(alcId, "Alicante", "ALC", "LEAL", es, "Europe/Madrid", 38.2822, -0.5582)
        seedAirport(istId, "Istanbul", "IST", "LTFM", tr, "Europe/Istanbul", 41.2753, 28.7519)
        seedAirport(ebbId, "Entebbe", "EBB", "HUEN", ug, "Africa/Kampala", 0.0424, 32.4435)

        jdbc.update("DELETE FROM flight_recurring_exclusion")
        jdbc.update("DELETE FROM flight_recurring_share")
        jdbc.update("DELETE FROM flight_personal_arrival")
        jdbc.update("DELETE FROM flight_share_alert_event")
        jdbc.update("DELETE FROM flight_share_participant")
        jdbc.update("DELETE FROM flight_share_invitation")
        jdbc.update("DELETE FROM flight_share_session_previous_token")
        jdbc.update("DELETE FROM flight_share_session_leg")
        jdbc.update("DELETE FROM flight_share_session")
        jdbc.update("DELETE FROM flight_share_connection")
        jdbc.update("DELETE FROM user_pairing_code")
        jdbc.update("DELETE FROM flight_booking_detail")
        jdbc.update("DELETE FROM flight_activity")
        jdbc.update("DELETE FROM activity")

        listOf(
            host to "Host",
            senderB to "SenderB",
            peer to "Peer",
            parent to "Parent",
            stranger to "Stranger",
        ).forEach { (id, name) ->
            jdbc.update(
                "INSERT INTO app_user(id, first_name, first_name_source) VALUES (?, ?, 'USER') ON CONFLICT (id) DO UPDATE SET first_name = EXCLUDED.first_name",
                id, name,
            )
        }
    }

    private fun seedCountry(id: UUID, name: String, iso2: String, iso3: String): UUID {
        val existing = jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?",
            { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
            iso2,
        ).firstOrNull()
        if (existing != null) return existing
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'TERRITORIAL_UNIT', ?) ON CONFLICT (id) DO NOTHING", id, name)
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind, iso_3166_1_alpha2, iso_3166_1_alpha3) VALUES (?, 'SOVEREIGN_STATE', ?, ?) ON CONFLICT (geo_entity_id) DO NOTHING", id, iso2, iso3)
        return id
    }

    private fun seedAirport(id: UUID, name: String, iata: String, icao: String, countryId: UUID, zone: String, lat: Double, lon: Double): UUID {
        val existing = jdbc.query(
            "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?",
            { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
            iata,
        ).firstOrNull()
        if (existing != null) return existing
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?) ON CONFLICT (id) DO NOTHING", id, name)
        jdbc.update(
            "INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, country_geo_entity_id, timezone_id, latitude, longitude) VALUES (?,?,?,?,?,?,?) ON CONFLICT (geo_entity_id) DO NOTHING",
            id, iata, icao, countryId, zone, lat, lon,
        )
        return id
    }

    private fun createFlight(owner: UUID, num: String, orig: String, dest: String, dep: String, arr: String): UUID =
        manualFlights.create(
            owner,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(),
                flightNumber = num,
                originIata = orig,
                destinationIata = dest,
                departure = ManualFlightMoment(dep),
                arrival = ManualFlightMoment(arr),
                status = FlightStatus.PLANNED,
            ),
        ).id

    @Test
    fun `strict flight-set validation rejects invalid UUIDs and foreign flights and getInbox never expands empty leg match`() {
        val hostFlight = createFlight(host, "LO3901", "KRK", "ALC", "2027-09-01T08:00", "2027-09-01T11:30")
        val foreignFlight = createFlight(senderB, "FR1002", "KRK", "IST", "2027-09-02T09:00", "2027-09-02T12:30")

        assertThrows(IllegalArgumentException::class.java) {
            shareService.sendDirectInvitations(
                host, hostFlight,
                SendFlightInvitationsRequestDto(listOf(peer.toString()), listOf(hostFlight.toString(), "not-a-uuid"), idempotencyKey = "bad-uuid-1"),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            shareService.createShareSession(
                host, hostFlight,
                CreateFlightShareSessionRequestDto(FlightShareSessionMode.PUBLIC_LINK, listOf("bad-uuid")),
            )
        }
        assertThrows(NotFoundException::class.java) {
            shareService.createShareSession(
                host, hostFlight,
                CreateFlightShareSessionRequestDto(FlightShareSessionMode.PUBLIC_LINK, listOf(hostFlight.toString(), foreignFlight.toString())),
            )
        }
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_share_session", Int::class.java))

        // Corrupt accepted_leg_keys to a non-matching key -> getInbox must treat as revoked with empty legs (never expand to all legs).
        val send = shareService.sendDirectInvitations(
            host, hostFlight,
            SendFlightInvitationsRequestDto(listOf(parent.toString()), listOf(hostFlight.toString()), ShareParticipantRole.FOLLOWER, "scope-1"),
        )
        val invId = UUID.fromString(send.outcomes.single().invitationId!!)
        val resp = shareService.respondToInvitation(parent, invId, RespondFlightInvitationRequestDto("FOLLOWER", listOf(hostFlight.toString()), "scope-acc"))
        jdbc.update("UPDATE flight_share_participant SET accepted_leg_keys = ARRAY['nonexistent-key']::text[] WHERE id = ?", UUID.fromString(resp.participantId!!))

        val card = shareService.getInbox(parent).followingFlights.single()
        assertTrue(card.revoked)
        assertTrue(card.legs.isEmpty())
        jdbc.update("UPDATE flight_share_participant SET accepted_leg_keys = ARRAY[]::text[] WHERE id = ?", UUID.fromString(resp.participantId!!))
        val missingScope = shareService.getInbox(parent).followingFlights.single()
        assertTrue(missingScope.revoked)
        assertTrue(missingScope.legs.isEmpty())
    }

    @Test
    fun `returning guest survives two QR rotations on original URL while anonymous 3rd visitor and closed QR return 404`() {
        val f1 = createFlight(host, "TK1272", "KRK", "IST", "2027-09-10T10:00", "2027-09-10T13:30")
        val f2 = createFlight(host, "TK606", "IST", "EBB", "2027-09-10T16:00", "2027-09-10T22:30")
        val created = shareService.createShareSession(
            host, f1,
            CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(f1.toString(), f2.toString()), admissionMinutes = 10),
        )
        val sessionId = UUID.fromString(created.sessionId)
        val token1 = created.shareUrl!!.substringAfter("/f/")
        val leg2Id = created.legs.last().flightId

        val guest = guestService.guestJoin(token1, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, "Mama"))
        for ((prefix, language) in listOf("/s/flight/" to "en", "/pl/s/flight/" to "pl")) {
            val page = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:$port$prefix$token1")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, page.statusCode())
            assertTrue(page.body().contains("""lang="$language" """.trim()))
            assertTrue(page.body().contains("/app/#/fly/$token1"))
            assertTrue(page.body().contains("TK1272"))
        }
        // Host renews TWICE (token1 -> token2 -> token3).
        val renewed1 = shareService.renewSessionAdmissions(host, sessionId)
        val token2 = renewed1.shareUrl!!.substringAfter("/f/")
        val renewed2 = shareService.renewSessionAdmissions(host, sessionId)
        val token3 = renewed2.shareUrl!!.substringAfter("/f/")
        assertTrue(token1 != token2 && token2 != token3)

        // Returning active guest resumes seamlessly on ORIGINAL token1.
        val resumed = guestService.getPublicShare(token1, guest.guestToken)
        assertTrue(resumed.available)
        assertEquals(ShareParticipantRole.FOLLOWER, resumed.guestRole)
        // Guest can download .ics via header on original URL even after rotations.
        val guestIcs = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/flights/$token1/calendar.ics"))
                .header("Tripventory-Guest-Token", guest.guestToken)
                .GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, guestIcs.statusCode())
        assertEquals(2, Regex("BEGIN:VEVENT").findAll(guestIcs.body()).count())

        // Cross-session guest token is rejected.
        val otherSession = shareService.createShareSession(
            senderB, createFlight(senderB, "LO3901", "KRK", "ALC", "2027-09-11T08:00", "2027-09-11T11:30"),
            CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf()),
        )
        val otherToken = otherSession.shareUrl!!.substringAfter("/f/")
        assertNull(guestService.getPublicShare(otherToken, guest.guestToken).guestRole)

        // 3rd anonymous visitor on rotated token1 or token2 gets neutral 404 across HTML, JSON, and ICS.
        listOf(token1, token2).forEach { retired ->
            assertFalse(guestService.getPublicShare(retired).available)
            val htmlRes = http.send(HttpRequest.newBuilder(URI.create("http://localhost:$port/f/$retired")).GET().build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(404, htmlRes.statusCode())
            assertFalse(htmlRes.body().contains("TK1272"))
            val retiredCard = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:$port/f/$retired"))
                    .header("Tripventory-Card", "1").GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(204, retiredCard.statusCode())
            assertTrue(retiredCard.body().isEmpty())
            val icsRes = http.send(HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/flights/$retired/calendar.ics")).GET().build(), HttpResponse.BodyHandlers.ofString())
            assertEquals(404, icsRes.statusCode())
        }

        // Anonymous visitor on closed QR returns neutral 404 (no route/sender leak), while guest keeps access on token1 and token3.
        shareService.closeSessionAdmissions(host, sessionId)
        val closedAnon = guestService.getPublicShare(token3)
        assertFalse(closedAnon.available)
        assertEquals("ADMISSIONS_CLOSED", closedAnon.state)
        assertNull(closedAnon.senderDisplayName)
        assertTrue(closedAnon.legs.isEmpty())
        assertEquals(404, http.send(HttpRequest.newBuilder(URI.create("http://localhost:$port/f/$token3")).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode())
        assertEquals(404, http.send(HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/flights/$token3/calendar.ics")).GET().build(), HttpResponse.BodyHandlers.ofString()).statusCode())
        assertTrue(guestService.getPublicShare(token1, guest.guestToken).available)

        // Scoped multi-leg .ics request returns 1 VEVENT only.
        val leg2Ics = guestService.buildPublicCalendarIcs(token1, guest.guestToken, listOf(resumed.legs.last().legId))!!
        assertEquals(1, Regex("BEGIN:VEVENT").findAll(leg2Ics).count())
        assertTrue(leg2Ics.contains("IST"))
        assertTrue(leg2Id.isNotBlank())

        // Revoking terminates existing guest access too.
        shareService.revokeSession(host, sessionId)
        val revokedRes = guestService.getPublicShare(token1, guest.guestToken)
        assertFalse(revokedRes.available)
        assertEquals("REVOKED", revokedRes.state)
    }

    @Test
    fun `returning scoped guest cannot read export or widen unaccepted legs after rotation and closure`() {
        val f1 = createFlight(host, "TK1272", "KRK", "IST", "2027-09-10T10:00", "2027-09-10T13:30")
        val f2 = createFlight(host, "TK606", "IST", "EBB", "2027-09-10T16:00", "2027-09-10T22:30")
        val created = shareService.createShareSession(
            host, f1,
            CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(f1.toString(), f2.toString()), admissionMinutes = 10),
        )
        val sessionId = UUID.fromString(created.sessionId)
        val oldToken = created.shareUrl!!.substringAfter("/f/")
        val all = guestService.getPublicShare(oldToken).legs
        val allowed = all.single { it.flightNumber == "TK1272" }.legId
        val excluded = all.single { it.flightNumber == "TK606" }.legId
        val guest = guestService.guestJoin(oldToken, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, acceptedLegIds = listOf(allowed)))
        assertNull(guestService.buildPublicCalendarIcs(oldToken, guest.guestToken, listOf(excluded)))
        val newToken = shareService.renewSessionAdmissions(host, sessionId).shareUrl!!.substringAfter("/f/")
        assertFalse(guestService.getPublicShare(oldToken).available)
        fun checkScoped(token: String) {
            val page = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:$port/f/$token"))
                    .header("Tripventory-Guest-Token", guest.guestToken).GET().build(), HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, page.statusCode())
            assertTrue(page.body().contains("TK1272"))
            assertFalse(page.body().contains("TK606"))
            assertFalse(page.body().contains(guest.guestToken))
            val resumed = guestService.getPublicShare(token, guest.guestToken)
            assertTrue(resumed.available)
            assertEquals(listOf(allowed), resumed.legs.map { it.legId })
            assertEquals(listOf(allowed), resumed.acceptedLegIds)
            assertEquals(allowed, resumed.status?.activeLegId)
            val json = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/flights/$token"))
                    .header("Tripventory-Guest-Token", guest.guestToken).GET().build(), HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, json.statusCode())
            assertTrue(json.body().contains("TK1272"))
            assertFalse(json.body().contains("TK606"))
            assertFalse(json.body().contains(excluded))
            assertFalse(json.body().contains(f1.toString()))
            assertFalse(json.body().contains(f2.toString()))
            assertTrue(json.body().contains(allowed))
            val denied = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/flights/$token/calendar.ics?legIds=$excluded"))
                    .header("Tripventory-Guest-Token", guest.guestToken).GET().build(), HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(404, denied.statusCode())
            val ics = guestService.buildPublicCalendarIcs(token, guest.guestToken)!!
            assertEquals(1, Regex("BEGIN:VEVENT").findAll(ics).count())
            assertFalse(ics.contains("TK606"))
            assertThrows(IllegalArgumentException::class.java) {
                guestService.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, acceptedLegIds = listOf(excluded)), guest.guestToken)
            }
            assertThrows(IllegalArgumentException::class.java) {
                guestService.claimPublicShare(parent, ClaimPublicFlightShareRequestDto(token, "FOLLOWER", listOf(excluded), guest.guestToken, "widen-scope"))
            }
            // Default selection after admission retirement preserves scope.
            guestService.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER), guest.guestToken)
            assertEquals(listOf(allowed), guestService.getPublicShare(token, guest.guestToken).acceptedLegIds)
        }
        checkScoped(oldToken)
        assertEquals(2, guestService.getPublicShare(newToken).legs.size)
        shareService.closeSessionAdmissions(host, sessionId)
        assertFalse(guestService.getPublicShare(newToken).available)
        checkScoped(newToken)
        // An account upgrade with no explicit legs inherits the admitted guest scope.
        val claimed = guestService.claimPublicShare(parent, ClaimPublicFlightShareRequestDto(oldToken, "FOLLOWER", emptyList(), guest.guestToken, "claim-scope"))
        assertEquals("ACCEPTED_FOLLOWING", claimed.status)
        assertEquals(listOf("TK1272"), shareService.getInbox(parent).followingFlights.single().legs.map { it.flightNumber })
        assertThrows(IllegalArgumentException::class.java) {
            guestService.claimPublicShare(parent, ClaimPublicFlightShareRequestDto(oldToken, "FOLLOWER", listOf(excluded), null, "widen-user"))
        }
        shareService.revokeSession(host, sessionId)
        assertFalse(guestService.getPublicShare(oldToken, guest.guestToken).available)
    }

    @Test
    fun `renew and startNearby enforce QR_SESSION mode and expire stale pending approval requests`() {
        val f = createFlight(host, "LO3901", "KRK", "ALC", "2027-09-15T08:00", "2027-09-15T11:30")
        val direct = shareService.sendDirectInvitations(
            host, f, SendFlightInvitationsRequestDto(listOf(peer.toString()), listOf(f.toString()), idempotencyKey = "dir-1"),
        )
        val directId = UUID.fromString(direct.sessionId)
        assertThrows(ConflictException::class.java) { shareService.renewSessionAdmissions(host, directId) }
        assertThrows(ConflictException::class.java) { shareService.startNearby(host, directId) }

        val pub = shareService.createShareSession(host, f, CreateFlightShareSessionRequestDto(FlightShareSessionMode.PUBLIC_LINK, listOf(f.toString())))
        val pubId = UUID.fromString(pub.sessionId)
        assertThrows(ConflictException::class.java) { shareService.renewSessionAdmissions(host, pubId) }
        assertThrows(ConflictException::class.java) { shareService.startNearby(host, pubId) }

        // Stale PENDING_APPROVAL expired on renew and late approval rejected.
        val qr = shareService.createShareSession(host, f, CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(f.toString())))
        val qrId = UUID.fromString(qr.sessionId)
        val req1 = shareService.requestJoinByCodeOrNearby(stranger, JoinByCodeRequestDto(shortCode = qr.shortCode))
        assertEquals("PENDING_APPROVAL", req1.status)
        shareService.renewSessionAdmissions(host, qrId)
        assertThrows(ConflictException::class.java) {
            shareService.decideJoinRequest(host, UUID.fromString(req1.invitationId!!), approve = true)
        }
        assertEquals("EXPIRED", jdbc.queryForObject("SELECT status FROM flight_share_invitation WHERE id = ?", String::class.java, UUID.fromString(req1.invitationId!!)))
    }

    @Test
    fun `admission credentials are rechecked after waiting for a committed rotation`() {
        val flight = createFlight(host, "LO3988", "KRK", "ALC", "2027-09-20T08:00", "2027-09-20T11:30")
        var current = shareService.createShareSession(
            host, flight, CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(flight.toString())),
        )
        val sessionId = UUID.fromString(current.sessionId)
        val executor = Executors.newSingleThreadExecutor()
        try {
            fun <T> rotateWhileWaiting(call: () -> T): T {
                lateinit var pending: java.util.concurrent.Future<T>
                TransactionTemplate(transactionManager).executeWithoutResult {
                    assertNotNull(sessions.lockSessionForUpdate(sessionId))
                    val holder = jdbc.queryForObject("SELECT pg_backend_pid()", Int::class.java)!!
                    pending = executor.submit(java.util.concurrent.Callable { call() })
                    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
                    var blocked = false
                    while (!blocked && System.nanoTime() < deadline) {
                        jdbc.execute("SELECT pg_stat_clear_snapshot()")
                        blocked = jdbc.queryForObject(
                            """SELECT count(*) FROM pg_stat_activity a
                                WHERE ? = ANY(pg_blocking_pids(a.pid))
                                  AND a.query LIKE '%flight_share_session%FOR UPDATE%'""",
                            Int::class.java, holder,
                        )!! > 0
                        if (!blocked) Thread.sleep(25)
                    }
                    assertTrue(blocked, "Admission must have resolved the old credential and be waiting on the row lock")
                    current = shareService.renewSessionAdmissions(host, sessionId)
                }
                return pending.get(10, TimeUnit.SECONDS)
            }

            val oldToken = current.shareUrl!!.substringAfter("/f/")
            assertTrue(rotateWhileWaiting {
                runCatching { guestService.guestJoin(oldToken, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER)) }
                    .exceptionOrNull() is ConflictException
            })
            val claimToken = current.shareUrl!!.substringAfter("/f/")
            assertEquals("EXPIRED_OR_REVOKED", rotateWhileWaiting {
                guestService.claimPublicShare(stranger, ClaimPublicFlightShareRequestDto(claimToken, "FOLLOWER", emptyList(), null, "rot-claim")).status
            })
            val oldCode = current.shortCode
            assertEquals("INVALID_OR_EXPIRED", rotateWhileWaiting {
                shareService.requestJoinByCodeOrNearby(stranger, JoinByCodeRequestDto(shortCode = oldCode)).status
            })
            val nearby = shareService.startNearby(host, sessionId).discoveryTokenHex!!
            assertEquals("INVALID_OR_EXPIRED", rotateWhileWaiting {
                shareService.requestJoinByCodeOrNearby(stranger, JoinByCodeRequestDto(nearbyTokenHex = nearby)).status
            })
            assertEquals(0, sessions.listParticipantsForSession(sessionId).size)
            assertTrue(audience.listPendingApprovalsForSession(sessionId).isEmpty())

            val token = current.shareUrl!!.substringAfter("/f/")
            assertThrows(IllegalArgumentException::class.java) {
                guestService.claimPublicShare(stranger, ClaimPublicFlightShareRequestDto(token, "INJECTED", emptyList(), null, "invalid-action"))
            }
            assertThrows(IllegalArgumentException::class.java) {
                guestService.guestJoin(token, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, acceptedLegIds = listOf(" ")))
            }
            val first = shareService.requestJoinByCodeOrNearby(stranger, JoinByCodeRequestDto(shortCode = current.shortCode))
            assertEquals("PENDING_APPROVAL", first.status)
            current = shareService.renewSessionAdmissions(host, sessionId)
            val fresh = shareService.requestJoinByCodeOrNearby(stranger, JoinByCodeRequestDto(shortCode = current.shortCode))
            assertEquals("PENDING_APPROVAL", fresh.status)
            assertTrue(first.invitationId != fresh.invitationId)
            assertThrows(NotFoundException::class.java) { shareService.decideJoinRequest(host, UUID.fromString(first.invitationId!!), true) }
            shareService.decideJoinRequest(host, UUID.fromString(fresh.invitationId!!), true)
            assertEquals("PENDING", audience.findInvitationById(UUID.fromString(fresh.invitationId!!))!!.status)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `recurring share enforces consent state machine, respects pauser, rejects foreign exclusions, and delivers new planned flights`() {
        val oldFlight = createFlight(host, "LO3900", "KRK", "ALC", "2027-10-01T08:00", "2027-10-01T11:30")
        val foreignFlight = createFlight(senderB, "FR1234", "KRK", "IST", "2027-10-02T08:00", "2027-10-02T11:30")

        recurringService.createRecurringShare(host, parent)
        val shareId = jdbc.queryForObject(
            "SELECT id FROM flight_recurring_share WHERE sender_user_id = ? AND recipient_user_id = ?",
            UUID::class.java, host, parent,
        )!!

        // Sender cannot activate PENDING; PENDING -> PAUSED is forbidden (blocks consent bypass).
        assertThrows(ForbiddenException::class.java) { recurringService.updateRecurringShareStatus(host, shareId, "ACTIVE") }
        assertThrows(ConflictException::class.java) { recurringService.updateRecurringShareStatus(host, shareId, "PAUSED") }
        assertThrows(ConflictException::class.java) { recurringService.updateRecurringShareStatus(parent, shareId, "PAUSED") }

        // Foreign flight exclusion is rejected.
        assertThrows(NotFoundException::class.java) { recurringService.setRecurringExclusion(host, shareId, foreignFlight, true) }

        // Recipient accepts -> ACTIVE (no retrospective sharing of oldFlight!).
        recurringService.updateRecurringShareStatus(parent, shareId, "ACTIVE")
        assertTrue(shareService.getInbox(parent).followingFlights.isEmpty())

        // Recipient pauses; sender CANNOT resume! Recipient resumes.
        recurringService.updateRecurringShareStatus(parent, shareId, "PAUSED")
        assertThrows(ForbiddenException::class.java) { recurringService.updateRecurringShareStatus(host, shareId, "ACTIVE") }
        recurringService.updateRecurringShareStatus(parent, shareId, "ACTIVE")

        // A private flight must not be delivered even briefly to an already active follower.
        val privateFlight = manualFlights.create(
            host,
            ManualFlightCommand(
                clientMutationId = UUID.randomUUID(), flightNumber = "LO3904",
                originIata = "KRK", destinationIata = "ALC",
                departure = ManualFlightMoment("2027-10-09T09:00"),
                arrival = ManualFlightMoment("2027-10-09T12:30"),
                status = FlightStatus.PLANNED, excludeFromRecurringSharing = true,
            ),
        ).id
        assertEquals(0, recurringService.deliverNewPlannedFlight(host, privateFlight))
        assertTrue(shareService.getInbox(parent).followingFlights.isEmpty())

        // Real delivery: creating a NEW PLANNED flight automatically delivers it as read-only DIRECT_ONLY follower.
        val newFlight = createFlight(host, "LO3905", "KRK", "ALC", "2027-10-10T09:00", "2027-10-10T12:30")
        val delivered = shareService.getInbox(parent).followingFlights
        assertEquals(1, delivered.size)
        assertEquals(newFlight.toString(), delivered.single().legs.single().flightId)
        assertFalse(delivered.single().revoked)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, parent))
        // Zero bearer tokens created for recurring delivery.
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_share_session WHERE id = ? AND (token_hash IS NOT NULL OR short_code_hash IS NOT NULL)", Int::class.java, UUID.fromString(delivered.single().sessionId)))

        // Excluding the flight revokes observer access immediately.
        recurringService.setRecurringExclusion(host, shareId, newFlight, true)
        assertTrue(shareService.getInbox(parent).followingFlights.single().revoked)
        assertTrue(shareService.getInbox(parent).recurringShares.single().excludedFlightIds.isEmpty())
        assertEquals(setOf(privateFlight.toString(), newFlight.toString()), shareService.getInbox(host).recurringShares.single().excludedFlightIds.toSet())

        // REVOKED is terminal; re-creating requires fresh recipient consent in PENDING.
        recurringService.updateRecurringShareStatus(host, shareId, "REVOKED")
        assertThrows(ConflictException::class.java) { recurringService.updateRecurringShareStatus(parent, shareId, "ACTIVE") }
        recurringService.createRecurringShare(host, parent)
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM flight_recurring_share WHERE id = ?", String::class.java, shareId))
        assertTrue(oldFlight.toString().isNotBlank())
    }

    @Test
    fun `bidirectional block revokes active observers, blocks alerts and arrivals, expires pending invites, and preserves personal flight copies`() {
        val f = createFlight(host, "LO3901", "KRK", "ALC", "2027-10-20T08:00", "2027-10-20T11:30")
        val f2 = createFlight(host, "LO3902", "KRK", "IST", "2027-10-22T08:00", "2027-10-22T11:30")

        val s1 = shareService.sendDirectInvitations(host, f, SendFlightInvitationsRequestDto(listOf(peer.toString(), parent.toString()), listOf(f.toString()), idempotencyKey = "blk-1"))
        val peerInv = UUID.fromString(s1.outcomes[0].invitationId!!)
        val parentInv = UUID.fromString(s1.outcomes[1].invitationId!!)
        val peerJoined = shareService.respondToInvitation(peer, peerInv, RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "blk-p"))
        val parentFollow = shareService.respondToInvitation(parent, parentInv, RespondFlightInvitationRequestDto("FOLLOWER", emptyList(), "blk-f"))
        assertEquals(1, peerJoined.createdFlightIds.size)

        val s2 = shareService.sendDirectInvitations(host, f2, SendFlightInvitationsRequestDto(listOf(parent.toString()), listOf(f2.toString()), idempotencyKey = "blk-2"))
        val pendingBeforeBlock = UUID.fromString(s2.outcomes.single().invitationId!!)

        val openLink = shareService.createShareSession(host, f2, CreateFlightShareSessionRequestDto(FlightShareSessionMode.PUBLIC_LINK, listOf(f2.toString())))
        val token = openLink.shareUrl!!.substringAfter("/f/")
        assertTrue(guestService.getPublicShare(token, viewerUserId = parent).available)
        // Parent blocks host -> cancels pending invite, revokes follower access, blocks alerts & arrival notifications.
        shareService.blockPeer(parent, host)
        val blockedPreview = guestService.getPublicShare(token, viewerUserId = parent)
        assertFalse(blockedPreview.available)
        assertTrue(blockedPreview.legs.isEmpty())
        assertNull(blockedPreview.senderDisplayName)
        assertTrue(guestService.getPublicShare(token, viewerUserId = stranger).available)
        assertEquals("EXPIRED_OR_REVOKED", guestService.claimPublicShare(parent, ClaimPublicFlightShareRequestDto(token, "FOLLOWER", emptyList(), null, "blocked-preview")).status)
        assertTrue(shareService.getInbox(parent).pendingInvitations.isEmpty())
        assertTrue(shareService.getInbox(parent).followingFlights.single().revoked)
        assertEquals("EXPIRED_OR_REVOKED", shareService.respondToInvitation(parent, pendingBeforeBlock, RespondFlightInvitationRequestDto("FOLLOWER", emptyList(), "late")).status)
        assertThrows(ForbiddenException::class.java) {
            shareService.updateAlertPreferences(parent, UUID.fromString(parentFollow.participantId!!), AlertPreferencesDto(approachingArrival = true))
        }
        val arrival = shareService.confirmPersonalArrival(host, f, PersonalArrivalRequestDto("Landed!", "blk-arr"))
        assertEquals(0, arrival.notifiedFollowers)

        // Blocking peer preserves peer's personal flight copy.
        shareService.blockPeer(host, peer)
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, peer))
    }

    @Test
    fun `postgres concurrency tests preserve consistency across accept-withdraw, follow-decline, accept-accept, revoke-claim, and cross-sender`() {
        // 1. accept vs withdraw
        val f1 = createFlight(host, "LO3901", "KRK", "ALC", "2027-11-01T08:00", "2027-11-01T11:30")
        val inv1 = UUID.fromString(shareService.sendDirectInvitations(host, f1, SendFlightInvitationsRequestDto(listOf(peer.toString()), listOf(f1.toString()), idempotencyKey = "c1")).outcomes.single().invitationId!!)
        racePair(
            { shareService.respondToInvitation(peer, inv1, RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "c1-a")).status },
            { shareService.withdrawInvitation(host, inv1).status },
        ).let { (acceptRes, withdrawRes) ->
            val peerFlights = jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, peer)!!
            if (withdrawRes == "WITHDRAWN") {
                assertEquals(0, peerFlights)
                assertEquals("EXPIRED_OR_REVOKED", acceptRes)
            } else {
                assertEquals("ALREADY_ACCEPTED", withdrawRes)
                assertEquals(1, peerFlights)
            }
        }

        // 2. follow vs decline
        val f2 = createFlight(host, "LO3902", "KRK", "ALC", "2027-11-02T08:00", "2027-11-02T11:30")
        val inv2 = UUID.fromString(shareService.sendDirectInvitations(host, f2, SendFlightInvitationsRequestDto(listOf(parent.toString()), listOf(f2.toString()), idempotencyKey = "c2")).outcomes.single().invitationId!!)
        val (rFollow, rDecline) = racePair(
            { shareService.respondToInvitation(parent, inv2, RespondFlightInvitationRequestDto("FOLLOWER", emptyList(), "c2-f")).status },
            { shareService.respondToInvitation(parent, inv2, RespondFlightInvitationRequestDto("DECLINE", emptyList(), "c2-d")).status },
        )
        assertTrue(rFollow == rDecline, "Both concurrent callers must observe the same winning status: $rFollow vs $rDecline")
        val f2Session = jdbc.queryForObject("SELECT session_id FROM flight_share_invitation WHERE id = ?", UUID::class.java, inv2)!!
        val f2Parts = jdbc.queryForObject("SELECT count(*) FROM flight_share_participant WHERE session_id = ? AND status = 'ACTIVE'", Int::class.java, f2Session)!!
        assertEquals(if (rFollow == "ACCEPTED_FOLLOWING") 1 else 0, f2Parts)

        // 3. accept vs accept double-tap -> exactly 1 flight copy, 1 participant, shared_count increments once per session
        val f3 = createFlight(host, "LO3903", "KRK", "ALC", "2027-11-03T08:00", "2027-11-03T11:30")
        val inv3 = UUID.fromString(shareService.sendDirectInvitations(host, f3, SendFlightInvitationsRequestDto(listOf(stranger.toString()), listOf(f3.toString()), idempotencyKey = "c3")).outcomes.single().invitationId!!)
        racePair(
            { shareService.respondToInvitation(stranger, inv3, RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "c3-1")).status },
            { shareService.respondToInvitation(stranger, inv3, RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "c3-2")).status },
        )
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, stranger))
        val sharedCount = jdbc.queryForObject("SELECT shared_count FROM flight_share_connection WHERE user_id = ? AND peer_user_id = ?", Int::class.java, host, stranger)
        assertEquals(1, sharedCount)

        // 4. revoke vs claim
        val f4 = createFlight(host, "LO3904", "KRK", "ALC", "2027-11-04T08:00", "2027-11-04T11:30")
        val qr4 = shareService.createShareSession(host, f4, CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(f4.toString())))
        val s4 = UUID.fromString(qr4.sessionId)
        val t4 = qr4.shareUrl!!.substringAfter("/f/")
        racePair(
            { shareService.revokeSession(host, s4); "REVOKED" },
            { guestService.claimPublicShare(parent, ClaimPublicFlightShareRequestDto(t4, "FOLLOWER", emptyList(), null, "c4")).status },
        )
        assertEquals("REVOKED", jdbc.queryForObject("SELECT status FROM flight_share_session WHERE id = ?", String::class.java, s4))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_share_participant WHERE session_id = ? AND status = 'ACTIVE'", Int::class.java, s4))

        // 5. cross-sender invitations for the SAME physical flight accepted concurrently -> exactly 1 flight copy on recipient timeline
        val recipient = UUID.fromString("20000000-0000-4000-8000-000000000009")
        jdbc.update("INSERT INTO app_user(id, first_name, first_name_source) VALUES (?, 'CrossUser', 'USER') ON CONFLICT (id) DO NOTHING", recipient)
        val fa = createFlight(host, "LO3910", "KRK", "ALC", "2027-11-10T08:00", "2027-11-10T11:30")
        val fb = createFlight(senderB, "LO3910", "KRK", "ALC", "2027-11-10T08:00", "2027-11-10T11:30")
        val ia = UUID.fromString(shareService.sendDirectInvitations(host, fa, SendFlightInvitationsRequestDto(listOf(recipient.toString()), listOf(fa.toString()), idempotencyKey = "xa")).outcomes.single().invitationId!!)
        val ib = UUID.fromString(shareService.sendDirectInvitations(senderB, fb, SendFlightInvitationsRequestDto(listOf(recipient.toString()), listOf(fb.toString()), idempotencyKey = "xb")).outcomes.single().invitationId!!)
        val (ra, rb) = racePair(
            { shareService.respondToInvitation(recipient, ia, RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "xa-acc")).status },
            { shareService.respondToInvitation(recipient, ib, RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "xb-acc")).status },
        )
        assertEquals(setOf("ACCEPTED_JOINED", "ACCEPTED_LINKED"), setOf(ra, rb))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, recipient))
    }

    @Test
    fun `blank or insecure web-base-url returns null shareUrl instead of relative path`() {
        val f = createFlight(host, "LO3901", "KRK", "ALC", "2027-12-01T08:00", "2027-12-01T11:30")
        listOf("", "http://insecure.example.com", "https://user:pass@tripventory.example", "https://tripventory.example?a=1").forEach { badBase ->
            val svc = FlightShareService(sessions, audience, statusService, manualFlights, flightActivities, badBase)
            assertFalse(svc.getShareContext(host, f).webBaseConfigured, "Expected unconfigured for '$badBase'")
            val created = svc.createShareSession(host, f, CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(f.toString())))
            assertNull(created.shareUrl, "Expected null shareUrl for '$badBase'")
            assertNull(created.qrPayload, "Expected null qrPayload for '$badBase'")
        }
        // Loopback dev HTTP and valid HTTPS are permitted.
        val devSvc = FlightShareService(sessions, audience, statusService, manualFlights, flightActivities, "http://127.0.0.1:8080")
        assertTrue(devSvc.getShareContext(host, f).webBaseConfigured)
        assertNotNull(devSvc.createShareSession(host, f, CreateFlightShareSessionRequestDto(FlightShareSessionMode.PUBLIC_LINK, listOf(f.toString()))).shareUrl?.startsWith("http://127.0.0.1:8080/f/"))
    }

    private fun <A, B> racePair(first: () -> A, second: () -> B): Pair<A, B> {
        val pool = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val f1 = pool.submit<A> { ready.countDown(); go.await(); first() }
        val f2 = pool.submit<B> { ready.countDown(); go.await(); second() }
        ready.await()
        go.countDown()
        try {
            return f1.get() to f2.get()
        } finally {
            pool.shutdown()
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_fly_together_sec_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
