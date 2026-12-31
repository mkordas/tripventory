package io.tripventory.publicweb

import io.tripventory.publicweb.catalogue.CountryDefinition
import io.tripventory.publicweb.catalogue.PublicCatalogueFacade
import io.tripventory.publicweb.catalogue.PublicWorldMapGeometry
import io.tripventory.publicweb.compare.PublicCompareInvitationService
import io.tripventory.publicweb.compare.RevokeInvitationOutcome
import io.tripventory.publicweb.web.CreateCompareInviteRequest
import io.tripventory.publicweb.web.PublicCompareInvitationController
import io.tripventory.publicweb.web.ResolveCompareInviteRequest
import io.tripventory.publicweb.web.RevokeCompareInviteRequest
import io.tripventory.publicweb.web.StatusCompareInvitesRequest
import org.springframework.http.HttpStatus
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublicCompareInvitationTest {
    private val catalogue = PublicCatalogueFacade(PublicWorldMapGeometry())

    private class MutableClock(var current: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant(): Instant = current
        fun advance(d: Duration) { current = current.plus(d) }
    }

    @Test
    fun `create resolve revoke lifecycle enforces separate owner authority and expiry`() {
        val clock = MutableClock(Instant.parse("2026-12-30T12:00:00Z"))
        val service = PublicCompareInvitationService(catalogue, clock = clock)
        val controller = PublicCompareInvitationController(service)

        val un193 = catalogue.countriesInDefinition(CountryDefinition.UN_193).map { it.mapKey }
        val setA = un193.take(133)
        val setB = (un193.take(61) + un193.drop(133).take(13)).toSet()

        val createdResp = controller.create(CreateCompareInviteRequest(setA, "UN_193", 7))
        assertEquals(HttpStatus.CREATED, createdResp.statusCode)
        assertTrue(createdResp.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("no-referrer", createdResp.headers.getFirst("Referrer-Policy"))
        assertEquals("noindex, nofollow", createdResp.headers.getFirst("X-Robots-Tag"))

        val shareToken = createdResp.body!!["shareToken"] as String
        val manageToken = createdResp.body!!["manageToken"] as String
        assertTrue(shareToken.length >= 40)
        assertTrue(manageToken.length >= 40)
        assertNotEquals(shareToken, manageToken)

        // Browser B resolves shareToken privately and verifies A=133, B=74, I=61 math
        val resolvedResp = controller.resolve(ResolveCompareInviteRequest(shareToken))
        assertEquals(HttpStatus.OK, resolvedResp.statusCode)
        @Suppress("UNCHECKED_CAST")
        val resolvedA = (resolvedResp.body!!["countryKeys"] as List<String>).toSet()
        val cmp = catalogue.compareSets(resolvedA, setB, CountryDefinition.UN_193)
        assertEquals(133, cmp.totalA)
        assertEquals(74, cmp.totalB)
        assertEquals(61, cmp.intersection.size)
        assertEquals(72, cmp.onlyA.size)
        assertEquals(13, cmp.onlyB.size)
        assertEquals(146, cmp.union.size)

        // Recipient trying to revoke with shareToken or bogus token is denied (403)
        val forbidden1 = controller.revoke(RevokeCompareInviteRequest(shareToken, shareToken))
        assertEquals(HttpStatus.FORBIDDEN, forbidden1.statusCode)
        val forbidden2 = controller.revoke(RevokeCompareInviteRequest(shareToken, "a".repeat(43)))
        assertEquals(HttpStatus.FORBIDDEN, forbidden2.statusCode)
        assertNotNull(service.resolve(shareToken))

        // Owner revokes with manageToken -> 204, subsequent resolve fails closed (404)
        val revoked = controller.revoke(RevokeCompareInviteRequest(shareToken, manageToken))
        assertEquals(HttpStatus.NO_CONTENT, revoked.statusCode)
        assertNull(service.resolve(shareToken))
        val afterRevoke = controller.resolve(ResolveCompareInviteRequest(shareToken))
        assertEquals(HttpStatus.NOT_FOUND, afterRevoke.statusCode)

        // Expiry enforced via controlled clock
        val shortLived = service.create(listOf("Poland", "ITA"), "ISO_249", 1)
        assertNotNull(service.resolve(shortLived.shareToken))
        clock.advance(Duration.ofHours(25))
        assertNull(service.resolve(shortLived.shareToken))
        assertEquals(RevokeInvitationOutcome.Forbidden, service.revoke(shortLived.shareToken, "b".repeat(43)))
    }

    @Test
    fun `multiple active invitations stay independent and status filters revoked and expired`() {
        val clock = MutableClock(Instant.parse("2026-12-30T12:00:00Z"))
        val service = PublicCompareInvitationService(catalogue, clock = clock)
        val controller = PublicCompareInvitationController(service)

        val invA = service.create(listOf("POL"), "UN_193", 7)
        val invB = service.create(listOf("ITA", "ESP"), "UN_193", 7)
        val invC = service.create(listOf("JPN"), "UN_193", 1)

        val status1 = controller.status(StatusCompareInvitesRequest(listOf(invA.shareToken, invB.shareToken, invC.shareToken, "invalid")))
        assertEquals(HttpStatus.OK, status1.statusCode)
        assertTrue(status1.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("no-referrer", status1.headers.getFirst("Referrer-Policy"))
        assertEquals("noindex, nofollow", status1.headers.getFirst("X-Robots-Tag"))
        assertEquals(listOf(invA.shareToken, invB.shareToken, invC.shareToken), status1.body!!["activeTokens"])

        // Revoking A must leave B and C active.
        assertEquals(HttpStatus.NO_CONTENT, controller.revoke(RevokeCompareInviteRequest(invA.shareToken, invA.manageToken)).statusCode)
        assertNull(service.resolve(invA.shareToken))
        assertNotNull(service.resolve(invB.shareToken))
        val status2 = controller.status(StatusCompareInvitesRequest(listOf(invA.shareToken, invB.shareToken, invC.shareToken)))
        assertEquals(listOf(invB.shareToken, invC.shareToken), status2.body!!["activeTokens"])

        // Advancing clock past C's expiry filters C while preserving B.
        clock.advance(Duration.ofHours(25))
        val status3 = controller.status(StatusCompareInvitesRequest(listOf(invB.shareToken, invC.shareToken)))
        assertEquals(listOf(invB.shareToken), status3.body!!["activeTokens"])
        assertEquals(listOf(invC.shareToken), status3.body!!["inactiveTokens"])
    }

    @Test
    fun `status endpoint enforces explicit 50 token batch limit without silent truncation`() {
        val clock = MutableClock(Instant.parse("2026-12-30T12:00:00Z"))
        val service = PublicCompareInvitationService(catalogue, clock = clock)
        val controller = PublicCompareInvitationController(service)

        val empty = controller.status(StatusCompareInvitesRequest(emptyList()))
        assertEquals(HttpStatus.OK, empty.statusCode)
        assertEquals(emptyList<String>(), empty.body!!["checkedTokens"])
        assertEquals(emptyList<String>(), empty.body!!["activeTokens"])
        assertEquals(emptyList<String>(), empty.body!!["inactiveTokens"])

        val one = service.create(listOf("POL"), "UN_193", 7)
        val single = controller.status(StatusCompareInvitesRequest(listOf(one.shareToken, one.shareToken)))
        assertEquals(HttpStatus.OK, single.statusCode)
        assertEquals(listOf(one.shareToken), single.body!!["checkedTokens"])
        assertEquals(listOf(one.shareToken), single.body!!["activeTokens"])
        assertEquals(emptyList<String>(), single.body!!["inactiveTokens"])

        val batch49 = (1..49).map { service.create(listOf("POL"), "UN_193", 7).shareToken }
        val r49 = controller.status(StatusCompareInvitesRequest(batch49))
        assertEquals(HttpStatus.OK, r49.statusCode)
        assertEquals(49, (r49.body!!["activeTokens"] as List<*>).size)
        assertEquals(0, (r49.body!!["inactiveTokens"] as List<*>).size)

        val batch50 = batch49 + one.shareToken
        val r50 = controller.status(StatusCompareInvitesRequest(batch50))
        assertEquals(HttpStatus.OK, r50.statusCode)
        assertEquals(50, (r50.body!!["checkedTokens"] as List<*>).size)
        assertEquals(50, (r50.body!!["activeTokens"] as List<*>).size)

        val extra51 = service.create(listOf("ITA"), "UN_193", 7).shareToken
        val r51 = controller.status(StatusCompareInvitesRequest(batch50 + extra51))
        assertEquals(HttpStatus.BAD_REQUEST, r51.statusCode)
        assertEquals("status_batch_limit_exceeded", r51.body!!["error"])
        assertEquals(50, r51.body!!["maxBatchSize"])
        assertEquals(51, r51.body!!["received"])
        assertTrue(r51.headers.cacheControl.orEmpty().contains("no-store"))
    }

    @Test
    fun `create enforces clientOperationId idempotency without leaking plaintext tokens`() {
        val clock = MutableClock(Instant.parse("2026-12-30T12:00:00Z"))
        val service = PublicCompareInvitationService(catalogue, clock = clock)
        val controller = PublicCompareInvitationController(service)

        val op1 = "synth-op-id-0001"
        val first = controller.create(CreateCompareInviteRequest(listOf("POL", "ITA"), "UN_193", 7, clientOperationId = op1))
        assertEquals(HttpStatus.CREATED, first.statusCode)
        assertEquals(false, first.body!!["duplicate"])
        val tok1 = first.body!!["shareToken"] as String
        assertNotNull(first.body!!["manageToken"] as String)

        // Same clientOperationId + equivalent reordered payload -> 200 duplicate with null tokens
        val replay = controller.create(CreateCompareInviteRequest(listOf("ITA", "POL"), "UN_193", 7, clientOperationId = op1))
        assertEquals(HttpStatus.OK, replay.statusCode)
        assertEquals(true, replay.body!!["duplicate"])
        assertNull(replay.body!!["shareToken"])
        assertNull(replay.body!!["manageToken"])
        assertEquals(2, replay.body!!["count"])
        assertEquals("UN_193", replay.body!!["definition"])
        assertTrue(replay.headers.cacheControl.orEmpty().contains("no-store"))
        assertEquals("no-referrer", replay.headers.getFirst("Referrer-Policy"))
        assertEquals("noindex, nofollow", replay.headers.getFirst("X-Robots-Tag"))

        // Same clientOperationId + different payload -> 409 conflict, original invitation intact
        val conflictCountries = controller.create(CreateCompareInviteRequest(listOf("POL", "ESP"), "UN_193", 7, clientOperationId = op1))
        assertEquals(HttpStatus.CONFLICT, conflictCountries.statusCode)
        assertEquals("operation_payload_conflict", conflictCountries.body!!["error"])

        val conflictDef = controller.create(CreateCompareInviteRequest(listOf("POL", "ITA"), "ISO_249", 7, clientOperationId = op1))
        assertEquals(HttpStatus.CONFLICT, conflictDef.statusCode)
        assertEquals("operation_payload_conflict", conflictDef.body!!["error"])
        assertNotNull(service.resolve(tok1))

        // Fresh intentional clientOperationId with same countries -> 201 distinct invitation
        val second = controller.create(CreateCompareInviteRequest(listOf("POL", "ITA"), "UN_193", 7, clientOperationId = "synth-op-id-0002"))
        assertEquals(HttpStatus.CREATED, second.statusCode)
        val tok2 = second.body!!["shareToken"] as String
        assertNotEquals(tok1, tok2)
        assertNotNull(service.resolve(tok1))
        assertNotNull(service.resolve(tok2))

        // Invalid clientOperationId rejected with 400
        val badOpShort = controller.create(CreateCompareInviteRequest(listOf("POL"), "UN_193", 7, clientOperationId = "abc"))
        assertEquals(HttpStatus.BAD_REQUEST, badOpShort.statusCode)
        assertEquals("invalid_operation_id", badOpShort.body!!["error"])

        val badOpChars = controller.create(CreateCompareInviteRequest(listOf("POL"), "UN_193", 7, clientOperationId = "bad op/id!"))
        assertEquals(HttpStatus.BAD_REQUEST, badOpChars.statusCode)
        assertEquals("invalid_operation_id", badOpChars.body!!["error"])
    }
}
