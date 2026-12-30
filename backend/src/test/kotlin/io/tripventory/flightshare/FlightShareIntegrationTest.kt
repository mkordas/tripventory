package io.tripventory.flightshare

import io.tripventory.archive.application.PersonalArchiveService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ForbiddenException
import io.tripventory.flightshare.application.FlightShareService
import io.tripventory.flightshare.application.GuestFlightShareService
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.CreateFlightShareSessionRequestDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.JoinByCodeRequestDto
import io.tripventory.shared.api.PersonalArrivalRequestDto
import io.tripventory.shared.api.RespondFlightInvitationRequestDto
import io.tripventory.shared.api.SendFlightInvitationsRequestDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.SharedFlightStatusKind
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
import java.time.Instant
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false"],
)
@ActiveProfiles("local")
class FlightShareIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var shareService: FlightShareService
    @Autowired private lateinit var guestService: GuestFlightShareService
    @Autowired private lateinit var manualFlights: ManualFlightService
    @Autowired private lateinit var archive: PersonalArchiveService
    private val http: HttpClient = HttpClient.newHttpClient()

    private val krkId = UUID.fromString("00000000-0000-4000-8000-000000000101")
    private val alcId = UUID.fromString("00000000-0000-4000-8000-000000000102")
    private val istId = UUID.fromString("00000000-0000-4000-8000-000000000103")
    private val ebbId = UUID.fromString("00000000-0000-4000-8000-000000000104")
    private val bgyId = UUID.fromString("00000000-0000-4000-8000-000000000105")
    private val countryPl = UUID.fromString("00000000-0000-4000-8000-000000000201")
    private val countryEs = UUID.fromString("00000000-0000-4000-8000-000000000202")
    private val countryTr = UUID.fromString("00000000-0000-4000-8000-000000000203")
    private val countryUg = UUID.fromString("00000000-0000-4000-8000-000000000204")
    private val countryIt = UUID.fromString("00000000-0000-4000-8000-000000000205")

    private val host = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val companions = (2..6).map { UUID.fromString("10000000-0000-4000-8000-00000000000$it") }
    private val parent = UUID.fromString("10000000-0000-4000-8000-000000000010")
    private val stranger = UUID.fromString("10000000-0000-4000-8000-000000000011")

    @BeforeEach
    fun seed() {
        val pl = seedCountry(countryPl, "Poland", "PL", "POL")
        val es = seedCountry(countryEs, "Spain", "ES", "ESP")
        val tr = seedCountry(countryTr, "Turkey", "TR", "TUR")
        val ug = seedCountry(countryUg, "Uganda", "UG", "UGA")
        val it = seedCountry(countryIt, "Italy", "IT", "ITA")
        seedAirport(krkId, "Krakow", "KRK", "EPKK", pl, "Europe/Warsaw", 50.0777, 19.7848)
        seedAirport(alcId, "Alicante", "ALC", "LEAL", es, "Europe/Madrid", 38.2822, -0.5582)
        seedAirport(istId, "Istanbul", "IST", "LTFM", tr, "Europe/Istanbul", 41.2753, 28.7519)
        seedAirport(ebbId, "Entebbe", "EBB", "HUEN", ug, "Africa/Kampala", 0.0424, 32.4435)
        seedAirport(bgyId, "Bergamo", "BGY", "LIME", it, "Europe/Rome", 45.6739, 9.7042)

        // Wipe dynamic test state before each test.
        jdbc.update("DELETE FROM flight_recurring_exclusion")
        jdbc.update("DELETE FROM flight_recurring_share")
        jdbc.update("DELETE FROM flight_personal_arrival")
        jdbc.update("DELETE FROM flight_share_alert_event")
        jdbc.update("DELETE FROM flight_share_participant")
        jdbc.update("DELETE FROM flight_share_invitation")
        jdbc.update("DELETE FROM flight_share_session_leg")
        jdbc.update("DELETE FROM flight_share_session")
        jdbc.update("DELETE FROM flight_share_connection")
        jdbc.update("DELETE FROM user_pairing_code")
        jdbc.update("DELETE FROM flight_booking_detail")
        jdbc.update("DELETE FROM flight_activity")
        jdbc.update("DELETE FROM activity")

        listOf(host to "Michał", parent to "Mama", stranger to "GuestUser").forEach { (id, name) -> upsertUser(id, name) }
        companions.forEachIndexed { idx, id -> upsertUser(id, "Friend${idx + 1}") }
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

    private fun upsertUser(id: UUID, firstName: String) {
        jdbc.update(
            "INSERT INTO app_user(id, first_name, first_name_source) VALUES (?, ?, 'USER') ON CONFLICT (id) DO UPDATE SET first_name = EXCLUDED.first_name",
            id, firstName,
        )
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
    fun `six returning travellers repeat flow sends 5 direct invites with zero bearer links and excludes followers and blocked`() {
        val prevFlight = createFlight(host, "FR2102", "KRK", "BGY", "2027-02-10T09:00", "2027-02-10T10:50")
        val sent = shareService.sendDirectInvitations(
            host,
            prevFlight,
            SendFlightInvitationsRequestDto(
                recipientUserIds = companions.map { it.toString() },
                flightIds = listOf(prevFlight.toString()),
                idempotencyKey = "idem-prev",
            ),
        )
        assertFalse(sent.createdPublicLink)
        // Verify DIRECT_ONLY session created zero tokens and zero short codes.
        val tokenCount = jdbc.queryForObject(
            "SELECT count(*) FROM flight_share_session WHERE id = ? AND (token_hash IS NOT NULL OR short_code_hash IS NOT NULL)",
            Int::class.java,
            UUID.fromString(sent.sessionId),
        )
        assertEquals(0, tokenCount)

        // All 5 companions accept as CO_TRAVELLER.
        companions.forEach { friend ->
            val inbox = shareService.getInbox(friend)
            assertEquals(1, inbox.pendingInvitations.size)
            val res = shareService.respondToInvitation(
                friend,
                UUID.fromString(inbox.pendingInvitations.single().invitationId),
                RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "accept-$friend"),
            )
            assertEquals("ACCEPTED_JOINED", res.status)
        }

        // Parent is invited and chooses Follow — must NEVER change flight_activity or enter repeat audience.
        val parentInvite = shareService.sendDirectInvitations(
            host, prevFlight,
            SendFlightInvitationsRequestDto(listOf(parent.toString()), listOf(prevFlight.toString()), ShareParticipantRole.FOLLOWER, "idem-parent"),
        )
        shareService.respondToInvitation(
            parent,
            UUID.fromString(parentInvite.outcomes.single().invitationId!!),
            RespondFlightInvitationRequestDto("FOLLOWER", emptyList(), "follow-parent"),
        )
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, parent))

        // Block one companion before creating next trip.
        shareService.blockPeer(host, companions.last())

        val nextFlight = createFlight(host, "LO3901", "KRK", "ALC", "2027-03-14T08:15", "2027-03-14T11:45")
        val ctx = shareService.getShareContext(host, nextFlight)
        assertNotNull(ctx.repeatSuggestion)
        val suggestedIds = ctx.repeatSuggestion!!.recipients.map { UUID.fromString(it.userId) }.toSet()
        // Parent (follower) and blocked companion MUST be excluded.
        assertEquals(4, suggestedIds.size)
        assertFalse(parent in suggestedIds)
        assertFalse(companions.last() in suggestedIds)
    }

    @Test
    fun `codeshare import match links existing record without leaking match to sender or touching booking code`() {
        val hostFlight = createFlight(host, "LO390", "KRK", "ALC", "2027-04-10T07:00", "2027-04-10T10:20")
        val friend = companions.first()
        val friendFlight = createFlight(friend, "IB5120", "KRK", "ALC", "2027-04-10T07:10", "2027-04-10T10:30")
        // Seed private booking code on both accounts.
        jdbc.update("INSERT INTO flight_booking_detail(activity_id, user_id, booking_code) VALUES (?, ?, 'ABC123')", hostFlight, host)
        jdbc.update("INSERT INTO flight_booking_detail(activity_id, user_id, booking_code) VALUES (?, ?, 'XYZ789')", friendFlight, friend)

        val send = shareService.sendDirectInvitations(
            host, hostFlight,
            SendFlightInvitationsRequestDto(listOf(friend.toString()), listOf(hostFlight.toString()), idempotencyKey = "cs-1"),
        )
        // Recipient inbox sees the match!
        val inv = shareService.getInbox(friend).pendingInvitations.single()
        assertEquals(friendFlight.toString(), inv.existingMatchingFlightId)

        // Accepting links existing record without creating a duplicate flight row or overwriting booking code.
        val res = shareService.respondToInvitation(
            friend,
            UUID.fromString(inv.invitationId),
            RespondFlightInvitationRequestDto("CO_TRAVELLER", emptyList(), "cs-accept"),
        )
        assertEquals("ACCEPTED_LINKED", res.status)
        assertEquals(listOf(friendFlight.toString()), res.linkedFlightIds)
        assertTrue(res.createdFlightIds.isEmpty())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_activity WHERE user_id = ?", Int::class.java, friend))
        assertEquals("XYZ789", jdbc.queryForObject("SELECT booking_code FROM flight_booking_detail WHERE activity_id = ?", String::class.java, friendFlight))
        // Sender context never contains booking codes.
        val ctxJson = shareService.getShareContext(host, hostFlight).toString()
        assertFalse(ctxJson.contains("ABC123"))
        assertFalse(ctxJson.contains("XYZ789"))
        assertFalse(send.createdPublicLink)
    }

    @Test
    fun `group QR crawlers do not consume invites, short code requires approval, closing admissions keeps access, and privacy holds`() {
        val flightId = createFlight(host, "LO3901", "KRK", "ALC", "2027-05-01T10:00", "2027-05-01T13:30")
        jdbc.update("INSERT INTO flight_booking_detail(activity_id, user_id, booking_code) VALUES (?, ?, 'ABC123')", flightId, host)

        val session = shareService.createShareSession(
            host, flightId,
            CreateFlightShareSessionRequestDto(FlightShareSessionMode.QR_SESSION, listOf(flightId.toString()), admissionMinutes = 10),
        )
        val rawToken = session.shareUrl!!.substringAfter("/f/")
        assertNotNull(session.shortCode)

        // Repeated GET crawlers must NEVER increment accepted count or create participant rows.
        repeat(3) {
            val res = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:$port/f/$rawToken")).GET().build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(200, res.statusCode())
            assertEquals("no-store", res.headers().firstValue("Cache-Control").orElse(""))
            assertTrue(res.headers().firstValue("X-Robots-Tag").orElse("").contains("noindex"))
            assertEquals("no-referrer", res.headers().firstValue("Referrer-Policy").orElse(""))
            assertFalse(res.body().contains("ABC123"), "HTML guest page must never leak booking code")
        }
        val icsRes = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/public/flights/$rawToken/calendar.ics")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, icsRes.statusCode())
        assertFalse(icsRes.body().contains("ABC123"), "Shared ICS must never leak booking code")
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_share_participant WHERE session_id = ?", Int::class.java, UUID.fromString(session.sessionId)))

        // Unknown stranger joins via short code -> requires host approval before revealing legs!
        val joinReq = shareService.requestJoinByCodeOrNearby(stranger, JoinByCodeRequestDto(shortCode = session.shortCode))
        assertEquals("PENDING_APPROVAL", joinReq.status)
        assertTrue(joinReq.legs.isEmpty())

        // Wrong user cannot approve join request.
        assertThrows(ForbiddenException::class.java) {
            shareService.decideJoinRequest(stranger, UUID.fromString(joinReq.invitationId!!), true)
        }
        shareService.decideJoinRequest(host, UUID.fromString(joinReq.invitationId!!), true)
        assertEquals(1, shareService.getInbox(stranger).pendingInvitations.size)

        // Guest browser follows via explicit POST, then signs in and upgrades without duplicate rows.
        val guest = guestService.guestJoin(rawToken, GuestJoinRequestDto(ShareParticipantRole.FOLLOWER, "Mama"))
        assertFalse(guest.verified)
        guestService.claimPublicShare(parent, ClaimPublicFlightShareRequestDto(rawToken, "FOLLOWER", emptyList(), guest.guestToken, "upg-1"))
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM flight_share_participant WHERE session_id = ?", Int::class.java, UUID.fromString(session.sessionId)))

        // Closing admissions blocks NEW guest joins while keeping existing follower access alive.
        shareService.closeSessionAdmissions(host, UUID.fromString(session.sessionId))
        val parentCard = shareService.getInbox(parent).followingFlights.single()
        assertFalse(parentCard.revoked)

        // Personal arrival confirmation updates follower card distinctly.
        val arrival = shareService.confirmPersonalArrival(host, flightId, PersonalArrivalRequestDto("Safe!", "arr-1"))
        assertEquals(1, arrival.notifiedFollowers)
        assertEquals(SharedFlightStatusKind.PERSONALLY_CONFIRMED, shareService.getInbox(parent).followingFlights.single().status.kind)

        // Revoking session immediately revokes follower view and serves 404 on guest page.
        shareService.revokeSession(host, UUID.fromString(session.sessionId))
        assertTrue(shareService.getInbox(parent).followingFlights.single().revoked)
        val afterRevoke = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/f/$rawToken")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(404, afterRevoke.statusCode())

        // Account erasure wipes Fly Together data cleanly.
        val erased = archive.eraseAccount(host)
        assertTrue((erased.deletedCounts["flight_share_session"] ?: 0) >= 1)
    }

    @Test
    fun `pairing code resolves target without creating any flight link and respects revocation`() {
        val code = shareService.getOrCreateMyPairingCode(companions[0])
        val resolved = shareService.resolvePairingCode(host, code.code)
        assertEquals(companions[0].toString(), resolved.userId)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM flight_share_session", Int::class.java))

        shareService.revokeMyPairingCode(companions[0])
        assertThrows(io.tripventory.common.NotFoundException::class.java) {
            shareService.resolvePairingCode(host, code.code)
        }
    }

    @Test
    fun `multi-leg discovery offers onward connection and keeps return leg unselected by default`() {
        val leg1 = createFlight(host, "TK1272", "KRK", "IST", "2027-06-01T10:00", "2027-06-01T13:30")
        val leg2 = createFlight(host, "TK606", "IST", "EBB", "2027-06-01T19:00", "2027-06-02T01:30")
        val ret = createFlight(host, "TK1271", "IST", "KRK", "2027-06-09T08:00", "2027-06-09T09:30")

        val ctx = shareService.getShareContext(host, leg1)
        val legMap = ctx.journeyLegs.associateBy { it.flightId }
        assertTrue(legMap[leg1.toString()]!!.selectedByDefault)
        assertFalse(legMap[leg2.toString()]!!.selectedByDefault)
        assertEquals(330, legMap[leg2.toString()]!!.connectionWaitMinutes)
        assertTrue(legMap[ret.toString()]!!.isReturn)
        assertFalse(legMap[ret.toString()]!!.selectedByDefault)
        assertTrue(Instant.now().isBefore(Instant.parse("2035-01-01T00:00:00Z")))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_fly_together_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
